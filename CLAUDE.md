# CLAUDE.md

Guidance for Claude Code in this repository. **This file is sent with every
request and to every subagent, so it holds only rules, commands, the hazards
that fail silently, and pointers.** Subsystem knowledge lives in `docs/dev/`
and is read on demand (index at the end). New lessons go into the matching
`docs/dev/` file, not here; keep this file under ~15 KB.

<!-- SIMPLE-AGILITY-AGENT-HEADER-START -->
## Simple Agility Architectural Context
This repository is part of the **Simple Agility** small-business ecosystem:
- **Role in Stack:** Canonical customer communication platform ([SA-7](https://wiki.wikantik.com/SimpleAgilityDecisionLog)), hosting public outreach blogs, the reseller showcase weblog, newsletter integration (listmonk), and native agent publishing via `/api/mcp` and API tokens ([PressroomHub](https://wiki.wikantik.com/PressroomHub)).
- **Architecture Hub:** Refer to `SimpleAgilityStackHub` on Wikantik (`https://wiki.wikantik.com/SimpleAgilityStackHub`).
- **Architectural Decisions:** Consult `SimpleAgilityDecisionLog` before changing cross-repo APIs, logging, or telemetry. Pressroom is adopting ECS JSON logging (SA-6); metrics are served at `/actuator/prometheus` on port 8090 (`docs/dev/configuration.md`, "Metrics").
- **Active Initiatives & Coordination:** Check `SimpleAgilityAgentCoordination` (`https://wiki.wikantik.com/SimpleAgilityAgentCoordination`) for active tasks (`SA-INIT-01`, `SA-INIT-02`, `SA-INIT-03`).
- **Session start:** call `get_briefing(clusters=["pressroom"], prompt="<your first task>")` on the Wikantik knowledge MCP; the briefing carries this project's pages and the contracts it cites ([SA-13](https://wiki.wikantik.com/SimpleAgilityDecisionLog)).
- **Role Boundary:** Implement and optimize Pressroom's core Java/Spring Boot capabilities, themes, and automation API; never break cross-product contracts or telemetry conventions.
- **Record decisions:** when a change binds another repository (an API or event shape, a published port, a login or grant another product uses, a schema or view another product reads, a log or label name), add a new `SA-<n>` entry to `SimpleAgilityDecisionLog` (Decision, Why, Consequences) in the same piece of work, and link it from the normative page. Supersede, never rewrite.
- **Field report:** at the end of substantive work, file one with `file_agent_report` on the Wikantik knowledge MCP (skill `agent-field-report`; `SA-22`). One per task; `workspace` is `pressroom`.
<!-- SIMPLE-AGILITY-AGENT-HEADER-END -->

## Important Rules

- **Never commit or push unless explicitly asked.**
- **A dispatched agent may commit its own work. No agent may ever push.**
  A local commit is how a background agent finishes (one `git reset` undoes
  it); a push is outward-facing (CI; on a `v*.*.*` tag it publishes
  container images). Only the top-level session pushes, only when asked in
  so many words. An agent that believes the work needs pushing says so in
  its report and stops. (A read-only agent once pushed to `master`.)
- **Work directly on `master`.** Solo-developer repo; no feature branch unless explicitly asked.
- **Ship work; don't let agents sit idle.** Dispatch the next piece rather
  than waiting; reviews are read-only, so the next implementer runs
  alongside the previous reviewer. **The one hard serialisation is the
  build**: implementers share `app/target/`, so never run two
  `mvn -pl app test` in one working tree. The busy check is bracketed and
  repo-scoped (unbracketed, it matches itself; likewise
  `pkill -f "[s]pring-boot:run"`); inline the wait in the build command,
  never poll as a separate step:

  ```bash
  pgrep -f "[s]urefirebooter.*$(git rev-parse --show-toplevel)/app/target/" >/dev/null && echo BUSY || echo CLEAR
  ```
- **Parallel implementers mean git worktrees, and a worktree's base MUST be
  pinned and verified before dispatch.** One branched from a stale commit
  silently reverts master's later changes to the same files, and still
  compiles and passes the gates. Run the base and overlap check in
  `docs/dev/build-and-ci.md`, "Parallel agents in worktrees", first; a
  non-empty overlap means discard and redo on the right base, never
  cherry-pick or rebase through it.
- **All development is test-driven.** Write the failing test first, run it
  and watch it fail for the reason you expect, then write the minimum code
  that makes it pass. A test never seen to fail has not been shown to test
  anything.
- **Acceptance criteria live in the spec, not in the code review.** Work
  large enough for a spec under `docs/superpowers/specs/` states there what
  "done" means, concretely enough to write a test against. A requirement no
  test could check is not yet a criterion. Its plan under
  `docs/superpowers/plans/` is deleted once the work ships (git keeps it).
- **Characterisation tests are the exception**: when refactoring, the test
  is written first and passes immediately against the old code; say so in
  its javadoc, or a later reader takes it for one written backwards.
- **A check that could not run is not a check that passed.** A `catch` that
  only logs is fine in a display path and a bug in a decision path (a
  `*validate*`/`check*` method whose caller reads "no errors" as "passed").
  Fail closed. Example and the sweeps to repeat: `docs/dev/quality-gates.md`,
  "Log-only catches".

## Build and Development Commands

### Basic Build Commands
```bash
# Full build; tests need Docker (PostgreSQL)
mvn clean install

mvn -DskipTests=true install   # without tests

# Dev server (PostgreSQL + migrations + spring-boot:run with
# pressroom-boot-dev.properties) at http://localhost:8083, from the ROOT
# (server.servlet.context-path=/). No code may assume a context path;
# DEV_CONTEXT_PATH=/pressroom reproduces one (docs/dev/routing.md, "Virtual hosts").
./pressroom dev

# Packaged WAR (default port 8080). -Dpressroom.custom.config goes BEFORE -jar
# (after it, it is an ignored program argument: "No custom properties file found"):
java -Dpressroom.custom.config=app/target/test-classes/pressroom-boot-dev.properties \
    -jar app/target/pressroom.war --server.port=8083
# Health, before the tier bootstraps too. Actuator has its own port (8090);
# never expose it beyond the deploy host:
# curl http://localhost:8090/actuator/health

# Database-only helpers
./pressroom db       # PostgreSQL + migrate, no app
./pressroom migrate  # apply pending migrations
./pressroom status   # show applied migrations
./pressroom stop     # stop dev DB (data kept)
./pressroom reset    # DESTROY dev DB volume and rebuild

# Release and deploy (docs/dev/build-and-ci.md, "Releasing and deploying")
bin/release.sh 0.2.3 [--skip-verify] [--push]  # verify, bump, commit, tag; push only when asked
bin/deploy-host.sh docker1 [VERSION]           # back up, upgrade, deploy.sh, check the image
```

### Testing
```bash
mvn test                        # all tests (need Docker: Testcontainers PostgreSQL 19)
mvn test -Dtest=TestClassName   # one class
mvn clean test && mvn jacoco:report -pl app  # coverage: app/target/site/jacoco/index.html
mvn verify -Pit                 # browser ITs against the packaged WAR (docs/dev/browser-its.md)
```

## Gates (each one fails the build)

- **JaCoCo floors** LINE 0.9720 / BRANCH 0.9260, plus two PACKAGE rules:
  rendering L 0.90 / B 0.82 and the security boundary (sso, comments,
  reader, API auth, v1, MCP) L 0.96 / B 0.90 (parent `pom.xml`). Floors only move up, sit
  a few tenths under measured, and are measured **without** `cwebp` on `PATH`.
- **Diff coverage ~90%** on changed lines (`bin/check-diff-coverage.sh`),
  judged over the pushed range. A mechanical sweep failing it is expected:
  accept the red run, never add assertion-free tests to satisfy it.
- **PMD 7.30.0 (pinned — the count depends on it; quickstart + security + 46
  named rules), CPD @110 tokens, SpotBugs 4.10.5 with find-sec-bugs 1.14.0:
  zero violations.** A rule is excluded only as a whole family that is
  systematically not a defect here, with a reason in `config/pmd/ruleset.xml`
  / `config/spotbugs/exclude.xml` (`QualityGatePomTest` pins the set);
  one-offs are suppressed at the site with a reason. `bin/quality-report.sh
  [Rule]` lists sites. A tool bump that finds things gets fixes, not wider
  exclusions.
- **javac `-Xlint:all` with `failOnWarning`**: zero warnings in main and test;
  the disabled lints are exactly `options`, `processing`, `path` and
  `this-escape` (`QualityGatePomTest`).
- **SLF4J**: a `Throwable` stays the LAST argument and no `{}` consumes it,
  or the stack trace is silently dropped.
- **i18n ratchets** (`MessageKeyTest`, `MessagePlaceholderContractTest`,
  `MessageFormatRegressionTest`) assert against `Set.of()` — empty an
  offender set, never add to it.
- **CI** (`.github/workflows/main.yml`): unit suite + diff coverage on every
  push (11-12 min, installs `cwebp`); browser ITs nightly 04:00 UTC / on PR / on
  demand; CodeQL weekly. **Publishing happens only on a `v*.*.*` tag**, and
  `IMAGE_VERSION` has no floating default. Run `mvn verify -Pit` before a
  release.

Details and history: `docs/dev/quality-gates.md`, `docs/dev/build-and-ci.md`.

## Architecture in one screen

- Spring Boot 4.2 executable WAR, embedded Tomcat 11, **Java 25 LTS, held
  until Java 29** — never bump to 26/27/28 (the seven pins that move
  together: `docs/dev/architecture.md`).
- Spring MVC `@Controller`s on `*.rol` (plus `/api/*`, SEO patterns,
  `/newsletter/*`); the few remaining JSPs use a homegrown tiles resolver;
  Velocity for blog rendering; JPA/EclipseLink on **PostgreSQL 19 only**;
  embedded Lucene.
- **No static service locator.** Container-managed classes take
  `@Lazy Weblogger` in the constructor (the `@Lazy` is load-bearing);
  entities under `pojos/` import no business-tier type.
- **One authorization path**: `PressroomHandlerInterceptor`, shared by the
  remaining JSP controllers and `/api/v1`; it vouches only for the action
  weblog, so every by-id lookup goes through `WeblogOwnership`. The API
  answers 404, never 403, for anything the caller may not see.
- **The admin is a React app** (`app/frontend/src/admin`, served by one JSP
  shell at `/pressroom-ui/app/`); only login, password reset, installer,
  `GenericError`, `SiteDirectory`, `Unsubscribe`, `AdminLocked`, `Account` are JSP
  (`docs/dev/admin-ui.md`). Old `.rol` admin URLs live on as
  `LegacyAdminRedirects` rows: never delete them.
- **Content**: shortcodes expand, then commonmark, then `HTMLSanitizer` —
  the only content boundary.
- **Schema**: every schema change adds `bin/db/migrations/V<NNN>__*.sql`
  (idempotent; never edit one applied beyond local dev). Three appliers read
  the same files (`migrate.sh`, `DatabaseInstaller`, the test harness).
- **Production is image-only**: the host holds `docker-compose.prod.yml` and
  `.env`; the only bind mount is the backup folder, `BACKUP_HOST_DIR`
  (`ProductionComposeTest`). Runbook:
  `docker_deployment.md`.

## Hazards that fail silently

Each has shipped at least once. Check the relevant ones before calling work
done.

- **Velocity is lenient**: a reference to a deleted Java member prints as
  literal text, no error. Deleting any member a `.vm` can reach means
  grepping `app/src/main/webapp/themes` and `app/src/main/webapp/WEB-INF/velocity`.
- **A zero-argument macro written bare in a comment is invoked** (`//` and
  `/* */` alike): write "the showX macro", never `#showX`.
- **A JSP tag with an undeclared prefix renders as literal text.**
- **Escaping**: entry titles are stored escaped (emit `$entry.title` bare);
  page titles are raw (always `$utils.escapeHTML`). On the remaining JSPs
  `<spring:message arguments>` and `tiles/messages.jsp` do **not** escape, so
  controllers escape user-typed arguments (`MessageArgumentEscapingTest`),
  author-controlled EL goes through `fn:escapeXml`, and an expression-built
  `href` is `fn:escapeXml`'d, a `<c:url>`, or a bare `urls.*` call
  (`JspConsistencyTest`). React renders bundle markup only through `Markup`.
- **Name every `@RequestParam`/`@PathVariable`**: the build has no
  `-parameters`, so a bare one passes unit tests and throws at runtime.
- **Rendered pages expire only through `weblog.lastModified`**;
  `CacheManager.invalidate` never reaches `WeblogPageCache`/`WeblogFeedCache`.
- **Confirmations on the remaining JSPs are `data-confirm`**, never inline
  `onclick="return confirm(...)"` (one apostrophe and it fails open). React
  screens use `ConfirmDialog`.
- **Never restyle an admin screen by renaming a selector**: `Routes` pins a CSS
  marker per route; update both in one commit.
- **XML/ruleset traps**: a bare `--` in an XML comment breaks
  `runtimeConfigDefs.xml` silently; a literal `{}` anywhere in
  `config/pmd/ruleset.xml` breaks PMD's ruleset merge.
- **No code may assume a context path**: routing changes run the browser
  suite at both `/` and `-Dit.context.path=pressroom`.

### React admin hazards

- **The API chain must not rotate the session id** (`sessionFixation` is
  `none` there): the SPA's CSRF token and its other tabs hold the old id.
- **The IT `api.throttle.threshold` is lifted** (`pressroom-it.properties`):
  parallel IT classes share one admin account, so the production throttle
  would trip across classes.
- **Selenide `setValue("")` fires no React input event**: clear a React field
  with `PressroomIT.replaceText` (key presses), or the form keeps its value.
- **`window.pressroomGetEntryText` / `pressroomSetEntryText` /
  `pressroomUploadImages` are production test seams** the ITs call; do not
  remove or rename them.
- **The editor opens in Rich, which draws block tags as cards**: a browser test
  about Source text calls `Editor.useSource()` and reads text through
  `Editor.getText()`, never `.cm-line` DOM (`docs/dev/entries.md`, "Rich write mode").
- **Vitest times out under heavy build load** (a parallel `mvn` or IT run):
  re-run the file alone before treating a timeout as a bug.

## Where the rest lives

Read the area's file in `docs/dev/` before changing it. For a file over
~25 KB, list its sections (`grep -n '^##' <file>`) and read the opening
section plus the ones your change touches, not the whole file. A comment
saying "see CLAUDE.md, <section>" names a section this file used to carry;
`docs/dev/README.md`, "Former CLAUDE.md sections", maps it.

- `build-and-ci.md`: frontend build, test commands, fixture/mock/render-cache conventions, flakes, CI tiers, worktrees
- `quality-gates.md`: coverage and static-analysis gates, log-only and generic catches
- `browser-its.md`: IT harness, permutations, class-parallel runs, BrowserHealth, both context paths
- `architecture.md`: DI rules, packages, security, schema overview, search; `database.md`: schema changes
- `themes-and-templates.md`: themes, templates, render-cache expiry, Velocity leniency
- `entries.md`: entry editing, entry list, trash, order and pins, strands, pages
- `admin-ui.md`: React admin structure, routes, shared components, what stays JSP, categories, tokens
- `api.md`: automation API, problem codes, MCP, new-weblog needs (public reference `docs/api/README.md`)
- `media.md`, `content-features.md` (SEO, travel, plugins, shortcodes), `configuration.md`,
  `passwords.md`, `routing.md` (redirects, virtual hosts), `comments.md` (reader), `sso.md`,
  `audience-and-analytics.md`, `discovery.md` (front page, places, related blogs)
