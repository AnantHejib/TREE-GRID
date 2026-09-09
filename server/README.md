# TreeGrid shared survey service

The Android app works locally without this service. To share tree records between phones, deploy this API with PostgreSQL/PostGIS and its persistent photo volume. Signed-in phones upload accepted DBH records, linked height/crown measurements, coordinates, and annotated JPEG evidence. The map runs in the Android app; PostGIS stores spatial data and the server photo volume stores evidence images.

## Start a new server

1. Install Docker with Compose on the server.
2. Copy `.env.example` to `.env`. Fill the database password, separate legacy read/write tokens, and `JWT_SECRET` with different long, random values. Each token and the JWT secret must contain at least 32 characters. Do not commit `.env` or put server secrets in the Android app.
3. From this folder run `docker compose up --build -d`. The API binds only to `127.0.0.1:8000`; PostgreSQL is available only inside the Compose network. The initial schema is applied to a new database volume.
4. Put an HTTPS reverse proxy in front of the API with a valid certificate. Allow at least 13 MB requests for evidence photos and configure rate limits appropriate to the survey team. Keep the database off the public internet. Back up both `survey_data` and `survey_photos` before maintenance.
5. Verify `/health` returns `{"status":"ok"}` through your HTTPS URL.
6. On each phone, open **Profile & settings**, enter the same HTTPS API base URL, and create or sign in to an account. Do not append an API path.
7. Accept a located DBH measurement. The app synchronizes on acceptance and whenever it resumes. **Records → Sync** and **Profile & settings → Sync all phones now** trigger it manually.

Account passwords are sent only over HTTPS and stored by the server as Argon2 hashes. The Android app never stores the password. It encrypts the 30-day bearer token with Android Keystore and does not expose it to the map WebView. Configure service credentials in your deployment's secret store.

This version provides one shared workspace: every signed-in account can view its trees and photos. Deploy separate instances for unrelated clients until project membership and role-based authorization are added. Legacy survey tokens remain supported for the map API. Rotating the JWT secret signs all users out.

For an existing Docker database volume, apply the updated schema once before starting the new API:

```sh
docker compose exec -T database psql -U treegrid -d treegrid < schema.sql
```

## Data contract

The account sync API provides `POST /auth/signup`, `POST /auth/login`, `GET /account`, multipart `POST /cloud/trees`, `GET /cloud/trees`, and authenticated `GET /cloud/trees/{measurement_id}/photo`. JPEG uploads are limited to 12 MB. The cloud tree payload includes a stable tree ID, DBH, optional height/crown values, location, confidence, owner display name, and photo availability.

The older team-token map contract remains available:

`POST /surveys` accepts a GeoJSON FeatureCollection with at most 100 features per request. Each feature is a WGS84 Point in **longitude, latitude** order. Properties include:

- `id`: measurement UUID; repeated upload updates the same record.
- `timestamp_ms`: capture time in Unix milliseconds.
- `dbh_cm`, `confidence_percent`, `quality_flags`: measurement results and quality context.
- `location_source`: `phone_gps` or `manual`.
- `accuracy_m` and `location_timestamp_ms`: required for phone GPS.

`GET /surveys?after=<uuid>&limit=500` returns features and `next_after`. An empty cursor ends pagination. The app requests subsequent pages automatically, with a 50,000-point safety limit. Map rendering and upload are currently manual, foreground actions. Retrying an interrupted upload is safe because IDs are stable. Data remain local if the server is unavailable.

The schema uses `geography(Point,4326)` with a GiST spatial index. `ST_MakePoint` receives longitude first. An administrator can use this index for future nearby-tree or survey-boundary queries. Current map loading is paginated over the project's records; it is not yet a viewport query or clustering service.

Deleting a local record does not delete its shared server copy, downloaded photo, or previously exported image. There is no remote-delete endpoint in this version. Correct coordinates locally and sync again to update a shared tree.

## Local tests

Install `requirements.txt` and the development tools `pytest` and `httpx` into a virtual environment. Run `python -m pytest -q` from this folder.

The normal tests use an in-memory test double for database calls and verify access rules, validation, longitude/latitude ordering and pagination. To run the real PostGIS round-trip test, apply `schema.sql` to a **disposable test database**, set `DATABASE_URL` to it and `TREEGRID_INTEGRATION_TEST=1`, and run the tests. The integration test creates a unique test row, uploads it twice, verifies one spatial record and removes only that row.

The deployment has not been provisioned by editing these files. A working server URL, valid TLS, actual database and team access tokens are required for live cross-device sharing.

## HTTPS deployment option

For a Linux server with Docker, set `SURVEY_DOMAIN` in `.env` to a hostname whose DNS points to that server. Allow inbound ports 80 and 443. Run:

```sh
docker compose -f compose.yaml -f compose.production.yaml up --build -d
```

The included Caddy proxy obtains and renews TLS certificates and forwards requests to the internal API. The API remains bound to localhost on the host, and the database has no published port. Certificate data and database data use persistent volumes. Configure rate limits at your hosting firewall if needed. Do not run `docker compose down -v` on a live deployment: that removes persisted data.

GitHub Actions runs API contract tests and a real PostGIS round trip against a disposable database on each push. This workflow tests the service; it does not deploy it or configure production credentials.
