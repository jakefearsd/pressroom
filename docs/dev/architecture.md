# Architecture

## Architecture Overview

Pressroom, derived from Apache Roller 6.1.5, is a multi-user blog server built with: <!-- rebrand:keep -->
- **Runtime**: Spring Boot 4.2 executable WAR (`java -jar app/target/pressroom.war`
  or an external servlet container), embedded Tomcat 11, **Java 25 (LTS), held
  until Java 29 (LTS, September 2027)**. Never bump to a six-month feature release (26/27/28).
  Seven pins move together when 29 arrives: the enforcer range `[25,26)`,
  the compiler `<release>`, PMD's `<targetJdk>`, all three workflows'
  `java-version`, and both `temurin` images in `Dockerfile`.
  Servlets/filters are Java config (`ServletRegistrationConfig`, transcribed
  from the retired `web.xml`); no `web.xml` in the artifact.
- **Web Framework**: Spring MVC, `@Controller` classes, `*.rol` mappings
- **Security**: Spring Security, role-based access control, built-in CSRF
- **Persistence**: JPA/EclipseLink on PostgreSQL
- **Templating**: Velocity for blog rendering, a React single-page app for the admin (JSP/JSTL only for the few remaining pages, `admin-ui.md`)
- **Entry content**: Markdown, always; no per-entry format flag or column
  (no `content_type`/`content_src`). commonmark-java runs in
  `EntryRenderer` / `MarkdownRenderer.render` **after** shortcode expansion, before sanitization
  (load-bearing: markdown-first escapes the quotes in `[gallery dir="x"]`).
  Raw HTML passes through commonmark by design; `HTMLSanitizer` (OWASP
  policy) is the only boundary.
- **Search**: Apache Lucene 10, embedded, index on local disk
- **DI Container**: one Spring container, **no static service locator**
  (spec
  `docs/superpowers/specs/2026-08-22-retire-static-service-locator-design.md`).
  Beans: `WebloggerBeanConfig` (`@Configuration @Lazy`,
  `com.wikantik.pressroom.business.jpa`), built lazily by
  `SpringWebloggerProvider.bootstrap()` (`@Component` implementing
  `WebloggerProvider`: `isBootstrapped()`/`bootstrap()`/`getWeblogger()`)
  after `WebloggerStartup.prepare()`, from `PressroomLifecycle` (phase 0) or
  the install wizard. **How a class reaches the tier depends only on how it
  is constructed:**
  - Container-managed (controllers, the seven rendering servlets, filters,
    interceptors, business beans): `@Lazy Weblogger` in the constructor. The
    `@Lazy` is load-bearing (beans are created at context refresh, before
    `prepare()`); `ContextRefreshDoesNotBootstrapTest` fails the build on a
    forgotten one.
  - `WebloggerProvider` only where "is the tier up?" is a runtime question:
    `BootstrapFilter`, `PersistenceSessionFilter`, `ControlPlaneHostFilter`,
    `InitFilter`, `RequestMappingFilter`/`WeblogRequestMapper`,
    `PressroomHandlerInterceptor`, `PressroomUserDetailsService`,
    `ApiTokenAuthFilter`, `PressroomSession`.
  - Models: `weblogger` (and `urlStrategy`) from `initData` (`ModelLoader`
    requires it). Pagers, `*Request` objects, wrappers, shortcode
    handlers, theme subclasses, background tasks: constructor / `init`.
    Velocity resource loaders: the engine's application attribute, set by
    `PressroomVelocity.initialize(servletContext, weblogger)`.
  - **Entities under `pojos/` are data plus invariants and import no
    business-tier type.** URLs: `URLStrategy` (JSPs via `BaseController`'s
    `urls` helper, `ReaderPageUrls`; themes via the wrappers, which hold the
    facade). Rendering: `EntryRenderer` (`Weblogger.getEntryRenderer()`).
    Queries/identity/authorisation: managers and wrappers.
  - `StaticServiceLocatorTest` pins this as a source scan: nothing names
    `WebloggerFactory` (the class no longer exists); no main-source `static` field has a business-tier
    type except `WebloggerRuntimeConfig`'s attached `PropertiesManager`
    (until the config wave retires it) and `PressroomVelocity`'s engine; no
    entity references one.
  - **JSP scriptlets are callers** (`footer.jsp`/`login-redirect.jsp` use
    `WebApplicationContextUtils`); only a clean build's `jspc-validate`
    catches a broken one.
  - **An `.orm.xml` `<transient>` row must be deleted with the getter it
    names**, or EclipseLink's validation fails bootstrap.

### Core Package Structure
```
com.wikantik.pressroom.
├── boot/            # Boot entrypoint, Java config (servlets, security, MVC)
├── business/        # Service layer
│   ├── jpa/
│   ├── plugins/     # Content plugins
│   ├── themes/
│   └── search/      # Lucene
├── pojos/           # Domain entities
├── config/          # WebloggerConfig, WebloggerRuntimeConfig
├── ui/controllers/  # Spring MVC controllers and the *Rules/*Ops helpers they share with the API
│   ├── admin/       # React shell (AppShellController, AppBootstrap)
│   ├── core/        # Login, install, password reset, reader account and comments
│   └── editor/
├── ui/core/         # filters, security (incl. sso/), PressroomSession
├── ui/rendering/    # blog rendering: servlets, models, Velocity
├── ui/restapi/      # /api/v1 and the MCP endpoint
└── util/
```

### Key Architecture Patterns

**Service Layer Pattern**: the `Weblogger` interface is the facade over every manager:
```java
getUserManager() / getWeblogManager() / getWeblogEntryManager() / getThemeManager() / getIndexManager() / ...
```

**Manager Pattern**: business logic lives in `UserManager`, `WeblogManager`,
`WeblogEntryManager`, `ThemeManager`, `IndexManager`, `MediaFileManager`.

### Design patterns in use

Name the pattern when you extend one of these, and reach for the existing
shape before inventing a new one. A pattern is here because it removed
repetition or a flag argument, not for its own sake.

| Pattern | Where | The rule it carries |
|---|---|---|
| Observer | `EntryChangeListener` (`EntryIndexer`, `EntryCacheInvalidator`); `WeblogChangeListener` (`WeblogAnalyticsNotifier`, `WeblogIndexer`) | The manager is the only publisher and announces after commit; each listener is isolated, so one failing never stops the next or fails the write. Keep a manager's own caches (host map, template ids) inline, and never make `CacheManager.invalidate` a weblog listener: `saveWeblog` runs on every entry save. |
| Template Method | `WeblogRequestServlet` → `CachedRenderServlet` → `PageServlet` / `FeedServlet`; `AbstractWeblogEntriesPager` | `CachedRenderServlet.serve` is final and fixes the order (basis, 304, key, theme reload, cache read, render, put); subclasses fill narrow hooks. A step that would need a boolean flag stays in the subclass. |
| Strategy / registry | `ShortcodeHandler` beans keyed by name in `ShortcodeExpander`; `IndexOperation` commands run by `LuceneIndexManager` | Add a behaviour by adding a bean or a class, never a branch in the dispatcher. |
| Builder | fluent `WeblogEntrySearchCriteria.forWeblog(w).status(..).category(..).newestFirst().max(n)`; `ClearPolicy.builder()` | The void setters stay for JPA code and tests; new call sites read as the query. |
| Parameter Object | `EntriesPagerArgs.of(urls, weblogger, weblog, pageRequest, cat, tags)` | A constructor that would take ten loose arguments takes the record. |
| Factory Method | `FormThrottle.fromConfig(prefix, defaults...)`; `PressroomEvent.of(weblog, type)` | `FormThrottle` builds nothing until first use (`WebloggerConfig` is not loaded when Spring creates controllers) and reads `<prefix>.enabled` on every call. |
| Policy object (shared immutable sets) | `SecurityRequirements` constants returned from `UISecurityEnforced.securityRequirements()` | What an endpoint grants reads as a name; see "Security Architecture". |
| Null Object | `NoOpCache` for a disabled render cache; a disabled `FormThrottle` | Chosen once at construction instead of a guard on every call. `NoOpCache` is never registered with `CacheManager`, so the cache statistics are unchanged. |

Small shared helpers that are not GoF patterns but serve the same purpose:
`JpqlParameters`, `ServableResource`, `CacheKeys.appendPageSegments`,
`EventRecording.recordQuietly` (best-effort recording from form handlers;
recording inside a transaction stays hand-written).

### Security Architecture
- **Authentication**: database only (`AuthMethod`; LDAP/OpenID/container-managed
  removed); an unsupported `authentication.method` fails loudly at startup
  rather than silently behaving like `db`.
- **Authorization**: `GlobalPermission`, `WeblogPermission`, `ObjectPermission`
- **Custom Interceptor**: `PressroomHandlerInterceptor` enforces access controls
- **Declaring what a controller demands**: override `securityRequirements()`
  (`UISecurityEnforced`) with a named `SecurityRequirements` set (`PUBLIC`,
  `SIGNED_IN`, `GLOBAL_ADMIN`, `WEBLOG_ADMIN`, `WEBLOG_ADMIN_LOGIN`,
  `WEBLOG_POST`, `WEBLOG_EDIT_DRAFT`, or `.withSiteSpace()` of one). The
  interface's four answers and `allowsSiteSpace()` come from it; its default is
  `WEBLOG_ADMIN_LOGIN`, so a controller that declares nothing fails closed. The
  record refuses a permission the interceptor would never read (any list on a
  set with no user, weblog actions on a set with no weblog).
  `SecurityDeclarationSnapshotTest` pins every controller's answers, so a new
  controller adds a row there.
- **NUL bytes** cannot be stored or compared by PostgreSQL, so they are refused
  at the edge: Tomcat answers 400 for one in the path,
  `SpringFirewallExceptionFilter` (order 30) for one in the query or in a
  urlencoded form's names and values, and `NulRejectingJsonModule` for one in
  a JSON body. The filter reads no other body type (a multipart upload is left
  for the multipart resolver).
- **Cache headers**: `StaticAssetCacheHeaderWriter` writes them for the UI
  chain. `/webjars/<name>/<version>/...`, and `/pressroom-ui/scripts|styles`
  asked for with `?v=<the running version>`, answer `public, max-age=31536000,
  immutable`; every other response keeps Spring Security's `no-store` unless it
  set its own policy. So a reader asset linked without `?v=` is fetched again on
  every page view: add the version. An error, an HTML page, a response that
  sets a cookie and `/pressroom-ui/app/` (authors only) are never kept. With
  `themes.reload.mode` on (development) only webjars are, because the
  application's files change there while its version does not.
- **CSRF Protection**: Spring Security built-in, automatic on all POST forms

### Database Schema
Key domain entities: `Weblog` (blog instances, settings), `WeblogEntry`
(posts, content, publishing status), `User` (accounts, roles, permissions),
`WeblogCategory`, `MediaFile` (attachments, media), `WeblogTemplate` (custom
templates).

### Search Implementation
- **Engine**: Apache Lucene, background indexing; asynchronous
  add/remove/rebuild operations
- **Entry point**: `IndexManager.find(SearchSpec, URLStrategy)` returns
  `SearchHits` (ranked hits with snippets, total, per-blog counts for the
  site scope, categories). Three scopes (`SearchSpec.Scope`): `BLOG` (one
  blog, its own noindex posts included), `OTHER_BLOGS` (the site scope minus
  the named blog) and `SITE`. `BLOG` and `OTHER_BLOGS` without a handle throw
  `IllegalArgumentException`, never a whole-site search.
- **Ranking**: relevance, not newest-first. Searched fields and weights:
  `title` 4, `tags` 3, `summary` 2, `blog` 0.5, `cattext` 1.5, `content` 1
  (`SearchOperation.FIELD_BOOSTS`; `blog` is low because a higher weight lifted
  every post of a blog whose name held the word above better matches
  elsewhere; it stays searched so a post relying on its blog's name is still
  found). Words found together score more (`phraseBoost`, from two tokens): an
  optional phrase clause, title slop 2 boost 2, body slop 3 boost 1, beside the
  required words, so it ranks but never changes what matches. All scaled by a
  recency factor, 1.25 for a post published now falling linearly to 1.0 at
  730 days (`RecencyBoost`, applied through `FunctionScoreQuery`). Three
  stages: all of the words (AND); when that finds nothing, most of them
  (`mostWords`: 75% rounded down, from three plain words; a query with a
  reader's `+`/`-` has no such stage, because Lucene 10's parser then nests the
  plain words in one clause); then any (OR). Either fallback sets
  `anyWordFallback`, so the page says the results match only some of the
  words. At most 500 hits are considered. Design and the deferred options
  (BM25F/DisMax, embeddings): `docs/superpowers/specs/2026-11-15-search-relevance-design.md`.
- **Eligibility is enforced here, not by the page** (`SITE`, `OTHER_BLOGS`):
  FILTER clauses `site:1` (the entry half, stamped at index time) and
  `handle` in the set of blogs `DiscoveryEligibility.isEligible(Weblog)`
  accepts, asked of `WeblogManager` on every search (so hiding a blog needs
  no reindex); then each hit's entry is re-checked with
  `DiscoveryEligibility.isEligible(entry)` at conversion, since the flag can
  be stale. Fails closed: an empty set, or a failure listing blogs (logged at
  ERROR), is zero hits. `perBlog` is computed for `SITE` only.
- **Snippets** (`Snippets.html`, page hits only): the stored `content`
  passage about 160 chars, around the first match (the highlighter analyses
  at most the first 50,000 characters, `Snippets.MAX_ANALYSED_CHARS`, so one
  request's work is bounded; a match beyond that shows the excerpt), escaped,
  with only
  `<mark>`/`</mark>` added; the output is emitted unescaped by templates, so
  that is an XSS boundary. A post matched only in title, tags or summary
  shows its list excerpt (`WeblogEntryWrapper.getExcerpt`, plain text)
  escaped once.
- **Blog rename**: the blog's name and tagline are in each of its posts'
  `blog` field, and its category names in `cattext`. `IndexManager.noteWeblog`
  (called after commit by `WeblogIndexer`, a `WeblogChangeListener`) has
  `IndexedWeblogNames` remember them per handle in memory and
  schedules `rebuildWeblogIndex` when a known handle's text or a category name changed. Every
  blog's text is learned (`noteEveryWeblog`) at startup over a current index
  and when a full rebuild commits, so the first rename after a restart (every
  deploy) is caught too; if the blogs cannot be read then, that is logged and
  a rename is caught from its blog's second save.
- **Input bounds on the anonymous endpoint** (`WeblogSearchRequest`): `q` is
  trimmed and cut to 255 code points (`MAX_QUERY_CODE_POINTS`, never inside
  a surrogate pair), whatever a form allowed; `page` is clamped to 0..49
  (500 hits considered, 10 a page), a non-numeric or negative one is 0
  (`page=214748365` once overflowed the offset into a 500). Every reader search input carries `maxlength="255"`
  (`ThemeChromeConsistencyTest.everySearchInputCarriesTheQueryLimit`). No
  request throttle (an owner decision for later).
- **A reader's query reaches only the searched fields** (the six above):
  `SearchOperation.SearchedFieldsOnly` reads any other "field:" a reader
  names as plain words, and the index holds no author login. ("username:a*"
  once enumerated author logins on a public page).
- **A query Lucene cannot run is the reader's error**: a regular expression
  too complex to determinize or more clauses than a search may hold is
  recorded as the query's parse error and logged at DEBUG, not ERROR.
- **A site-wide rebuild replaces every document** (`writer.deleteAll()`, not a delete by a field no document carries, which duplicated every entry).
- **Index schema v3** (`LuceneIndexManager.SCHEMA_VERSION`; v3 added document kinds, so an index at v2 is emptied and rebuilt at the next start by the path below, `LuceneIndexManagerStartupTest`), stamped as text in
  `.index-schema` in the index directory (read and written by `IndexFiles`), deleted with the index). The stamp
  certifies a **completed** build: it is written only when a full rebuild
  commits (a site with nothing to index still completes one), never when the
  empty index is created. Anything but the current version at startup, a
  missing or an unreadable stamp, empties the index and schedules the full
  rebuild, so a rebuild that failed or a JVM stopped mid-rebuild is rebuilt
  again at the next start rather than trusted empty. Searches during that
  rebuild see the empty index until its single commit. The in-use marker
  `.index-inconsistent` is a separate question (did the last run shut down
  cleanly?). `shutdown()` keeps it while any scheduled index write has not ended, so the next start rebuilds; the class comment of `LuceneIndexManager` gives the interplay.
  A rebuild skips (WARN, entry id, throwable) a post whose document cannot be
  built and commits the rest; only an index-level failure (the entry query,
  the writer) rolls it back. A post with no locale is indexed with no
  `locale` term. Fields (`IndexDocuments.entry`, names in `FieldConstants`):
  `title`, `content` (stored; the plain text a reader sees, from
  `SearchableText.of`: uncached render, tags stripped, entities decoded; a
  post that fails to render is indexed by title only), `summary`, `tags`,
  `cattext`, `blog` (name and tagline), keyword `site=1` (only when
  `DiscoveryEligibility.isEligible(entry)` at index time), `pubnum` (epoch
  millis doc value), plus the keyword fields `id`, `handle` (also a sorted
  doc value, which the site view's per-blog counts read), `locale`, `cat`.
  `summary` is decoded like `content` ("Fish &amp; chips" is not the word
  "amp"); a missing blog name or tagline is no words, never "null"; removed
  tags leave no space before closing punctuation. Analyzer `EnglishAnalyzer`
  at index and query time, one instance per manager
  (`LuceneIndexManager.getAnalyzer()`, shared by parsing, snippets,
  MoreLikeThis and the writers' `LimitTokenCountAnalyzer` wrappers, whose
  close does not close it); token limit
  `lucene.analyzer.maxTokenCount=20000`. **Keyword fields never go through
  the analyzer** (a stemmed handle matched no blog, a stop-word handle
  dropped the weblog filter). **Handles keep their case**: they are
  case-sensitive (the unique constraint and `getWeblogByHandle` compare them
  exactly, and A-Z is allowed), so two blogs may differ only by case. Every
  writer and reader of `handle` (the BLOG filter, the eligible set, the
  other-blogs exclusion, delete-by-handle in rebuild and remove,
  MoreLikeThis, the conversion re-check) goes through `IndexUtil.handleKey` /
  `handleTerm`; lowercasing the term hides a blog with a capital in its handle from every scope and duplicates its documents on each rebuild. `locale` is indexed and queried lowercased. Index
  tests on a mocked tier must stub `Weblogger.getEntryRenderer()`
  (`PassthroughRenderer.install`), or every post indexes with empty content.
- **Document kinds (schema 3)**: every document carries the keyword `kind`
  (`entry` or `page`, `FieldConstants.KIND`, indexed not stored). Every
  existing post query (find, counts, per-blog counts, "similar"/MoreLikeThis,
  the eligible set) is restricted to `kind:entry`, so post results, ranking
  and counts are unchanged. A page is indexed when it is PUBLISHED and not
  `noindex` (`IndexDocuments.isIndexable`, the one rule a save and a rebuild
  share), for blog pages and for site-space pages (which the blog listing
  leaves out; a rebuild reads them through `getSiteSpace`).
  **A page's words go in their own fields**, `pagetitle` and `pagecontent`
  (`FieldConstants.PAGE_TITLE`/`PAGE_CONTENT`), not `title`/`content`:
  Lucene's ranking statistics (idf, average length) are per field, so pages
  sharing the post fields would move post scores even behind a `kind`
  filter. `MoreLikeThis` uses `getDocCount(field)`, already per field, so it
  is unaffected. A page document mirrors the shared fields exactly (`id`,
  `handle` with its SORTED doc value): Lucene refuses a document whose field
  schema differs from the same field already in the index, and in a
  background write that refusal is only logged. No publish time, site flag,
  category or locale on a page document.
  Writes: `ReIndexPageOperation` (delete by `kind`+`id`, then add when
  indexable; the page is re-read by id on the background thread, and a
  document that cannot be built is logged with the page id and left out, as
  in a rebuild) and `RemovePageOperation`, queued from `savePage`/`removePage`
  after commit, in the background (entry removal runs in the foreground; a
  page's runs behind the lock so an after-commit callback never waits on the
  writer). `removeWeblog` takes every document of the handle, pages included,
  out. A one-weblog or site-wide rebuild restores pages with the posts.
  Reads: `IndexManager.findPages(SearchSpec, max)` returns ids only, best
  first: scope BLOG is that blog's pages, SITE the pages of the blogs the
  site search already covers plus the site space's (fails closed with the
  blog list), OTHER_BLOGS none; category, locale and window are not read.
  `SearchResultsModel.getPageHits()` shows **at most 3** (`PAGES_IN_GROUP`)
  as a "Pages" group above the posts, on the **first results page only**,
  and **not when the reader narrowed to a category**. Because indexing is
  asynchronous, each id is **re-checked on the read side** (loaded, dropped
  if missing, no longer PUBLISHED or `noindex`), as posts are in
  `convertHitsToEntryList`, so a page unpublished a moment ago never shows;
  it asks for twice the ids to backfill dropped ones. Any failure yields no
  pages and the post results still render. Page results never raise the
  site-wide "N articles" count. Rendering: `themes-and-templates.md`,
  "Search results".
- **Index Location**: configurable work directory
- **Searches never wait for writes** (`LuceneIndexManager`, with the shared
  searchers in `SharedSearchers`): searches share
  a Lucene `SearcherManager` and take no lock; index writes serialise on
  `getWriteLock()` (one `IndexWriter` per operation, opened, committed and
  closed inside it) and nothing else touches that lock. Before a write
  releases it, `refreshSearcher()` (`maybeRefreshBlocking`) makes the commit
  visible, so a search that starts after a write *returns* sees it, while a
  search during a write answers from the index as it was
  (`SearchDuringWriteTest`). Tests that
  schedule a background write must therefore wait for it, bounded (see
  `SearchIndexQueryTest.awaitTitles`), never rely on a search queueing
  behind it. A refresh that fails discards the searchers so the next search
  reopens from disk, and a search that finds its searchers closed under it
  (that discard, or `shutdown()`) reopens them rather than failing; with
  none open yet there is nothing to refresh (the
  first search opens the latest commit — the field is read under the
  monitor that lazy creation holds, so no commit slips between them). An
  index unreadable at startup is replaced by an empty one before the full
  rebuild is scheduled (as after an unclean shutdown), so searches during
  that rebuild find nothing rather than fail.
- **Reader lifecycle**: references are counted. The `SearcherManager` (held by `SharedSearchers`) owns
  one on the current reader and drops it on refresh, re-`initialize()` and
  `shutdown()`; a search takes its own with `acquireSearcher()` and must hand
  it to `releaseSearcher()` exactly once, in a `finally`. That is required,
  not tidy-up: a search reads its hits' stored fields
  (`convertHitsToEntryList`) *after* its query, so a write can retire the
  reader mid-search; closing it at the refresh would fail that search with
  `AlreadyClosedException`, and never closing it leaks every superseded reader's segment files until GC.
  `SearchOperation` is `AutoCloseable` and holds the reference until
  closed — `search()` runs it in try-with-resources, and anything else that
  runs one must close it. `SharedReaderLifecycleTest` pins the counts and
  `SearchDuringWriteTest` checks `/proc/self` for deleted index files still
  held after many write/search cycles.
