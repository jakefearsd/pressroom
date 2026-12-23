# Themes and templates

Read before changing themes, templates or render caches. Section names
resolve the old "see CLAUDE.md, <section>" pointers.

## Theme System
- **Shared themes** live under `/themes/`: `portfolio` (dark photo grid),
  `travel` (light travel guide cards) and `journal` (the default: `qj-*`
  vocabulary, light+dark, self-hosted IBM Plex — `ibm__plex-serif` joins
  the Sans/Mono webjars in `app/pom.xml`; the CSS `url()`s carry the webjar
  version, so a bump edits three stylesheets and `WebjarReferenceTest`). A theme
  with its own webfont must add `font-src 'self'` to its CSP on top of
  `CSP_STANDARD`, or the browser refuses every `@font-face`;
  `JournalThemeRenderingTest` pins the string byte-for-byte.
  `ThemeCspCoverageTest` enforces it for any theme CSS referencing
  `@font-face`, checking `/webjars/` fonts via
  `getResource("META-INF/resources/webjars/...")`, not the filesystem (Plex
  is classpath-served). Every shared theme, `frontpage` included, ships a
  `_page` template (see Themes); `journal`'s is covered for the `[contact]`
  slot and the draft-404 case.
- **`site`** (sites phase 2) is the fifth shared theme: a blog that looks like
  a small standalone website (`st-*` vocabulary, eight palettes, two of them
  dark, six typeface pairs). Its fonts are self-hosted under the same
  `font-src 'self'` (its CSP is journal's byte for byte): Plex reuses the
  webjar files exactly as `journal-custom.css` declares them; the rest are
  vendored woff2 under `themes/site/fonts/` by `bin/vendor-site-fonts.sh`
  (pinned Fontsource releases, OFL, each family's licence in
  `fonts/licenses/` and a `NOTICE.txt` entry; `SiteFontsTest`), kept under a
  budget (10 files, about 370 KB). The subsets are Latin only: a
  Cyrillic, Greek or CJK blog falls back to the pair's system fonts. See
  "The site theme" below.
- **Retired**: `basic`, `fauxcoly`, `gaurav`; `V018__retire_legacy_themes.sql`
  moves any weblog still on one to `journal` (a `'custom'` `editortheme` is
  untouched). The fixture theme (`TestUtils`, seeded IT weblog) is `journal`;
  `ThemeMatrixIT` lists `journal`/`portfolio`/`site`/`travel`. Never reintroduce a
  theme directory or a migration writing `editortheme` back to one of these ids.
- `frontpage` (the multi-weblog aggregator theme) uses the `fd-*` front-door
  design, same `font-src` addition and self-hosted Plex as `journal`;
  directory cards link to the weblog.
- **Entry titles are stored HTML-escaped; page titles raw** (CLAUDE.md, Escaping).
  `EntryFieldRules` escapes the title once at save, so emit `$entry.title` bare
  (`$utils.escapeHTML` double-encodes to `&amp;amp;`); `WeblogPage.getTitle()` is
  raw, so every page template calls `$utils.escapeHTML($model.page.title)` (or
  `#showPageTitle`), as all three themes' `page.vm` do — skipping it is stored
  XSS. `EditorJspEscapingTest` pins the remaining JSPs: every author-controlled
  EL expression, `entry.title` included, goes through `fn:escapeXml`.
- **A wrapper that escapes does not make the pojo safe**: `Weblog.getName()` is
  raw, `WeblogWrapper.getName()` escapes on read. The admin is React (it renders
  text, not markup), so the remaining JSPs are the only server-side form
  surface; `EditorJspEscapingTest` fails on any author-controlled EL expression
  (listed in its `AUTHOR_CONTROLLED`, e.g. `bean.name`) that is not wrapped in
  `fn:escapeXml`. `<spring:message arguments>` does **not** escape
  (`defaultHtmlEscape` is unset), so an argument is an injection point too.

## Themes
- A weblog runs either a **shared** theme (id from `themes/<id>/theme.xml`) or
  `WeblogTheme.CUSTOM`. Switching to custom **imports** the shared theme's
  templates as the weblog's own rows and is one-way (it stops tracking the
  shared theme). `ThemeIT` therefore works on weblogs it creates itself;
  never switch the seeded IT weblog.
- The React theme screen (`ThemeEdit.tsx`) shows its Save buttons only once
  something is proposed; pick the theme (or the radio) first.
- A theme switch reaches readers via `saveWeblog` bumping `lastModified`, not
  `CacheManager.invalidate` — see Templates on `WeblogPageCache`.
- **`themes.customtheme.allowed` (default `false`) gates only two of the
  Design tab's three items.** `themeEdit` (shared-theme selection, safe and
  reversible) is ungated; only `stylesheetEdit` and `templates` carry
  `enabledProperty="themes.customtheme.allowed"` in `editor-menu.xml`. The
  React home splits its theme button the same way.
- **It is enforced server side too** — a hidden menu entry stops nobody calling
  `POST /v1/weblogs/{handle}/themes/custom`. `SharedThemeRules.customViolation`
  checks it (the API answers `theme.customisationDisabled`); the shared-theme
  switch never has. A weblog already on a custom theme is grandfathered.
- `journal`, `travel`, `portfolio` and `frontpage` each ship a `_page` template
  (`themes/<id>/page.vm`; frontpage's is built on its `_header`/`_footer`,
  `article.fd-page.pressroom-content` with `.fd-prose`, and keeps the shared
  header's embed assets so a `[video]` still plays); a `WeblogPage` reaches it
  via the `StaticThemeTemplate` fallback, so a static page renders in the
  theme's own chrome, not the fallback template's bare `<h1>`.
  `TravelThemeRenderingTest`/`PortfolioThemeRenderingTest` pin this: a page
  carrying `[contact]` must render through the theme's header/prose classes and
  ship the audience assets in the head, with an `assertFalse` on the fallback
  `<h1>`.
- **Site pages render through the same `_page`** (the site space runs one of
  `journal`, `portfolio`, `travel`, `frontpage`). The site has no posts, so
  each `page.vm` wraps the blog-only chrome in `#if(!$model.weblog.siteSpace)`:
  the feed autodiscovery, the category nav and the search form; frontpage's
  `_header.vm` guards its autodiscovery and swaps the "Recent posts" /
  Directory tabs for the site nav (its show-in-nav pages, via
  `$url.staticPage`) plus `$url.site/pressroom-ui/siteDirectory.rol`. The header
  name is `$model.weblog.name`, which the wrapper answers with `site.name`.
  `ThemeChromeConsistencyTest` sets the guard aside before comparing a
  page.vm's header and footer with weblog.vm's; `SiteSpaceThemeRenderingTest`
  renders a site page in all four themes through the mapper and proves its
  stylesheet and `[image]` urls are served (routing.md, The site root).
- **The discovery front page is the site space's one named template besides
  its stylesheet.** Under the handle, `PageServlet.selectTemplate` answers
  the `page` context with the stylesheet's link only (`isStylesheetLink`) --
  except `discovery`, which resolves to the site theme's template of that
  name when it has one (a forked theme; declared hidden so a blog on that
  theme does not serve it by name; `rejectionReason` exempts it in the site
  space only) and else to the shared
  `WEB-INF/velocity/templates/weblog/discovery.vm`. **No bundled theme ships
  one**, so `/` is one standalone page on every install with its own inline
  stylesheet (Quiet Instrument tokens plus six blog hues, Plex from the
  webjars; base, masthead and footer shared with the site's search page:
  discovery.md, "Site search"), not the site theme's chrome. It reads
  `$discovery.frontPage` (`DiscoveryModel`, in `rendering.pageModels`) and
  carries the stable section classes `fd-discovery-headline`/`-popular`/
  `-latest`/`-blogs`/`-different`/`-all`, which `DiscoveryFrontPageRenderingTest`
  and the browser suite pin: each sits alone in its class attribute, carries no
  style, and no section nests another (the tests read a marker up to its first
  `</section>`). Restyle through the inner `fd-*` classes, never by renaming a
  marker. Titles are emitted bare, names through the wrapper, excerpts and
  taglines through `$utils.escapeHTML`, hrefs absolute and escaped. A tagline
  is plain text, never HTML (`HTMLSanitizer.toPlainText` decodes entities, so a
  stored `&lt;img ...&gt;` would come out as a live tag). Post counts go through
  `$discovery.postCount($blog)` (one COUNT per blog per render; `$blog.entryCount`
  queries on every read). A hidden `places-been` container marks where the
  places list goes. Spec: `docs/superpowers/specs/2026-11-03-front-page-redesign-design.md`.
- **The `<title>` rule, every theme.** The view first, the weblog second,
  joined by " — " (an em dash, as the admin layouts use): "Entry — Weblog",
  "Page — Weblog", "Category — Weblog", "Tagged x — Weblog", "October 2026 —
  Weblog" (date archive, from `$model.weblogDateLabel`), "Search: q — Site".
  A later page of any list or search puts its number between the two,
  "Category — Page 2 — Weblog", or first when there is no view, "Page 2 —
  Weblog": the `showTitlePage` macro, from `$model.pageNumber` (zero-based;
  key `macro.weblog.titlePage`), directly before the weblog's name.
  On a permalink or a page, a meta title set in the editor's SEO drawer is the
  WHOLE `<title>`, no weblog name appended, because the editor's search
  preview shows it alone. The shared fallback `templates/weblog/page.vm`
  follows the same rule.
- **The heading rule, every theme.** A list page (home, category, tag,
  date archive, search) is titled by the site name, an `h1`; each entry
  title in the list is an `h2`. A reading page (permalink, page, frontpage's
  `_page`) is titled by the entry or page title, an `h1`, and the site name
  becomes a `<p>` with the same class, so it looks the same and a body's
  Markdown `##` lands one level under the title. A list view (category, tag,
  date archive) says what it is in an `xx-view` caps block plus an
  `h2.xx-view-name`, and has its own empty sentence.
  `ThemeChromeConsistencyTest`/`ThemeChromeRenderingTest` pin both rules.
- **Theme copy stays English on purpose.** Chrome words that already have
  bundle keys use them (`pager.newer`/`pager.older`, `generic.edit`,
  `macro.weblog.searchbutton`, `mainPage.category`, and the frontpage
  header's `navigationBar.login`/`navigationBar.logout`/`mainPage.mainMenu`,
  shared with `bannerStatus.jsp`). The theme's own voice — empty states,
  prompts, step titles, "Tagged", "Archive", "Skip to content", "Pinned" — is
  written into the templates in English, a deliberate decision rather than a
  gap; `ThemeChromeConsistencyTest` pins the hard-coded words.
- **The line under a title in an entry list is `$entry.excerpt`, every
  theme** (`WeblogEntryWrapper#getExcerpt`): the author's Summary (editor
  drawer, API `summary`) rendered and shown as plain text (passed over when
  it is the post's own text cut off part-way with nothing to say so,
  `Excerpts.isClippedFrom`), else the search description, else the post's
  opening (`Excerpts.opening`) — the first two sentences of the writer's own
  paragraphs, a third when two come to under 100 characters, at most 300 (a
  sentence that would run past that is left out, or, while the opening is
  still under 100, cut at a word with an ellipsis), never a heading, code
  block, caption, quotation, list item or shortcode/callout output (any `div`
  with a class). It is plain text, so a template emits it as
  `$utils.escapeHTML($excerpt)`, once. journal's `qj-sum`, travel's
  `tg-card-excerpt` and portfolio's `pf-row-sum` all read it.
- **Portfolio lists in runs.** An entry with a featured image is a card in
  a justified `.pf-grid`; one without is a row (`article.pf-row`: an `h2`
  link, a mono date and category line, the excerpt) in a `.pf-list` in the
  reading measure. `_day.vm` opens a new run whenever the kind changes,
  carrying the open one across days in `$pfRun`; `weblog.vm` and
  `searchresults.vm` empty it before the pager and close the last run after,
  inside one `div.pf-entries`.
- **Pictures by default.** A save gives an entry with no featured image the
  first of its weblog's pictures in the text (`LeadImages`,
  `WeblogOwnership.firstPublicImage`; API and editor). So the travel and
  portfolio heroes print only when the text does not already show that picture
  (`$entry.featuredImageInText`), or every such post would show it twice.
  journal's list rows show the featured image in a third column
  (`.qj-entry-pictured`, `a.qj-thumb`, `aria-hidden`: the title is the link);
  on a phone it leads the row. Every list (journal rows, travel cards,
  portfolio cards and rows) shows `discovery.readingTime`, as the front page
  does.
- The search pager macro emits its own labelled `<nav class="search-pager">`
  and the hit line `p.search-hits`; a theme wraps it in a `div`, never a
  second `nav`, and styles both (`ThemePolishTest`).

## The site theme

`themes/site/`, sites phase 2 (spec `docs/superpowers/specs/2026-11-28-sites-from-pages-design.md`;
the look is the approved cards in `docs/design/site/`). Not the new-blog default, never
switched to automatically (a custom domain does not imply it), and not offered to the site
space (`GET /v1/admin/site-theme`).

- **Six settings, closed lists**, weblog columns read through `SiteSettings` (`pojos/`): palette
  (`CHALK` default, `HARBOR`, `LINEN`, `SAGE`, `PLUM`, `NEWSPRINT`, `SLATE` and `EMBER` dark),
  typeface pair (`SYSTEM` default, `STUDIO`, `EDITORIAL`, `PLEX`, `GALLERY`, `WARM`), header
  (`INLINE` default, `CENTRED`, `MINIMAL`), density (`COMFORTABLE`, `COMPACT`), images
  (`ROUNDED`, `SQUARE`) and the logo (a media id of this blog). Stored as the enum name; a
  null, blank or unknown stored value reads as the default and never fails a render. Saving
  validates every field (`WeblogSettingsRules`) and bumps `lastModified`. The settings are kept
  when the blog changes theme and ignored by every other theme (no `st-` class anywhere else:
  `SiteThemeSwitchTest`).
- **Body classes, one shared stylesheet.** `$model.weblog.siteClasses` (`SiteSettings.siteClasses()`,
  the only producer) is `st-pal-<p> st-tp-<t> st-hd-<h>` plus `st-compact` / `st-square` off the
  defaults; each template writes `<body class="st $model.weblog.siteClasses#if($model.weblog.wideLayout) st-wide#end">`.
  Every palette and pair is a class in the one static `site-custom.css`, so no author value ever
  reaches CSS (no inline style, no per-blog stylesheet).
- **Tokens.** Palette classes set the eight colour tokens (`--s-paper`, `--s-surface`, `--s-ink`,
  `--s-ink-soft`, `--s-line`, `--s-accent`, `--s-accent-ink`, `--s-band`) and `color-scheme`;
  pairs set four (`--s-font-head`, `--s-font-body`, `--s-head-weight`, `--s-head-tracking`);
  `body.st` holds the global scale (type, spacing, `--s-wrap`, `--s-measure`, radius, hero
  height, scrim, hero ink). `st-compact` and `st-square` override only their own tokens; every
  declared token is read somewhere (`SiteStylesheetTest.everyDeclaredTokenIsRead`). The values
  are the cards' (`site-palettes.html`'s tokens comment): `SiteStylesheetTest` fails on drift
  and on any palette pair below WCAG 4.5:1. `body.st` maps the tokens onto the fifteen `--pb-*`
  block properties once (soft band = `--s-band`, strong = ink on paper reversed, accent = the
  accent pair).
- **Partials.** Every page template parses `_header.vm` and `_footer.vm` (`#includeTemplate`;
  hidden, action custom). The header: the showSiteBar macro, then the wordmark (an `h1` on list
  pages, a `p` on reading pages, where the caller set `$stReading`), the follow control, the menu
  toggle and `nav.st-menu` (the owner's menu, else categories and pages, from the shared
  macros). The footer: the platform's blog search box (the showBlogSearchBox macro, so it says
  what it searches), the subscribe form (not on a post page, which has it after the post),
  the business card and the colophon, last. `ThemeChromeConsistencyTest` is partial-aware.
- **The logo or the wordmark, never both.** `PageModel.getSiteLogo` resolves the id at render:
  anything that is not, now, a public image of this blog (another blog's, a private folder's,
  deleted, a PDF) is null and the header shows the text name. A usable logo replaces the name,
  with the blog's name as its `alt` (the wrapper's name, already escaped: emit bare).
- **The menu button is CSS only**: a checkbox before its label and the nav, so sibling
  selectors open the drawer. It has no `aria-expanded` (no script sets one); the checkbox's own
  checked state is what assistive technology reads. Checkbox and label are shown and hidden
  together, so a hidden checkbox is never a focus stop (wide inline and centred headers hide
  both; the minimal header and every header at 40rem and below show both).
- **A page that opens with a hero** (both home cards): the page's `h1` stays in the outline but
  is visually hidden and the main gives up its top padding (`:has()` on `.st-page-prose >
  .pb-hero:first-child`). A page's article is the site column (`.st-wrap`) and its main runs the
  full width with `overflow-x: clip`, so a hero behind its text bleeds edge to edge
  (`calc(50% - 50vw)` margins, `--s-hero-min`, `--s-scrim`, `--s-hero-ink`) without a sideways
  scroll; in a post it stays in the column. Heroes and bands take `--s-pad-section`, so the
  density setting reaches them. On phones a hero behind keeps its text at the foot (phase 3 stacks
  heroes in a column there). A page whose text ends with a toned band has the band meet the footer;
  posts and grid cards spread across the column (`auto-fit`, where phase 3's `auto-fill` left empty
  tracks). `SiteHomeScreensIT` builds both cards' homes at 1280px and 390px, checks those facts and
  leaves screenshots in `it-selenium/target/site-screens/` to compare with the cards.
- **Stays platform.** In `SITE` mode the reader pieces print nothing, as on every theme. The favicon
  is the blog's own when it names one ("The favicon" below), else the install's.

## Templates
- **The editors' preview shells.** `PreviewServlet` with `?shell=true` serves
  the frame the editor's live preview fills (entries.md, "Live preview"): for
  an entry, the theme's `_preview` template, else the shared
  `templates/weblog/preview.vm`; with `&kind=page`, for the page editor, the
  theme's `_previewPage`, else the shared `templates/weblog/previewPage.vm` (a
  page-wide neutral column with `pressroom-preview-*` classes; frontpage and a
  custom theme get it). `site`, `journal`, `travel` and `portfolio` each ship a
  `previewPage.vm`, declared in `theme.xml` as a hidden custom template named
  `_previewPage` (`navbar` false, `text/html`); a custom theme supplies one the
  same way, and until it does its pages preview in the shared shell. A shell is
  a frame body, not a page: the theme's stylesheet, the asset macros
  (gallery grid styles, gallery, map, content, embed) and the
  showPreviewShellScript macro, around an empty `#previewArticle` (and, in a
  page shell, an empty `#previewTitle` the editor fills with the page title).
  No audience assets (a `[contact]` or `[subscribe]` form would post unsaved
  text), and no colophon, skip link or favicon (`ThemeColophonTest`'s
  `NOT_A_PAGE`; the `isPreviewShell` exemptions in `ThemeAccessibilityTest` and
  `ThemePolishTest`). Its Content-Security-Policy is its page template's, byte for byte
  (`PagePreviewShellRenderingTest.thePageShellCspMatchesThePageTemplate`). No meta
  policy carries `frame-ancestors` (browsers ignore it there and log a console error;
  `NavDropdownCspTest.noMetaPolicyCarriesFrameAncestors`): framing is governed by the
  `X-Frame-Options: SAMEORIGIN` header from `SecurityConfig`, which is why the editor can
  frame a preview and nobody else can frame a reader page.
  Links and forms in every shell are inert (the shell script cancels them).
  **A theme's page shell keeps the structural classes of its `page.vm`**: the
  opening tags from `page.vm`'s `main` to the element holding the page's text
  appear in the shell in the same order with the same classes, the title
  element empty and marked `#previewTitle`, the text element `#previewArticle`
  (`PagePreviewShellRenderingTest.eachThemedPageShellCarriesItsPageTemplatesColumn`,
  read from the sources). A change to a theme's page column changes its
  `previewPage.vm` in the same commit. The entry shell (`?shell=true` without
  `kind=page`) is pinned byte for byte, theme by theme, against
  `preview-shell-golden-<theme>.html` beside that test (inline style and script
  bodies, cache stamps and webjar versions elided). A full preview of a saved
  page (`?previewPage=<id>`, no `shell`) is not a shell: it renders the
  theme's `_page`, else `templates/weblog/page.vm` (entries.md, "Full preview
  of a saved page").
- Add/edit/remove live in `TemplatesApi` (the React Templates and Template edit
  screens call it); it resolves client ids through `WeblogOwnership` (pinned by
  `TemplatesApiTest`).
- **An existing template's action is fixed.** `TemplateEditBean` does not carry it
  (it could turn a custom template into a second WEBLOG/STYLESHEET one); the
  editor shows the action without sending it.
- A CUSTOM template gets `link = name` and is served publicly at
  `/<handle>/page/<link>` — including on a weblog running a *shared* theme,
  via `WeblogSharedTheme.getTemplateByLink`'s fallback to the weblog's own
  templates. `TemplateIT` asserts that end to end.
- **`weblog.lastModified` only moves forward.** Every bump goes through
  `Weblog.touchLastModified()` (`saveWeblog`, the business-profile touch):
  now, or 1 ms past the stored value when the clock has not moved past it.
  Two saves in one millisecond would stamp the same value and a sitemap cached
  between them would be served after the second (the column is
  `timestamp(3)`, so the 1 ms step survives storage; `WeblogLastModifiedTest`).
  Never `setLastModified(new Date())` directly. Not covered: two concurrent
  transactions that both read the same old stamp in the same millisecond still
  write equal values.
- **Render-cache expiry.** `saveTemplate`/`removeTemplate` bump
  `weblog.lastModified`, the only thing that expires a rendered page:
  `WeblogPageCache` and `WeblogFeedCache` both pass
  `constructCache(null, ...)`, register no CacheHandler, and are never reached
  by `CacheManager.invalidate(...)` — they expire only lazily against
  `weblog.lastModified`. `SiteWideCache` is the sole eager render cache: it
  registers itself (`constructCache(this, ...)`) and `CacheManager` drops it
  wholesale. `RenderCacheHandlerRegistrationTest` pins the split. The two lazy
  caches share `LazyExpiringRenderCache` (config read, backing `Cache`,
  `get`/`put`/`remove`/`clear`); each subclass keeps its `CACHE_ID`, singleton
  and `generateKey`. `SiteWideCache` is deliberately outside that hierarchy —
  its `get` takes no timestamp, having no per-weblog expiry. A disabled
  render cache holds `util.cache.NoOpCache` (never registered with
  `CacheManager`, so absent from the stats page) in place of its store, so the
  per-call "enabled?" guards are gone; `SiteWideCache` keeps one guard, so a
  disabled cache's invalidation version never moves.
- **A rendering is cached against what it read, never when it was stored.**
  The servlets take `RenderCache.basis(weblog)` before rendering (the
  weblog's `lastModified` as read, floored at the server start, and the
  discovery generation, compared separately; site-wide: the cache's
  invalidation version, which every clear moves) and pass it to `put`; `get`
  serves an entry only while its basis is still current. (Stamping at the put
  let a render that missed before an author's save and was stored after it
  pass as fresh, and a site-wide render outlive the eager clear it straddled.)
  `RenderCacheTest` drives each interleaving. `CacheManager.clear()` empties
  the backing caches without moving the site-wide version.
- **One skeleton serves the page and the feed.** `CachedRenderServlet` fixes
  the order: pick the cache by the site-wide flag; read `lastModified` and the
  basis; 304 plus `Last-Modified` where `conditionalGetApplies` (a signed-in
  page reader gets neither); `beforeKey` (the feed's Atom content type, the
  page's `resolveFrontDoor`); key; `afterKey` (the page's dev theme reload);
  the cache read where `cacheReadable`; `renderMiss` (null means the response
  is already answered, nothing is stored); the put where `cacheWritable`. The
  order is behaviour: a hook that needs a different place in it belongs in the
  subclass, not behind a flag.
- **A cache key holds every input the render reads.** Keys are built by hand
  from the parsed request, so a parameter that changes the output and is
  missing from the key lets an anonymous request cache one render over
  another. Key tests: `WeblogPageCacheTest`/`WeblogFeedCacheTest`/
  `SiteWideCacheTest`. A named page with `?entry=x` keys on
  `/entry/x/page/<name>` (not the permalink's key), and a feed's `?page=N`
  (N > 0) is part of its key. A new render-read request parameter goes into
  `generateKey` in all three.
- **`?skipCache` is an author's, nobody else's.** `PageServlet` skips the
  cache read for it only when the signed-in user may edit the weblog
  (`WeblogEditors.userMayEdit`: global `login` plus EDIT_DRAFT); the fresh
  render still repopulates the entry, under the author's own key. From any
  other reader it is ignored (else anyone could force a full render that
  overwrote the shared entry). Nothing in the product sends it; the
  `skipCache` request ATTRIBUTE (POSTs, `RenderingTestSupport`) is unaffected
  and skips both read and write.
- **A Global Config save expires nothing by itself**, so a setting that
  reaches rendered pages must touch weblogs. The footer's privacy link is
  built from `site.privacy.page` (a `PageReference`: `slug` is a site page,
  `handle/slug` a blog's) and `site.absoluteurl`, and the front door is
  `site.frontpage.weblog.handle` / `site.frontpage.page`: when any of the four
  changes, `SiteSettingsEffects` (from `PATCH /v1/admin/config`) saves every
  weblog and the site space via `touchLastModified()` and calls
  `CacheManager.invalidate(weblog)` for each (that clears `SiteWideCache`,
  which serves the aggregated front page and ignores `lastModified`). Accepted
  side effects: every blog's `Last-Modified` and sitemap `lastmod` move
  forward and each misses one conditional GET. The copyright year is baked
  into cached pages, so for up to an hour after New Year they show the old year.
- **A deploy is a change too.** `Last-Modified` (and the 304 check) for a
  weblog's pages, feeds and stylesheet is `weblog.lastModified` or this
  server's start, whichever is later (`ServingSince`,
  `RenderCaches.lastModifiedOf`); dated by the weblog alone, a reader who had
  the page before a deploy got 304 and kept the old markup.
  `$model.weblog.stylesheet` carries `?v=<that time in seconds>`: Cloudflare
  adds `max-age=14400` to a `.css` sent without `Cache-Control`, so a fixed
  address kept the old rules for four hours. `v` is a custom param, so part of
  the page-cache key; old values expire with the stamp they carried.
- **Remembered lookups ride the same stamp.** Every render asks
  `getTemplateByAction` for the stylesheet override (a custom theme for its
  templates too) and `getPublishedPages` for the nav; both change only when an
  author saves. Both managers hold each weblog's answer as **ids** in a
  `WeblogStampedCache` stamped with `weblog.lastModified` and resolve them with
  `em.find` in the caller's own EntityManager (no entity outlives its unit of
  work). Two rules keep it right. Every change to a template's action/weblog
  or a page's status/order/existence must move the stamp (`saveTemplate`,
  `removeTemplate`, `savePage`, `removePage`, `saveWeblog` do;
  `WeblogLookupCacheTest` pins each path, theme switch included). And a unit
  of work with `JPAPersistenceStrategy.hasUncommittedWork()` (an open
  transaction, or a failed commit not yet released) neither reads nor fills:
  `importTheme` saves a template then looks templates up in the same
  transaction, and its no-flush queries cannot see the new row while the
  weblog already carries the stamp about to commit. A remembered id that no
  longer resolves, a template whose action or weblog changed, or a page no
  longer published, is a miss (a bulk JPQL statement such as `removePages`
  changes rows without moving the stamp; it also drops the slot after its
  commit, but a reader can land between the two). The stale-id tests in
  `WeblogLookupCacheTest` reach each check with the slot still in place. A
  deleted weblog's slots are dropped after its commit.
- **Entry HTML cache.** `EntryRenderer`'s `cached*` methods -- what
  `WeblogEntryWrapper` calls on every live render -- keep each published
  entry's text, summary and display content in `EntryHtmlCache`
  (`cache.entryhtml.*`: 16 MB total, one slot at most 1/16 of it, one hour;
  reads take no lock -- a cache-wide monitor convoyed every render under load
  -- and eviction is approximate LRU by one `tryLock` holder), so a page-cache
  miss does not re-run shortcodes + Markdown + sanitizer per entry on a list
  page. The slot also keeps what lists read out of the text (`cachedOpening`,
  `cachedPlainText`: excerpt and reading time), only while it holds that text.
  A slot is keyed by entry id, sanitizer on/off, the weblog's absolute url
  (site url, captured address, custom domain) and the relative context url, and
  is valid only while the entry's text and summary (by value), `updateTime` and
  its weblog's `lastModified` all match. Not kept: drafts (their saves do not
  bump `lastModified`), a weblog with no stamp, any render while an entry
  plugin is registered, and a render whose shortcodes read another weblog's
  data or failed a lookup (`ShortcodeReads`, content-features.md, Shortcodes).
  **Previews never touch it**: the plain `transformedText`/`displayContent`
  methods (editor and API preview, newsletter) and a wrapper built with
  `PreviewURLStrategy` (the preview servlet) always render. **Only the
  weblog's own editors preview it** (`WeblogEditors.requesterMayEdit`, shared
  with private media): `PreviewServlet` sits outside
  `PressroomHandlerInterceptor` and the authoring path admits any editor of any
  weblog, so without that check an editor of one blog could read another's
  drafts. `CacheManager` does not reach it, by design; a change that reaches
  entry output without moving `lastModified` is a stale-content bug for the
  page cache and this one alike (rendition regeneration was one; it now
  bumps). Off in `pressroom-boot-dev.properties` with the other render caches.
- **A Velocity resource loader that cannot report modification may not be
  cached; the two settings only ever change together.** With `cache=true`
  Velocity reuses a parse tree whenever `isSourceModified` says "not stale",
  so a loader answering a constant `false` pins every template for the life of
  the JVM — edits do nothing until a restart, with no error.
  `ThemeResourceLoader` reports the theme's real disk timestamp (`0` →
  "modified" when it cannot tell) and is cached. `PressroomResourceLoader`
  serves CUSTOM templates from database rows with no timestamp and answers a
  constant `false`, so `resource.loader.pressroom.cache` must stay `false`
  until it reports a real timestamp. `LoaderCachingContractTest` probes every
  *cached* loader with a maximally stale resource and fails if one answers
  "unmodified"; loaders that need a collaborator to answer (`webapp`, which
  asks the `ServletContext` for a real file) are named there with a reason,
  the `QualityGatePomTest` convention.
- **Velocity is lenient, so deleting a Java member is a live hazard.**
  `velocity.properties` sets no `runtime.references.strict` and turns off
  `runtime.log.invalid.reference`: a reference to a deleted field or getter
  neither throws nor logs — it prints as literal text (e.g.
  `$entry.commentCount`) into the page. Any deletion of a Java member a `.vm`
  can reach (pojo, wrapper, model) must `grep` `app/src/main/webapp/themes`
  and `app/src/main/webapp/WEB-INF/velocity` for it before being called done.
- **A zero-argument macro name written bare inside a comment is INVOKED, not
  printed.** `#name` with no parentheses is a valid velocimacro call when
  `name` takes no arguments, inside a `//` JavaScript comment or a `/* */` CSS
  one alike. Write "the showX macro" in a comment, never `#showX` —
  `ThemeStylesheetTest` scans every theme stylesheet for the bare form and
  fails the build.
- **Pinned rows and listing order.** The home listing's `getEntries()`
  excludes the blog's pinned posts; `$pager.pinnedEntries` holds them (absent
  on the search-results pager, so treat null as empty). The
  showWeblogEntriesPager macro renders them first with `$pinnedRows` true
  (reset to false after). A custom template that iterates `getEntries()`
  itself must render `pinnedEntries` too, and its empty state must test both
  (`PinnedRowsRenderingTest`, "only post is pinned"). In an oldest-first blog
  `nextLink` still means the forward position but leads to NEWER posts: label
  the page links from `$model.weblog.oldestFirst` (never the raw
  `entryOrder` string), as the three article themes do.
- **Page width (the blog setting, `weblog.page_width`, V053).** STANDARD or
  WIDE; WIDE is the default (V054 moved every existing blog to it), and an
  unknown stored value reads as WIDE. The wrapper answers
  `$model.weblog.wideLayout`. Every theme template opens its body as
  `<body class="qj#if($model.weblog.wideLayout) qj-wide#end">` (pf/tg/fd
  likewise; `PageWidthRenderingTest` scans every `.vm`, so a new page template
  must copy it). Each stylesheet keeps its column widths as tokens on `:root`
  (`--qj-page`/`--qj-entry`/`--qj-measure`, `--pf-measure`, `--tg-page`/
  `--tg-entry`/`--tg-measure`, `--fd-page`/`--fd-measure`) and one
  `body.<p>.<p>-wide` rule widens them. **A column width is always a token**,
  never a literal, or the wide layout skips it. A blog with a customised
  stylesheet keeps its copy's literal widths, so WIDE does nothing there until
  the copy gains the tokens (the setting's help text says so). Images are
  unaffected: `[image]` already asks for `100vw`.

## Site chrome (a blog with a custom domain renders without the platform)

Sites phase 1 (`docs/superpowers/specs/`, standalone sites): a blog with a
custom domain is a **site**, and every page of it, previews included, carries
none of the platform's pieces. The mode is the weblog's, never the request's
(`Weblog.hasSiteChrome()`, `$weblog.siteChrome` in templates; the site space
is never a site), so one cached page serves both hosts, and setting or
clearing the domain flips the next render (the settings save bumps
`lastModified`).

- **Gone on a site**: the site bar; account and sign-in links (the
  showAccountLinks, showYouMenu, showGoogleSignIn and showSignInReturnScript
  macros, and the sign-in assets of showGoogleSignInAssets); follow, save,
  reader rows and the reader script or stub; More from the site and Places
  you've been (recorder, list, nudge); the colophon's account links, version
  and release date (copyright and privacy stay); the comment form, its slot,
  sign-in text and the comment block of the showAudienceAssets script
  (approved comments stay, read only; no section when none is approved); the
  owner's Edit link in the article themes' `_day.vm`; the custom-theme
  showPageMenu, showAuthorMenu and showAdminMenu macros. Frontpage: the brand,
  hero and title name the blog (its tagline, not the site description), the
  top bar has no account block, the tabs no Directory, the home and posts
  views list the blog's own posts (no "Latest across the site", no blog
  grid), its pager steps follow the blog's order (`oldestFirst` swaps the
  labels, as journal's do; the platform front door's site-wide pager is
  always newest first), and `directory.vm` renders the theme's Weblog
  template instead of the directory. Nearby, search and the breadcrumb are
  the Java models' (`FurtherReading`, `SearchResultsModel`,
  `UtilitiesModel`).
- **Named as itself on a site**: `og:site_name` is the blog's name (already
  escaped by `WeblogWrapper`: emitted bare) where the platform names the
  install, and the home page's search box says "Search {blog}"
  (`showBlogSearchBox` asks `$weblog.mayShowOtherBlogs`, false on a site).
  The privacy link stays ("The colophon (footer)" below).
- **Each piece guards itself.** A macro that takes the weblog asks
  `$weblog.siteChrome`; one that takes none asks `$model.weblog.siteChrome`
  (null there reads as "not a site", so a stub context still renders). No
  theme call site changes, so a forked theme that calls the macros inherits
  the behaviour.
- **A new platform piece** (anything that links the main address, another
  blog, sign-in or account state, or the admin) guards on `siteChrome` and
  adds its marker to `SiteChromeFixture.PLATFORM_MARKERS`.
  `SitePlatformPiecesSweepTest` fails the build on any template reference
  outside the blog that its allow-list does not name, with a reason;
  `SiteChromeRenderingTest` renders every page type of every theme as a site
  and as a platform blog.

### The favicon (per-site favicon)

Every blog head calls the showFavicon macro (`WEB-INF/velocity/weblog.vm`) instead of writing the
tag: 18 heads (the `weblog`, `page`, `permalink` and `searchresults` templates of journal, portfolio,
travel and site, frontpage's `_header.vm`, and the shared fallback `templates/weblog/page.vm`). The
macro asks `PageModel.getFavicon($model.weblog)`, which re-checks `Weblog.faviconId` with
`WeblogOwnership.publicImage` on every render (deleted, private, foreign or non-image gives null; a
failed lookup too). A usable file renders `<link href="<media permalink>" rel="icon" type="<its
content type>" />` (the `type` attribute only for png, svg, x-icon, vnd.microsoft.icon, gif,
jpeg, webp or avif; any other stored type omits it); anything else renders the platform tag, the
same tag as before (`$url.absoluteSite/favicon.svg`, `image/svg+xml`). The permalink is the blog's own media address, so
on a custom domain the favicon comes from the domain and not the platform. The mode comes from the
weblog row, never the request (the per-handle cache rule), and saving the setting bumps
`lastModified`. The discovery page and the site search have no blog in scope and keep the literal
platform tag; `SitePlatformPiecesSweepTest` allows `favicon.svg` only in the macro and those two.
`FaviconHeadRenderingTest` holds all of it. Write "the showFavicon macro" in comments, never the bare
directive: a zero-argument-looking call in a comment is invoked.

## The colophon (footer)

- Every blog page ends with the showColophon macro (`weblog.vm`), called as
  the LAST thing inside each theme's `<footer>` (after search, subscribe and
  the business card): `#showColophon($model.weblog)`. It renders the
  `Colophon` record from `$config.getColophon($model.weblog)` -- the same
  record `tiles/footer.jsp` renders -- with classes `colophon`,
  `colophon-copyright`, `colophon-meta`, `colophon-privacy`,
  `colophon-version`, `colophon-released`. Frontpage has no per-template
  footer: its `_footer.vm` carries the call and `weblog/page/directory`
  `#includeTemplate` it.
- **The privacy link is resolved per call, in order** (`Colophon.of`): (1) the
  blog's chosen page (`weblog.privacyPageId`, set on the settings screen, API
  field `privacyPage`) when that page exists, belongs to this blog and is
  PUBLISHED, through `urls.getWeblogStaticPageURL(blog, page, true)` (so on a
  custom-domain blog it is that blog's own address); (2) else the install's
  `site.privacy.page`, an absolute main-address URL; (3) else no
  `colophon-privacy`. Nothing writes the setting: unlike the front door, a
  draft or trashed page does not clear `privacyPageId`, the footer just falls
  back while the page is away and the link returns with it (only removing the
  page clears it, `PrivacyPageInvariantTest`). A change to the setting or to
  the page bumps `weblog.lastModified`; a change to the install's
  `site.privacy.page` still reaches a blog's cached pages only through
  `SiteSettingsEffects`. Tests: `ColophonPrivacyTest`, `PrivacyLinkRenderingTest`.
- **Escaping**: every `Colophon` string is raw (the blog name is stored with
  markup stripped but `&` intact), so the macro escapes each once with
  `$utils.escapeHTML`. `$text.get` does not escape and `MessageFormat` does
  not re-parse arguments, so escape before passing; the year goes in as the
  string `"$colophonFacts.copyrightYear"` or it prints as `2,026`. Readers
  see `Pressroom <version>` only -- never the revision.
- **A new page template needs the call.** `ThemeColophonTest` reads each
  `themes/*/theme.xml`, and every `text/html` template not named in its
  `NOT_A_PAGE` set (day partial, preview shell, frontpage partials) must call
  the macro directly or `#includeTemplate` a partial that does. It evaluates
  the real macro with a stub `$config` for the omission rules, and
  `ThemeColophonRenderingTest` renders the three blog themes end to end.
- Styling is per theme (`body.qj/tg/pf/fd .colophon`), small and muted from
  that theme's own tokens.
- **With reader sign-in on** the colophon's Sign in gets the class
  `colophon-sign-in`, links to `login.rol` (not `$url.login`, which drops a
  return) and carries the page's return path; it is then the authors' way in,
  the header's being the provider's button. Under Places you've been a
  signed-out reader gets the provider's button (the showPlacesNudge macro).
  The shared button, its rules and its JS twin are the showGoogleSignIn and
  showGoogleSignInAssets macros (`docs/dev/sso.md`); a forked theme gets the
  rules from `showContentAssets`.
- **The colophon opens with "more from the site" and the places recording**
  (the showMoreFromSite and showPlacesYouveBeen macros), so a forked theme
  that still calls the colophon inherits both. The block,
  `aside.more-from-site` (`-title`, `-posts`, `-post`, `-blog`, `-home`),
  holds three of `$discovery.moreFromSite($weblog)`, a hidden
  `nav.places-been[data-places]` and a link to `$discovery.homeUrl`; it
  renders nothing on the site space, on an opted-out blog, or with no other
  eligible blog. Every non-site-space page carries `<span hidden
  data-places-record data-handle data-name data-url>` (opt-out does not stop
  it) and the inline script, which keeps the current blog and the last five
  others in `localStorage["pressroom.places"]` and fills every `[data-places]`
  with `textContent`/`href` only. Both macros guard on `$discovery`, which is
  in `rendering.pageModels` and `rendering.searchModels` but deliberately not
  `previewModels` (preview links, and an author's preview is not a visit),
  so a preview renders neither and records `$discovery` as an expected
  unresolved reference. The script may contain no `$` or `#`: Velocity reads
  them (`MoreFromSiteRenderingTest` checks it reaches the page verbatim).

## Post byline (author, date, "Updated")

Spec `docs/superpowers/specs/2026-11-12-patch-0-9-1-design.md`, section C;
`EntryMetaRenderingTest`. In journal, travel and portfolio a post page names
the author and the publication date between the title and the text, once each.

- **Each theme prints its own date and lays out its own line**; the shared
  pieces are two macros in `weblog.vm`. The showEntryAuthor macro emits
  `span.entry-author` ("By <display name>", `entryMeta.by`); the
  showEntryUpdated macro emits `time.entry-updated` ("Updated <date>",
  `entryMeta.updated`, `datetime` = the calendar day). Both take an optional
  separator that is printed only when the piece is, so a mark never stands
  alone.
- **"Updated" shows only when the post was last saved on a later calendar day
  than it was published, in the blog's time zone**:
  `$utils.updatedOnLaterDay` -> `DateUtil.isLaterCalendarDay` (pure, unit
  tested). `saveWeblogEntry` restamps `updateTime` on every save, so any
  save on a later day counts, whatever changed; a same-day fix shows nothing.
- Portfolio's date sits in `.pf-entry-byline` under the title; the closing
  `.pf-entry-meta` line holds the category and the edit link.
- List pages and static pages call neither macro.

## After the article (share, Nearby, Keep reading)

Spec `docs/superpowers/specs/2026-11-11-post-page-discovery-design.md`.

- Each article theme's `permalink.vm` calls the showAfterEntry macro
  (`weblog.vm`) between the entries pager and the comments macro:
  `nav.entry-share`, then `section.entry-more.entry-nearby`, then
  `section.entry-more.entry-related`. Preview and static pages do not call
  it. `AfterEntryRenderingTest` pins the class names and renders all three
  themes.
- **The share row is per blog** (`Weblog.shareRowEnabled`, V046, default on):
  off, the macro emits no `nav.entry-share` and none of its style or script;
  the lists and their style are untouched.
- **The picks** are `$model.furtherReading` (`FurtherReading`, built once per
  render): the blog's newest 200 published posts are the candidates
  (one query) and `WeblogEntryManager.getSharedTagCounts` gives the tag
  overlap (one grouped query), so the cost does not grow with the blog.
  `RelatedPicker` is pure: Nearby is the nearest 3 posts with coordinates
  within 80 km (miles for a blog whose locale country is US, GB, LR or MM);
  Keep reading is picked by content first: `IndexManager.moreLikeThis`
  (Lucene `MoreLikeThis` over the post's stored title and rendered text and
  its own tag names, same blog, published, not future, never itself; one
  index query per render) gives ids, resolved against the 200 candidates
  (an id outside them is dropped) minus anything under Nearby, first 3.
  Whatever is short is filled by the older rule, 2 points per shared tag + 3
  for the same category, newest first among equals, so the newest posts fill
  the list on an untagged blog and when search is off or fails (logged WARN).
  The index's picks are as fresh as the index and the rendered page (see
  Freshness): a post edited to a new subject is re-picked at the next render
  after the reindex.
- **Nearby fills from other blogs** (spec `2026-11-12-patch-0-9-1-design.md`).
  The blog's own posts come first; only when they leave one of the 3 places
  empty, and the post has coordinates, one more query runs:
  `WeblogEntryManager.getPublishedEntriesInBox`, bounded by `GeoBox.around`
  (the box holding 80 km, antimeridian and poles included) and 50 rows, newest
  first. `DiscoveryEligibility` (discovery.md, "Eligibility") decides, the
  picker measures and sorts. A blog with "more from the site" off asks no other
  blog. An other-blog item (`NearbyEntry.otherBlog`) links the post's absolute
  permalink, never `$url.entry` (this blog's address), and its meta line ends
  with `span.entry-more-blog`, the blog's name printed bare (`WeblogWrapper`
  escapes it). Keep reading stays same-blog. Only the 50 newest located posts
  in the box are looked at: in a region with more, an older, nearer post of
  another blog can be missed.
- **Posts of related blogs** (spec `2026-12-17-related-blogs-design.md`):
  `$model.furtherReading.relatedBlogs`, at most 2, are the first stored picks
  of `RelatedPostsManager.picksFor` that are not under Nearby (the manager has
  re-checked eligibility, the blog's listing and `mayShowOtherBlogs`). The macro
  prints `section.entry-more.entry-related-blogs` ("From related blogs") after
  Keep reading and only when there is one: an other-blog Nearby item without
  the distance, links with `data-umami-event="related-blog"`. It adds no style
  rule; it shares `.entry-more`. A failure reading picks is a WARN and an empty
  list, never a failed page. Pages expire as for Nearby: the discovery
  generation after a match, `weblog.lastModified` when the list is saved.
  How the picks are made and stored: discovery.md, "Related blogs".
- **The blog line and the subscribe form** (site-search spec, section 5).
  `showBlogLine($model.weblog)` (`weblog.vm`) prints `p.blog-line` under the
  title and byline: "From <blog> · 42 articles · latest 9 Nov 2026 ·
  Subscribe". It is called from each article theme's `_day.vm` (permalink
  branch), not `permalink.vm`, because the title block lives there; the
  preview shares `_day.vm`, so `PreviewPageModel.getBlogStanding()` is empty
  and the macro prints nothing. `$model.blogStanding` (`BlogStanding`, built
  once per render) is one query, `WeblogEntryManager.getBlogStanding(weblog,
  now)`: PUBLISHED posts whose pubTime has come, and the newest pubTime
  (`getEntryCount(Weblog)` is not used: it counts every PUBLISHED row, a post
  due within the next minute included). Under two posts the line is omitted.
  The date is absolute (`d MMM yyyy`, the blog's locale and zone) because the
  page is cached; count and date are as old as the last change to the blog.
  "Subscribe" links to `div#subscribe.entry-subscribe`, which the
  showAfterEntry macro prints after Keep reading (whatever else is present)
  when `weblog.subscribeFormShown`, with the prompt "New articles from
  {blog}". The post page's footer does not call the form (every other page
  keeps it); `ThemeChromeConsistencyTest` expects permalink's footer to be the
  home footer minus the form. The form's script (`showAudienceAssets`) fills
  every `.subscribe-form-slot` on load, so the slot may sit anywhere.
- **Freshness** is the page cache's: a post page re-renders when
  `weblog.lastModified` moves or the discovery generation does, so a new post
  appears under its neighbours without any invalidation of its own. Another
  blog's new post reaches Nearby with the next discovery generation.
- **Styling is in the macro**, not in a theme stylesheet: one `<style>` built
  on `currentColor` and `color-mix`, selectors doubled (`.entry-more
  .entry-more-label`) to sit above a theme's `main h2`. A forked theme that
  does not call the macro shows nothing; one that does needs no rule. No `#`
  and no `$` in the style or script: Velocity reads them.
- **Sharing rules** are in `docs/design/design-system.md`, "Sharing". Share
  links are built with `$utils.encodeComponent` (space as `%20`, which
  `mailto:` needs) from the unescaped title.
- **The post hero loads eagerly** in travel and portfolio (`_day.vm` passes
  the image macro's `$eager`); journal's post page has no hero. Card and
  list pictures stay lazy.

## Blog root, post listing and the nav (front door)

- **`$url.home` is the blog (its root), `$url.posts` the post listing**: with
  a front door the root renders the page and the listing is at `/posts`
  (routing.md, "A blog's front door"); without one they are the same string.
  The category "All" link (both branches in `weblog.vm`) and frontpage's
  `_header.vm` "Recent posts" use `$url.posts`, as do the pagers
  (`getHomeLink`, next, prev: the collection URL). The theme masthead and
  site-name links (`$url.home`) deliberately stay on the root, as do the Atom
  feed's alternate link and the search "Main" link. `URLModel.home(int)`
  (paging) and `getPosts()` are the listing; `home(String locale)` is the
  root in that locale. A new `$url.home` use means deciding which one it is.
- **The "Posts" nav link**: with a front door the category list's leading item
  (`showWeblogCategoryLinksList`) reads `weblog.nav.posts` ("Posts") in place
  of `generic.all` ("All"); it links `$url.posts`. `showPageLinks` adds no
  second "Posts" item (both would link `/posts`). A template with no category
  list links `$url.posts` itself: the fallback `templates/weblog/page.vm` and
  `showPageMenu` do. The front page is not a nav item
  (`PageModel.getNavPages` leaves it out): the blog's name links the root it
  is served at. Pages are listed by `navOrder`.
- **A saved menu replaces the page-flag nav in every bundled theme** (checked
  per theme; the admin's "Show in navigation" checkbox hides for a weblog
  whose menu has an item, so there is no `FLAG_NAV_THEMES` list). `site`,
  `journal`, `travel` and `portfolio` draw their nav through
  `showPageLinks`, which emits the menu's items when `$model.getMenu` is not
  empty and the `showInNav` pages otherwise (as does the custom-theme
  `showPageMenu`); `frontpage`'s `_header.vm` prints the menu's items in place
  of its tabs. Where the flag still reads with a menu set it is not a blog's
  nav: the site space (which has no menu) and `frontpage`'s site footer
  (`showSiteFooter`, site pages only). The Pages list orders by row, and the
  admin shows no nav-order number; the API still reads and writes `navOrder`
  and `showInNav`.
- **Every link to a front page is the blog root**: `$url.staticPage` takes
  the page (`WeblogPage`) or its wrapper (`WeblogPageWrapper`, e.g.
  `$strandNav.strand`), never `.slug`, wherever a template links a page it
  holds: the nav, the strand bar, the "All parts" step. Velocity picks the
  overload by runtime type, so a new wrapper-like argument needs its own
  overload or the link prints as text. Outside templates the same rule is
  `PageReference.absoluteUrl` (the privacy link), through
  `URLStrategy.getWeblogStaticPageURL(Weblog, WeblogPage, boolean)`. The
  slug address keeps rendering the page, canonical at the root.
- **The owner's menu replaces the nav, with no theme change.** When a blog
  has `weblog_menu_item` rows, `PageModel.getMenu(WeblogWrapper)` returns
  `MenuLink`s (label, href, current, external; JavaBean getters, since
  Velocity does not see record accessors) and the `showPageLinks` macro emits
  them as `li.page-nav-item.menu-item` while `showWeblogCategoryLinksList`
  emits nothing; with no rows both are exactly the nav above
  (`NavGoldenCharacterisationTest` pins it, byte for byte). Resolved at
  render: a page item needs the page in `getPublishedPages` (the remembered
  list, so a draft, trashed or deleted page is dropped), a category item needs
  the category in `weblog.weblogCategories`, a URL item needs a label and an
  http, https or mailto address (`rel="noopener"`); an item that resolves to
  nothing is skipped. Posts links the collection URL (`/posts` with a front
  door, else the root), a page that is the front page links the root, a
  label override beats the page title or category name. Label and href are
  escaped at emission. Nothing is remembered between renders: a menu save
  goes through `saveWeblog`, which moves `lastModified`, so cached pages
  expire as for any other save. The frontpage theme draws its own tabs
  (`fd-tabs`, no macro): with rows its `_header.vm` emits exactly the menu's
  items (`a.menu-item`, the same `getMenu` links, escaped, with
  `aria-current` and `rel="noopener"`) in place of "Recent posts" and
  "Directory", in both chrome modes; with none its tabs are unchanged (the
  golden). The fallback `templates/weblog/page.vm` drops its own Posts link
  when the blog has rows, so its nav is exactly the menu too. The menu
  comment in `_header.vm` sits at column 0 on purpose: an indented `##` line
  comment leaves its indent in the output, which the byte-for-byte golden
  would catch.
- **Dropdowns (sites phase 6).** `PageModel.getNavPages` lists top-level
  pages only; `getNavChildren(WeblogWrapper, WeblogPage)` gives a nav page's
  published, show-in-nav children in nav order (never the front page; read
  from the remembered `getPublishedPages` list, no query per item, so a draft
  or trashed parent's children are in no nav). A menu PAGE row with
  `showChildren` gets `MenuLink.getChildren()` from the same rule, and
  `isCurrentSection()` when a child is served (`aria-current="page"` stays on
  the exact page). The showPageLinks macro emits a parent with children as
  `li.page-nav-item[.menu-item].has-sub` (`.current-section` for a menu item
  whose child is served) holding its link, then the showNavSubOpen macro's
  `details.nav-sub[name=nav-sub]` (a summary of `span.nav-sub-caret` and
  `span.nav-sub-label`, "Pages under X" from `weblog.nav.subpagesOf` with the
  argument escaped, then a `ul`), closed
  by the showNavSubClose macro; never `open`. The fallback nav's
  items carry no `menu-item` class, as before. Frontpage's tabs (the site space's
  tabs and its menu rows alike) wrap a parent with children in
  `div.fd-tab-group`, inline-flex (a span may not hold a `details`), around the
  same details. A dropdown with no visible children
  is the plain item, so a blog with no parents renders byte for byte as before
  (`NavGoldenCharacterisationTest`). Each theme's stylesheet ends with the
  dropdown block (absolute panel under its item; at <=560px, and in the site
  theme's drawer, inline under the item with the caret at the row's end;
  `NavDropdownStylesheetTest` pins the selectors and the site drawer rules).
  `.st-menu ul`/`a` rules reach the nested list too, so the site block
  restates them for `.nav-sub > ul`.
  - **Looked at, at 1280px and 390px, in every theme** (`NavDropdownScreensIT`, screenshots in
    `it-selenium/target/nav-screens/`): it asserts the layout facts the string tests cannot (nothing of
    the nav or the crumbs off the side, the caret a 24px target beside its link and at the end of its
    row at phone width, every child link on screen, uncovered and on an opaque panel, the crumbs above
    the title). Its first run found four things, each now pinned by `NavDropdownStylesheetTest`: the
    caret was a 15 by 12px target (now `min-width`/`min-height: 24px`, centred, the item
    `align-items: center`); portfolio's `ul.rCategory li { display: inline }` outranked the item rule,
    so the caret wrapped under its link (the item rule names `ul.rCategory li.has-sub` too); the site
    theme's inline header puts its nav at the right edge, where a panel opening rightwards scrolled the
    page sideways (`body.st-hd-inline` opens it leftwards, `right: 0`); and at <=560px a nav whose
    lists are shrink-wrapped flex items (journal, travel) left the caret mid-row, as did frontpage's
    unwrapped tabs (the list holding a dropdown takes the row; the tabs wrap). A reader's keyboard
    walk (Tab to the link, Tab to the summary, Enter, Tab to the first child, Enter) is
    `NavDropdownIT`, in journal and the site theme's minimal-header drawer at both widths.
  - **One script: Escape and an outside click close an open dropdown.** A `details` element does
    neither by itself, so the showNavSubScript macro emits one small inline script (Escape closes it
    and returns focus to its summary; a click outside closes it). The showPageLinks macro calls it after
    its items when it drew a dropdown (a `script` is allowed inside a `ul`), frontpage's tabs before
    `</nav>` likewise, so a nav without a dropdown carries none and the goldens hold. Listeners on the
    document, so it needs no element to exist yet; a second copy returns at once. Inline is what the
    themes' `script-src 'self' 'unsafe-inline'` already allows; it makes no request and names no URL, so
    it assumes no context path (`NavDropdownCspTest`). It holds no `$` or `#`: the rendering tests read
    either inside a nav as a leaked Velocity reference. Without it the dropdown still works from the
    summary.
- **Canonical and SEO** follow the strategy (`PageModel.getCanonicalUrl`):
  listing canonical = the collection URL, front page canonical = the root.

## Strands (parts list and strand bar)

What a strand looks like to a reader (model: `docs/dev/entries.md`,
"Strands"). Two macros in `weblog.vm`, called by every theme with a page
template (journal, portfolio, travel):
- **The showStrandParts macro**, `showStrandParts($model.page)`, in each
  theme's `page.vm` right after the page text: `ol.strand-parts`, one
  `li.strand-part` per reader-visible part (PUBLISHED, `pubTime` come), title
  linked with `$url.entry`, then `p.strand-part-excerpt`. It reads
  `WeblogPageWrapper.getParts()`, empty for a page that is not a strand, so a
  plain page prints nothing. Entry titles are stored escaped and go out bare;
  the excerpt is plain text and is escaped in the macro.
- **The showStrandBar macro**, `showStrandBar($strandNav)`, in each theme's
  `_day.vm` permalink branch under the title and byline (above the blog
  line): `p.strand-bar`, "Part N of M in" (`entryMeta.strandPart`) and the
  strand page's title, linked with `$url.staticPage($sbNav.strand)` (the
  page, not its slug: a strand page that is the blog's front door links the
  root). The page title is raw, so it goes through `$utils.escapeHTML`.
- **`$strandNav`** is `WeblogEntriesPermalinkPager.getStrandNav()` (a
  `StrandNav`: strand page, number, total, previous, next), set by each
  theme's `permalink.vm` and null unless the post is a reader-visible part of
  a PUBLISHED strand page. When it is set, `permalink.vm` shows "Previous
  part"/"Next part" steps in place of the blog's Older/Newer, and the last
  part's next step is "All parts", back to the strand page (the root when it
  is the front door; `StrandRenderingTest`); when it is null the blog's
  Older/Newer stay. Because it is null outside a strand, its references are on
  `ThemeReferenceLeakTest`'s allowlist of nulls a theme tests with `#if`; a new
  theme using it adds its own lines there.
- **Freshness**: no cache work of its own. Every strand change bumps
  `weblog.lastModified`, which re-renders the strand page and every part
  (`StrandRenderingTest` renders, reorders or publishes a part, and renders
  again with no cache cleared). A scheduled part appears, numbered and
  linked, when `ScheduledEntriesTask` publishes it: that save bumps the blog.
- Styles (`.strand-parts`, `.strand-bar`) are in each theme's
  `*-custom.css`, unlike the after-article macro's inline style.

## Search results

The showSearchResults macro (`weblog.vm`) renders every results page; the
three article themes' `searchresults.vm` and frontpage's `weblog.vm` (search
branch) call it inside their main element after their own search-again form,
empty line and error line, and keep keying the branch on
`$model.searchResults`. It prints nothing when the search found nothing.
The site's search at `/search` renders the site space's theme template
named `site-search` when it has one, else the shared
`WEB-INF/velocity/templates/weblog/site-search.vm`, which calls the macro
the same way (site view) whatever the site's theme; the choice is
`SearchServlet.selectTemplate`, mirroring the discovery page's
(discovery.md, "Site search"). That page shares the front page's chrome:
`templates/weblog/site-styles.vm` (parsed into both pages' style) and the
showSiteMasthead and showSiteFooter macros.

- **Markup** (pinned by `SearchServletRenderingTest`, every shared theme, and
  the exact copy by `SearchResultsMacroTest`, which renders the macros alone
  over the real model and bundle): `section.search-results` holds
  `h2.search-group`, then `p.search-fallback` when that section matched only
  some of the words, then `ol.search-list > li.search-hit` (optional
  `a.search-thumb`, `h3.search-title > a`, `p.search-snippet`,
  `p.search-meta`), `a.search-all` (blog view, more than 8 own matches), then
  `h2.search-group.search-group-other`, its own `p.search-fallback` when the
  other blogs fell back, its list and `a.search-site`. The fallback line is
  per section (`SearchResultsModel.isOwnFallback`/`isOtherFallback`), else it
  would sit over this blog's results that matched every word.
- **The Pages group**: `$model.pageHits` is the list of `PageHit(page,
  snippet)` records (at most 3, first results page only, none under a
  category; model and read-side re-check: architecture.md, "Document kinds").
  The group sits first in `section.search-results`:
  `h2.search-group.search-group-pages` ("Pages", `search.pages`), then
  `ol.search-list.search-pages`, one `li` per hit from the srPageHit macro
  (title and snippet through `$utils.escapeHTML`, href escaped via
  `$model.pageUrl($hit)`, the blog's name in the site view). The snippet is
  the page's search description, else its opening sentences
  (`WeblogPageWrapper.getExcerpt()`). The section renders when *only* pages
  match; then the blog view prints "No posts in X matched."
  (`search.fromBlogNoPosts`, never "Nothing in X matched" under a group that
  matched) and the site view prints no post heading or list. The empty lines of
  the three `searchresults.vm`, frontpage's `weblog.vm` and `site-search.vm`
  test `$model.pageHits.isEmpty()` with the post counts, so a pages-only search
  never also says nothing matched (`SearchServletRenderingTest`, every theme
  and the site search). A page whose content fails to render is left out and
  logged (`SearchResultsModel.pageHit`); it costs neither the other pages nor
  the posts. No new CSS. `ThemeReferenceLeakTest` renders each theme's search
  with a Pages group.
- **Counts**: one and many through `choice` formats ("1 article", "1 article
  across 1 blog", "1 more post from this blog"); Russian keeps its
  number-neutral "Статей: N" form and Japanese, Korean and Chinese have one
  form. A count that reached the 500 hits considered (`isCapped`, from
  `SearchHits.capped`) says "more than" in the blog heading, the site heading
  and the search-again hit line, "Show the first N" instead of "Show all N",
  and "of the first N" in the paging line (`*Capped` keys).
- **Three shapes**: blog view (this blog's top 8, then up to 5 from other
  blogs; the own heading says "Nothing in X matched." when only others do),
  paged blog view (`scope=blog` or a category: one heading, 10 a page, the
  theme's next/prev control) and site view (one ranked list, every hit names
  its blog; "N more posts from this blog" links that blog's own search, on
  the blog's first hit on the page only, `SearchResultsModel.moreFor`). The
  "Showing a-b of n" line and next/prev are shown for the paged views only.
- **Escaping**: the title is stored escaped and printed bare; the snippet
  (`SearchHit.snippetHtml`) is already escaped with its mark tags and is
  printed bare, never through `escapeHTML`; blog names come through
  `WeblogWrapper`. A hit of another blog links its absolute permalink, never
  `$url.entry`. A thumbnail is the entry's `featuredImage` through
  `showResponsiveImage`, as the Nearby and Keep reading lists do.
- **Styling is in the macro** (one `<style>`, `currentColor`/`color-mix`,
  selectors doubled), as in "After the article"; no `#` or `$` in it.
- The empty and error lines stay in each theme; the empty line shows only
  when neither this blog nor another has a match.
- `SearchResultsPager.getEntries()` is an empty map (interface only).
- The entries pagers (latest, permalink, preview, day, month, list) are built
  from one `EntriesPagerArgs` record (`EntriesPagerArgs.of(..., request, cat,
  tags)` takes the page request's own fields); templates reach pagers through
  their getters, never a constructor.

### The search boxes

`showSearchBox($weblog $placeholder)` (`weblog.vm`) prints
`form.site-search[role=search][method=get]` posting to `$url.search`, with
`input[type=search][name=q][maxlength=255][required]` and a submit button
(`.site-search-go`). The themes' headers and the site masthead hide the
button with `:not(:focus)`: it shows over the end of the box while the
keyboard is on it, out of the flow, so nothing moves. Three wrappers
build the placeholder: `showBlogSearchBox($weblog)` ("Search {blog} and the
rest of {site}"; "Search {blog}" when the site has no name or
`$weblog.mayShowOtherBlogs` is false -- the blog's `showMoreFromSite` is off,
or it is a site, a blog with a custom domain -- since its results then show
no other blog),
`showSiteSearchBox($weblog $term)` ("Search all of {site}", else "Search every
blog"; `$term` fills the input) -- the front page's masthead and
`site-search.vm` both call it, so both post to `<ctx>/search` -- and
`showSearchBoxValue`, the shared core. The placeholder is an attribute and
`$text.get` does not escape arguments: the blog name is already escaped by
`WeblogWrapper`, the raw `$config.siteName` is escaped at the call. Keys:
`search.placeholder{Blog,BlogOnly,Site,SiteOnly}`.

Only a blog's HOME page has the box, in the `<header>` between tagline and nav
(`weblog.vm` of journal, travel, portfolio). Post, static and results pages
keep their footer `form.qj-search`/`tg-search`/`pf-search`. The `site` theme
has it on every page, in its footer (`div.st-search`).
`ThemeChromeConsistencyTest` knows the difference. The themes reuse their
footer form's input styles for `.XX-header .site-search`.

## Content assets (callouts, code blocks, heading anchors)

The `showContentAssets` macro in `WEB-INF/velocity/weblog.vm` styles and
enhances Markdown content for readers. It is called beside the map assets in
all 28 heads that call those (the `weblog`, `permalink`, `searchresults`,
`page`, `preview` and `previewPage` templates of journal, portfolio, travel and
site, frontpage's `_header`, and the shared `templates/weblog/page.vm`,
`preview.vm` and `previewPage.vm`). `ContentAssetsRenderingTest`
renders every one and also scans the sources, so a new head that calls the
map assets without this macro fails the build.

- **The markup it relies on** is `MarkdownRenderer`'s, kept by
  `HTMLSanitizer`. `> [!NOTE]` (and TIP, IMPORTANT, WARNING, CAUTION) becomes
  `div.markdown-alert.markdown-alert-note` with a `p.markdown-alert-title`.
  A fenced block becomes `pre > code.language-x`, or a bare `pre > code`.
  Every heading gets an `id`.
- **Scope.** Everything except the callouts and the `hljs-*` token classes
  applies inside `$pressroomContentScope` only: `.qj-prose`,
  `.tg-entry-content`, `.pf-entry-content`, `.pressroom-preview-prose` (shared
  preview) and `.pressroom-content` (the shared page fallback's `<article>`).
  A custom theme opts in by putting `pressroom-content` on its content
  container. The scope sits in `:where()`, so a theme's own rule for the same
  element still wins. The heading anchor is the exception: it is specific
  enough to beat a theme's content-link colour.
- **Colour.** Each palette value is a `light-dark()` pair, resolved by the
  theme's own `color-scheme`. Each such declaration follows a fallback for the
  same property that is legible on any canvas: `inherit` for text, a
  `color-mix(in srgb, currentColor N%, transparent)` tint for backgrounds.
  Tints follow the text colour, so they suit any canvas. The only opaque
  backgrounds are the diff lines, and those set their text colour from the same
  scheme in the same rule. Both rules are pinned by
  `ContentAssetsRenderingTest`. The light titles of the callouts are one Primer
  step darker than their borders, because the GitHub base colours fall just
  under 4.5:1 on a tinted cream or paper canvas.
- **Contrast** (WCAG, worst case across portfolio, travel, journal light/dark
  and the UA canvas the frontpage fallback pages use) is at least 4.5:1
  everywhere; the lowest are light keyword `#cf222e` 4.6 and the caution
  callout title on journal dark 4.8. The light callout titles are one Primer
  step darker than their borders for that reason. Re-measure after changing a
  palette value.
- **Author boxes** (inline-styled callouts in the post itself). An inline
  style names one canvas and the theme's scheme can pick the other (pale boxes
  with no text colour went light on light in dark schemes; text over a tint
  chosen for a dark page went light on white). Two `!important` rules decide by
  what the author's own style says:
  - an inline background that is light (`#c`-`#f` hex, or `white`) and no inline
    `color` keeps a dark ink, `#1a202c`, in every scheme, as do links (`#0a3d91`)
    and quotes and captions (`#3d4451`) inside it;
  - text over an `rgba()`/`hsla()` inline background follows the page's ink, on
    the box and on any child that names a colour without painting a background.

  Worst-case contrast: ink 9.0, link 5.5, quote 5.4. The selectors match the
  sanitizer's serialisation (`property:value;…`, no spaces), which
  `ContentAssetsRenderingTest` checks with real markup. Inline colours with no
  background at all are not touched.
- **Script.** A classic bootstrap, shaped like the map assets. It injects
  `$url.site/pressroom-ui/scripts/pressroom-content.js` only after finding an
  unprocessed `pre > code` or content `h2`-`h4` with an id. Each call hands
  the bundle the selectors and the weblog's labels (`content.code.*`,
  `content.heading.anchor`, escaped into data attributes). Blocks and
  headings are marked once done (`data-pressroom-code`, `data-pressroom-anchor`),
  which makes it re-runnable. It chains onto `window.pressroomPreviewInit`, so
  the editor's preview is enhanced after each swap. Highlighting never
  auto-detects: an unknown or absent language keeps its copy button and line
  numbers, with no colours. The gutter sits outside the `pre`, and the copy
  button copies `code.textContent` minus the trailing newline.
- **Wide things.** A `pre` that scrolls is a tab stop (`scrollStop` in
  `content-core.js`, kept up to date by a `ResizeObserver`), because only
  Chrome makes one by itself. Table cells set `overflow-wrap: break-word`
  over the prose's inherited `anywhere`, which would shrink a cell to one
  letter instead of letting the table scroll.
- **Print.** The macro's `@media print` block is every theme's: a printed post
  is the post, without bars, menus, forms, lists or comments, and code wraps.
  A theme adds only its own paper colours (portfolio, and the site theme's two
  dark palettes). `ReaderPageStylesTest` pins these rules.
- **Custom domains.** `ControlPlaneHostFilter` 301s `/pressroom-ui/**` to the
  site host. A redirected script is cross-origin and every theme's CSP is
  `script-src 'self'`, so the filter exempts exactly
  `/pressroom-ui/scripts/pressroom-content.js`. Everything else under `/pressroom-ui` is
  still control plane.
- **Theme link rules.** Portfolio's `body.pf a` (inherit, no underline) stays
  for the chrome; content links (`body.pf .pf-entry-content a`) get the accent
  colour, an underline and a hover state, and captions and quotes use
  `--pf-muted`. Journal's `.qj-prose a` (0,1,1) cannot beat `body.qj a`
  (0,1,2), so it is prefixed with `body.qj`. Both rules exclude `.cta-card`
  through `:where(:not(...))`, which adds no specificity, so the heading
  anchor still out-ranks them. Frontpage's static pages render under `body.fd`
  through its own `_page` (`.fd-prose`); its previews go through the shared
  fallback, whose body carries no `fd` class, so links there keep the browser
  default.
- Hex colours inside a Velocity template are safe only because no macro is
  named like one (`#d29922` is literal text). The same goes for the theme
  stylesheets, which Velocity renders too.

### Block styling (page blocks)

The showBlockStyles macro in `weblog.vm` styles the page blocks (`[hero]`,
`[features]`, `[cards]`, `[timeline]`, `[posts]`, `[section]`; markup and
rules in content-features.md, "Shortcodes"). `showContentAssets` calls it once,
right after it sets `$pressroomContentScope`, so every head that ships the
content assets ships the blocks: one `<style>` block and one
`<link href="$url.site/images/blocks/icons.css">`.
`BlockStylesThemeContractTest` pins both counts per theme.

- **Scope and specificity.** Every rule starts `:where($pressroomContentScope)`,
  which adds nothing. Layout rules name one block class (`.pb-cards-grid`), so a
  theme's own rule for that class wins. The parts a theme's generic prose rules
  would restyle are named as a compound that out-ranks them: titles
  (`.pb-card .pb-card-title`, 0,2,0, beats `.tg-entry-content h3` and
  `.fd-prose h3`, whose top margin pushed titles off their icons and timeline
  dots), the button (`.pb-hero .pb-hero-actions a.pb-button`, 0,3,1, beats
  `body.qj .qj-prose a`, 0,2,2, which painted its label in the button's own
  colour), title links and links on strong and accent bands. A theme restyles
  those by naming the pb- class under its body class. Every pb- class a handler
  emits is styled and every one styled is emitted (`BlockClassContractTest`).
- **Full-bleed bands.** A toned `[section]` paints the viewport's width with an
  outset border image (`border-image: conic-gradient(var(--pb-band) 0 0) fill 0
  / 0 / 0 100vmax`): paint, not layout, so it works for an off-centre column
  (journal, travel) and never scrolls sideways; no page-level rule. A toned
  section nested in another is a rounded panel in the column instead.
- **Seen, not only tested.** The phase-3 fix wave looked at every block on the
  four themes at 1280px and 390px (screenshots in the phase's SDD directory);
  `BlockScreensIT` re-takes them (with `site`, five themes) and asserts the computed-style facts that broke
  (button label colour, title beside its dot, no sideways scroll).
- **The `--pb-*` contract.** Every colour, radius, gap and font the blocks use
  is `var(--pb-x, fallback)`, and each shared theme sets all fifteen from its
  own palette in its `*-custom.css` (so the blocks follow the theme's dark
  switch). A theme that sets none still renders legibly on the fallbacks.
  `light-dark()` is not used by the blocks; a declaration that does use it
  follows a plain fallback (`ContentAssetsRenderingTest`).

  | Property | Meaning | Fallback |
  |---|---|---|
  | `--pb-ink`, `--pb-ink-soft` | text, secondary text | `inherit` |
  | `--pb-surface` | card and feature background | `transparent` |
  | `--pb-line` | borders, timeline rail | `currentColor` |
  | `--pb-accent`, `--pb-accent-ink` | button and accent band, text on it | `#2f5d8a`, `#ffffff` |
  | `--pb-radius`, `--pb-gap` | corners, spacing | `6px`, `1.5rem` |
  | `--pb-font-heading` | block headings (cannot be `inherit`: CSS-wide keyword) | `inherit` |
  | `--pb-tone-soft-bg`/`-ink` | `tone="soft"` band | 6% tint of the text colour, `inherit` |
  | `--pb-tone-strong-bg`/`-ink` | `tone="strong"` band | `#1f2328`, `#ffffff` |
  | `--pb-tone-accent-bg`/`-ink` | `tone="accent"` band | the accent pair |

  A custom theme sets the fifteen to get its own look; `BlockThemeRenderingTest`
  checks the five shared themes.
- **Contrast** (WCAG, light / dark, measured when the properties were chosen;
  re-measure after changing a palette value). journal and frontpage: accent
  button 5.76 / 6.91, soft band 13.34 / 10.68, strong band 14.75 / 13.72, muted
  text on soft 4.60 / 5.19. portfolio (dark only): 7.68, 14.73, 15.72, 5.63.
  travel (light only): 6.09, 12.66, 14.16, 4.64. All at least 4.5:1.
- **Icons** are Lucide (ISC, with the Feather MIT notice; `NOTICE.txt`),
  vendored by `bin/vendor-block-icons.sh` from a pinned `lucide-static`
  release whose integrity hash is checked, 47 names in
  `block-icons.txt` (the one list, mirrored in `blockIcons.ts`). Files live in
  `webapp/images/blocks/icons/*.svg` with a `LICENSE`; `icons.css` gives
  `.pb-icon` a mask over `currentColor` (so an icon takes the text colour) and
  one `.pb-icon-<name>` rule per icon, referencing same-origin files, which is
  why no CSP changes. `BlockStylesThemeContractTest.iconListMatchesFilesAndStylesheet`
  keeps list, files and rules in step. To add an icon: add the name to the
  list and the TS mirror, rerun the script, commit the files.
- **CSP.** Blocks add no external origin, inline style or script: the icons
  and block images are same-origin or already under `img-src * data:`.
  `ThemeCspCoverageTest` and the per-theme `*ThemeRenderingTest` pins are
  unchanged; `BlockThemeRenderingTest` renders all six blocks on each shared
  theme and checks the page's CSP is the template's, byte for byte.
- **Never restyle by renaming a class.** The class names are the contract
  between the handlers and this stylesheet; change both in one commit.
