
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
