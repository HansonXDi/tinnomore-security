"""POST /api/v1/auth/google: inicio de sesión con Google para TinNoMore (0.5.8).

Pensado para un VPS pequeño:
- La firma del ID token se verifica localmente con las llaves públicas de Google.
  Las llaves se guardan en caché según su Cache-Control (unas horas), así que un
  login no agrega llamadas de red salvo cuando la caché vence.
- No crea tablas ni cuentas nuevas: solo busca la cuenta existente por correo y
  devuelve exactamente la misma respuesta que /api/v1/auth/login.

Integración (en el main.py de la API, 3 líneas):

    from google_auth.router import build_router
    app.include_router(build_router(find_user_by_email=..., issue_login_response=...))

- find_user_by_email(correo) -> el usuario o None (la misma consulta que usa /auth/login).
- issue_login_response(usuario) -> dict con access_token, token_type y expires_in,
  generado con la misma función que ya usa /auth/login.

Variable de entorno: GOOGLE_WEB_CLIENT_ID (el ID de cliente OAuth tipo "Aplicación web";
es el mismo valor que se pone en googleWebClientId al compilar la app).
"""
import os
from typing import Any, Callable, Optional

import cachecontrol
import requests
from fastapi import APIRouter, HTTPException
from google.auth.transport import requests as google_requests
from google.oauth2 import id_token as google_id_token
from pydantic import BaseModel, Field

_session = cachecontrol.CacheControl(requests.session())
_google_request = google_requests.Request(session=_session)


class GoogleLogin(BaseModel):
    id_token: str = Field(min_length=20, max_length=4096)


def _verify(token: str, client_id: str) -> dict:
    return google_id_token.verify_oauth2_token(token, _google_request, client_id)


def build_router(
    find_user_by_email: Callable[[str], Optional[Any]],
    issue_login_response: Callable[[Any], dict],
    client_id: Optional[str] = None,
    verify: Callable[[str, str], dict] = _verify,
) -> APIRouter:
    router = APIRouter()

    # Función síncrona a propósito: FastAPI la ejecuta en su pool de hilos y la
    # descarga ocasional de llaves no bloquea el bucle de eventos.
    @router.post("/api/v1/auth/google")
    def login_with_google(body: GoogleLogin) -> dict:
        audience = client_id or os.environ.get("GOOGLE_WEB_CLIENT_ID", "")
        if not audience:
            raise HTTPException(503, "El inicio de sesión con Google no está configurado.")
        try:
            claims = verify(body.id_token, audience)
        except ValueError:
            raise HTTPException(401, "El token de Google no es válido o venció.")
        email = str(claims.get("email", "")).strip().lower()
        if not email or claims.get("email_verified") is not True:
            raise HTTPException(401, "La cuenta de Google no tiene un correo verificado.")
        user = find_user_by_email(email)
        if user is None:
            # La app abre el registro con nombre y correo ya escritos (falta el RUT).
            raise HTTPException(404, "No existe una cuenta con ese correo.")
        return issue_login_response(user)

    return router
