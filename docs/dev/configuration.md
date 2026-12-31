# Configuration

Read before changing this area. "See CLAUDE.md, <section>" pointers resolve through the index at the end of `CLAUDE.md`.

## Configuration Files

### Key Configuration Locations
- **Boot Config**: `app/src/main/resources/application.properties` (server
  port/context-path, filter ordering, actuator exposure: "Metrics" below)
- **Dev Properties**: `app/src/test/resources/pressroom-boot-dev.properties`
  (loaded via `-Dpressroom.custom.config` by `./pressroom dev` and NetBeans
  run/debug actions)
- **Servlets/Filters**: `app/src/main/java/.../boot/ServletRegistrationConfig.java`
  (Java-config transcription of the retired `web.xml`)
- **Security Config**: `app/src/main/java/.../boot/SecurityConfig.java`
  (Java-config transcription of the retired `WEB-INF/security.xml`)
- **JPA Mappings**: `app/src/main/resources/com/wikantik/pressroom/pojos/*.orm.xml`
- **Velocity Templates**: `app/src/main/webapp/WEB-INF/velocity/templates/`
- **Logging**: `app/src/main/resources/log4j2.xml`. Its `logging.pattern`
  writes every message through `%encode{%m}{CRLF}`, so a CR or LF in a logged
  value comes out as `\r` or `\n`. One log call is one line, and a
  reader-supplied value cannot forge a line in `pressroom.log`. Stack traces
  stay multi-line and are not encoded. Every `PatternLayout` must keep that
  property (`LogPatternTest`); grepping `pressroom.log` line by line works as
  before. **Every logger reaches the console (stdout)**, the named ones
  through `asyncPressroom`, which feeds both the file and the console
  (`LogRoutingTest`): in the container `pressroom.log` is not on a volume, so
  stdout (`docker compose logs app`) is the copy operators read. The layout
  is the pattern above, not ECS JSON: SA-6's ECS layout needs
  `log4j-layout-template-json`, which is not a dependency yet.
  `WebloggerConfig` loads before logging exists, so it keeps what it found
  and logs it once the logger is up; it never prints to stdout.

### Development vs Production
- **Development**: PostgreSQL via `docker-compose.yml` (postgres only; the
  app runs via `./pressroom dev` / `spring-boot:run`, not in a container),
  theme reload enabled, caching disabled.
- **Production**: containerized end-to-end and **image-only** — the deploy
  host holds `docker-compose.prod.yml` and `.env`, nothing else; `.env`'s
  `COMPOSE_FILE` is unset or just that file, so plain `docker compose` sees it
  (no `-f` anywhere). Two images
  per release tag: `ghcr.io/jakefearsd/pressroom` (WAR, themes, migrations,
  `provision.sh`, `migrate.sh`, backup scripts, a PostgreSQL client) and
  `ghcr.io/jakefearsd/pressroom-caddy` (Caddy, Caddyfile baked in). The
  file is Pressroom: `postgres`, a one-shot `provision` (migration chain,
  `grafana_ro` grant; `app` declares
  `depends_on: { provision: { condition: service_completed_successfully } }`,
  so ordering is compose's job, not a bash script's), `app`, `caddy` and
  `backup`.
  Umami and listmonk are not part of this stack: they run in the back-office
  suite (repo `jakefearsd/backoffice`, wiki `SimpleAgilityBackOfficeSuite`,
  SA-15) on docker2, with their own databases, backups, Umami retention and
  provisioning of the `pressroom` Umami account and the Grafana views.
  Pressroom is an API client: nothing in the compose file
  waits for, networks with, or holds the credentials of a suite service. The
  app and Caddy reach it only through settings
  (`PRESSROOM_ANALYTICS_UMAMI_APIURL`, `_USERNAME`, `_PASSWORD`, `_DASHBOARDURL`,
  `PRESSROOM_NEWSLETTER_LISTMONK_BASEURL`, and Caddy's `ANALYTICS_UPSTREAM`, which
  must be set to the suite's LAN `host:port`; unset it is an unresolvable
  placeholder, so Caddy starts and only the tracker fails).
  `deploy/deploy.sh` is just pull/up/wait (plus the `.env` checks).
  **Nothing may be bind-mounted from a checkout** — `ProductionComposeTest`
  fails the build if a bind mount, a `build:` stanza, or a non-loopback
  published port other than 80/443 reappears. Runbook:
  `docker_deployment.md`.

## Configuration scope
- **Runtime** (`runtimeConfigDefs.xml` → `pressroom_properties` → the Configuration
  screen): `WebloggerRuntimeConfig`, DB row first, else `WebloggerConfig`.
  Hot. `JPAPropertiesManagerImpl` remembers every row's committed value
  (`RuntimeConfigSnapshot`, one projection query) and drops them whenever a
  commit writes a `pressroom_properties` row (an EclipseLink row-write listener,
  `JPAPersistenceStrategy.onRowWrite`, once the commit succeeds: a read
  between the row write and the commit loads the old rows, so only a drop
  after the commit is enough; `RuntimeConfigCacheTest` races one), so the next request reads any change, saved through
  `saveProperty`/`saveProperties` or edited in place on the managed map
  (`RuntimeConfigCacheTest`). `getProperty` returns a new unmanaged copy, which
  saves because the save merges. `getProperties` hands out managed entities to
  edit, so it begins the unit of work's transaction, and while a unit of work
  has uncommitted work `getProperty` reads through its EntityManager: its own
  edits are visible to it and nothing uncommitted is remembered. Only until
  that transaction ends, though: a managed property edited in place *after* a
  commit in the same unit of work, with no new transaction begun, is not seen
  by `getProperty` (the remembered values answer) until a later commit writes
  it. Call `getProperties` again, or save, to edit after a commit. A row written
  with SQL while the app runs is not seen until a restart (as with
  EclipseLink's shared cache before).
- **Site front door and privacy page**: `site.frontpage.page` (string, default
  empty) is the slug of the site page served at `/`; non-blank it wins over
  `site.frontpage.weblog.handle`, and a draft or deleted page falls back to
  the site directory. `site.privacy.page` is a page reference, `slug` (a site
  page) or `handle/slug` (a blog's page). Both are set from Global Config
  (`admin-ui.md`) or `PATCH /api/v1/admin/config`, under the same rules
  (`SiteSettingsRules`), and touch every weblog on change (`SiteSettingsEffects`).
- **Startup** (`pressroom.properties` / `pressroom-custom.properties`): read once
  via `WebloggerConfig`; needs a restart. Among them `related.scorer`,
  `related.tfidf.minScore` and `related.tfidf.duplicateScore`, which fail
  startup when wrong (discovery.md, "Related blogs").
- **Per-weblog** (`Weblog` columns, the blog's Settings) and **per-entry**.
- **Old names are refused.** <!-- rebrand:keep -->
  `LegacyConfigNames.refuse` runs first in `WebloggerConfig.loadLayers`: any <!-- rebrand:keep -->
  `ROLLER_*` environment variable or `roller.*` system property aborts <!-- rebrand:keep -->
  startup, naming each (never values). The overlay itself ignores `ROLLER_`. <!-- rebrand:keep -->
- **Environment** (`PRESSROOM_*`): highest precedence
  (`WebloggerConfig.applyEnvironmentOverrides`): strip `PRESSROOM_`, lowercase,
  `_` → `.`. A case-insensitive match on an existing key writes to its
  spelling (`PRESSROOM_DATABASE_JDBC_DRIVERCLASS` →
  `database.jdbc.driverClass`); an unmatched name is used as derived —
  required, since `mail.port` has no entry in `pressroom.properties` and
  `uploads.dir` is commented out. Production is configured this way.
- **A `PRESSROOM_*` variable for a *runtime* property reaches only the static
  layer.** `WebloggerRuntimeConfig.getProperty`/`getIntProperty` read the DB
  row alone, and a runtime row exists with its (often blank) default, so the
  variable is silently ignored unless the reader uses
  `getPropertyWithConfigFallback` (non-blank row, else static) or
  `getBooleanProperty`. A saved non-blank row beats the variable. Shipped
  once: `getAbsoluteContextURL()` read only the row, so
  `PRESSROOM_SITE_ABSOLUTEURL` never reached generated urls (`WebloggerRuntimeConfigTest`,
  `SeoControllerTest.robotsAdvertisesTheEnvironmentSiteUrl...`). Tests set
  the static layer with `StaticConfigOverride` (restores on close).

**Promoting a startup property to runtime** (add a `<property-def>`, read via
`WebloggerRuntimeConfig`) has three traps, pinned by
`PromotedRuntimePropertyTest`:
1. The defaults in both files must match.
2. The DB row wins once it exists, so seeding must take the *startup* value
   (`JPAPropertiesManagerImpl.initialValueFor`) or an upgrade discards the
   deployer's value.
3. The call site must genuinely re-read it: not a `static final`
   (`WeblogEntry`'s anchor separator was one) or a value latched in `init()`.

Promoted: `groupblogging.enabled`, `user.hideUserNames`,
`weblogentry.title.useUnderscoreSeparator`. Throttle *sizing* (threshold/interval/maxentries)
sizes a fixed cache and stays startup-scoped; only the switch is hot.

**Deliberately NOT promoted** (decide first):
- `weblogAdminsUntrusted` — would put "disable HTML sanitization" on a
  form.
- `rememberme.enabled`, `themes.reload.mode`, `users.firstUserAdmin` —
  structurally boot-scoped.
- `search.enabled` — gates whether a Lucene index is built.

## Metrics

`GET /actuator/prometheus` on the management port (8090), beside
`/actuator/health`, in Prometheus text format. jakemon scrapes it from the app
container's own address: 8090 is never published on the host and Caddy never
routes to it (`ProductionComposeTest`, `PrometheusEndpointTest`). The contract is
the wiki page `SimpleAgilityTelemetryContract`, section 1.

- **Never emit a label named `service`, `service_instance` or `instance`**,
  through `management.metrics.tags` or on a meter: the plane attaches them.
- **Our own meters are in `boot/PressroomMetrics`** and start with `pressroom_`.
  A label's values come from a short fixed list: no weblog, page, user or free
  text. `PrometheusEndpointTest.ourOwnMetricsAreExactlyThese` pins every series,
  so a new one is added there first.
  - `pressroom_build_info{version}`: always 1.
  - `pressroom_render_cache_lookups_total{cache,result}`: `cache` is `page`,
    `feed` or `site`, `result` is `hit` or `miss`. An entry found but older than
    the weblog is a miss. `CacheManager.getStats()` counts it as a hit and goes
    back to zero on a flush, so do not export that instead.
- The rest is Spring Boot's: `jvm_*`, `process_*`, `http_server_requests_seconds`
  and so on. Blog pages, feeds and media are served by plain servlets, not Spring
  MVC, so they all share `uri="UNKNOWN"` (or `NOT_FOUND`, `REDIRECTION`).
- Spring Security's per-filter observations stay off (`ObservationPolicyTest`).

## Generated secrets and reader throttles

- **`GeneratedSecrets` pattern** (`mail.unsubscribe.secret`): a secret that
  is a `pressroom_properties` row, not a `runtimeConfigDefs.xml` property.
  `GeneratedSecrets.seedMissing` fills it at first start with 256 random
  bits, or with the startup config's value (`pressroom-custom.properties` /
  `PRESSROOM_MAIL_UNSUBSCRIBE_SECRET`) when one is set; it is overridable once,
  and changing the row invalidates what it signed. No settings screen or API
  lists it. **Read such secrets through `PropertiesManager`, never
  `WebloggerRuntimeConfig.getProperty`**, whose debug line prints values.
  Detail: `docs/dev/comments.md`, "One-click unsubscribe".
- **`reader.throttle.window.limit` / `reader.throttle.window.seconds`**
  (defaults 120 and 600; seconds at most 86400): the allowed count of reader
  writes (save, follow, history) per account in a window, enforced by
  `ReaderStateService`, answered with 429. Startup-scoped; an unusable value
  falls back to the default, never to "no limit". Detail: `docs/dev/sso.md`.
