"""Single-project TreeGrid survey API. Database credentials stay on the server."""
from contextlib import contextmanager
from typing import Annotated, Literal
from uuid import UUID
import os
import secrets

from fastapi import Depends, FastAPI, HTTPException, Query
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer
from pydantic import BaseModel, Field, model_validator

app = FastAPI(title="TreeGrid survey API", docs_url=None, redoc_url=None)
bearer = HTTPBearer(auto_error=False)


def check_access(credentials: HTTPAuthorizationCredentials | None, write=False):
    read_token, write_token = os.getenv("SURVEY_READ_TOKEN", ""), os.getenv("SURVEY_WRITE_TOKEN", "")
    if min(len(read_token), len(write_token)) < 32 or read_token == write_token:
        raise HTTPException(503, "Server access tokens are not configured")
    supplied = credentials.credentials if credentials else ""
    allowed = secrets.compare_digest(supplied.encode(), write_token.encode())
    if not write:
        allowed = allowed or secrets.compare_digest(supplied.encode(), read_token.encode())
    if not allowed:
        raise HTTPException(403 if credentials else 401, "Survey access denied")


def require_access(credentials: Annotated[HTTPAuthorizationCredentials | None, Depends(bearer)]):
    check_access(credentials)


def require_writer(credentials: Annotated[HTTPAuthorizationCredentials | None, Depends(bearer)]):
    check_access(credentials, write=True)


class Geometry(BaseModel):
    type: Literal["Point"]
    coordinates: tuple[float, float]

    @model_validator(mode="after")
    def validate_coordinates(self):
        longitude, latitude = self.coordinates
        if not (-180 <= longitude <= 180 and -90 <= latitude <= 90):
            raise ValueError("WGS84 coordinates must be longitude, latitude in valid ranges")
        return self


class Properties(BaseModel):
    id: UUID
    timestamp_ms: int = Field(ge=0, le=32503680000000)
    dbh_cm: float = Field(gt=0, le=10000, allow_inf_nan=False)
    confidence_percent: int = Field(ge=0, le=100)
    quality_flags: int = Field(ge=0, le=65535)
    accuracy_m: float | None = Field(default=None, ge=0, le=100, allow_inf_nan=False)
    location_timestamp_ms: int | None = Field(default=None, ge=0, le=32503680000000)
    location_source: Literal["phone_gps", "manual"]

    @model_validator(mode="after")
    def validate_accuracy(self):
        if self.location_source == "phone_gps" and (self.accuracy_m is None or self.location_timestamp_ms is None):
            raise ValueError("Phone GPS requires accuracy and location time")
        return self


class Feature(BaseModel):
    type: Literal["Feature"]
    geometry: Geometry
    properties: Properties


class Collection(BaseModel):
    type: Literal["FeatureCollection"]
    features: list[Feature] = Field(max_length=100)


@contextmanager
def database():
    import psycopg
    from psycopg.rows import dict_row
    url = os.getenv("DATABASE_URL", "")
    if not url:
        raise HTTPException(503, "Database is not configured")
    try:
        with psycopg.connect(url, row_factory=dict_row, connect_timeout=10) as connection:
            yield connection
    except psycopg.Error:
        # Never return database URLs, SQL or connection credentials to clients.
        raise HTTPException(503, "Survey database is unavailable") from None


@app.get("/health")
def health():
    with database() as connection:
        connection.execute("SELECT 1 FROM tree_surveys LIMIT 1")
    return {"status": "ok"}


@app.post("/surveys", dependencies=[Depends(require_writer)])
def save_surveys(collection: Collection):
    with database() as connection:
        for feature in collection.features:
            p = feature.properties
            lon, lat = feature.geometry.coordinates
            connection.execute("""
                INSERT INTO tree_surveys
                  (id, timestamp_ms, dbh_cm, confidence_percent, quality_flags,
                   accuracy_m, location_timestamp_ms, location_source, location)
                VALUES (%s,%s,%s,%s,%s,%s,%s,%s,ST_SetSRID(ST_MakePoint(%s,%s),4326)::geography)
                ON CONFLICT (id) DO UPDATE SET
                  timestamp_ms=EXCLUDED.timestamp_ms, dbh_cm=EXCLUDED.dbh_cm,
                  confidence_percent=EXCLUDED.confidence_percent, quality_flags=EXCLUDED.quality_flags,
                  accuracy_m=EXCLUDED.accuracy_m, location_timestamp_ms=EXCLUDED.location_timestamp_ms,
                  location_source=EXCLUDED.location_source, location=EXCLUDED.location,
                  updated_at=now()
                """, (p.id, p.timestamp_ms, p.dbh_cm, p.confidence_percent, p.quality_flags,
                       p.accuracy_m, p.location_timestamp_ms, p.location_source, lon, lat))
    return {"saved": len(collection.features)}


@app.get("/surveys", dependencies=[Depends(require_access)])
def list_surveys(after: str = "", limit: int = Query(default=500, ge=1, le=1000)):
    try:
        cursor = UUID(after) if after else UUID(int=0)
    except ValueError:
        raise HTTPException(422, "Invalid survey cursor") from None
    with database() as connection:
        rows = connection.execute("""
            SELECT id, timestamp_ms, dbh_cm, confidence_percent, quality_flags, accuracy_m,
                   location_timestamp_ms, location_source,
                   ST_X(location::geometry) AS longitude, ST_Y(location::geometry) AS latitude
            FROM tree_surveys WHERE id > %s ORDER BY id LIMIT %s
            """, (cursor, limit + 1)).fetchall()
    features = []
    for row in rows[:limit]:
        properties = {k: v for k, v in row.items() if k not in ("longitude", "latitude")}
        properties["id"] = str(row["id"])
        features.append({"type": "Feature", "geometry": {"type": "Point", "coordinates": [row["longitude"], row["latitude"]]}, "properties": properties})
    return {"type": "FeatureCollection", "features": features,
            "next_after": str(rows[limit-1]["id"]) if len(rows) > limit else ""}
