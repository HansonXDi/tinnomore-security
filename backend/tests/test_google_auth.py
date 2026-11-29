from fastapi import FastAPI
from fastapi.testclient import TestClient

from google_auth.router import build_router

USERS = {"paciente@correo.cl": {"id": 7}}
TOKEN = "x" * 40


def make_client(claims=None, error=None):
    def verify(token, audience):
        assert audience == "web-client-id"
        if error:
            raise error
        return claims

    app = FastAPI()
    app.include_router(build_router(
        find_user_by_email=USERS.get,
        issue_login_response=lambda user: {"access_token": f"tok-{user['id']}", "token_type": "bearer", "expires_in": 900},
        client_id="web-client-id",
        verify=verify,
    ))
    return TestClient(app)


def test_existing_account_gets_same_response_as_password_login():
    client = make_client({"email": "Paciente@Correo.cl", "email_verified": True})
    response = client.post("/api/v1/auth/google", json={"id_token": TOKEN})
    assert response.status_code == 200
    assert response.json() == {"access_token": "tok-7", "token_type": "bearer", "expires_in": 900}


def test_unknown_account_returns_404_so_the_app_opens_registration():
    client = make_client({"email": "nuevo@correo.cl", "email_verified": True})
    assert client.post("/api/v1/auth/google", json={"id_token": TOKEN}).status_code == 404


def test_unverified_email_is_rejected():
    client = make_client({"email": "paciente@correo.cl", "email_verified": False})
    assert client.post("/api/v1/auth/google", json={"id_token": TOKEN}).status_code == 401


def test_invalid_token_is_rejected():
    client = make_client(error=ValueError("bad signature"))
    assert client.post("/api/v1/auth/google", json={"id_token": TOKEN}).status_code == 401


def test_short_token_is_rejected_before_verification():
    client = make_client({"email": "paciente@correo.cl", "email_verified": True})
    assert client.post("/api/v1/auth/google", json={"id_token": "corto"}).status_code == 422
