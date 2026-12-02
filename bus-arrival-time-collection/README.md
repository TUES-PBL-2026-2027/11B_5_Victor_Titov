# Bus arrival time collection: API

The collector records every bus, tram and trolleybus arrival in Sofia (metro not included) with its delay
against the timetable. This read-only HTTP API serves that history.

- Base URL: `http://<host>:8080` (port set by `APP_PORT` in `compose.yaml`)
- All requests are `GET`, and all responses are JSON. Responses are gzip-compressed when the client
  accepts it, as browsers and `fetch` do.
- Times are ISO 8601. Responses always use UTC (`2026-12-02T06:00:25Z`), so convert them to
  Europe/Sofia for display.
- Browsers can call the API from pages on any address (CORS). To limit that, set `api.cors-allowed-origins`.

## Endpoints

| Request | Returns |
|---|---|
| `GET /api/lines` | every line |
| `GET /api/lines/{lineId}/arrivals` | a line's arrival history at all its stops |
| `GET /api/stops` | every stop |
| `GET /api/stops/{code}/arrivals` | a stop's arrival history for all lines |
| `GET /actuator/health` | whether collection is working (HTTP 503 when it isn't) |

### `GET /api/lines`

```json
[{"id": 78, "routeId": "A200", "transportType": "BUS", "name": "314"}, ...]
```

| Field | Meaning |
|---|---|
| `id` | use this in `/api/lines/{lineId}/arrivals` |
| `routeId` | the id in Sofia's timetable data (unique) |
| `transportType` | `BUS`, `TRAM` or `TROLLEYBUS` (electric buses filed as trolleybus routes count as `BUS`) |
| `name` | the line number as passengers see it. It is **not** unique: bus 11 and tram 11 both exist. |

### `GET /api/stops`

```json
[{"code": 6264, "name": "УЛ. БИСТРИШКО ШОСЕ"}, ...]
```

`code` is the 4-digit number on the stop sign, without leading zeros. One code covers all of a stop's
bus, tram and trolleybus platforms.

### `GET /api/lines/{lineId}/arrivals` and `GET /api/stops/{code}/arrivals`

Both take the same parameters, all optional:

| Parameter | Example | Meaning |
|---|---|---|
| `from` | `2026-12-01T00:00:00Z` | arrived at or after this time. Without it, the history starts at the first stored arrival. |
| `to` | `2026-12-02T00:00:00+02:00` | arrived before this time. Without it, the history runs up to now. |
| `dayType` | `WEEKDAY`, `WEEKEND` | only days that ran this timetable (any letter case). Public holidays run the weekend one. |
| `summer` | `true`, `false` | only days inside or outside the summer timetable period |
| `stop` | `6264` | line request only: just this stop |
| `line` | `78` | stop request only: just this line id |
| `limit` | `1000` | page size, 1 to 50,000 (default 10,000) |

In a URL, a `+` in a time must be written as `%2B` (`2026-12-02T08:00:00%2B02:00`), or use `Z` times.
`encodeURIComponent` and `URLSearchParams` handle this for you.

Response:

```json
{
  "arrivals": [
    {"lineId": 78, "stopCode": 6264, "delaySeconds": 43, "vehicleNo": 3636,
     "arrivedAt": "2026-11-28T14:34:43Z", "dayType": "WEEKEND", "summer": false}
  ],
  "nextFrom": "2026-11-28T16:50:54Z"
}
```

| Field | Meaning |
|---|---|
| `arrivals` | oldest first |
| `lineId`, `stopCode` | see `/api/lines` and `/api/stops` |
| `delaySeconds` | seconds late against the timetable (negative = early); `null` if the trip wasn't in the timetable |
| `vehicleNo` | fleet number, e.g. bus A3636 → `3636`; `null` if unknown |
| `arrivedAt` | when the vehicle reached the stop. Accurate to the feed's update interval of about 15 s. |
| `dayType`, `summer` | the timetable the arrival's service day ran (see below) |
| `nextFrom` | `null` on the last page. Otherwise, repeat the request with `from` set to this value to get the next page. |

A page can hold slightly fewer than `limit` arrivals. That's because arrivals stored at the same moment
always land on the same page.

## Weekday, weekend and summer

- **Service day:** a day runs from 04:00 until 04:00 the next morning (Sofia time). An arrival at 00:40
  on Saturday therefore belongs to Friday, the same way the timetable's after-midnight trips do.
- **`dayType`** comes from Sofia's timetable data. A day whose trips mostly come from weekend services
  is `WEEKEND`. That covers Saturdays, Sundays and public holidays, including days off that move, such
  as Easter and the day off when a holiday falls on a weekend. A new timetable can change the labels of
  today and future days. Past days keep the label they had when the arrivals were recorded.
- **`summer`:** Sofia's timetable data doesn't mark the summer timetable, so its dates are set in
  `application.yaml` (`collector.summer-timetable`, month-day, the same every year; currently
  07-01 to 08-31). If you change them, every stored day is relabelled at the next timetable load,
  which happens at most 6 h later or on a restart.

## Errors

| Status | When |
|---|---|
| 400 | invalid parameter, e.g. `dayType=holiday`, `limit=0`, `from` not before `to`, a non-number id |
| 404 | no line with that id, or no stop with that code |

```json
{"status": 400, "error": "Bad Request", "message": "dayType must be WEEKDAY or WEEKEND, not 'holiday'", ...}
```

## Examples

Line 314 at stop 6264 on weekdays outside summer:

```sh
curl "http://localhost:8080/api/stops/6264/arrivals?line=78&dayType=WEEKDAY&summer=false"
```

Everything stored for a line, page by page (JavaScript):

```js
async function lineHistory(lineId, filters = {}) {
  const all = [];
  let from = filters.from;
  do {
    const params = new URLSearchParams({ ...filters, limit: 10000 });
    if (from) params.set("from", from);
    const res = await fetch(`http://localhost:8080/api/lines/${lineId}/arrivals?${params}`);
    if (!res.ok) throw new Error((await res.json()).message);
    const page = await res.json();
    all.push(...page.arrivals);
    from = page.nextFrom;
  } while (from);
  return all;
}

const weekendArrivals = await lineHistory(78, { dayType: "WEEKEND" });
```
