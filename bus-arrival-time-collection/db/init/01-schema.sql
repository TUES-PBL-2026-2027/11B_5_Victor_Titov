-- Runs once, the first time the database volume is created.
CREATE TABLE IF NOT EXISTS arrival_observation (
    id           BIGSERIAL PRIMARY KEY,
    stop_code    TEXT        NOT NULL,
    line         TEXT        NOT NULL,
    expected_at  TIMESTAMPTZ NOT NULL,
    observed_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);
