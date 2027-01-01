-- Sofia's timetable, loaded from the static GTFS. All six tables are replaced together by each new
-- timetable, so nothing outside them may have a foreign key to them.

-- The lines (routes.txt).
CREATE TABLE route (
    route_id         text     PRIMARY KEY,
    route_short_name text,               -- the line number; not unique: bus 11 and tram 11 both exist
    route_long_name  text,
    route_type       smallint NOT NULL,  -- 0 tram, 1 metro, 3 bus, 11 trolleybus
    route_color      text                -- hex without '#', e.g. BE1E2D
);

-- One row per run along a line (trips.txt).
CREATE TABLE trip (
    trip_id       text     PRIMARY KEY,
    route_id      text     NOT NULL REFERENCES route,
    service_id    text     NOT NULL,     -- the days it runs: see service_date
    direction_id  smallint NOT NULL CHECK (direction_id IN (0, 1)),  -- empty in Sofia's data; the import works it out
    trip_headsign text,
    shape_id      text                   -- its path on the map: see shape_point
);
CREATE INDEX trip_route_idx ON trip (route_id, direction_id);

-- The stops that trips use (stops.txt also lists station entrances and unused stops, which are left out).
CREATE TABLE stop (
    stop_id   text             PRIMARY KEY,
    stop_code text             NOT NULL, -- the 4 digits on the sign ('0744'). Buses, trams and trolleybuses have
                                         -- their own stop_id at a shared stop, so several rows can have one code.
                                         -- Metro: the stop_id ('M7'), because its GTFS code (7) is also a bus stop's.
    stop_name text             NOT NULL,
    stop_lat  double precision NOT NULL,
    stop_lon  double precision NOT NULL
);
CREATE INDEX stop_code_idx ON stop (stop_code);

-- The timetable of every trip (stop_times.txt).
-- Times are seconds from the start of the service day, and pass 86400 for trips after midnight (25:10 = 90600).
CREATE TABLE stop_time (
    trip_id       text    NOT NULL REFERENCES trip,
    stop_sequence integer NOT NULL,
    stop_id       text    NOT NULL REFERENCES stop,
    arrival_s     integer NOT NULL,
    departure_s   integer NOT NULL,
    PRIMARY KEY (trip_id, stop_sequence)
);
CREATE INDEX stop_time_stop_idx ON stop_time (stop_id, arrival_s);  -- a stop's next arrivals

-- The paths drawn on the map (shapes.txt).
CREATE TABLE shape_point (
    shape_id text             NOT NULL,
    seq      integer          NOT NULL,
    lat      double precision NOT NULL,
    lon      double precision NOT NULL,
    PRIMARY KEY (shape_id, seq)
);

-- The dates each service runs (calendar_dates.txt; Sofia has no calendar.txt).
CREATE TABLE service_date (
    service_id text NOT NULL,
    date       date NOT NULL,
    PRIMARY KEY (service_id, date)
);
