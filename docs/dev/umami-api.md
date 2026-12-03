# Umami HTTP API (3.5.1), as observed

What the digest-pinned Umami image, the one the back-office suite runs,
actually does, recorded 2026-11-02 against 3.3.0 by running it and re-checked
against 3.5.1 on 2026-12-03, when production moved to it (SA-35). The sample
bodies are copied from real 3.3.0 responses; later tasks build JSON fixtures
from them. Where 3.5.1 answers differently the text says so; the changes are
listed together under "What 3.5.1 changed".

**What is pinned and what was only observed.** `UmamiApiContractTest` runs
against that image via `UmamiContainer` (scratch PostgreSQL 18 on a private
network) and pins: everything in the
decisions table; the account script (role, bcrypt cost, idempotence, password
rotation, nothing in the server log on failure); registration and the domain
rule; the status codes and field names/types of `stats` (incl. `comparison`),
`pageviews` (local-midnight buckets, omitted empty days, `sessions.y` =
visitors, `&compare=prev`), `metrics` (every type listed, `y` = visitors, the
three rejected types), `metrics/expanded`, `events/stats`, `events/series`,
`reports/performance`, `reports/utm` (POST only, `filters` required); the
`limit` on `metrics/expanded` (honoured; 1000 accepted); `/api/me`
returning a token; and from `script.js`: `data-performance="true"`,
`data-domains` against the port-less hostname, and no `setItem`,
`sessionStorage`, `indexedDB`, `document.cookie` or `cookieStore`.
**Observed by hand, not pinned:** the literal sample bodies themselves (values
like `organicSearch` or `GB-ENG`), the column lists, the 400 error body layout,
error `code` strings, the rest of the tracker attribute table and the beacon
format, `/api/me/websites`, `/api/admin/websites?search=`, the `events` listing,
the `metric` report parameter, and the other report types. If an image bump
breaks the contract test, re-check this whole file.

## What 3.5.1 changed

Found by moving the pin and running the contract test (four failures, then a
fifth the first one had hidden):

- **Bucket times carry a Z that is not an offset.** `pageviews` and
  `events/series` write every bucket as wall time in the requested zone with a
  Z appended, for every zone: 12:30 in Los Angeles is `"2026-11-02T12:00:00Z"`.
  3.3.0 wrote `"2026-11-02 12:00:00"` and used the Z form only for exactly
  `UTC`, where wall time and instant coincide. So the value is wall time in
  the zone asked for in both versions, and `UmamiAnalyticsService.bucket`
  reads it so, either spelling, ignoring the Z. Reading the Z as UTC (as the
  3.3.0-era parser did) put a non-UTC site's day buckets off midnight, so its
  daily charts read zero, and shifted its hourly ones by the zone's offset; a
  UTC site was unaffected. Nothing stored needs a re-sync: only the series
  passes through `bucket`, and it is kept as each snapshot's `series` row,
  which the next read replaces whole (see "What Pressroom keeps").
- **A duplicate website ID is a 400**, `{"error":{"message":"ID already in use.","code":"bad-request","status":400}}`,
  not a 500.
- **`metrics/expanded` sends `totaltime` as a JSON number**; `pageviews` is
  still a string.
- **The tracker** has the word `cookie` in a pattern that redacts event data
  keys (`/password|secret|token|authorization|cookie|email|api.?key/i`); it
  still sets nothing in the browser.
- **A window that starts in the future** gets zeros throughout, `comparison`
  included; 3.3.0 still filled `comparison` from the period before `startAt`.
  Pressroom's windows end at the moment of the read, where `comparison` is
  unchanged (pinned that way now).

Spec: `docs/superpowers/specs/2026-11-01-analytics-without-admin-steps-design.md`.

## Decisions this file settles

| Question | Answer |
|---|---|
| Is a supplied website `id` honoured? | **Yes.** `POST /api/websites {"id": "<uuid>", ...}` creates the website with that ID, and `GET /api/websites/{id}` returns it. So **Umami website ID = weblog ID**. |
| Registering an ID that already exists | **HTTP 400**, `"ID already in use."` (3.3.0: 500, empty body, an unhandled primary-key violation). Never 409. A 400 is also a refused domain, so a reconciler checks with `GET /api/websites/{id}` first, and after a refused create adopts the ID only if that lookup now finds the website (`UmamiAnalyticsService.create` accepts a 400 or a 500 so). |
| Website that does not exist | `GET /api/websites/{id}` answers **401**, the same as a website the caller may not see. A 401 to a stale token means nothing (log in again); a 401 to a token from a fresh login does: `UmamiClient` returns a 401 only then, and Pressroom takes it as the website missing (ruling R24; next section). So a Pressroom-registered website must not be moved to another user or a team in Umami's dashboard: Pressroom's reads then answer 401, it treats the website as missing and cannot re-create it, and the blog loses its tracker until the website is handed back to the `pressroom` account. |
| `localhost` / `localhost:8083` as a domain | **Both accepted** (200). |
| Other host:port, IP addresses, upper case | **Rejected** (400). See the domain regex below. |
| Performance attribute | `data-performance="true"`, exactly the string `true`. |
| Does the account's password change invalidate old tokens? | **Yes.** A token issued before a re-run of the account SQL answers 401 afterwards. Log in again on 401. |
| Can the owner's `admin` see Pressroom's websites? | **Yes**, in Settings › Websites (`GET /api/admin/websites`, owner named) and by ID. Not in admin's own `/api/websites` list, which shows only admin's websites. |
| Can the `pressroom` account create users? | **No** (401). Nor read `/api/admin/websites` (401). |

## Authentication

- `POST /api/auth/login` `{"username","password"}` →
  `200 {"token":"…","user":{"id","username","role","createdAt","isAdmin","teams":[]}}`.
  Wrong password: `401 {"error":{"message":"Unauthorized","code":"incorrect-username-password","status":401}}`.
- Every other call: `Authorization: Bearer <token>`. A bad, expired or
  superseded token: `401 {"error":{"message":"Unauthorized","code":"unauthorized","status":401}}`.
- `POST /api/auth/verify` (no body) → `200 {"id","username","role":"user","createdAt","twoFactorRequired":false,"isAdmin":false,"teams":[]}`.
  A cheap "is my token still good" probe.
- `GET /api/me` also answers, but its body **includes a fresh token**; never log it.

The image seeds `admin`/`umami` on first boot. The suite changes that
password; Pressroom never uses `admin`.

## The `pressroom` account

The back-office suite provisions it: `sql/umami-pressroom-account.sql` in the
`backoffice` repo, run with psql variables `username` and `pw` against the
**umami** database after Umami's first boot.
It inserts into `"user"` with role `user` and a pgcrypto bcrypt hash
(`crypt(:'pw', gen_salt('bf', 10))`, a cost-10 `$2a$` hash Umami accepts;
pgcrypto's default cost is 6). On conflict on
`username` (unique index `user_username_key`) it sets the new password, puts
`role` back to `user`, clears `deleted_at` and stamps `updated_at`.

`pgcrypto` is already present in Umami's database (Umami's own migrations
create it); the script's `CREATE EXTENSION IF NOT EXISTS` is a no-op there.

**The password never reaches the server log.** psql pastes `:'pw'` into the
statement text before sending it, and PostgreSQL's default
`log_min_error_statement = error` would copy a failing statement, password and
all, into the server log (the Umami server's log).
So the script opens with `SET log_min_error_statement = panic` (superuser-only;
the role that runs it is one), and a guard raises *"Umami has not created
its "user" table yet"* before the password is sent when Umami has not booted.
Pinned for both failure modes: no `"user"` table, and an unset `:username`
(a syntax error). It relies on `log_statement` staying at its default `none`.

`"user"` columns (3.3.0): `user_id uuid NOT NULL` (no default), `username
varchar(255) NOT NULL` unique, `password varchar(60) NOT NULL`, `role
varchar(50) NOT NULL`, `created_at` (default now), `updated_at`, `deleted_at`,
`display_name`, `logo_url`, `two_factor_required boolean NOT NULL DEFAULT false`.

Websites the account creates are **user-owned** (`userId` = `createdBy` = the
pressroom user, `teamId` null). No team is needed for admin to see them.

## Registering a website

`POST /api/websites` with `{"id": "<uuid>", "name": "…", "domain": "…"}`
(`shareId`, `teamId` optional) → 200:

```json
{"id":"798f2c87-5e32-4870-803d-db9fc87e4be0","name":"probe","domain":"example.com","resetAt":null,"userId":"b563be39-3008-4321-91e7-481a727457cd","teamId":null,"createdBy":"b563be39-3008-4321-91e7-481a727457cd","createdAt":"2026-11-02T12:20:06.007Z","updatedAt":"2026-11-02T12:20:06.007Z","deletedAt":null,"recorderEnabled":false,"replayConfig":null,"shareId":null}
```

`GET /api/websites/{id}` returns the same shape. `name` is `varchar(100)`.

`domain` is **required** (missing → 400) and must match:

```
/^(localhost(:[1-9]\d{0,4})?|((?=[a-z0-9-_]{1,63}\.)(xn--)?[a-z0-9-_]+(-[a-z0-9-_]+)*\.)+(xn--)?[a-z0-9-_]{2,63})$/
```

So: lower-case DNS names (punycode for IDNs), or `localhost` with an optional
port. No port on any other host, no IP addresses, no upper case: lower-case a
host before sending it.

**What Pressroom sends** (`JPAAnalyticsManagerImpl.domainFor`, ruling R6): the
blog's custom domain, else the host of the site's absolute URL, lower-cased,
trailing dot and port stripped. `localhost` goes as it is. A host the rule
would reject (an IP literal such as `127.0.0.1`, any dotted-numeric host, an
IPv6 host, no site URL at all) registers under the placeholder
`<handle>.localhost.invalid` instead (`.invalid` is reserved, RFC 2606), so a
dev or IP-only copy still registers. Umami's domain is only the website's
label: the tracker filters on the page's real `location.hostname` through
`data-domains`, never on this value. Pinned by
`JPAAnalyticsManagerImplTest.devHostStillRegisters`.

A validation failure answers 400 with the reason under
`error.properties.<field>.errors`:

```json
{"error":{"message":"Bad request","code":"bad-request","status":400,"errors":[],"properties":{"domain":{"errors":["Invalid string: must match pattern /^(localhost(:[1-9]\\d{0,4})?|…)$/"]}}}}
```

Listing: `GET /api/me/websites` (or `/api/websites`) pages the caller's own
websites: `{"data":[…],"count":n,"page":1,"pageSize":20,"orderBy":"name"}`.
Admin-only `GET /api/admin/websites?pageSize=&search=` lists every website, each
row adding `"user":{"username","id"}` and `"team"`.

## Reading numbers

All per-website reads are `GET /api/websites/{id}/<endpoint>` with
`startAt`/`endAt` as **epoch milliseconds**. Pressroom's windows roll: each
period is exactly N×24 h (24 h for `24h`) ending at the moment of the read,
not aligned to local days, so the 7-day series has eight day buckets, the
first and last partial. An empty website answers 200 with
zeros or empty arrays everywhere (never 404). An unknown `timezone` is a 400
(`{"properties":{"timezone":{"errors":["Invalid timezone"]}}}`), not a silent UTC.

### `stats` — the five headline numbers, with the previous period built in

`stats?startAt=&endAt=`:

```json
{"pageviews":4,"visitors":2,"visits":3,"bounces":2,"totaltime":29,"comparison":{"pageviews":0,"visitors":0,"visits":0,"bounces":0,"totaltime":0}}
```

- `comparison` is **always present**: the equal-length period ending at
  `startAt`. No second call is needed for "change against previous period".
  In 3.5.1 a window that starts in the future is all zeros, `comparison`
  included; Pressroom never asks for one.
- `pageviews` counts `event_type = 1` only (custom events and performance
  beacons are not views). `visitors` = distinct sessions, `visits` = distinct
  visits. Bounce rate = `bounces / visits`; average visit time =
  `totaltime / visits` (seconds). All plain JSON numbers here.

### `pageviews` — the daily series

`pageviews?startAt=&endAt=&unit=day&timezone=America/Los_Angeles` (3.5.1):

```json
{"pageviews":[{"x":"2026-11-02T00:00:00Z","y":2}],"sessions":[{"x":"2026-11-02T00:00:00Z","y":1}]}
```

- `x` is the bucket's **local** midnight in `timezone`. The Z is not an
  offset: this is midnight in Los Angeles. Days with no traffic are
  **absent**, not zero-filled. `sessions.y` = visitors.
- `unit=hour` buckets are local wall-clock hours, `"2026-11-02T12:00:00Z"`.
- Every zone gets that form in 3.5.1 (`UTC`, `Etc/UTC`, `GMT`, `Europe/Berlin`,
  `Pacific/Auckland` and Los Angeles pinned, hour and day). 3.3.0 wrote
  `"2026-11-02 00:00:00"` for every zone except `timezone=UTC`, spelled exactly
  so, which got the Z form. docker1's site zone is UTC, and the parser then
  expected the plain form, so every blog with a visit lost its Traffic reports
  (2026-11-03). `UmamiAnalyticsService.bucket` reads either spelling as wall
  time in the requested zone (pinned by
  `UmamiApiContractTest.bucketsAreWallTimeInTheZoneWrittenWithAZ`, and end to
  end for UTC, Auckland and Los Angeles by
  `UmamiAnalyticsServiceContractTest.aViewLandsInTheLocalHourAndDayItWasSeen`).
- `&compare=prev` adds `startDate`, `endDate` and a `compare` object with the
  previous period's series.

### `metrics` — top-N by one dimension

`metrics?startAt=&endAt=&type=<type>[&limit=n]` → `[{"x": "<value>", "y": <n>}]`.

**`y` is distinct visitors (sessions)**, not pageviews and not visits (pinned
with a session that has two visits and three views of one path: `y` = 2).

| Type | `x` | Sample |
|---|---|---|
| `path` | URL path, no query | `[{"x":"/blog/entry/hello","y":2},{"x":"/blog/entry/second","y":1}]` |
| `entry` / `exit` | landing / last path | `[{"x":"/blog/entry/hello","y":1}]` |
| `title` | page title | `[{"x":"Hello","y":1}]` |
| `referrer` (`domain` is the same) | bare referring domain | `[{"x":"google.com","y":1}]` |
| `channel` | Umami's channel class | `[{"x":"organicSearch","y":1}]` |
| `country` | ISO 3166-1 alpha-2 | `[{"x":"GB","y":2}]` |
| `region` | ISO 3166-2 | `[{"x":"GB-ENG","y":1,"country":"GB"}]` |
| `city` | city name | `[{"x":"Ipswich","y":1,"country":"GB"}]` |
| `device` | `laptop`, `desktop`, `mobile`, `tablet`, … | `[{"x":"laptop","y":1}]` |
| `browser` | lower-case id | `[{"x":"chrome","y":1},{"x":"safari","y":1}]` |
| `os` | name | `[{"x":"Linux","y":1}]` |
| `language` | language only | `[{"x":"en","y":1}]` |
| `screen` | `WxH` | `[{"x":"1920x1080","y":1}]` |
| `event` | custom event name | `[{"x":"cta-click","y":1}]` |
| `hostname` | host the beacon named | `[{"x":"example.com","y":1}]` |
| `query` | raw query string | `[{"x":"utm_source=newsletter&utm_medium=email&utm_campaign=nov","y":1}]` |
| `tag` | `data-tag` value | `[]` |

**Not metric types** in 3.3.0 or 3.5.1 (400): `url`, `utm_source`, `utm_campaign` (and
the other `utm_*`). UTM comes from `reports/utm`.

### `metrics/expanded` — per-row visitors, visits, views, bounces, time

`metrics/expanded?startAt=&endAt=&type=path` (any metric type):

```json
[{"name":"/blog/entry/hello","pageviews":"3","visitors":2,"visits":3,"bounces":2,"totaltime":"0"},{"name":"/blog/entry/second","pageviews":"1","visitors":1,"visits":1,"bounces":0,"totaltime":"0"}]
```

This is the Posts tab's source: **per-path visitors are supported** here.
Note the types: `pageviews` is a **JSON string** (bigint serialisation),
`visitors`/`visits`/`bounces` are numbers, and `totaltime` is a number in
3.5.1 (a string in 3.3.0, as in the sample). Parse both: every count goes
through `UmamiAnalyticsService.number`, which takes either. Pressroom reads
only `name`, `pageviews` and `visitors` from these rows.

**The page size is `limit`**, most viewed first. It is honoured (`limit=2`
cuts three paths to two) and `limit=1000` is accepted and returns every path
when there are fewer (both pinned, `expandedPathsHonourTheLimitAndAcceptAThousand`).
**Unverified:** whether the image silently caps a page below 1000 rows on
its own; that would take a thousand seeded paths to show, so it was not tried.
Pressroom asks for `UmamiAnalyticsService.PATH_LIMIT` = **1000** paths per
(website, period) (ruling R23). Home, tag, category and paging paths share
those rows with entries. An answer of exactly 1000 rows fills the page, so
the report is marked capped (`AnalyticsReport.pathsCappedAt`), kept as an
`analytics_breakdown` row of kind `paths_truncated` (payload: the count) for
that (blog, period) and removed by the next complete read. While it is
there, the entries list's Views (30d) shows an em dash, not 0, for an entry
outside the snapshot, and the Posts tab says it shows the top 1000 paths.
Discovery treats an entry outside the snapshot as unread, as before.

### Events

- `events/stats?startAt=&endAt=` →
  `{"data":{"events":1,"visitors":1,"visits":1,"uniqueEvents":1,"comparison":{"events":0,"visitors":0,"visits":0,"uniqueEvents":0}}}`
- `events/series?startAt=&endAt=&unit=day&timezone=` → `[{"x":"cta-click","t":"2026-11-02 00:00:00","y":1}]`
  (3.5.1: `"t":"2026-11-02T00:00:00Z"`, wall time with a Z, as in `pageviews`; Pressroom does not read it)
- `events?startAt=&endAt=` pages raw events (`{"data":[…],"count","page","pageSize","isCapped"}`),
  each row carrying session-level fields (country, city, device, os, browser).
  Not needed for counts; `metrics?type=event` gives the per-name totals.

### Reports (POST, not GET)

`POST /api/reports/<type>` with a JSON body; **`filters` is required, even
empty** (omitting it is a 400). Dates are ISO-8601 strings. `GET` answers 405.

```json
{"websiteId":"<uuid>","type":"performance","filters":{},"parameters":{"startDate":"2026-10-26T12:22:13.742Z","endDate":"2026-11-02T12:23:13.742Z","timezone":"America/Los_Angeles","unit":"day"}}
```

`reports/performance` (Speed tab). `parameters.metric` (`lcp` default,
`inp`, `cls`, `fcp`, `ttfb`) picks what `chart`/`pages`/`pageTitles`/`devices`/
`browsers` show; `summary` always has all five. Milliseconds except `cls`.

```json
{"chart":[{"t":"2026-11-02 00:00:00","p50":1617.25,"p75":1808.625,"p95":1961.725}],"summary":{"lcp":{"p50":1617.25,"p75":1808.625,"p95":1961.725},"inp":{"p50":140,"p75":170,"p95":194},"cls":{"p50":0.1,"p75":0.125,"p95":0.145},"fcp":{"p50":1200,"p75":1350,"p95":1470},"ttfb":{"p50":210,"p75":255,"p95":291},"count":2},"pages":[{"name":"/blog/entry/hello","p50":1617.25,"p75":1808.625,"p95":1961.725,"count":2}],"pageTitles":[{"name":"Hello","p50":1617.25,"p75":1808.625,"p95":1961.725,"count":2}],"devices":[{"name":"laptop","p50":1617.25,"p75":1808.625,"p95":1961.725,"count":2}],"browsers":[{"name":"safari","p50":2000,"p75":2000,"p95":2000,"count":1},{"name":"chrome","p50":1234.5,"p75":1234.5,"p95":1234.5,"count":1}]}
```

With no data the percentiles are **0, not null**, and `summary.count` is 0:
check `count` before showing a speed number. Pressroom also leaves out any
one metric whose `p75` is null or absent (not measured), rather than showing
0 for it; the spec says drop a column rather than estimate it.

```json
{"chart":[],"summary":{"lcp":{"p50":0,"p75":0,"p95":0},"inp":{"p50":0,"p75":0,"p95":0},"cls":{"p50":0,"p75":0,"p95":0},"fcp":{"p50":0,"p75":0,"p95":0},"ttfb":{"p50":0,"p75":0,"p95":0},"count":0},"pages":[],"pageTitles":[],"devices":[],"browsers":[]}
```

`reports/utm` (Campaigns tab), same body with `"type":"utm"`:

```json
{"utm_source":[{"utm":"newsletter","views":2}],"utm_medium":[{"utm":"email","views":1}],"utm_campaign":[{"utm":"nov","views":2}],"utm_term":[],"utm_content":[]}
```

`views` counts pageviews carrying the parameter. There are **no visitor counts
per campaign** in this report.

Other report types the image accepts: `goal`, `funnel`, `journey`, `retention`,
`revenue`, `attribution`, `breakdown`, `heatmap`.

## What Pressroom keeps (the batch read)

`JPAAnalyticsManagerImpl.sync()` reconciles, then reads every registered blog
for `24h, 7d, 30d, 90d` plus the discovery window's `<N>d` when it is not one
of them (`periodKeys()`), in the site space's time zone (R12), every 15 minutes
(`AnalyticsSyncTask`, leased) and after any requested sync. Each (blog, period)
snapshot (summary, paths, the six tabs and the series, kept as JSON in
`analytics_breakdown` under kind `series`) is replaced whole in one
transaction (`TrafficCache.replace`). A failed read keeps the old rows and
marks the blog STALE (in memory, so a restart clears it until the next read).
The first failure of a run before any answer costs one ping; if that fails the
rest of the run is skipped as unreachable. Every page reads the snapshots
only; nothing on a request path calls Umami.

**A website Umami no longer has** (ruling R24): every read of it answers 401,
and the client returns a 401 only after a fresh login, so
`UmamiAnalyticsService` throws `WebsiteMissingException` (status and step
only). The manager clears that blog's `registered_at` and its in-memory
registration and records `MISSING` as its `last_error`; the next reconcile
then calls `ensureSite`, which re-creates the website under the same ID
(idempotent), and reads it. Any other read failure keeps the registration
and marks the blog STALE. A refused login (wrong password, account gone) is
a login failure, never a missing website. Recovery for an operator:
`docker_deployment.md`, "If Umami loses its websites".

Paths become entries through `EntryPaths`: the shapes are whatever
`URLStrategy.getWeblogEntryURL` builds for the blog (with its custom domain,
plus the `/<handle>/entry/` site-host form for a custom-domain blog), the
context path stripped, the query, fragment and trailing slashes dropped, and
the anchor percent-decoded. Locale-prefixed entry URLs are not mapped. A path
that maps to nothing keeps `entry_id` NULL and still counts in the totals.

Visitors never add: not across days, periods or blogs. The Global page totals
views and visits only; a source several blogs share shows the largest single
blog's visitors. A post's `trend` is its daily view rate in the period against
its rate over the next longer kept period, minus one (NaN when there is none).

## The tracker (`/script.js`)

Attributes are read from the script tag as `data-<name>`:

| Attribute | Effect |
|---|---|
| `data-website-id` | required; no ID, no beacons |
| `data-host-url` | base for `<host-url>/api/send`; default is the script's own directory |
| `data-domains` | comma list; beacons only when `location.hostname` is in it. **Hostname only, no port**: `localhost:8083` never matches, `localhost` does |
| `data-performance` | `"true"` turns on Web Vitals (sends a `type: "performance"` beacon with `lcp`, `inp`, `cls`, `fcp`, `ttfb`, `duration`) |
| `data-auto-track` | `"false"` turns off automatic pageviews |
| `data-do-not-track` | `"true"` honours the browser's DNT |
| `data-exclude-search` / `data-exclude-hash` | `"true"` strips them from the URL |
| `data-tag`, `data-before-send`, `data-fetch-credentials` (default `omit`) | as named |

Beacons are `POST <host>/api/send` `{"type":"event"|"performance","payload":{"website","hostname","screen","language","title","url","referrer","tag","id"?, "name"?, "data"?}}`
with header `x-umami-website-id`. The response is `{"cache":"<jwt>","sessionId","visitId"}`.
Umami drops beacons from bot User-Agents (not separately pinned; the contract test sends a browser UA).

## What a visit stores (for the privacy text)

No IP address column and no cookie: the tracker sets nothing in the browser
(it only *reads* `localStorage["umami.disabled"]`; `script.js` has no `setItem`
and no `document.cookie`; in 3.5.1 the word `cookie` appears only in the
pattern that strips such keys from event data). Per Umami's design the session ID is a hash of the
website, the client IP (`CLIENT_IP_HEADER`, `X-Forwarded-For` in prod), the
User-Agent and a rotating salt, and the visit ID a hash of the session and a
time-bucketed salt; observed IDs are deterministic (UUID v5) and the same
browser's beacons share one session.

`session` (one row per visitor per salt period): `session_id`, `website_id`,
`browser`, `os`, `device`, `screen` (e.g. `1920x1080`), `language` (e.g. `en-US`),
`country` (ISO-2), `region` (ISO 3166-2), **`city`** (resolved from the IP by the
image's bundled geo database, then the IP is dropped), `distinct_id` (only if the
page calls `umami.identify`), `created_at`.

`website_event` (one row per pageview, custom event or performance beacon):
`event_id`, `website_id`, `session_id`, `visit_id`, `created_at`, `url_path`,
`url_query` (the full query string), `referrer_domain`, `referrer_path`,
`referrer_query`, `page_title`, `hostname`, `event_type` (1 pageview, 2 custom
event, 5 performance), `event_name`, `tag`, `utm_source`, `utm_medium`,
`utm_campaign`, `utm_content`, `utm_term`, ad click IDs (`gclid`, `fbclid`,
`msclkid`, `ttclid`, `li_fat_id`, `twclid`), and the vitals `lcp`, `inp`, `cls`,
`fcp`, `ttfb`.

`event_data` holds a custom event's properties (`data_key` plus a string, number
or date value), e.g. the `dest` URL of a `cta-click`. Session replay
(`session_replay`) stays empty unless a website enables `recorder_enabled`.

## Retention (what the nightly job deletes)

The privacy policy promises "Analytics: two years, then deleted". The
back-office suite keeps that promise: its nightly job (`sql/umami-retention.sql`
in the `backoffice` repo, window `UMAMI_RETENTION_DAYS`, default 730 days, 0
switches it off) runs after its backup. Pressroom has no dependency on Umami's
database. What follows is how Umami's schema behaves, for whoever maintains
that job.

Umami 3.3.0's schema has **no foreign keys** (Prisma relation mode), so
nothing cascades. The SQL trims each table itself, children before parents,
and only rows with `created_at` older than the cutoff:

| Table | Deleted when |
|---|---|
| `event_data` | older than the cutoff (a `website_event`'s properties) |
| `revenue` | older than the cutoff (a `website_event`'s revenue) |
| `website_event` | older than the cutoff |
| `heatmap_event`, `session_replay` | older than the cutoff (per-visit recordings; empty unless enabled) |
| `session` | older than the cutoff **and** no `website_event` left for it, so an old session with a recent event stays |
| `session_data`, `session_link` | older than the cutoff **and** their session is gone |

It never touches `website`, `"user"`, `team`, `report` or the other settings
tables, `session_replay_saved` (an operator's bookmark, holding no visit data)
or `_prisma_migrations`. Each table is deleted in committed batches of 5000
(`batch_size`), so a large first run holds no long lock. `lock_timeout` is
1 min. `statement_timeout` is 15 min and covers the whole run, because the
run is one `DO` block and a `COMMIT` inside it does not reset the timer. A
big first run may log a timeout failure; what it committed stays deleted, and
it finishes over the following nights. A failed table check is a failed run
(exit 1), not "no tables yet". It logs
one count per table and never a row. A table a later Umami drops is skipped.

## Testing notes

- `UmamiContainer.get()` is one instance per JVM; test classes share it, so use
  distinct usernames and website names. `jdbc()` reaches Umami's own database,
  `psql(file, vars)` runs a SQL file against it.
- Java's `HttpClient` must be pinned to `HTTP_1_1` against this image: the
  default HTTP/2 upgrade attempt on a POST gets an empty reply
  ("header parser received no bytes").
- `/api/send` needs a browser-like `User-Agent`. Seeded events land in real
  time, so read windows end a minute in the future.
