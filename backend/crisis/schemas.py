from typing import Literal
from uuid import UUID
from pydantic import BaseModel, ConfigDict, Field


class StrictModel(BaseModel):
    model_config = ConfigDict(extra='forbid', allow_inf_nan=False)


class SessionRequest(StrictModel):
    installation_id: UUID
    device_secret: str = Field(min_length=43, max_length=128, pattern=r'^[A-Za-z0-9_-]+$')
    # Used ONLY to migrate the previous manually provisioned connection.
    # The route requires a valid bearer for this exact patient before binding.
    patient_id: UUID | None = None


class SessionResponse(StrictModel):
    patient_id: UUID
    access_token: str
    expires_at: int


class Metrics(StrictModel):
    noise_dbfs: float | None = Field(None, ge=-120, le=0)
    heart_rate_bpm: float | None = Field(None, ge=20, le=250)
    hrv_rmssd_ms: float | None = Field(None, ge=0, le=300)
    steps_5min: int | None = Field(None, ge=0, le=2000)


class Event(StrictModel):
    event_id: UUID
    captured_at_ms: int = Field(ge=0)
    utc_offset_minutes: int = Field(ge=-840, le=840)
    minute_of_day: int = Field(ge=0, le=1439)
    kind: Literal['observation', 'manual']
    metrics: Metrics
    latitude_approx: float | None = Field(None, ge=-90, le=90)
    longitude_approx: float | None = Field(None, ge=-180, le=180)
    intensity: int | None = Field(None, ge=0, le=10)
    alerted: bool = False


class SyncRequest(StrictModel):
    schema_version: Literal[1] = 1
    patient_id: UUID
    events: list[Event] = Field(max_length=100)


class FeedbackRequest(StrictModel):
    schema_version: Literal[1] = 1
    patient_id: UUID
    feedback_id: UUID
    event_id: UUID
    label: Literal[0, 1]


class ModelState(StrictModel):
    schema_version: Literal[1]
    feature_names: list[str]
    coef: list[float]
    intercept: float
    t: float
    version: int
    label_counts: list[int]
    ready: bool


class SyncResponse(StrictModel):
    accepted_event_ids: list[UUID]
    model: ModelState
    message: str = 'sincronización completada'


class FeedbackResponse(StrictModel):
    feedback_id: UUID
    applied: bool
    model: ModelState
    message: str = 'modelo actualizado'
