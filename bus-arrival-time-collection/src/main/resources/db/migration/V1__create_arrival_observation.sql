CREATE TABLE arrival_observation (
    id           BIGSERIAL PRIMARY KEY,
    stop_code    TEXT        NOT NULL,
    line         TEXT        NOT NULL,
    expected_at  TIMESTAMPTZ NOT NULL,
    observed_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX arrival_observation_stop_observed_idx
    ON arrival_observation (stop_code, observed_at DESC);
