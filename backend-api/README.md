# Backend API

Serves live public transport arrivals in Sofia, by stop and by line, to the web app. It has its own
PostgreSQL database for the timetable and doesn't depend on the collector in `bus-arrival-time-collection`.

**Status:** it keeps Sofia's timetable up to date in its database. It also keeps the latest live data in memory. The API for the web app comes next.

## Run

```sh
docker compose up -d --build
curl http://localhost:8081/actuator/health
```

The first start takes about 15 seconds to load the timetable.

The app uses port 8081 and the database port 5433 (reachable from this machine only). To change ports or
passwords, copy `.env.example` to `.env`.

## Test

Needs Java 25 and a running Docker, which the tests use to start a temporary PostgreSQL:

```sh
./mvnw test
```

## Timetable

The app downloads Sofia's static GTFS timetable at startup and every 6 hours, and imports it only if it
changed. An import replaces the whole timetable in one transaction: requests keep getting the old one until
the new one is complete, and it stays in use if the import fails. A failed download is retried every 5 minutes.

`/actuator/health` shows when the timetable was imported and last checked. It reports `DOWN` (HTTP 503) if
there is no timetable 5 minutes after startup, or if it couldn't be checked for a day.

Settings are under `gtfs` and `timetable` in `application.yaml`.

## Live data

Predictions and vehicle positions are downloaded every 15 seconds and alerts every minute, once for all
users, and kept in memory. The metro has no live data.

- **Live or not:** Sofia also sends predictions for trips that haven't started, which mostly repeat the
  timetable. Only trips with a vehicle reporting its position count as live.
- **Outages:** predictions and vehicles that haven't been updated for 2 minutes are ignored, so arrivals fall
  back to the timetable. It recovers by itself once the feeds work again.
- **New timetables:** if over 5% of the live trips aren't in the timetable, it is checked early (at most every 15 minutes).

`/actuator/health` shows the number of trips and live trips. It reports `DOWN` if predictions or vehicles
couldn't be downloaded for 2 minutes or have stopped updating.

Settings are under `live` in `application.yaml`.

## Database

The tables are created by the Flyway migrations in `src/main/resources/db/migration`. Where Sofia's data
differs from the GTFS standard or from the architecture document:

- **Stops:** only stops used by trips are stored. Station entrances and unused stops are left out.
- **Stop codes:** several `stop_id`s can share the 4-digit code on the sign, one per type of transport.
- **Metro stops:** their codes in the data are missing or the same as an unrelated bus stop's (metro Serdika
  and bus stop 0007 are both 7), so their `stop_id` is stored as the code, e.g. `M7`.
- **Directions:** `direction_id` is always empty in the data, so the import works it out by comparing each
  trip with the line's most common route (see `Directions.java`). Circular lines only have direction 0.
- **Electric buses:** lines listed in `timetable.electric-bus-routes` are filed as trolleybuses but stored as buses.
