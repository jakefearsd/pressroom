# Build, testing and CI

## Git blame

Run `git config blame.ignoreRevsFile .git-blame-ignore-revs` once per
checkout: the package move (to `com.wikantik.pressroom`) is recorded there.

## Frontend build

- Maven builds the React admin bundle (includes the CodeMirror editor) and the reader bundle: `frontend-maven-plugin`
  fetches a pinned Node `v26.15.1` into `app/frontend/node/`, then `npm ci`
  + esbuild at `generate-resources` (before every compile); never run `npm`
  by hand.
- Both bundle URLs carry `?v=<application version>` (the shell via the bootstrap
  `appVersion`; weblog.vm via the config model's colophon): names are
  unversioned and no Cache-Control is sent, so a release must change the URL.
- Outputs `app/src/main/webapp/pressroom-ui/app/admin.js` and
  `app/src/main/webapp/pressroom-ui/scripts/pressroom-content.js` (git-ignored, regenerated) live under `src/main/webapp`, not
  `target/classes/static`: with `DispatcherServlet` on `*.rol` only, neither
  classpath static resources nor `WEB-INF/classes` nesting can serve it; only
  that path both `maven-war-plugin` and `spring-boot:run` serve.
- `-DskipTests` skips the bundle's `npm test` (`test` phase, `skipTests`
  property), not the build.
- **The React admin** (spec `docs/superpowers/specs/2026-11-25-react-admin-migration-design.md`)
  lives in the same package: source `app/frontend/src/admin/` (TypeScript
  strict, React 19, React Router, TanStack Query, `openapi-fetch`), tests
  `app/frontend/test/admin/` (Vitest + Testing Library + jsdom + MSW).
  - `npm run build` = `openapi-typescript` (snapshot -> git-ignored
    `src/admin/api/schema.d.ts`) -> `tsc --noEmit` -> esbuild. A type error fails
    the Maven build (`generate-resources`, so `-DskipTests` does not skip it).
  - **Two TypeScripts, side by side** (the TypeScript team's documented setup,
    https://devblogs.microsoft.com/typescript/announcing-typescript-7-0/, "Missing
    programmatic API"). TypeScript 7 is the Go-native compiler and ships no
    programmatic API (expected in 7.1), so `package.json` pins two aliases, both
    exact: `typescript` -> `npm:@typescript/typescript6@6.0.2` (the 6.x JS API
    that `typescript-eslint` 8.x, which accepts only `<6.1`, `openapi-typescript`
    and `msw` import; its only binary is `tsc6`) and `@typescript/native` ->
    `npm:typescript@7.1.2` (provides `node_modules/.bin/tsc`, the type check in
    `npm run build`; per-platform binaries arrive as optional dependencies,
    like esbuild). `npm ls typescript` must show only the 6.0.2 alias.
    `openapi-typescript` 7.13 still declares `typescript ^5.x`, so the
    `overrides` entry (`"$typescript"`) stays, or `npm ci` fails with ERESOLVE.
    Type check: ~4.4 s with the 6.x JS compiler, ~0.65 s cold / ~0.15 s warm with 7.x.
    **Collapse it** (one `typescript` at 7.x, drop the alias, the override and
    `tsc6`) once `typescript-eslint` and `openapi-typescript` support the TS 7.x
    API (typescript-eslint issue 10940).
    Output `admin.js` (git-ignored, unhashed, loaded by the `app.rol` shell as `admin.js?v=<version>`).
  - `npm test` = the `node --test "test/*.test.mjs"` suite, `eslint
    --max-warnings=0` (React admin only), `vitest run --coverage` with floors
    on `src/admin` (the numbers are in `app/frontend/vitest.config.ts`: lines 98.2 / branches 91.3 /
    functions 95.8 / statements 98.0; ratchet up only; `main.tsx`, the
    two-line entry, is excluded). Runs in the Maven `test` phase.
  - **API snapshot:** `src/admin/api/openapi.json` is a committed copy of
    `/api/v1/openapi.json`; `OpenApiSnapshotTest` fails when the live document
    differs. After an intended API change run
    `mvn -pl app test -Dtest=OpenApiSnapshotTest -Dopenapi.snapshot.update=true`
    and commit the file.
  - **Dev loop:** `./pressroom dev` serves `src/main/webapp` directly, so in a
    second terminal run, from `app/frontend`,
    `PATH=$PWD/node:$PATH node/npm run watch` (esbuild watch, unminified, source
    map) and reload the browser at `http://localhost:8083/pressroom-ui/app/`;
    the real session and CSRF token apply, no proxy. Run the first `npm run build`
    (or `mvn -pl app -DskipTests generate-resources`) once so `schema.d.ts` exists.
  - **Shell and strings:** `GET /pressroom-ui/app.rol` (`AppShellController`,
    `WEB-INF/jsps/app/Shell.jsp`) carries one JSON bootstrap block (context path, version,
    CSRF header and token, user, UI locale, messages URL);
    `AppShellForwardFilter` (order 75) forwards any other GET under
    `/pressroom-ui/app/` to it. `GET /pressroom-ui/app-messages.rol?locale=&v=`
    (`AppMessagesController`) returns the resolved `ApplicationResources`
    bundle as JSON, cached a year. The URL's `v` is `<version>-<fingerprint>`, the fingerprint being the first 12 hex
    characters of the SHA-256 of that locale's merged bundle (`AppMessagesController.fingerprint`, built by
    `AppShellController`); a changed message therefore changes the URL even when the version does not, so a
    browser never keeps a year-old bundle without the new keys.
    `MessageKeyTest` scans `src/admin/**/*.{ts,tsx}` for `t('key')` literals.
  - Lockfile: regenerate with the Maven-installed node only, from
    `app/frontend`: `PATH=$PWD/node:$PATH node/npm install --no-audit --no-fund`
    (never a system npm). TypeScript: see "Two TypeScripts" above.
- **After bumping `nodeVersion`, `rm -rf app/frontend/node` on any existing
  checkout.** The plugin unpacks the new tarball over the old one, mixing npm's
  `node_modules` across versions; symptom: `npm ci` dying with "Class extends value undefined is not
  a constructor". CI and Docker start empty and never see it.
- `mvn -pl app -DskipTests clean generate-resources`: cold ~8s, warm ~1.6s.
- `docker build` starts from a fresh `maven` image, so always pays the cold cost and needs
  `nodejs.org`/`registry.npmjs.org` (docker_deployment.md).
- **Bundle size ruling**: `admin.js` is ~1.2 MB (esbuild warns), served only
  to signed-in admins from the one shell; accepted. The editor's fenced-code highlighting is the bulk
  of what a split would save.
- **A second bundle, `pressroom-content.js`, serves readers** (entry
  `app/frontend/src/content.js`, built to `pressroom-ui/scripts/`, git-ignored, pinned by
  `EditorBundlePomTest`): highlight.js `11.13.0` core with 21 explicitly
  registered grammars (`src/highlighter.js`), copy buttons, line numbers, heading anchors. ~89 KB
  minified / ~29 KB gzipped, injected by the content-asset macro only on a
  page with a code block or content heading. Its pure halves
  (`content-core.js`, `highlighter.js`) are covered by
  `test/content.test.mjs`. Being public, it is the one file under
  `/pressroom-ui` that `ControlPlaneHostFilter` leaves on a custom domain. See
  `themes-and-templates.md`, "Content assets".
- Adding a dependency means regenerating `package-lock.json` with the
  plugin's own Node (after one `generate-resources` has downloaded it):
  `cd app/frontend && node/node node/node_modules/npm/bin/npm-cli.js install <pkg>@<x.y.z> --save-exact`

## Testing Commands
```bash
mvn test                        # all tests
mvn test -Dtest=TestClassName   # one class
mvn -o -pl app test -Dskip.npm -Dskip.installnodenpm -Dtest=TestClassName  # the same without npm ci and Vitest
(cd app/frontend && npm test)   # the frontend's half alone; can run beside the line above
mvn clean test && mvn jacoco:report -pl app  # coverage: app/target/site/jacoco/index.html
```

- Tests need Docker: `PressroomTestBootstrap` (JUnit `LauncherSessionListener`)
  starts one PostgreSQL container per JVM, schema from the real
  `bin/db/migrations` chain.
- Fixtures: `TestUtils.setupX(...)`, removed in `@AfterEach`
  (`teardownWeblog`/`teardownUser` + `endSession(true)`) — nothing truncates
  tables.
- Render caches are per-JVM singletons: rendering tests call
  `CacheManager.clear()` in `@BeforeEach` (`RenderingTestSupport`).
  **That does not reach `WeblogPageCache`**, and
  `RenderingTestSupport.anonymousGet` sets `skipCache=true` on every request.
  A test about the page cache must therefore:
  - remove that attribute;
  - clear `RenderCaches.forPage(false)` and `forPage(true)` itself;
  - plant a sentinel only after the clock has passed the weblog's stored
    `lastModified`. `saveWeblog` stamps "now", and a same-millisecond change
    counts as newer (`PageServletCachingTest`, whose cache tests once passed
    without touching the cache).
- A servlet over a faulty collaborator: mock `Weblogger`, delegate only the
  managers the servlet uses to `TestUtils.weblogger()`, and build the servlet
  directly (`new XServlet(weblogger)` plus
  `init(new MockServletConfig(PressroomContext.getServletContext()))`). No
  production seam is needed.
- One `WebloggerConfig` key for one test: `StaticConfigOverride.set(key,
  value)` in try-with-resources (it restores on close). Several `var _ = ...`
  resources can share one `try`.
- `new WeblogCategory(weblog, ...)` attaches itself to the weblog's collection
  at once. A test expecting `saveWeblogCategory` to refuse a duplicate must
  discard the session (`TestUtils.endSession(false)`) before the next flush, or
  the refused category is persisted and the test fails far from its cause.
- MockMvc standalone tests have no Hamcrest on the classpath, so
  `status().is(int)` and `content().json(...)` fail with
  `NoClassDefFoundError`. Use `isXxx()` or an `andExpect(r -> assertEquals(...))`
  lambda.
- javac runs with `failOnWarning`, tests included. Write an unused
  try-with-resources variable as `_` (`try (var _ = mockStatic(X.class))`), and
  use no deprecated API.
- `TestUtils.weblogger()` is the real tier (one per JVM;
  `TestUtils.setupWeblogger()` via `SpringWebloggerProvider.standalone()`);
  hand it, or `MockWeblogger.create()`'s mock, to the class under test by
  constructor/`init`/field; no global, no `mockStatic`.
- `MockWeblogger.attached()` also attaches the mock's `PropertiesManager` to
  `WebloggerRuntimeConfig` for runtime-config reads (`RuntimeConfigAttachment`:
  try-with-resources form); both restore the previous attachment
  (DB-backed tests set the real tier).

## Unit-suite flakes root-caused

Each entry: symptom, mechanism, fix. A flake goes here once it is explained;
a rerun that passes explains nothing.

**A failure that appears only in CI is usually run order, not CI.** JVM-global
statics set once and torn down by one class (the `WebloggerRuntimeConfig`
context URLs; a test that restores "nothing attached") break whichever class
runs next in that fork. Check the job's duration before believing its name (a
2-minute "IT" job ran no ITs), then reproduce with
`-Dsurefire.runOrder=alphabetical` and the victim's class-name prefix. A green
local suite is not evidence CI is healthy.

- **`UserQueryAndRoleTest.listingIsPageable` / `listingIsTriStateOnEnabled`**
  ("an offset must move the window", "got: []").
  `JPAUserManagerImpl.getUsers` turned a null `endDate` into "now" and
  compared `dateCreated < now`, so an account stamped in the same
  millisecond as the listing was not listed (warm, `setUp` runs in ~1 ms).
  A production bug: every caller passes null, which the interface documents
  as "no bound". Now a null date adds no predicate, as
  `JPAWeblogManagerImpl.getWeblogs` did. `aListingWithNoEndDateIncludesAnAccountStampedAtOrAfterNow`
  pins it deterministically with a `dateCreated` just ahead of the clock.

- **`SearchIndexQueryTest.aSearchCanBeNarrowedToACategory`** ("got: []")
  **and `rebuildingAWeblogsIndexRestoresIt`**. `addEntryReIndexOperation` only
  schedules the write, and `setUp` returned with it still in flight (194-199
  times in 200), so each test's first search depended on queueing behind it.
  Even queued, it could lose: `WriteToIndexOperation` invalidated the shared
  `IndexReader` *after* releasing the write lock, so a search in that window
  answered from the previous reader. `rebuilding...`'s own failure was not
  reproduced; the same stale or premature empty search would let its "index
  is empty" wait pass before the removal ran, leaving removal and rebuild to
  race on the unordered thread pool. Fixed in production (reset before
  unlock) and in the test (`setUp` waits for its own entries).
  The read lock was later dropped altogether (`SearchDuringWriteTest`;
  docs/dev/architecture.md, Search).
  Residual: the hit filter dropped an entry with `pubTime == now` (strict
  `before`), so publish-then-search in one millisecond found nothing; now
  `!after(now)` (`anEntryPublishedAtExactlyNowIsFound`, also `SearchResultsModel`).

## CI: three tiers, and nothing publishes on a push

`.github/workflows/main.yml`, split by cost:

- **Every push and PR**: `build-test` — unit suite + diff-coverage gate,
  ~6-8 minutes (~8,500 tests; surefire is ~80% of the Maven step,
  SpotBugs ~40 s, PMD ~15 s). It **installs `cwebp`** (`webp` package) first, load-bearing
  because `CwebpEncoder` is feature-detected: without the binary
  `CwebpEncoderTest`, `MediaFileTest` and `MediaResourceServletRenderingTest`
  silently skip their WebP arms; `ItCiWorkflowTest` pins the step. A new
  `assumeTrue` on a binary must make CI provide it in the same commit — an
  assumption that never holds is worse than a missing test.
- **Nightly (04:00 UTC), on a PR, or on demand**: `integration-test`, the
  browser ITs, ~17-21 minutes — off the push path so a re-runnable flake (the
  GalleryIT upload race) isn't per-commit red mail. Run `mvn verify -Pit`
  before a release.
- **CodeQL** (`codeql-analysis.yml`): weekly + `workflow_dispatch`.
- **Publishing happens only on a `v*.*.*` tag** (`release.yml`): pushes
  `ghcr.io/jakefearsd/pressroom:<version>` and
  `ghcr.io/jakefearsd/pressroom-caddy:<version>` (plus `:latest`,
  `:sha-<short>`), extracts the WAR from the `pressroom` image into a
  GitHub Release with the deploy bundle (`docker-compose.prod.yml`,
  `env.example`, `deploy.sh`). The asset is `deploy/.env.example` renamed: a
  release asset whose name starts with a dot would not download as itself.
- **Release timing** (`release.yml`, three jobs). `test` (the full
  `mvn install`, ~6-7.5 minutes) and `images` run side by side; `images`
  builds both Dockerfiles with `push: false` into the GitHub Actions layer
  cache, one scope per image (`pressroom-app`, `pressroom-caddy`, mode=max so
  the builder stages are kept; a shared scope made each export replace the
  other's, recompiling xcaddy every release). `release` needs both, rebuilds from that
  cache (every layer a hit) and pushes. `ReleaseWorkflowCacheTest` pins the scopes and
  that publishing still needs `test`.
- `docker-compose.prod.yml` requires `IMAGE_VERSION` in `.env` (no floating
  default) so a deploy always names a tagged release.
- Local testing of an untagged tree is a `docker build` of
  `Dockerfile`/`deploy/caddy/Dockerfile` (docker_deployment.md);
  `deploy.sh` only pulls — `docker-compose.prod.yml` has no `build:` stanza.

**Releasing and deploying** is two commands; each script's header is its manual.

```bash
bin/release.sh 0.2.3 --push        # verify, bump, commit, tag, push, wait for release.yml
bin/deploy-host.sh docker1 --url https://blog.wikantik.com/wikantik/
```

- `bin/release.sh` refuses a dirty tree, a branch other than master, a tree behind
  origin, an existing tag, or a version not above the current one. It then runs
  `mvn clean install` and the browser suite at both context paths (`--skip-verify`
  when they already passed on this commit). The browser runs are
  `mvn verify -Pit -pl it-selenium`: they test the WAR that `clean install` just
  built (it-selenium reads `app/target/pressroom.war`), so the app is not rebuilt
  twice more. Then it moves the four version strings
  (the first `<version>` in each pom, and `IMAGE_VERSION` in `deploy/.env.example`),
  commits `release: X.Y.Z` and tags. Without `--push` it stops and prints the push;
  no agent passes `--push`.
- `bin/deploy-host.sh HOST [VERSION]` copies `deploy/upgrade.sh` to the host's
  deploy directory and runs it there. `upgrade.sh` downloads the release files first
  and takes a backup; either failing stops it with nothing changed. It then keeps
  `.env` and the replaced files as `*.bak-<UTC stamp>`, sets `IMAGE_VERSION`, runs
  `deploy.sh` and checks that the app runs the new image. An exported
  `IMAGE_VERSION` beats `.env` and would leave the old image up, healthy.
  The host's deploy directory is `pressroom` (`--dir` moves it).
- `upgrade.sh` refuses to cross 0.5.0 either way (V041 renames the schema in place).
  `bin/deploy-host.sh HOST VERSION --cutover` is the one-time move of a 0.4.x host
  from `~/roller` to `~/pressroom` (rebrand:keep): it copies `deploy/cutover-pressroom.sh`
  and `deploy/rollback-pressroom.sh` into the old directory and runs the cutover there.
  Checklist and rollback: `docs/dev/pressroom-cutover.md`.
- Tests: `ReleaseScriptTest`, `DeployHostScriptTest`, `UpgradeScriptTest`,
  `CutoverScriptTest`, `RollbackScriptTest`. They run
  the real scripts against stub `mvn`/`gh`/`ssh`/`docker`, a scratch git repo and a
  `file://` release.

**A 403 on a form POST in the browser ITs (fixed).**
Seen in `ErrorCasesIT.aDuplicateUserNameIsRefused` (via `BrowserHealth`) and
in disguise in `ErrorCasesIT.anUnknownWeblogIsNotFound` (never touches the
browser; runs straight after it) as "The browser is on ... but this recorder
saw no network traffic at all". The test clicked Save,
called `settle()`, asserted that no success banner showed, and signed out.
Neither the click nor `settle()` waits for a submission that has not started,
so the assertion read the FORM (an absence, so it passed), `logout()`
invalidated the session, and the POST went out with none: `CsrfFilter -
Invalid CSRF token found`, 403. Not a server defect. Where the 403 surfaced
was timing only. Fix: `PressroomIT.clickAndAwaitNewPage`; the
`MultiUserJourneyIT` `Element not found {#entry}` nightlies are the same
defect. `docs/dev/browser-its.md`, "A click is not a barrier", has the family
and `IT_LATE_CLICK_MS`.

The general rule stands: on the next unexplained 403, read
`it-selenium/target/it-work/pressroom-<run id>/pressroom.log` (the IT app runs
`CsrfFilter`, `ExceptionTranslationFilter` and the interceptor at DEBUG for
this; the run's stdout log beside it carries the same lines), and capture what
else was in flight from the failsafe report timestamps BEFORE rerunning
anything -- an isolated rerun overwrites `it-selenium/target/failsafe-reports`.


**Never edit source or add a migration while a `mvn verify` runs**: the build's
classpath copy goes stale (`SchemaMigrationTest.classpathCopyMatchesTheCanonicalMigrations`
fails for a reason that is not in the code).

## Parallel agents in worktrees

The rule stays in CLAUDE.md in short.

**Parallelising implementers means git worktrees — and a worktree's base
MUST be pinned and verified before you dispatch into it.** Each worktree
has its own `app/target/` and git index, so builds need no serialising.
But a worktree branched from a stale commit silently *reverts* everything
else that changed in those files since the branch point — and the result
compiles, passes tests and gates. This has happened here (two agents ~22
commits behind master, files carrying a prior wave's charset,
resource-handling, `volatile` and suppression fixes).

Before dispatching into a worktree:

```bash
git -C <worktree> rev-parse --short HEAD        # is this the base you meant?

# Does the agent's scope overlap anything changed on master since that
# base? LC_ALL=C on BOTH sides: a locale-sensitive sort makes comm print
# "input is not in sorted order" and a still-empty (reassuring) result.
git diff --name-only <base>..<branch> | LC_ALL=C sort > /tmp/a
git diff --name-only <base>..master   | LC_ALL=C sort > /tmp/b
LC_ALL=C comm -12 /tmp/a /tmp/b

# Cross-check with git itself (no sorting needed, authoritative):
git merge-tree --write-tree <branch> master >/dev/null && echo clean
```

A non-empty overlap means a merge can revert real work. **Do not resolve
a large overlap by cherry-picking or rebasing** — a bad resolution reverts
a fix silently. Discard and redo on the correct base; the discarded
agent's report (written to the main checkout, never inside the worktree)
survives as a checklist. Corollary: **a worktree on a stale base may not
even contain the quality gates**, so its `mvn verify` proves less than it
looks (missing plugins in its `pom.xml` caught the case above).

Merging parallel branches: **`git stash` is shared across worktrees** (agents
keep patches as files); build after every cherry-pick before the next, because
two branches that are each green can break master together (a test asserting a
contract the other removed); compile `it-selenium` after each merge (a branch
based before a shared `PressroomIT` helper change breaks only there).

## Dependency refresh

- `mvn versions:display-dependency-updates -DprocessDependencyManagement=false`
  (otherwise the output drowns in Boot-BOM entries); leave BOM-managed libraries
  to the BOM unless a refresh deliberately runs ahead of it. Those go in
  `app/pom.xml`'s `*.ahead.version` properties, applied by dependencyManagement
  entries above the Boot import (a property alone does nothing to an imported
  BOM). On every Boot bump, delete each one the new BOM has reached. Maven
  Central's search index lags: trust repository metadata, and
  cross-check plugin pins against Central's `maven-metadata.xml`
  (`display-plugin-updates` has missed a SpotBugs plugin release).
- A webjar bump also edits the versioned `/webjars/<name>/<ver>/` URLs
  (`WebjarReferenceTest`). A Selenium bump moves the `selenium-devtools-vNNN`
  pin and the `BrowserHealth` imports to the newest CDP it ships. A Node bump on
  an existing checkout needs `rm -rf app/frontend/node`.
- **jsdom is held at 31.2.0** (2026-12-17). 31.3.0 alone makes the 13 editor
  upload tests fail (`editorSurface`, `cardKeys`, the upload seam): the paste or
  drop never finishes its upload. The cause is not known and its release notes
  do not name it. Try the next release with
  `npx vitest run test/admin/editor/editorSurface.test.tsx` first.
- Bisect a Boot-bump failure by importing one older BOM (or one artifact) above
  the Boot BOM in `app/pom.xml`, test, restore.
- Image digests: no buildx here, so query registry-1.docker.io with curl (token
  from auth.docker.io) and read `JAVA_VERSION` in the config blob; the floating
  `25-jre` tag can be ahead of the newest numbered tag.
- **CVE check of the images** (0.22.4). Grype runs from its image
  (`anchore/grype:<pinned version>`, Docker socket mounted; its cache is
  `/.cache`, not `/root/.cache`). Scan the tags production runs, and first
  compare `RepoDigests` with docker1's. The base images are pinned by digest,
  and upstream rebuilds them only now and then, so both runtime stages run
  their OS upgrade (`apk upgrade` / `apt-get upgrade`) at build time behind
  `ARG OS_UPGRADE_KEY`. The release workflow passes `github.run_id`, so the
  layer cache never replays an old upgrade (`ReleaseWorkflowCacheTest`). Go
  libraries inside the Caddy binary are raised with xcaddy `--replace`, with
  floors in `ProductionComposeTest`. Drop a line once a Caddy release requires
  that version itself. The otel family is raised through the three
  contrib entry points Caddy imports (`autoexport`, `otelhttp`, `autoprop`),
  which pull the matching otel modules by MVS; the core `otel` line is pinned
  too, and all of them move together. The runtime image also deletes the
  unused `/usr/bin/pebble` Go binary the temurin base ships.

## Profiling recipe

Run the packaged WAR with production-like config (caches on,
`themes.reload.mode=false`, `api.throttle.threshold` raised; runtime properties
by API PATCH), seed through the API, drive mixed reader/API load with k6, record
with `jcmd <pid> JFR.start settings=profile` (the java process's pid, not `$!` of
a nohup wrapper; raise `stackdepth` to 512 for Spring-deep stacks), and turn on
`pg_stat_statements` on the dev DB with `ALTER SYSTEM` (revert afterwards).
Compare A/B on CPU per request, not on throughput alone.
