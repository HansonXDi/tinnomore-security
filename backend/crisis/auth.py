"""Small expiring patient-scoped token; replace dependency with existing IdP if present.
Tokens are issued out of band by a trusted operator, never by the Android app.
"""
import base64
import hashlib
import hmac
import json
import time
from uuid import UUID


def encode(data):
    return base64.urlsafe_b64encode(data).rstrip(b'=').decode()


def issue_token(secret: bytes, patient_id: str, expires_at: int) -> str:
    payload = encode(json.dumps({'sub': str(UUID(patient_id)), 'exp': expires_at, 'aud': 'crisis-v1'}, separators=(',', ':')).encode())
    signature = encode(hmac.new(secret, payload.encode(), hashlib.sha256).digest())
    return payload + '.' + signature


def verify_token(secret: bytes, token: str) -> str:
    payload, signature = token.split('.')
    expected = encode(hmac.new(secret, payload.encode(), hashlib.sha256).digest())
    if not hmac.compare_digest(signature, expected):
        raise ValueError('signature')
    claims = json.loads(base64.urlsafe_b64decode(payload + '=' * (-len(payload) % 4)))
    if claims['aud'] != 'crisis-v1' or claims['exp'] <= time.time():
        raise ValueError('expired or wrong audience')
    return str(UUID(claims['sub']))
