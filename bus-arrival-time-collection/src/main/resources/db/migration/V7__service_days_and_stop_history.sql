-- Which timetable each service day ran, so arrival history can be filtered by it.
--
-- A service day starts at 04:00 Sofia time: arrivals after midnight belong to the day before, like
-- the timetable's after-midnight trips. To find an arrival's day:
--   ((arrived_at AT TIME ZONE 'Europe/Sofia') - interval '4 hours')::date
--
-- The collector fills in today and the future from the timetable on every load (public holidays run
-- the weekend timetable); days in the past are kept as they were recorded. summer follows the
-- collector.summer-timetable dates in application.yaml and is updated on every load.
CREATE TABLE service_day (
    day      date     PRIMARY KEY,
    day_type smallint NOT NULL CHECK (day_type IN (0, 1)),  -- 0 weekday timetable, 1 weekend/holiday timetable
    summer   boolean  NOT NULL DEFAULT false
);

-- Days collected before this table existed get the Saturday/Sunday rule.
INSERT INTO service_day (day, day_type)
SELECT d::date, CASE WHEN extract(isodow FROM d) >= 6 THEN 1 ELSE 0 END
FROM generate_series((SELECT min(arrived_at AT TIME ZONE 'Europe/Sofia')::date FROM arrival),
                     (now() AT TIME ZONE 'Europe/Sofia')::date,
                     interval '1 day') d;

-- For a stop's history. Compressed chunks don't need it: they keep each batch's stop_code range.
CREATE INDEX arrival_stop_time_idx ON arrival (stop_code, arrived_at);
