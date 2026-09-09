"""Contract tests without an external database; set DATABASE_URL for integration testing."""
from contextlib import contextmanager
from uuid import UUID
import os
import pytest
from fastapi.testclient import TestClient
import app as api

READ = "r" * 40
WRITE = "w" * 40

@pytest.fixture(autouse=True)
def tokens(monkeypatch):
    monkeypatch.setenv("SURVEY_READ_TOKEN", READ)
    monkeypatch.setenv("SURVEY_WRITE_TOKEN", WRITE)
    monkeypatch.setenv("JWT_SECRET", "j" * 64)

def feature():
    return {"type": "Feature", "geometry": {"type": "Point", "coordinates": [73.8567, 18.5204]},
            "properties": {"id": "11111111-1111-4111-8111-111111111111", "timestamp_ms": 1788840000000,
             "dbh_cm": 28.4, "confidence_percent": 86, "quality_flags": 16, "accuracy_m": 7.0,
             "location_timestamp_ms": 1788840000000, "location_source": "phone_gps",
             "tree_id": "22222222-2222-4222-8222-222222222222", "height_m": 14.2,
             "crown_width_m": 7.1}}

def collection(item=None):
    return {"type": "FeatureCollection", "features": [item or feature()]}

client = TestClient(api.app)

def test_access_is_required_and_read_token_cannot_write():
    assert client.get("/surveys").status_code == 401
    assert client.post("/surveys", json=collection(), headers={"Authorization": f"Bearer {READ}"}).status_code == 403

@pytest.mark.parametrize("coordinates", [[181, 10], [70, 91], [1], [1, 2, 3]])
def test_invalid_geometry_rejected(coordinates):
    item = feature(); item["geometry"]["coordinates"] = coordinates
    assert client.post("/surveys", json=collection(item), headers={"Authorization": f"Bearer {WRITE}"}).status_code == 422

def test_gps_requires_accuracy():
    item = feature(); item["properties"]["accuracy_m"] = None
    assert client.post("/surveys", json=collection(item), headers={"Authorization": f"Bearer {WRITE}"}).status_code == 422

def test_batch_limit():
    assert client.post("/surveys", json={"type": "FeatureCollection", "features": [feature()] * 101},
                       headers={"Authorization": f"Bearer {WRITE}"}).status_code == 422

def test_upload_uses_longitude_then_latitude_and_upsert(monkeypatch):
    calls = []
    class FakeConnection:
        def execute(self, query, params): calls.append((query, params))
    @contextmanager
    def database(): yield FakeConnection()
    monkeypatch.setattr(api, "database", database)
    response = client.post("/surveys", json=collection(), headers={"Authorization": f"Bearer {WRITE}"})
    assert response.json() == {"saved": 1}
    query, params = calls[0]
    assert params[-2:] == (73.8567, 18.5204)
    assert "ON CONFLICT (id) DO UPDATE" in query
    assert "73.8567" not in query

def test_read_geojson_and_pagination(monkeypatch):
    p = feature()["properties"]
    rows = [dict(p, id=UUID(int=i), tree_id=UUID(p["tree_id"]), longitude=73.8567, latitude=18.5204) for i in [1, 2]]
    class Result:
        def fetchall(self): return rows
    class Connection:
        def execute(self, query, params): return Result()
    @contextmanager
    def database(): yield Connection()
    monkeypatch.setattr(api, "database", database)
    payload = client.get("/surveys?limit=1", headers={"Authorization": f"Bearer {READ}"}).json()
    assert payload["features"][0]["geometry"]["coordinates"] == [73.8567, 18.5204]
    assert payload["next_after"] == str(UUID(int=1))
    assert len(payload["features"]) == 1

def test_signup_hashes_password_and_returns_user_token(monkeypatch):
    calls = []
    class Result:
        def __init__(self, row=None): self.row = row
        def fetchone(self): return self.row
    class Connection:
        def execute(self, query, params):
            calls.append((query, params))
            return Result(None)
    @contextmanager
    def database(): yield Connection()
    monkeypatch.setattr(api, "database", database)
    response = client.post("/auth/signup", json={"email": "FIELD@example.com", "password": "correct-horse-42", "display_name": "Field User"})
    assert response.status_code == 200
    assert response.json()["token_type"] == "bearer"
    insert = next(params for query, params in calls if "INSERT INTO app_users" in query)
    assert insert[1] == "field@example.com"
    assert insert[3] != "correct-horse-42"
    assert api.password_hash.verify("correct-horse-42", insert[3])

def test_cloud_photo_upload_is_authenticated_and_persistent(monkeypatch, tmp_path):
    calls = []
    class Result:
        def fetchone(self): return None
    class Connection:
        def execute(self, query, params):
            calls.append((query, params))
            return Result()
    @contextmanager
    def database(): yield Connection()
    monkeypatch.setattr(api, "database", database)
    monkeypatch.setenv("PHOTO_DIR", str(tmp_path))
    user_id = UUID("33333333-3333-4333-8333-333333333333")
    token = api.create_access_token(user_id)
    jpeg = b"\xff\xd8\xff\xe0treegrid-test\xff\xd9"
    response = client.post("/cloud/trees", data={"metadata": __import__("json").dumps(feature())},
                           files={"photo": ("tree.jpg", jpeg, "image/jpeg")},
                           headers={"Authorization": f"Bearer {token}"})
    assert response.status_code == 200
    assert response.json()["photo_uploaded"] is True
    assert (tmp_path / "11111111-1111-4111-8111-111111111111.jpg").read_bytes() == jpeg
    assert any("INSERT INTO tree_surveys" in query and params[2] == user_id for query, params in calls)

@pytest.mark.skipif(not os.getenv("TREEGRID_INTEGRATION_TEST"), reason="Requires a disposable PostGIS database and schema")
def test_real_postgis_round_trip():
    # Use a unique ID and remove only this test row from the configured test database.
    from uuid import uuid4
    item = feature(); item["properties"]["id"] = str(uuid4())
    headers = {"Authorization": f"Bearer {WRITE}"}
    try:
        for _ in range(2):
            assert client.post("/surveys", json=collection(item), headers=headers).status_code == 200
        with api.database() as connection:
            row = connection.execute("SELECT count(*) AS count, min(ST_X(location::geometry)) AS lon, min(ST_Y(location::geometry)) AS lat FROM tree_surveys WHERE id=%s", (UUID(item["properties"]["id"]),)).fetchone()
        assert row == {"count": 1, "lon": 73.8567, "lat": 18.5204}
    finally:
        with api.database() as connection:
            connection.execute("DELETE FROM tree_surveys WHERE id=%s", (UUID(item["properties"]["id"]),))
