# Backend API

Serves live public transport arrivals in Sofia, by stop and by line, to the web app. It has its own
PostgreSQL database for the timetable and doesn't depend on the collector in `bus-arrival-time-collection`.

**Status:** arrivals by stop and by line, live updates, alerts and map data work. Sign-in with synced favorites and
traffic predictions come later.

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

## API

All requests are `GET`, all responses JSON. Times are ISO 8601 in UTC, so convert them to Europe/Sofia for
display. Browsers can call the API from pages on any address (limit that with `api.cors-allowed-origins`).

| Request | Returns |
|---|---|
| `/api/stops` | every stop: code, name and position |
| `/api/stops/{code}/arrivals` | the next 5 arrivals of each line at a stop |
| `/api/lines` | every line that has trips |
| `/api/lines/{routeId}?dir=0` | a line's stops with their next 3 arrivals, and its vehicles |
| `/api/stops/{code}/stream` | the same as `/arrivals`, updated live |
| `/api/lines/{routeId}/stream?dir=0` | the same as the line view, updated live |
| `/api/alerts` | all current service changes |
| `/api/vehicles` | all vehicles on the road, for the map |
| `/api/vehicles/stream` | the same, updated live |
| `/api/paths` | the routes of all lines, to draw on the map |
| `/api/lines/{routeId}/path?dir=0` | the route of one line (also takes `stop`, like the line view) |

- `code` is the 4 digits on the stop's sign (`0744`), or the station id for the metro (`M7`).
- `routeId` identifies a line. Its `name` doesn't: bus 11 and tram 11 both exist.
- `dir` is 0 or 1 (default 0). `directions` in the answer lists the ones the line has; circular lines have one.
- `stop` (optional, e.g. `?dir=1&stop=0744`): some lines have branches. The line view shows the route most trips
  take that day; with this parameter, it shows one through that stop.
- An unknown stop, line or direction gives 404.

### Arrivals

`GET /api/stops/2327/arrivals`, shortened:

```json
{
  "stop": {"code": "2327", "name": "ХОТЕЛ ПЛИСКА", "lat": 42.6756, "lon": 23.3589},
  "updatedAt": "2027-01-01T12:54:05Z",
  "lines": [
    {
      "line": {"routeId": "TB39", "name": "73", "type": "BUS", "color": "#27AAE1"},
      "direction": 1,
      "arrivals": [
        {
          "tripId": "...",
          "headsign": "Ж.К. ОВЧА КУПЕЛ-2",
          "gtfsTime": "2027-01-01T13:00:11Z",
          "trafficTime": "2027-01-01T13:00:11Z",
          "trafficAdjusted": false,
          "live": true
        }
      ]
    }
  ]
}
```

| Field | Meaning |
|---|---|
| `gtfsTime` | Sofia's own prediction, or the timetable's time if there is none |
| `trafficTime` | our prediction with road traffic. Not built yet, so for now it equals `gtfsTime`. |
| `trafficAdjusted` | whether `trafficTime` is a real traffic prediction |
| `live` | whether `gtfsTime` comes from a vehicle that is reporting its position |
| `direction` | open the line with this `dir` |
| `type` | `BUS`, `TRAM`, `TROLLEYBUS` or `METRO` |
| `updatedAt` | when the live data was downloaded; `null` if there is none and all times come from the timetable |

Sofia's predictions sometimes leave out stops that are still ahead of the vehicle. Their `gtfsTime` is then the
timetable's time plus the vehicle's delay.

Arrivals cover the next 24 hours, so late in the evening the list continues with tomorrow's first trips.

### Lines

The line view has the same arrivals under `stops[].arrivals`, in travel order, and the vehicles on the road
under `vehicles`, in the same format as on the map.

### Map

`GET /api/vehicles` has every vehicle in the city:

```json
{
  "updatedAt": "2027-01-01T13:35:36Z",
  "vehicles": [
    {
      "vehicleId": "A1013", "tripId": "...", "routeId": "A7", "direction": 1, "headsign": "БОЯНСКА ЦЪРКВА",
      "lat": 42.678509, "lon": 23.284286, "nextStopCode": "0875",
      "progress": 0.25, "bearing": 232, "reportedAt": "2027-01-01T13:35:33Z"
    }
  ]
}
```

| Field | Meaning |
|---|---|
| `routeId` | look up the line's name, type and color in `/api/lines` |
| `tripId` | the same as in the arrivals of this vehicle |
| `lat`, `lon` | as reported by its GPS |
| `progress` | how far it is from the previous stop (0) to `nextStopCode` (1) |
| `bearing` | the direction it is facing, in degrees clockwise from north. Worked out from its route, as Sofia doesn't send it. |

`progress` and `bearing` are `null` for a vehicle more than 50 m off its route, e.g. on a detour. The metro has no
live data, so it has no vehicles.

`GET /api/paths` has one entry per line and direction: `{"routeId": "TM22", "direction": 0, "points": [[42.69711, 23.28451], ...]}`.
The points are `[latitude, longitude]` (MapLibre wants them the other way round), from the first stop to the last, and
within 2 m of the original path. It is about 160 KB compressed and changes at most daily, so load it once.

**Stops near the user** have no address here: the app calculates them on the device from `/api/stops`, so that the
user's location is never sent.

### Live updates

The `/stream` addresses use Server-Sent Events. They send the whole view at once, and again every 15 seconds,
after each download of the live data:

```js
const page = new EventSource("http://localhost:8081/api/stops/2327/stream");
page.onmessage = (event) => show(JSON.parse(event.data));
// when leaving the page:
page.close();
```

The browser reconnects by itself if the connection drops. It doesn't after a 404 (unknown stop or line).
Behind a reverse proxy, turn off response buffering for these addresses, or updates arrive late.

### Alerts

The stop and line views have the alerts that concern them under `alerts`. A stop shows those of all lines that serve it.

```json
{
  "id": "...",
  "effect": "STOP_MOVED",
  "title": {},
  "text": {"bg": "Oт 04:30 ч. на 08.12.2026 г. ...", "en": "From 04:30 on December 8, 2026 ..."},
  "lines": [{"routeId": "...", "name": "72", "type": "BUS", "color": "..."}]
}
```

- `text` is plain text with line breaks, converted from the HTML that Sofia sends. Show it with `white-space: pre-line`.
- `title` is empty so far, because Sofia doesn't send titles. `effect` can serve as one, e.g. `DETOUR` or `STOP_MOVED`.
- Sofia repeats an alert for every line it affects. Here it is one alert with all its `lines`.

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
