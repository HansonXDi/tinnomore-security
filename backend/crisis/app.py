import os
import time
from fastapi import APIRouter, Depends, FastAPI, HTTPException
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer
from .auth import verify_token, issue_token
from .schemas import SyncRequest, FeedbackRequest, SyncResponse, FeedbackResponse, SessionRequest, SessionResponse
from .storage import Store


def create_router(store: Store, secret: bytes) -> APIRouter:
    if len(secret) < 32:
        raise ValueError('CRISIS_TOKEN_SECRET must contain at least 32 bytes')
    router = APIRouter(prefix='/crisis', tags=['HU-02'])
    bearer = HTTPBearer(auto_error=False)

    def patient(credentials: HTTPAuthorizationCredentials | None = Depends(bearer)):
        try:
            if credentials is None or credentials.scheme.lower() != 'bearer':
                raise ValueError('missing bearer')
            return verify_token(secret, credentials.credentials)
        except (ValueError, KeyError, TypeError):
            raise HTTPException(401, 'Invalid or expired patient token') from None

    def authorize(pid, subject):
        if str(pid) != subject:
            raise HTTPException(403, 'Patient mismatch')

    @router.post('/session', response_model=SessionResponse)
    def session(request: SessionRequest, credentials: HTTPAuthorizationCredentials | None = Depends(bearer)):
        authorized_patient = None
        if request.patient_id is not None:
            authorized_patient = patient(credentials)
            authorize(request.patient_id, authorized_patient)
        pid = store.device_session(request.installation_id, request.device_secret, authorized_patient)
        expires = int(time.time()) + 900
        return dict(patient_id=pid, access_token=issue_token(secret,pid,expires), expires_at=expires)

    @router.post('/sync', response_model=SyncResponse)
    def sync(request: SyncRequest, subject: str = Depends(patient)):
        authorize(request.patient_id, subject)
        return store.sync(request)

    @router.post('/feedback', response_model=FeedbackResponse)
    def feedback(request: FeedbackRequest, subject: str = Depends(patient)):
        authorize(request.patient_id, subject)
        return store.feedback(request)

    return router


def create_app() -> FastAPI:
    app = FastAPI(title='TinNoMore HU-02', version='2.0')
    app.include_router(create_router(Store(os.getenv('CRISIS_DB', 'data/crisis.sqlite3')),
                                     os.environ['CRISIS_TOKEN_SECRET'].encode()))
    return app
