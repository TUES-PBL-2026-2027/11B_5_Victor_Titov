-- Nothing has been collected yet, so line and arrival are recreated rather than altered.
-- This keeps arrival's 2-byte columns in front of the timestamp, where they fill
-- alignment padding and cost no extra space in uncompressed rows.
DROP TABLE arrival;
DROP TABLE line;

CREATE TABLE line (
    id             smallint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    gtfs_route_id  text     NOT NULL UNIQUE,  -- e.g. 'A4' (bus 11), 'TB2' (trolleybus 11), 'TM29' (tram 11)
    transport_type smallint NOT NULL,         -- see TransportType.java: 0 bus, 1 tram, 2 trolleybus, 3 metro
    name           text     NOT NULL          -- as displayed: '11', 'X43', '6TM'. Not unique.
);

-- One row per vehicle arriving at a stop.
CREATE TABLE arrival (
    line_id    smallint    NOT NULL REFERENCES line,
    stop_code  smallint    NOT NULL CHECK (stop_code BETWEEN 0 AND 9999),
    delay_s    smallint,   -- seconds late against the timetable (negative = early); NULL if no timetable match
    vehicle_no smallint,   -- fleet number without its mode prefix (A2013 -> 2013); NULL if unknown
    arrived_at timestamptz NOT NULL,
    PRIMARY KEY (line_id, arrived_at, stop_code)
);

-- One chunk per day; chunks older than 2 days are compressed with each line's rows stored together.
SELECT create_hypertable('arrival', by_range('arrived_at', INTERVAL '1 day'));
ALTER TABLE arrival SET (
    timescaledb.compress,
    timescaledb.compress_segmentby = 'line_id',
    timescaledb.compress_orderby   = 'arrived_at, stop_code'
);
SELECT add_compression_policy('arrival', INTERVAL '2 days');
