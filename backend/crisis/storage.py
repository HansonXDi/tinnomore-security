"""SQLite on the Oracle Cloud VM's local persistent disk (not Oracle Database).

Transactions serialize writes across uvicorn processes; never a process-local lock.
Only bounded model state is loaded. No scans of the patient's event history.
"""
import json
import hashlib
import hmac
import sqlite3
from uuid import uuid4
from contextlib import contextmanager
from pathlib import Path
from fastapi import HTTPException
from .model import empty_model, empty_baseline, partial_fit, features, anomaly_score, observe

DDL = '''
CREATE TABLE IF NOT EXISTS crisis_models (
 patient_id TEXT PRIMARY KEY,
 model_json TEXT NOT NULL,
 baseline_json TEXT NOT NULL,
 updated_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE TABLE IF NOT EXISTS crisis_events (
 patient_id TEXT NOT NULL REFERENCES crisis_models(patient_id),
 event_id TEXT NOT NULL,
 payload_json TEXT NOT NULL,
 features_json TEXT NOT NULL,
 anomaly_json TEXT NOT NULL,
 PRIMARY KEY(patient_id,event_id)
);
CREATE TABLE IF NOT EXISTS crisis_feedback (
 patient_id TEXT NOT NULL,
 feedback_id TEXT NOT NULL,
 event_id TEXT NOT NULL,
 label INTEGER NOT NULL CHECK(label IN (0,1)),
 applied_version INTEGER NOT NULL,
 PRIMARY KEY(patient_id,feedback_id),
 UNIQUE(patient_id,event_id),
 FOREIGN KEY(patient_id,event_id) REFERENCES crisis_events(patient_id,event_id)
);
CREATE TABLE IF NOT EXISTS crisis_device_sessions (
 installation_id TEXT PRIMARY KEY,
 patient_id TEXT NOT NULL REFERENCES crisis_models(patient_id),
 secret_hash TEXT NOT NULL,
 revoked INTEGER NOT NULL DEFAULT 0 CHECK(revoked IN (0,1))
);
'''


def compact(data):
    return json.dumps(data, separators=(',', ':'), sort_keys=True, allow_nan=False)


class Store:
    def __init__(self, path):
        self.path = str(path)
        Path(path).parent.mkdir(parents=True, exist_ok=True)
        with self.connect() as db:
            db.execute('PRAGMA journal_mode=WAL')
            db.executescript(DDL)

    def connect(self):
        db = sqlite3.connect(self.path, timeout=10)
        db.execute('PRAGMA foreign_keys=ON')
        return db

    @contextmanager
    def transaction(self):
        db = self.connect()
        try:
            db.execute('BEGIN IMMEDIATE')
            yield db
            db.commit()
        except sqlite3.OperationalError as error:
            db.rollback()
            raise HTTPException(503, 'Database temporarily unavailable; retry') from error
        except BaseException:
            db.rollback()
            raise
        finally:
            db.close()

    def state(self, db, pid):
        db.execute('INSERT OR IGNORE INTO crisis_models(patient_id,model_json,baseline_json) VALUES(?,?,?)',
                   (pid, compact(empty_model()), compact(empty_baseline())))
        row = db.execute('SELECT model_json,baseline_json FROM crisis_models WHERE patient_id=?', (pid,)).fetchone()
        return json.loads(row[0]), json.loads(row[1])

    def device_session(self, installation_id, device_secret, authorized_patient=None):
        """Self-enrollment gives a NEW device-local patient identity, never a claimed account.

        256-bit client secret is saved before the first request; retry/renewal returns
        the same identity. Raw refresh secrets are not persisted on the server.
        authorized_patient can ONLY come from a verified bearer in the route.
        """
        digest = hashlib.sha256(device_secret.encode()).hexdigest()
        with self.transaction() as db:
            row = db.execute('SELECT patient_id,secret_hash,revoked FROM crisis_device_sessions WHERE installation_id=?',
                             (str(installation_id),)).fetchone()
            if row:
                if row[2] or not hmac.compare_digest(row[1], digest):
                    raise HTTPException(401, 'Invalid device credential')
                if authorized_patient is not None and authorized_patient != row[0]:
                    raise HTTPException(403, 'Patient mismatch')
                return row[0]
            pid = authorized_patient or str(uuid4())
            self.state(db, pid)
            db.execute('INSERT INTO crisis_device_sessions(installation_id,patient_id,secret_hash) VALUES(?,?,?)',
                       (str(installation_id),pid,digest))
            return pid

    def sync(self, request):
        pid = str(request.patient_id)
        with self.transaction() as db:
            model, baseline = self.state(db, pid)
            for event in request.events:
                eid = str(event.event_id)
                payload = compact(event.model_dump(mode='json'))
                previous = db.execute('SELECT payload_json FROM crisis_events WHERE patient_id=? AND event_id=?', (pid, eid)).fetchone()
                if previous:
                    if previous[0] != payload:
                        raise HTTPException(409, 'event_id reused with different contents')
                    continue
                metrics = event.metrics.model_dump()
                x = features(metrics, event.minute_of_day)
                score = anomaly_score(baseline, metrics)
                db.execute('INSERT INTO crisis_events VALUES(?,?,?,?,?)', (pid, eid, payload, compact(x), compact(score)))
                if event.kind == 'observation':
                    observe(baseline, metrics)
            db.execute('UPDATE crisis_models SET baseline_json=?,updated_at=CURRENT_TIMESTAMP WHERE patient_id=?', (compact(baseline), pid))
            return dict(accepted_event_ids=[str(e.event_id) for e in request.events], model=model)

    def feedback(self, request):
        pid, fid, eid = str(request.patient_id), str(request.feedback_id), str(request.event_id)
        with self.transaction() as db:
            model, _ = self.state(db, pid)
            previous = db.execute('SELECT feedback_id,event_id,label FROM crisis_feedback WHERE patient_id=? AND (feedback_id=? OR event_id=?)', (pid, fid, eid)).fetchall()
            if previous:
                if previous != [(fid, eid, request.label)]:
                    raise HTTPException(409, 'Feedback is immutable; key or event already used')
                return dict(feedback_id=fid, applied=False, model=model)
            row = db.execute('SELECT features_json,payload_json FROM crisis_events WHERE patient_id=? AND event_id=?', (pid, eid)).fetchone()
            if row is None:
                raise HTTPException(404, 'Sync the event before feedback')
            event = json.loads(row[1])
            if event['kind'] != 'observation' or not event['alerted']:
                raise HTTPException(422, 'Feedback requires a locally alerted observation')
            updated = partial_fit(model, json.loads(row[0]), request.label)
            db.execute('UPDATE crisis_models SET model_json=?,updated_at=CURRENT_TIMESTAMP WHERE patient_id=?', (compact(updated), pid))
            db.execute('INSERT INTO crisis_feedback VALUES(?,?,?,?,?)', (pid, fid, eid, request.label, updated['version']))
            return dict(feedback_id=fid, applied=True, model=updated)
