-- vehicle_no has been part of arrival's unique key since V4. Including it in the compression
-- ordering lets TimescaleDB check that key on compressed chunks without decompressing extra rows.
ALTER TABLE arrival SET (
    timescaledb.compress,
    timescaledb.compress_segmentby = 'line_id',
    timescaledb.compress_orderby   = 'arrived_at, stop_code, vehicle_no'
);
