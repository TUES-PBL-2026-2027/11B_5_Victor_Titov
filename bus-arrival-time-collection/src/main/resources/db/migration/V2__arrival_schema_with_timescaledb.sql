CREATE EXTENSION IF NOT EXISTS timescaledb;

DROP TABLE arrival_observation;

-- One row per line. Arrivals refer to it by a 2-byte id.
CREATE TABLE line (
    id             smallint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    transport_type smallint NOT NULL,  -- see TransportType.java: 0 bus, 1 tram, 2 trolleybus, 3 metro
    name           text     NOT NULL,  -- exactly as displayed: '94', '280', 'X10'
    UNIQUE (transport_type, name)
);

-- Reference data about stops (names etc.). Arrivals don't require a row here.
CREATE TABLE stop (
    code smallint PRIMARY KEY CHECK (code BETWEEN 0 AND 9999),  -- display with leading zeros: 0012
    name text
);

-- One row per vehicle arriving at a stop.
CREATE TABLE arrival (
    line_id    smallint    NOT NULL REFERENCES line,
    stop_code  smallint    NOT NULL CHECK (stop_code BETWEEN 0 AND 9999),
    arrived_at timestamptz NOT NULL,
    PRIMARY KEY (line_id, arrived_at, stop_code)
);

-- Split into one chunk per day; compress chunks older than 2 days,
-- grouping rows by line so a line's history is stored together.
SELECT create_hypertable('arrival', by_range('arrived_at', INTERVAL '1 day'));
ALTER TABLE arrival SET (
    timescaledb.compress,
    timescaledb.compress_segmentby = 'line_id',
    timescaledb.compress_orderby   = 'arrived_at, stop_code'
);
SELECT add_compression_policy('arrival', INTERVAL '2 days');

-- City-wide weather readings, joined to arrivals by time.
CREATE TABLE weather (
    observed_at   timestamptz  PRIMARY KEY,
    precipitation smallint,      -- 0 none, 1 rain, ... (codes to be defined)
    temperature_c numeric(3,1)   -- -99.9 .. 99.9
);
