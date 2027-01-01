# Backend API

Serves live public transport arrivals in Sofia, by stop and by line, to the web app. It has its own
PostgreSQL database for the timetable and doesn't depend on the collector in `bus-arrival-time-collection`.

**Status:** only the application, its database tables and the health check exist so far.

## Run

```sh
docker compose up -d --build
curl http://localhost:8081/actuator/health
```

The app uses port 8081 and the database port 5433 (reachable from this machine only). To change ports or
passwords, copy `.env.example` to `.env`.

## Test

Needs Java 25 and a running Docker, which the tests use to start a temporary PostgreSQL:

```sh
./mvnw test
```

## Database

The tables are created by the Flyway migrations in `src/main/resources/db/migration`. They hold Sofia's
static GTFS timetable. Where that data differs from the GTFS standard or from the architecture document:

- **Stops:** only stops used by trips are stored. Station entrances and unused stops are left out.
- **Stop codes:** several `stop_id`s can share the 4-digit code on the sign, one per type of transport.
- **Metro stops:** their codes in the data are missing or the same as an unrelated bus stop's (metro Serdika
  and bus stop 0007 are both 7), so they have to be stored under their `stop_id`, e.g. `M7`.
- **Directions:** `direction_id` is always empty in the data, so it has to be worked out from the trips' stops.
- **Dates:** there is no `calendar.txt`. All dates come from `calendar_dates.txt`.
- **Electric buses:** some are filed as trolleybus lines and have to be stored as buses.
