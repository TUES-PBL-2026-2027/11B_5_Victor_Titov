-- Hourly weather for Sofia from Open-Meteo: model values for the city centre, not a single station.
--
-- observed_at is the END of each hour. temperature_c, snow_depth_cm and weather_code describe that
-- moment; precipitation_mm and snowfall_cm are totals for the hour before it. To pair arrivals with
-- the weather of the hour they happened in:
--   JOIN weather w ON w.observed_at = date_trunc('hour', a.arrived_at) + interval '1 hour'

-- The old column was meant for precipitation codes that were never defined; the WMO weather code
-- takes its place (renamed rather than dropped, so nothing could be lost).
ALTER TABLE weather RENAME COLUMN precipitation TO weather_code;
COMMENT ON COLUMN weather.weather_code IS
    'WMO code: 0 clear, 1-3 cloudy, 45/48 fog, 51-57 drizzle, 61-67 rain, 71-77 snow, 80-82 showers, 85/86 snow showers, 95-99 thunderstorm';

ALTER TABLE weather
    ADD COLUMN precipitation_mm numeric(4,1),  -- rain and melted snow in the hour before observed_at
    ADD COLUMN snowfall_cm      numeric(4,1),  -- fresh snow in the hour before observed_at
    ADD COLUMN snow_depth_cm    smallint;      -- snow on the ground at observed_at
