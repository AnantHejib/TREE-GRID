# TreeGrid shared survey service

The Android app works locally without this service. To share tree dots between phones, deploy this API with PostgreSQL/PostGIS. It stores accepted DBH measurements and their coordinates, not photos or PDF files. The map itself runs in the Android app; PostGIS stores the spatial data.

## Start a new server

1. Install Docker with Compose on the server.
2. Copy `.env.example` to `.env`. Fill the three values with different long, random, URL-safe strings. Read and write tokens must each contain at least 32 characters. Do not commit `.env` or put the database password in the Android app.
3. From this folder run `docker compose up --build -d`. The API binds only to `127.0.0.1:8000`; PostgreSQL is available only inside the Compose network. The initial schema is applied to a new database volume.
4. Put an HTTPS reverse proxy in front of the API with a valid certificate. Configure request-size limits (for example 1 MB) and rate limits appropriate to the survey team. Keep the database off the public internet. Back up the database volume before any maintenance.
5. Verify `/health` returns `{"status":"ok"}` through your HTTPS URL.
6. Open **TreeGrid → Survey map → Connect / sync**. Enter the HTTPS API base URL, such as `https://surveys.your-domain.example`, and a survey token. Do not append `/surveys`.
7. Use **Load shared points** with a read token, or **Upload and refresh** with a write token.

The Android app keeps the token only in the map screen's ViewModel memory. It does not persist it to preferences, embed it in URLs, or expose it to the map's JavaScript. Re-enter it after the screen session ends. Configure service credentials in your deployment's secret store for a hosted installation.

This is a single-project service for a trusted survey team. All read-token holders can view that project's points. Write-token holders can insert/update records by UUID. Do not use the same deployment/tokens to isolate unrelated clients: add user authentication and project-level authorization before that expansion. Rotate tokens by changing the server environment and restarting the API. Changing tokens does not remove previously downloaded coordinates from recipients' devices.

## Data contract

`POST /surveys` accepts a GeoJSON FeatureCollection with at most 100 features per request. Each feature is a WGS84 Point in **longitude, latitude** order. Properties include:

- `id`: measurement UUID; repeated upload updates the same record.
- `timestamp_ms`: capture time in Unix milliseconds.
- `dbh_cm`, `confidence_percent`, `quality_flags`: measurement results and quality context.
- `location_source`: `phone_gps` or `manual`.
- `accuracy_m` and `location_timestamp_ms`: required for phone GPS.

`GET /surveys?after=<uuid>&limit=500` returns features and `next_after`. An empty cursor ends pagination. The app requests subsequent pages automatically, with a 50,000-point safety limit. Map rendering and upload are currently manual, foreground actions. Retrying an interrupted upload is safe because IDs are stable. Data remain local if the server is unavailable.

The schema uses `geography(Point,4326)` with a GiST spatial index. `ST_MakePoint` receives longitude first. An administrator can use this index for future nearby-tree or survey-boundary queries. Current map loading is paginated over the project's records; it is not yet a viewport query or clustering service.

Deleting a local record does not delete its shared server copy or previously exported images. There is no remote-delete endpoint in this version. Correct coordinates locally and upload again to update a shared dot.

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
