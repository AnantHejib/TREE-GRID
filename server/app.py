"""Single-project TreeGrid survey API. Database credentials stay on the server."""
from contextlib import contextmanager
from datetime import datetime, timedelta, timezone
from pathlib import Path
from typing import Annotated, Literal
from uuid import UUID, uuid4
import os
import secrets
import re

import jwt
from jwt.exceptions import InvalidTokenError
from pwdlib import PasswordHash
from fastapi import Depends, FastAPI, File, Form, HTTPException, Query, UploadFile
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer
from fastapi.responses import FileResponse
from pydantic import BaseModel, Field, model_validator

app = FastAPI(title="TreeGrid survey API", docs_url=None, redoc_url=None)
bearer = HTTPBearer(auto_error=False)
password_hash = PasswordHash.recommended()
EMAIL_PATTERN = re.compile(r"^[^\s@]+@[^\s@]+\.[^\s@]+$")
MAX_PHOTO_BYTES = 12 * 1024 * 1024


def jwt_secret() -> str:
    value = os.getenv("JWT_SECRET", "")
    if len(value) < 32:
        raise HTTPException(503, "Account service is not configured")
    return value


def create_access_token(user_id: UUID) -> str:
    now = datetime.now(timezone.utc)
    return jwt.encode({"sub": str(user_id), "iat": now, "exp": now + timedelta(days=30)}, jwt_secret(), algorithm="HS256")


def decode_user_token(token: str) -> UUID:
    try:
        payload = jwt.decode(token, jwt_secret(), algorithms=["HS256"])
        return UUID(payload["sub"])
    except (InvalidTokenError, ValueError, KeyError, TypeError):
        raise HTTPException(401, "Sign in again to continue") from None


def require_user(credentials: Annotated[HTTPAuthorizationCredentials | None, Depends(bearer)]) -> UUID:
    if not credentials or credentials.scheme.lower() != "bearer":
        raise HTTPException(401, "Sign in to continue")
    return decode_user_token(credentials.credentials)


def check_access(credentials: HTTPAuthorizationCredentials | None, write=False):
    read_token, write_token = os.getenv("SURVEY_READ_TOKEN", ""), os.getenv("SURVEY_WRITE_TOKEN", "")
    if min(len(read_token), len(write_token)) < 32 or read_token == write_token:
        raise HTTPException(503, "Server access tokens are not configured")
    supplied = credentials.credentials if credentials else ""
    allowed = secrets.compare_digest(supplied.encode(), write_token.encode())
    if not write:
        allowed = allowed or secrets.compare_digest(supplied.encode(), read_token.encode())
    if not allowed and supplied.count(".") == 2:
        decode_user_token(supplied)
        allowed = True
    if not allowed:
        raise HTTPException(403 if credentials else 401, "Survey access denied")


class AccountRequest(BaseModel):
    email: str = Field(min_length=5, max_length=254)
    password: str = Field(min_length=8, max_length=128)
    display_name: str = Field(default="Surveyor", min_length=1, max_length=100)

    @model_validator(mode="after")
    def validate_account(self):
        self.email = self.email.strip().lower()
        self.display_name = self.display_name.strip()
        if not EMAIL_PATTERN.fullmatch(self.email) or not self.display_name:
            raise ValueError("Enter a valid email and display name")
        return self


class AccountResponse(BaseModel):
    access_token: str
    token_type: Literal["bearer"] = "bearer"
    display_name: str
    email: str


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
    tree_id: UUID | None = None
    height_m: float | None = Field(default=None, gt=0, le=200, allow_inf_nan=False)
    crown_width_m: float | None = Field(default=None, gt=0, le=200, allow_inf_nan=False)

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


@app.post("/auth/signup", response_model=AccountResponse)
def signup(account: AccountRequest):
    user_id = uuid4()
    with database() as connection:
        existing = connection.execute("SELECT 1 FROM app_users WHERE lower(email)=lower(%s)", (account.email,)).fetchone()
        if existing:
            raise HTTPException(409, "An account already exists for this email")
        connection.execute(
            "INSERT INTO app_users (id,email,display_name,password_hash) VALUES (%s,%s,%s,%s)",
            (user_id, account.email, account.display_name, password_hash.hash(account.password))
        )
    return AccountResponse(access_token=create_access_token(user_id), display_name=account.display_name, email=account.email)


@app.post("/auth/login", response_model=AccountResponse)
def login(account: AccountRequest):
    with database() as connection:
        row = connection.execute(
            "SELECT id,email,display_name,password_hash FROM app_users WHERE lower(email)=lower(%s)",
            (account.email,)
        ).fetchone()
    if not row or not password_hash.verify(account.password, row["password_hash"]):
        raise HTTPException(401, "Email or password is incorrect")
    return AccountResponse(access_token=create_access_token(row["id"]), display_name=row["display_name"], email=row["email"])


@app.get("/account")
def account(user_id: Annotated[UUID, Depends(require_user)]):
    with database() as connection:
        row = connection.execute("SELECT id,email,display_name FROM app_users WHERE id=%s", (user_id,)).fetchone()
    if not row:
        raise HTTPException(401, "Account no longer exists")
    return {"id": str(row["id"]), "email": row["email"], "display_name": row["display_name"]}


def photo_directory() -> Path:
    directory = Path(os.getenv("PHOTO_DIR", "/data/photos")).resolve()
    directory.mkdir(parents=True, exist_ok=True)
    return directory


@app.post("/cloud/trees")
async def save_cloud_tree(
    metadata: Annotated[str, Form(max_length=20000)],
    user_id: Annotated[UUID, Depends(require_user)],
    photo: Annotated[UploadFile | None, File()] = None
):
    try:
        feature = Feature.model_validate_json(metadata)
    except ValueError as exc:
        raise HTTPException(422, "Invalid tree metadata") from exc
    p = feature.properties
    tree_id = p.tree_id or p.id
    with database() as connection:
        existing = connection.execute("SELECT owner_id FROM tree_surveys WHERE id=%s", (p.id,)).fetchone()
    if existing and existing["owner_id"] not in (None, user_id):
        raise HTTPException(403, "Another surveyor owns this tree record")
    photo_path = None
    if photo is not None:
        if photo.content_type not in ("image/jpeg", "image/jpg"):
            raise HTTPException(415, "Tree evidence must be a JPEG")
        content = await photo.read(MAX_PHOTO_BYTES + 1)
        if len(content) > MAX_PHOTO_BYTES:
            raise HTTPException(413, "Tree evidence is larger than 12 MB")
        if len(content) < 4 or not content.startswith(b"\xff\xd8\xff") or not content.endswith(b"\xff\xd9"):
            raise HTTPException(422, "Tree evidence is not a valid JPEG container")
        destination = photo_directory() / f"{p.id}.jpg"
        temporary = destination.with_suffix(".tmp")
        temporary.write_bytes(content)
        temporary.replace(destination)
        photo_path = str(destination)
    lon, lat = feature.geometry.coordinates
    with database() as connection:
        connection.execute("""
            INSERT INTO tree_surveys
              (id,tree_id,owner_id,timestamp_ms,dbh_cm,height_m,crown_width_m,confidence_percent,
               quality_flags,accuracy_m,location_timestamp_ms,location_source,location,photo_path)
            VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,
                    ST_SetSRID(ST_MakePoint(%s,%s),4326)::geography,%s)
            ON CONFLICT (id) DO UPDATE SET
              tree_id=EXCLUDED.tree_id, owner_id=EXCLUDED.owner_id, timestamp_ms=EXCLUDED.timestamp_ms,
              dbh_cm=EXCLUDED.dbh_cm, height_m=EXCLUDED.height_m, crown_width_m=EXCLUDED.crown_width_m,
              confidence_percent=EXCLUDED.confidence_percent, quality_flags=EXCLUDED.quality_flags,
              accuracy_m=EXCLUDED.accuracy_m, location_timestamp_ms=EXCLUDED.location_timestamp_ms,
              location_source=EXCLUDED.location_source, location=EXCLUDED.location,
              photo_path=COALESCE(EXCLUDED.photo_path,tree_surveys.photo_path), updated_at=now()
            WHERE tree_surveys.owner_id=EXCLUDED.owner_id OR tree_surveys.owner_id IS NULL
            """, (p.id, tree_id, user_id, p.timestamp_ms, p.dbh_cm, p.height_m, p.crown_width_m,
                   p.confidence_percent, p.quality_flags, p.accuracy_m, p.location_timestamp_ms,
                   p.location_source, lon, lat, photo_path))
    return {"saved": str(p.id), "photo_uploaded": photo_path is not None}


@app.get("/cloud/trees")
def list_cloud_trees(
    user_id: Annotated[UUID, Depends(require_user)],
    after: str = "",
    limit: int = Query(default=500, ge=1, le=1000)
):
    del user_id  # All signed-in TreeGrid users share this field workspace for now.
    try:
        cursor = UUID(after) if after else UUID(int=0)
    except ValueError:
        raise HTTPException(422, "Invalid survey cursor") from None
    with database() as connection:
        rows = connection.execute("""
            SELECT s.id,s.tree_id,s.timestamp_ms,s.dbh_cm,s.height_m,s.crown_width_m,
                   s.confidence_percent,s.quality_flags,s.accuracy_m,s.location_timestamp_ms,
                   s.location_source,s.photo_path,u.display_name AS owner_name,
                   ST_X(s.location::geometry) AS longitude,ST_Y(s.location::geometry) AS latitude
            FROM tree_surveys s LEFT JOIN app_users u ON u.id=s.owner_id
            WHERE s.id>%s ORDER BY s.id LIMIT %s
            """, (cursor, limit + 1)).fetchall()
    features = []
    for row in rows[:limit]:
        properties = {k: v for k, v in row.items() if k not in ("longitude", "latitude", "photo_path")}
        properties["id"] = str(row["id"])
        properties["tree_id"] = str(row["tree_id"])
        properties["photo_available"] = bool(row["photo_path"])
        features.append({"type": "Feature", "geometry": {"type": "Point", "coordinates": [row["longitude"], row["latitude"]]}, "properties": properties})
    return {"type": "FeatureCollection", "features": features,
            "next_after": str(rows[limit-1]["id"]) if len(rows) > limit else ""}


@app.get("/cloud/trees/{measurement_id}/photo")
def cloud_tree_photo(measurement_id: UUID, user_id: Annotated[UUID, Depends(require_user)]):
    del user_id
    with database() as connection:
        row = connection.execute("SELECT photo_path FROM tree_surveys WHERE id=%s", (measurement_id,)).fetchone()
    if not row or not row["photo_path"]:
        raise HTTPException(404, "Tree photo is unavailable")
    path = Path(row["photo_path"]).resolve()
    if path.parent != photo_directory() or not path.is_file():
        raise HTTPException(404, "Tree photo is unavailable")
    return FileResponse(path, media_type="image/jpeg", filename=f"TreeGrid_{measurement_id}.jpg",
                        headers={"X-Content-Type-Options": "nosniff", "Cache-Control": "private, max-age=300"})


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
                  (id, tree_id, timestamp_ms, dbh_cm, height_m, crown_width_m, confidence_percent, quality_flags,
                   accuracy_m, location_timestamp_ms, location_source, location)
                VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,
                        ST_SetSRID(ST_MakePoint(%s,%s),4326)::geography)
                ON CONFLICT (id) DO UPDATE SET
                  tree_id=EXCLUDED.tree_id, timestamp_ms=EXCLUDED.timestamp_ms, dbh_cm=EXCLUDED.dbh_cm,
                  height_m=EXCLUDED.height_m, crown_width_m=EXCLUDED.crown_width_m,
                  confidence_percent=EXCLUDED.confidence_percent, quality_flags=EXCLUDED.quality_flags,
                  accuracy_m=EXCLUDED.accuracy_m, location_timestamp_ms=EXCLUDED.location_timestamp_ms,
                  location_source=EXCLUDED.location_source, location=EXCLUDED.location,
                  updated_at=now()
                """, (p.id, p.tree_id or p.id, p.timestamp_ms, p.dbh_cm, p.height_m, p.crown_width_m,
                       p.confidence_percent, p.quality_flags,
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
            SELECT id, tree_id, timestamp_ms, dbh_cm, height_m, crown_width_m, confidence_percent, quality_flags, accuracy_m,
                   location_timestamp_ms, location_source,
                   ST_X(location::geometry) AS longitude, ST_Y(location::geometry) AS latitude
            FROM tree_surveys WHERE id > %s ORDER BY id LIMIT %s
            """, (cursor, limit + 1)).fetchall()
    features = []
    for row in rows[:limit]:
        properties = {k: v for k, v in row.items() if k not in ("longitude", "latitude")}
        properties["id"] = str(row["id"])
        properties["tree_id"] = str(row["tree_id"])
        features.append({"type": "Feature", "geometry": {"type": "Point", "coordinates": [row["longitude"], row["latitude"]]}, "properties": properties})
    return {"type": "FeatureCollection", "features": features,
            "next_after": str(rows[limit-1]["id"]) if len(rows) > limit else ""}
