-- Two vehicles of the same line can reach the same stop within one 15-second poll and end up with
-- the same arrival time. With (line_id, arrived_at, stop_code) as the key, the second one was
-- silently dropped by ON CONFLICT DO NOTHING. The vehicle is now part of the key.
--
-- vehicle_no can be NULL, so this is a unique index rather than a primary key. NULLS NOT DISTINCT
-- keeps a retried arrival without a vehicle a duplicate of itself.
--
-- A hypertable's key can't be changed in place, so the table is rebuilt and existing rows copied.

SELECT remove_compression_policy('arrival');
ALTER TABLE arrival RENAME TO arrival_v3;

CREATE TABLE arrival (
    line_id    smallint    NOT NULL REFERENCES line,
    stop_code  smallint    NOT NULL CHECK (stop_code BETWEEN 0 AND 9999),
    delay_s    smallint,   -- seconds late against the timetable (negative = early); NULL if no timetable match
    vehicle_no smallint,   -- fleet number without its mode prefix (A2013 -> 2013); NULL if unknown
    arrived_at timestamptz NOT NULL
);
CREATE UNIQUE INDEX arrival_line_time_stop_vehicle_key
    ON arrival (line_id, arrived_at, stop_code, vehicle_no) NULLS NOT DISTINCT;

SELECT create_hypertable('arrival', by_range('arrived_at', INTERVAL '1 day'));
ALTER TABLE arrival SET (
    timescaledb.compress,
    timescaledb.compress_segmentby = 'line_id',
    timescaledb.compress_orderby   = 'arrived_at, stop_code'
);
SELECT add_compression_policy('arrival', INTERVAL '2 days');

INSERT INTO arrival (line_id, stop_code, delay_s, vehicle_no, arrived_at)
SELECT line_id, stop_code, delay_s, vehicle_no, arrived_at FROM arrival_v3;

DROP TABLE arrival_v3;
