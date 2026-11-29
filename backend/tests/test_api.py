import copy
import json
import time
from concurrent.futures import ThreadPoolExecutor
from uuid import uuid4
import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient
from crisis.app import create_router
from crisis.auth import issue_token
from crisis.storage import Store
from crisis.schemas import SyncRequest, FeedbackRequest

SECRET = b'test-secret-with-at-least-32-bytes!'


@pytest.fixture
def system(tmp_path):
    store = Store(tmp_path/'crisis.db')
    app = FastAPI()
    app.include_router(create_router(store, SECRET))
    return store, TestClient(app)


def headers(pid, expired=False):
    return {'Authorization': 'Bearer '+issue_token(SECRET,pid,int(time.time())+(-1 if expired else 3600))}


def event(alert=True):
    return dict(event_id=str(uuid4()),captured_at_ms=100000,utc_offset_minutes=-180,
                minute_of_day=600,kind='observation',metrics={'noise_dbfs': -20},alerted=alert)


def sync_body(pid, events):
    return dict(patient_id=pid,events=events,schema_version=1)


def feedback(pid, e):
    return dict(patient_id=pid,event_id=e['event_id'],feedback_id=str(uuid4()),label=1)


def test_isolation_auth_duplicates_and_restart(system):
    store, client = system
    a, b = str(uuid4()), str(uuid4())
    e = event()
    request = sync_body(a,[e])
    assert client.post('/crisis/sync',json=request).status_code == 401
    assert client.post('/crisis/sync',json=request,headers=headers(a,True)).status_code == 401
    assert client.post('/crisis/sync',json=request,headers=headers(b)).status_code == 403
    for _ in range(2):
        result = client.post('/crisis/sync',json=request,headers=headers(a))
        assert result.status_code == 200
        assert result.json()['model']['version'] == 0
    f = feedback(a,e)
    first = client.post('/crisis/feedback',json=f,headers=headers(a))
    assert first.json()['applied']
    again = client.post('/crisis/feedback',json=f,headers=headers(a))
    assert not again.json()['applied']
    assert first.json()['model'] == again.json()['model']
    other = client.post('/crisis/sync',json=sync_body(b,[]),headers=headers(b))
    assert other.json()['model']['version'] == 0
    restarted = Store(store.path)
    assert not restarted.feedback(FeedbackRequest(**f))['applied']
    assert restarted.sync(SyncRequest(**request))['model']['version'] == 1
    with store.connect() as db:
        baseline=json.loads(db.execute('SELECT baseline_json FROM crisis_models WHERE patient_id=?',(a,)).fetchone()[0])
        assert baseline['count'][0] == 1


def test_conflicts_rollback_and_wrong_event_owner(system):
    store, client = system
    pid, other = str(uuid4()), str(uuid4())
    e = event()
    client.post('/crisis/sync',json=sync_body(pid,[e]),headers=headers(pid)).raise_for_status()
    changed = copy.deepcopy(e)
    changed['metrics']['noise_dbfs']=-80
    new = event()
    assert client.post('/crisis/sync',json=sync_body(pid,[new,changed]),headers=headers(pid)).status_code==409
    with store.connect() as db:
        assert db.execute('SELECT count(*) FROM crisis_events').fetchone()[0]==1
    f = feedback(pid,e)
    assert client.post('/crisis/feedback',json=f,headers=headers(pid)).status_code==200
    f['label']=0
    assert client.post('/crisis/feedback',json=f,headers=headers(pid)).status_code==409
    f['feedback_id']=str(uuid4())
    assert client.post('/crisis/feedback',json=f,headers=headers(pid)).status_code==409
    f['patient_id']=other
    assert client.post('/crisis/feedback',json=f,headers=headers(other)).status_code==404


def test_concurrent_updates_no_lost_weights(system):
    store, _ = system
    pid = str(uuid4())
    events = [event() for _ in range(20)]
    store.sync(SyncRequest(**sync_body(pid,events)))
    requests = [FeedbackRequest(**feedback(pid,e)) for e in events]
    with ThreadPoolExecutor(max_workers=8) as pool:
        results = list(pool.map(store.feedback,requests+requests))
    assert sum(r['applied'] for r in results)==20
    state=store.sync(SyncRequest(**sync_body(pid,[])))['model']
    assert state['version']==20 and state['label_counts']==[0,20]


def test_validation_and_nonalert_feedback(system):
    _, client=system
    pid=str(uuid4())
    e=event(False)
    client.post('/crisis/sync',json=sync_body(pid,[e]),headers=headers(pid)).raise_for_status()
    assert client.post('/crisis/feedback',json=feedback(pid,e),headers=headers(pid)).status_code==422
    e['metrics']['noise_dbfs']=12
    assert client.post('/crisis/sync',json=sync_body(pid,[e]),headers=headers(pid)).status_code==422
    assert client.post('/crisis/sync',json=sync_body(pid,[event() for _ in range(101)]),headers=headers(pid)).status_code==422


def test_crash_between_weights_and_feedback_rolls_back(system, monkeypatch):
    store, _ = system
    pid, e = str(uuid4()), event()
    store.sync(SyncRequest(**sync_body(pid,[e])))
    original_connect=store.connect
    class FailingConnection:
        def __init__(self):
            self.db=original_connect()
        def execute(self, sql, *args):
            if sql.startswith('INSERT INTO crisis_feedback'):
                raise RuntimeError('simulated failure after weight update')
            return self.db.execute(sql,*args)
        def __getattr__(self, name):
            return getattr(self.db,name)
    monkeypatch.setattr(store,'connect',FailingConnection)
    f=FeedbackRequest(**feedback(pid,e))
    with pytest.raises(RuntimeError):
        store.feedback(f)
    monkeypatch.setattr(store,'connect',original_connect)
    state=store.sync(SyncRequest(**sync_body(pid,[])))['model']
    assert state['version']==0 and state['coef']==[0.]*10
    assert store.feedback(f)['model']['version']==1
