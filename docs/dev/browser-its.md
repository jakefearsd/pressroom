# Browser integration tests

## The IT harness cleans up by identity, not by pidfile

Everything an IT run creates carries its id (`${it.run.id}` = build
timestamp + reserved HTTP port); the app JVM's command line adds
`-Dpressroom.it.run=<id>` and `-Dpressroom.it.owner=<pid>@<start time>` (owning
build). A pidfile scheme silently leaked an app JVM, a
chromedriver and a Docker volume per abnormal run.

The harness scripts live in `it-selenium/src/test/script/`:

- **`start-app.sh` kills what it started on every failure path** (`trap
  cleanup EXIT`; INT/TERM become exits). A readiness timeout that `exit 1`s with the JVM running would skip `post-integration-test` and so
  `app-stop`.
- **`sweep-stale.sh` runs first in `pre-integration-test`**, reaps what
  earlier runs left and **reports every pid and container it takes** (silence hid leaks).
- **`supervise-run.sh` starts before `pg-start`, detaches, and outlives the
  build.** Failsafe protects cleanup from *test* failures only; an
  *infrastructure* failure in `pre-integration-test` (`pg-wait-ready`,
  `migrate.sh`, the seed, `app-start`) or a Ctrl-C skips
  `post-integration-test`. It kills the run's app, its chromedrivers
  (recorded while their JVM lived; unattributable after), and the
  container (`docker rm -f -v`, always `-v`).
- **Staleness is decided by the owning build, never by "an IT process
  exists"**: a concurrent `mvn verify -Pit` is legitimate and must survive
  another run's sweep.
- **The supervisor marks itself `-Dpressroom.it.supervisor=`, not
  `-Dpressroom.it.run=`.** A forked subshell (command substitution, pipeline
  halves) shows its *parent's* command line in `ps`; a supervisor in its
  own run would kill its own subshells (`ItHarnessLeakTest` pins it).
- **Every marker lives in a namespace, and a sweep sees only its own**
  (`IT_NAMESPACE`, default `pressroom.it`, so real runs share one and a real
  sweep still finds every real leftover). `ItHarnessLeakTest` gives each test
  a random one: a sweep is machine-wide, so without it a concurrent sweep
  (`mvn verify -Pit`, or this class in another checkout) reaped the test's
  deliberately orphaned fixtures (killing the supervisor under test), and
  the test's own sweeps reaped other builds' leftovers. Each test also gets
  its own `IT_CONTAINER_PREFIX`, and that half is not optional: from another
  namespace a LIVE real run looks unclaimed, so a test sweep on the real
  prefix would remove its container (`aSweepNeverTouchesAStaleAppInAnotherNamespace`).
  Never set either variable for a real run: its leftovers would be invisible
  to the next real sweep.

Per run: containers `pressroom-it-postgres-<run id>` and
`pressroom-it-keycloak-<run id>` (no fixed-name 409 needing `docker rm`); the
supervisor is handed both, and the sweep looks under both prefixes (the
Keycloak one is derived from `IT_CONTAINER_PREFIX`, never defaulted on its
own, so a test's sweep cannot reach a real run's Keycloak);
`pg-stop` passes `<removeVolumes>true</removeVolumes>` (the
default leaked an anonymous volume even on success: `postgres:19` declares
`VOLUME /var/lib/postgresql`); pidfiles, logs and work dirs, so a leaked
run's `app.log`/`app.pid` survive; `it-work/app-latest.log` symlinks the
newest.

**Keycloak (sign-in).** `pg-start` starts a second image, `quay.io/keycloak/keycloak:26.8.4`
(`it.keycloak.image`, production's version: move the two together), in dev mode, with three realms from
`it-selenium/src/test/resources/keycloak/`, set up as production is (`bin/keycloak-products.py` in `backoffice`):

- `google-it` stands in for Google. It is the only realm where anybody types a password (the username plus
  `-password`), and its user id is the person's Google ID.
- `accounts-it` is the public sign-in and `internal-it` the staff one. Each passes people on to `google-it` (alias
  `google`, always with `kc_idp_hint`), copies its `sub` to `google_sub`, which administrators alone may see or edit, and has
  a client `pressroom` with exact addresses. `internal-it` signs in only people who are in it already.
- **The files are filtered**: exact addresses need this run's ports and context path, so Keycloak imports the copies in
  `target/test-classes`. `it.context.prefix` is empty at the root and `/pressroom` under the prefix.
- **The container runs on the host's network, on its loopback**, port `it.kc.port`. Keycloak must post sign-out calls to the app at `127.0.0.1`,
  the realms must reach each other at the address the browser uses, and a host firewall that drops traffic from Docker's bridge
  does not matter. This works on Linux only, which is where the suite and CI run. Health and metrics stay off, because
  they would open port 9000 on the host.
- **The hostname is fixed**, so the issuer does not follow the request.
- `support/KeycloakAdmin` is its administrator, for what a test must change or see there.

People at `google-it`: `reader-it`, `unverified-it`, `noname-it`; `writer-it` and `disabled-it`, which only the promote and
disable tests change; `commenter-it` and `commenter2-it`, which belong to `CommentsIT` alone (it renames and deletes their
Pressroom accounts); `saver-it`, which belongs to `ReaderStateIT` alone; and eight that belong to `TwoRealmSignInIT` alone,
whose Pressroom accounts `tr_*` and weblog `tr_weblog` are in `seed-it-data.sql`. The first eight are in `accounts-it` as well, already linked: classes
running at once sign the same person in, and Keycloak does not cope with two first sign-ins of one person at the same moment.
`noname-it`'s email is `nameless-reader@example.com`: a local part
that is not the username, so criterion 18 tells the email fallback from a
`preferred_username` one. "Not signed in" is asserted as a 302 **to the login
page** (`SsoSignInIT.assertSentToLogIn`), never a bare 302: a 302 to
access-denied is how a signed-in account is refused. The wait is `internal-it`'s discovery document, which answers once
every import is done (~15 s).

`TwoRealmSignInIT` drives the two-realm criteria a unit test cannot settle. `forgetRealm(realm)` signs the browser out of one realm (each keeps its
cookies on its own path), so the next visitor there is somebody new; `becomeAnotherBrowser` forgets every cookie and leaves the
server's sessions open; `whileUnreachable(realm, work)` refuses this browser's requests to a realm. The health recorder watches the first tab only.

**SSO is on for the whole suite**, both sign-ins, and every login page shows "Continue with Keycloak" (the label is a setting) with
Google's G, because the hint is `google`. **The password form is
therefore collapsed** under "Author sign-in": a test that types into `#j_username` opens `login.rol?author` (as
`loginAs` does) or calls `PressroomIT.openAuthorSignIn()`. **The SSO-off login page and blog surfaces cannot be driven
here**: the WAR reads the client once at startup and the run has one app; they are pinned by unit
render tests (`LoginPageSsoOffCharacterisationTest`, the rendering tests
named in `docs/dev/sso.md`). `LoginPageIT` and `ReaderSignInSurfacesIT` drive
the SSO-on surfaces; `LoginPageIT` clears `localStorage["pressroom.authorSignIn"]`
after each test, since classes share a browser. The client secrets and
passwords are test-only values, kept in the realm files and `pressroom-it.properties`. `VERIFY_PROFILE` is
disabled in `google-it`, or Keycloak 24+ stops a user with no name at an
"Update Account Information" form. `SsoSignInIT` drives it at both context
paths, and `CommentsIT` signs its readers in through it with the shared
`PressroomIT.signInWithKeycloak` (as do `AdminAttentionIT`, `CommentQueueIT`
and `ReaderStateIT`). The sign-in callback is built from the Absolute URL
(blank, every sign-in answers `sso=unavailable`), so **the seed sets
`site.absoluteurl`** to the run's base URL, as production does:
`pg-seed-it-data` passes `site_url` (same string as `it.base.url`) and
`seed-it-data.sql` upserts it without the trailing slash, so it equals
`PressroomIT.baseUrl()` at both context paths. The app adds only missing
runtime properties at startup, never overwrites one. The sign-in classes
therefore hold `GLOBAL_CONFIG` **read**; only a class that changes
`site.absoluteurl` (`VirtualHostIT`, through `setSiteAbsoluteUrl`) takes it
**write**, and puts back the value it found.

`PressroomPostgresContainer` (the unit suite's shared, never-stopped container)
adds a JVM shutdown hook behind Ryuk, one process that can be missing.

Tests (fast suite, not `-Pit`): `ItHarnessLeakTest` (real scripts, fake
processes, and a fake `docker` on `PATH` for the container passes),
`ItHarnessPomTest` (`removeVolumes`, every container named per run and handed
to the supervisor, plugin order putting `app-stop` before `pg-stop`),
`PressroomPostgresContainerTest`.

## The browser reports a fine pointer

Headless Chrome reports no pointer, so `matchMedia('(pointer: fine)')` is false
and the editor's Rich mode (which needs a fine pointer and a viewport of at
least 760px) would never be offered. `PressroomIT.chromeOptions` passes
`--blink-settings=primaryPointerType=4,availablePointerTypes=4,primaryHoverType=2,availableHoverTypes=2`
(Blink's fine pointer and hover). `EditorWrappedLinesIT.theItBrowserOffersRich`
guards it. Never loosen the editor's availability check to suit the harness. The default for a test is therefore Rich
at 1366px; `SiteFixtureIT` (open and save change nothing, `entries.md`, "Rich write mode") and `RichEditorIT` are the
classes about it.

## Permuting global runtime flags

Browser tests permute global runtime properties via `PressroomIT.setGlobalFlag`
(`setGlobalFlags` for several in one save), which drives the real Admin
Settings page, returning the old value. One shared instance: every caller
must restore in a `finally`.

## Permutation coverage in the browser suite
Four classes carry the configuration matrix:

- `ThemeMatrixIT` — every bundled theme rendering one entry carrying
  `[image]`/`[gallery]`/`[map]`/`[faq]`, on the home page and the permalink
  (different templates). One looping test, since the fixture costs ~9s.
  `frontpage` is excluded — it renders through `$site`, which exists only
  for the weblog named by `site.frontpage.weblog.handle`.
- `WeblogConfigMatrixIT` — per-weblog settings: locale, `entryDisplayCount`,
  and `active` (which also withdraws the weblog from the sitemap index). Each
  test owns its weblog and touches no global state.
- `GlobalConfigMatrixIT` — three tests that mutate site-wide state: the
  feature-refusal switch (uploads/weblog-creation off, batched),
  `groupblogging.enabled`'s own refusal (a user who already owns a weblog is
  refused a second one — its own test, so the assertion cannot pass for the
  wrong reason), and the entry-URL word-separator. One of the classes that
  call `setGlobalFlag`; "Browser ITs run class-parallel" lists them.
- `ScheduledEntryIT` — a future-dated entry is withheld from pages, its Atom
  feed, and the sitemap.

No reachable browser coverage, documented rather than silently skipped:
- `user.hideUserNames` — every bundled theme and feed uses
  `$entry.creator.screenName`, never `.userName`, so the flag changes nothing
  in shipped output. 
- `ScheduledEntriesTask` promoting a scheduled entry: an entry is only
  `SCHEDULED` when its pubtime is >1 minute out and the task cadence is whole
  minutes, so observing it costs 1-3 minutes with real variance.

## Browser ITs run class-parallel

`it-selenium/src/test/resources/junit-platform.properties` runs test
**classes** concurrently (fixed parallelism 4) and **methods** on one thread.
The profile is flat (no class over ~30s); performance numbers go stale, re-measure before quoting one.

Methods stay serial on purpose: an IT class is a narrative (create a weblog,
edit it, publish, assert the rendered page) whose methods share fixtures
built in `@BeforeAll`; the parallelism worth having is across classes.

Two resource locks, whose failure modes both look like something other than
a race:

- **`PressroomIT.GLOBAL_CONFIG`** — held **write** by the classes that
  call `setGlobalFlag`: `GlobalConfigMatrixIT`, `ThemeIT`
  (`CUSTOM_THEMES_ALLOWED`), `ThemeMatrixIT`, `BlockScreensIT` and `SiteHomeScreensIT`
  (both `uploads.enabled`), `ApiIT`, `VirtualHostIT`, and `McpIT` (`uploads.enabled`, on its one import-refusal
  method only; its two weblog-creating methods hold it **read**, the rest
  none); `VirtualHostIT` also writes `site.absoluteurl` (seeded to the base
  URL, see Keycloak above) and restores what it found. One shared app instance holds
  one set of runtime properties, so two overlapping would each see the
  other's flag. **A new `setGlobalFlag` class must take this lock** —
  nothing enforces it,
  and the symptom is a wrong-looking assertion, not a concurrency error.
  Held **read** by `PublicSurfaceIT`'s site-root test (`/` is the
  discovery page only while no front-page weblog is set, and `ColophonIT` sets
  one), and by `RouteSweepIT`, which visits every admin route and so is
  exposed to every site-wide flag (with
  `groupblogging.enabled` off, the create-weblog screen shows its refusal in
  place of the form to an admin who already owns a weblog, so its sweep marker,
  `#handlePreview`, is missing: a healthy 200 with no form is the failure
  the sweep exists to catch), and by the media classes, which need
  `uploads.enabled` true (`GlobalConfigMatrixIT` sets
  `uploads.enabled=false`; with uploads off the media page renders no
  buttons, and the failure is an
  `Element not found` on a media button).
  `MarkdownContentIT`'s publishing test holds it read too, as McpIT's
  weblog-creating methods do: it creates a weblog. So do the six classes
  that sign readers in through Keycloak (`SsoSignInIT`, `CommentsIT`,
  `AdminAttentionIT`, `CommentQueueIT`, `ReaderStateIT`, `TwoRealmSignInIT`): they read the
  seeded `site.absoluteurl`, so only its writer must be kept away.
- **`PressroomIT.SHARED_MEDIA`** — held **write** by the six classes that
  upload, crop or delete media on the shared `WEBLOG_HANDLE` (`GalleryIT`,
  `MediaCropIT`, `MediaBulkUploadIT`, `EditorSeoIT`, `EditorUploadIT`,
  `FileBlockIT`); **read** by
  `ErrorCasesIT`, which only browses the media page.

The `GLOBAL_CONFIG` read modes preserve the speed: readers exclude the
mutators, not each other.

**Order dependence is the other race.** A class that passes only because an
earlier class left the server in some state fails when it happens to run
first, which in a class-parallel suite is a nightly coin toss. Run a
suspect alone (`mvn verify -Pit -DskipUnitTests=true -Dit.test=<Class>`):
alone, it always runs first. (Add `-Djacoco.check.skip=true` after a focused
unit run: the coverage check still runs at `verify`, reads that run's partial
`jacoco.exec`, and fails the build before any IT starts.) The case that bit: `/` is the discovery page
only once a site space exists, which the app creates lazily on a site
admin's first visit to the main menu. The SQL seed has none and the fast
`signInAs` never opens the menu, so `PublicSurfaceIT`'s anonymous site-root
test failed whenever no other class had opened it first.
`PressroomIT.theSiteHasItsSiteSpace` (a `@BeforeAll`, once per JVM) opens the menu as the admin over HTTP, as
an installed site would. State that every installed site has belongs in
the harness, not in whichever test happens to create it.

## BrowserHealth: three checks, and the third watches the watcher

Every check reports by finding something wrong in what it recorded, so
**every one passes vacuously when nothing is recorded**: a recorder that has
stopped seeing traffic turns the whole suite green at once. The listeners ride
a CDP binding pinned to one Chrome major (the `selenium-devtools-vNNN` pin in `it-selenium/pom.xml`); Chrome
ships a new major every few weeks, and Selenium answers a mismatch by
silently falling back to its nearest binding and logging a line nobody reads.

- `blindnessReport` closes it: an http(s) page with zero recorded responses
  is a broken monitor, not a clean page, and fails saying so. The
  discriminator must come from outside CDP or it is circular — the `page`
  field is itself set by a CDP event, so a blind recorder also believes it
  is on `about:blank`; `getCurrentUrl()` goes over the WebDriver protocol,
  and the two disagreeing is the signal. A test that never navigates stays
  on `about:blank` and is correctly exempt. Proof: with the
  `Network.responseReceived` listener disabled, nearly every `RouteSweepIT`
  route case fails.
- **Keep `selenium-devtools-vNNN` at the newest version the pinned Selenium
  ships.** It is pinned explicitly in `it-selenium/pom.xml`, not taken
  transitively, so a Selenium bump that drops that version breaks the build
  rather than degrading at runtime.
- `assertNoBrokenResources` catches any sub-resource that came back
  4xx/5xx.
- `assertNoFailedRequests` catches requests that produced no response at
  all, closing the first's blind spot: a stylesheet whose URL 404s gets an
  HTML error page, and Chrome, refusing the wrong content type, *aborts* the
  load — no `Network.responseReceived` is emitted, so a theme whose CSS had
  gone missing rendered unstyled and passed. Webfonts refused by the page's
  own CSP arrive the same way. The discriminator is what may legitimately be
  cancelled: page script starts `Image`/`XHR`/`Fetch` and may abandon them
  (Leaflet cancels ~48 tiles per map render; the live preview coalesces
  in-flight requests as the author types), and a `Document` navigation is
  cancelled by navigating again. A `Stylesheet`, `Script` or `Font` is
  declared by the document and nothing cancels it, so an abort there means
  the browser refused it. A **blocked** request is never excused, whatever
  its type.

## A click is not a barrier: wait for the answer

**Symptoms, all one defect:** a 403 on a form's POST target reported by `BrowserHealth`
(`ErrorCasesIT.aDuplicateUserNameIsRefused`, the create-user form's POST target); "the browser is on <POST target> but this recorder
saw no network traffic at all" in the NEXT test of the class
(`ErrorCasesIT.anUnknownWeblogIsNotFound`, which never touches the browser);
`Element not found {#entry}` right after signing in as another user
(`MultiUserJourneyIT`).

**Mechanism.** Chrome runs a form submission (a click's, or a script's
`form.submit()`) as a task of its own after the click event, so the WebDriver
click can return before the request exists. `BrowserHealth.settle()` waits for silence among events, and an unsent request
makes none, so it returns at once too. A test that then reads the page reads
the page it clicked on; one that signs out (`logout()` clears the cookie jar
and invalidates the session) sends the late POST with no session, and
`CsrfFilter` refuses it (`Invalid CSRF token found`) with a 403 whose
response also carries a fresh anonymous session cookie. Where that answer
lands is timing only: in the same test's health check; over the cookie
`signInAs` has just installed for the next user, so the next page bounces to
the login form (the `#entry` failure); or -- the submission carries the
click's user activation -- as a navigation that overrides the next test's
`about:blank`, so ChromeDriver's `get` returns on the POST's answer before the
new recorder's listeners exist (the "blind" failure, which leaves the browser on a POST target only the PREVIOUS test submits).

**Rule.** A click that navigates is followed by a wait only the NEW page can
satisfy. `PressroomIT.clickAndAwaitNewPage(element)` (and
`awaitNewPageAfter(action)` for a click plus `confirm()` or a scripted
submit) waits for the old `<html>` to go stale, which happens only when the
answer commits. Waits that look sufficient and are not: `#entry` after an
editor save (the editor you clicked on has one), `#messages` on a page that
already shows a flash, a username input on a search form you typed that
name into, the URL straight after clicking a link, an ABSENCE (no
`#messages`) read straight after the click, anything after `settle()` alone.
A click that cannot navigate (a `required` field left empty, say) must not
use it: the wait fails after 10 s saying no navigation started.

**Reproduction.** `IT_LATE_CLICK_MS=<ms> mvn verify -Pit` makes every trusted
click on a submit button or navigating link take effect that late
(`BrowserHealth.delayNavigatingClicksIfAsked`): the starved runner made
deterministic. At 150 ms the old waits failed in `MultiUserJourneyIT`,
`EntryRevisionIT`, `UserAdminIT`, `AuthoringJourneyIT` and `MediaBulkUploadIT`,
every one a wait the old page satisfied. The CI failures need the POST to
land in a narrower window; repeating the `ErrorCasesIT` pair at 20-135 ms
delays reproduced both CI messages and 70 `Invalid CSRF token` refusals in the
app log (0 with `clickAndAwaitNewPage`). A fixed delay
cannot catch a test that asserts an ABSENCE and passes on the old page (that
is how `ErrorCasesIT` hid) nor a scripted `form.submit()`, so review those by
hand. Run `IT_LATE_CLICK_MS=150` after adding a test that clicks.

## Run the browser suite at BOTH context paths before shipping routing changes

`mvn verify -Pit` covers the root context; `mvn verify -Pit -Dit.context.path=pressroom`
alone exercises a servlet prefix end-to-end. The prefix pass finds defects
the root pass cannot (`SeoController.robots()`'s test had hardcoded the buggy url). A fixture pinning a context path must
*derive* its expected url, never hardcode a shape.

## Pages and media ITs on the React screens

`support/PagesMediaApp` names the routes and the few shared controls: `awaitPageEditor`, `awaitPagesList` (the table
or the empty invitation: `#pages-list-marker` exists while the query is still loading), `savePage` (waits for the
editor's status to read "Saved": a save is an XHR, not a navigation, and a banner alone cannot tell this save from the
last), and `confirmDialog` (the React screens' modal replaces `Selenide.confirm()`). `Editor.setText`/`getText` go
only through `CodeMirrorField`'s seams (`pressroomSetEntryText`, `pressroomGetEntryText`) and fail when they are absent:
in Rich a card's lines are not `.cm-line`s, so the DOM is never read for the text. The edit screen is a page (no iframe re-entry).
The editor's preview is driven through `Editor`'s selectors: `PREVIEW_OFF`/`PREVIEW_SIDE`/`PREVIEW_FULL`
(`#editorPreviewPlace button[data-value=...]`) and `WIDTH_PHONE`/`WIDTH_DESKTOP` (`#editorPreviewWidth`), which sit in
the toolbar's Preview menu: click them through `Editor.choosePreview(selector)`, never `$(selector).click()` (the menu
is closed until opened). **The editor opens in Rich** (the default where it is offered): a test about the text of a
Source line calls `Editor.useSource()` first, and a test reads the text through `Editor.getText()` (the global seam),
never from `.cm-line` DOM, because Rich draws a block as a card with no tag in the DOM. `Editor.useRich()`/`useSource()`
drive the Rich | Source control, `Editor.card(block)` and `Editor.CARD` find cards, and `PressroomIT` forgets the
stored choice after each test (`Editor.forgetWriteMode`, every `pressroom.editor.writeMode.v1:` key); the old
`#editorMode` write/split/preview buttons are gone. The setting persists in the browser's `localStorage`, so a class
sets the place it needs rather than assuming Off. `Editor.withViewport` runs a body at an exact viewport size and
restores the window; `Editor.assertSurfaceReachesViewportFoot` checks the surface fills the window. Since CodeMirror
fills its pane (entries.md, "Live preview"), a click in the middle of the editor lands below short text and puts the
caret at its end: an assertion on where typed text appears in the preview finds it by text, not as the first `p`. `MediaCropIT` has no hidden-lightbox race (a `ResizeObserver` seeds the selection whenever the canvas gets a size).

`VideoAudioIT` (Sites phase 5) uploads `clip.webm` (16 KB, 3 s VP8, made with ffmpeg; WebM because every Chrome build
plays VP8) into a weblog of its own and plays, seeks and measures it in the reader's browser. **Test resources are
filtered** (`pressroom-it.properties` needs it), and filtering a binary fails or corrupts it: `webm` is in the
resources plugin's `nonFilteredFileExtensions` (images are excluded by the plugin itself), and a fixture of another
binary type needs its extension added there. A failed filtering run leaves an empty copy in `target/test-classes`
that the next incremental build does not replace: delete it (the class asserts the clip's size first). Its
`theAdminWorksFromAnotherAddressOfTheSameServer` signs in and uploads at `localhost` while the run's absolute URL
says `127.0.0.1`: the large-upload route `docker_deployment.md` gives.

## Page hierarchy ITs (sites phase 6)

`PageHierarchyIT` makes a parent and a child in the React editor (the parent select and the address it
shows, the Pages tree), then reads every address over plain HTTP with redirects off (the 301 and its
`Location` are the assertion): the nested address, the old top-level address with its query, a wrong
parent, a trailing slash and an unknown child, a move to the top level and back, a renamed parent; the
reader's crumbs, dropdown and `[subpages]` in the browser; the sitemap's `loc`. It also drives a trashed,
restored and deleted parent, a nested page on a custom domain (a `Host` header) and a nested site page,
and a nested front page. **The site space is offered to a session only, never to a token**
(`PressroomHandlerInterceptor.siteSpaceOffered`), so site pages are made and removed in the editor
(`PageHierarchyIT.createPageInTheEditor` / `removeSitePages`, children first), never through
`AdminToken`. `NavDropdownIT` is the keyboard walk, Escape and the outside click (criterion 13); `NavDropdownScreensIT` the layout
facts and screenshots in every theme at 1280px and 390px (`themes-and-templates.md`, "Dropdowns"). Width
comes from CDP `Emulation.setDeviceMetricsOverride`, cleared in a `finally`, as in `SiteHomeScreensIT`.
Each holds `GLOBAL_CONFIG` for READ (they create weblogs). Selenide's `text()` is a case-insensitive
substring: a row's title link is found by `tr[data-page-slug=...] .page-title-cell a`, never by
`findBy(text("Photography"))` (it matched the address column's `.../photography` first).

## Interaction ITs

`MembersIT` (grant, change, remove a member, each checked as that person; an Author is answered 403 by the
Members API, a stranger 404; nobody lowers their own role), `StylesheetIT` (copy, edit, save, the public
blog serves it, delete), `SetupIT` (front-page weblog chosen on Setup becomes `/`; holds `GLOBAL_CONFIG`
for WRITE and restores through Global Config, the Setup select having no empty option). Extended:
`TrashIT` (empty trash, cancel, empty state), `CategoryIT` (validation, duplicate, last category, moved
entry's category), `CommentsIT` (bulk approve/hide/delete), `ContactFormIT` (selective inbox delete, long
message), `AgentAccountsIT` (create refusals, edits persist, cancelled disable). Each of these that
creates a weblog holds `GLOBAL_CONFIG` for READ and removes the weblog in a `finally`.
