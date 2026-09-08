CREATE EXTENSION IF NOT EXISTS postgis;

CREATE TABLE IF NOT EXISTS tree_surveys (
    id uuid PRIMARY KEY,
    timestamp_ms bigint NOT NULL CHECK (timestamp_ms >= 0),
    dbh_cm double precision NOT NULL CHECK (dbh_cm > 0 AND dbh_cm <= 10000),
    confidence_percent integer NOT NULL CHECK (confidence_percent BETWEEN 0 AND 100),
    quality_flags integer NOT NULL CHECK (quality_flags BETWEEN 0 AND 65535),
    accuracy_m real CHECK (accuracy_m BETWEEN 0 AND 100),
    location_timestamp_ms bigint,
    location_source text NOT NULL CHECK (location_source IN ('phone_gps', 'manual')),
    location geography(Point, 4326) NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS tree_surveys_location_idx ON tree_surveys USING gist (location);
