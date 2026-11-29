import time
import secrets
from uuid import uuid4
from concurrent.futures import ThreadPoolExecutor
import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient
from crisis.app import create_router
from crisis.storage import Store
from crisis.auth import issue_token, verify_token

SECRET=b'session-tests-only-secret-with-at-least-32-bytes'

@pytest.fixture
def system(tmp_path):
    store=Store(tmp_path/'sessions.db')
    app=FastAPI()
    app.include_router(create_router(store,SECRET))
    return store,TestClient(app)

def device():
    return dict(installation_id=str(uuid4()),device_secret=secrets.token_urlsafe(32))

def test_enrollment_renewal_and_patient_isolation(system):
    store,client=system
    a,b=device(),device()
    first=client.post('/crisis/session',json=a)
    assert first.status_code==200
    first=first.json()
    renewed=client.post('/crisis/session',json=a).json()
    other=client.post('/crisis/session',json=b).json()
    assert first['patient_id']==renewed['patient_id']!=other['patient_id']
    assert verify_token(SECRET,renewed['access_token'])==first['patient_id']
    assert 850<=renewed['expires_at']-int(time.time())<=900
    headers={'Authorization':'Bearer '+first['access_token']}
    assert client.post('/crisis/sync',headers=headers,json={'patient_id':first['patient_id'],'events':[]}).status_code==200
    assert client.post('/crisis/sync',headers=headers,json={'patient_id':other['patient_id'],'events':[]}).status_code==403
    with store.connect() as db:
        hashed=db.execute('SELECT secret_hash FROM crisis_device_sessions WHERE installation_id=?',(a['installation_id'],)).fetchone()[0]
        assert hashed!=a['device_secret'] and len(hashed)==64

def test_wrong_secret_and_revocation_cannot_rebind(system):
    store,client=system
    a=device()
    first=client.post('/crisis/session',json=a).json()
    assert client.post('/crisis/session',json={**a,'device_secret':secrets.token_urlsafe(32)}).status_code==401
    with store.connect() as db:
        db.execute('UPDATE crisis_device_sessions SET revoked=1 WHERE installation_id=?',(a['installation_id'],))
    assert client.post('/crisis/session',json=a).status_code==401
    with store.connect() as db:
        assert db.execute('SELECT count(*) FROM crisis_models').fetchone()[0]==1

def test_claiming_patient_requires_valid_bearer(system):
    _,client=system
    pid=str(uuid4())
    request={**device(),'patient_id':pid}
    assert client.post('/crisis/session',json=request).status_code==401
    wrong=issue_token(SECRET,str(uuid4()),int(time.time())+60)
    assert client.post('/crisis/session',json=request,headers={'Authorization':'Bearer '+wrong}).status_code==403
    correct=issue_token(SECRET,pid,int(time.time())+60)
    first=client.post('/crisis/session',json=request,headers={'Authorization':'Bearer '+correct})
    assert first.status_code==200 and first.json()['patient_id']==pid
    # Normal renewals after migration need only the hidden device credential.
    request.pop('patient_id')
    assert client.post('/crisis/session',json=request).json()['patient_id']==pid

def test_concurrent_first_requests_and_restart_keep_identity(system):
    store,_=system
    a=device()
    def enroll(_):
        return store.device_session(a['installation_id'],a['device_secret'])
    with ThreadPoolExecutor(max_workers=8) as pool:
        pids=list(pool.map(enroll,range(20)))
    assert len(set(pids))==1
    restarted=Store(store.path)
    assert restarted.device_session(a['installation_id'],a['device_secret'])==pids[0]

def test_existing_device_cannot_switch_to_another_patient(system):
    _,client=system
    a=device()
    first=client.post('/crisis/session',json=a).json()
    other=str(uuid4())
    token=issue_token(SECRET,other,int(time.time())+60)
    assert client.post('/crisis/session',json={**a,'patient_id':other},headers={'Authorization':'Bearer '+token}).status_code==403
    assert client.post('/crisis/session',json=a).json()['patient_id']==first['patient_id']
