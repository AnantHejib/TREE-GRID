CREATE EXTENSION IF NOT EXISTS postgis;

CREATE TABLE IF NOT EXISTS app_users (
    id uuid PRIMARY KEY,
    email text NOT NULL,
    display_name text NOT NULL CHECK (char_length(display_name) BETWEEN 1 AND 100),
    password_hash text NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX IF NOT EXISTS app_users_email_lower_idx ON app_users (lower(email));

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

ALTER TABLE tree_surveys ADD COLUMN IF NOT EXISTS tree_id uuid;
ALTER TABLE tree_surveys ADD COLUMN IF NOT EXISTS owner_id uuid REFERENCES app_users(id);
ALTER TABLE tree_surveys ADD COLUMN IF NOT EXISTS height_m real CHECK (height_m > 0 AND height_m <= 200);
ALTER TABLE tree_surveys ADD COLUMN IF NOT EXISTS crown_width_m real CHECK (crown_width_m > 0 AND crown_width_m <= 200);
ALTER TABLE tree_surveys ADD COLUMN IF NOT EXISTS photo_path text;
UPDATE tree_surveys SET tree_id = id WHERE tree_id IS NULL;
ALTER TABLE tree_surveys ALTER COLUMN tree_id SET NOT NULL;
CREATE INDEX IF NOT EXISTS tree_surveys_tree_id_idx ON tree_surveys(tree_id);
