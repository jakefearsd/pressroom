# SEO, travel, shortcodes and plugins

Developer notes moved out of `CLAUDE.md` (which is sent with every
request) so they are read only when this area is being changed. Section
names are unchanged, so an older "see CLAUDE.md, <section>" pointer
resolves through the index at the end of `CLAUDE.md`.

## SEO (Stage 2 Wave 1)
- Per-entry SEO fields on `WeblogEntry` (metaTitle, searchDescription,
  canonicalUrl, noindex, featuredImageId, ogImageId), edited in the entry
  editor's "SEO & Social Sharing" card with featured/social image pickers.
- `#showSeoHead` (`WEB-INF/velocity/weblog.vm`, called from every bundled
  theme head) emits meta description, canonical, robots noindex, Open
  Graph/Twitter card and JSON-LD; `#showResponsiveImage` is the theme-side
  `<picture>`/srcset emitter.
- **A noindex entry stays in the feeds** (subscribers read the blog), so every
  feed response carries `X-Robots-Tag: noindex` (`FeedServlet#beforeKey`):
  the feed document is never indexed, and a noindex entry cannot reach search
  through it. The sitemap leaves noindex entries out.
- **JSON-LD `@type` by view**: a permalink is `BlogPosting` (plus its typed
  block, if any); the site space is `WebSite`; a blog's own page is `WebPage`
  named by its title with `isPartOf` the `Blog` (0.22.3; it used to call itself
  the `Blog` under the blog's name); the blog's front page, at its root and at
  its slug alike (one cache entry), and every listing are `Blog`.
- **Every page has a description** (Bing's site scan, 2026-11-11). The SEO
  head macro uses what an author typed for search whole; otherwise a fallback
  fitted by `$utils.metaDescription` (`Excerpts.fit`: whole sentences within
  `SeoLimits.DESCRIPTION_MAX`): an entry's excerpt (summary, else opening), a
  page's opening (`WeblogPageWrapper.getExcerpt`), the blog's about text,
  and on the site space the Global Config site description. The admin-UI
  site directory sets `metaDescription`, which `tiles/head.jsp` emits.
- **`<title>` carries the blog's name only when it fits**:
  `$utils.titleWithName` joins "title — name" only within
  `SeoLimits.TITLE_MAX` (counted unescaped), else the title stands alone. A
  meta title is still the whole title.
- **Search-engine verification**: Global Config's `site.verification.bing`
  (Bing Webmaster Tools' `msvalidate.01` code, blank for none) is emitted by
  the SEO head macro on every public page, so the root carries it whatever
  the front door is. It is a `RENDERED_PAGE_INPUTS` setting: changing it
  expires every cached page (`SiteSettingsEffects`, through `PATCH /v1/admin/config`).
- Site pages have their own sitemap, `/sitemap-site-pages.xml` (404 with no
  site space or no published page; not cached), listed in the `/sitemap.xml`
  index only when it has a published page, with the front door at the root.
  `/sitemap-site-space.xml` is a 404, and a custom domain's index never
  carries site pages.
- `SeoController` serves `/robots.txt`, `/sitemap.xml` (index) and
  `/sitemap-<handle>.xml` (via `*.xml`; a middle-wildcard servlet pattern is
  illegal).
- **Crawl policy** (`SeoController#robots`, every path prefixed with the context
  path): all crawlers are kept out of the admin app and its `.rol` screens,
  sign-in/out, password reset, installer, the reader account page, the form POST
  endpoints (comments, contact, reader state, newsletter, form-login), `/api/` (API
  and MCP), legacy `/roller-ui/` <!-- rebrand:keep -->, the editor's preview and search-result pages
  (`/search?`, `/<handle>/search?`: a crawl trap). Never disallow what a reader page
  needs to render (`/pressroom-ui/scripts|styles|images`, themes, webjars, media
  resources) or the site directory. SEO-tool/backlink crawlers (AhrefsBot, SemrushBot,
  MJ12bot, DotBot, BLEXBot, PetalBot, DataForSeoBot) are blocked outright; search
  engines and AI crawlers are deliberately NOT named (a business decision). The
  JSP pages also carry `<meta name="robots" content="noindex">`, emitted once by
  `tiles/head.jsp` (a controller overrides it with the `robots` model attribute;
  the site directory says `noindex, follow`).
- **The per-weblog sitemap is cheap on purpose** (it was 42% of CPU and 59%
  of DB time under load, as ~3% of requests). Three layers, in order:
  `If-Modified-Since` at or after `weblog.lastModified` answers 304 before
  any read; `SitemapCache` (`cache.sitemap.*`) holds one finished document
  per weblog handle and absolute weblog url, valid only while its stamped
  `lastModified` still matches, and never one over `cache.sitemap.maxBytes`
  (2 MB; such a document is served but rebuilt each time); a rebuild reads entries through
  `WeblogEntryManager.getSitemapEntries` -- one native query of five columns
  with the featured image's privacy resolved by a join, never an entity or
  a per-image lookup. Anything that changes a sitemap's content must
  therefore bump `weblog.lastModified` (entry publish/update/unpublish/
  trash/delete, page save/delete, the directory privacy toggle all do);
  anything that changes its urls (`site.absoluteurl`, custom domain,
  context path) changes the cache key instead. Pinned byte for byte by
  `SeoControllerSitemapTest`.
- **Business profiles.** A site admin owns shared `Business` rows
  (the React Businesses screen, `/pressroom-ui/app/admin/businesses`); a blog picks one in Settings and may
  add a place (`placeType` LodgingBusiness, locality, region, country,
  lat/lng, its own booking URL). Lat/lng refuse an exponent before any
  arithmetic: `BigDecimal.setScale` on `1E-100000000` from an untrusted weblog
  admin hangs the thread, and only a final review caught it. `BusinessJsonLd` (via
  `UtilitiesModel.businessJsonLd`/`businessPublisherJson`) emits, from
  `#showSeoHead`: on the home page a **second** `application/ld+json` block
  (the LodgingBusiness place node whose `parentOrganization` is the business
  node, or the business node alone when no place is set), and on an entry
  page `publisher` on the BlogPosting. JSON is built with `escapeJson` in
  Java; blank fields are omitted, never emitted as `""`.
- `#showBusinessCard` renders the footer `<aside class="business-card">`
  (name, locality, `tel:` link, booking link). `BookingLink` is the one place
  UTM parameters are added (before any `#fragment`, never duplicating an
  existing `utm_source`), shared by the card and `[cta]`. A booking URL must
  be a public absolute http(s) URL with a real TLD: localhost and intranet
  hosts are refused on purpose (the entry sanitizer deletes anchors that fail
  the same validator, so they could never work through `[cta]`), and both
  admin forms say so. A trailing telephone extension (`ext`, `ext.`,
  `extension`, `x`) becomes the RFC 3966 `;ext=` parameter of the `tel:` link.
- `[cta]` without `href` falls back to the weblog's booking URL, then the
  business's.
- **SEO checks are one rule set, `business/seo/EntrySeoChecks` (fields,
  duplicates) and `SeoBody` (rendered body)**, behind three surfaces: `audits
  seo` (field codes only, never renders a body: it covers the whole weblog),
  `audits seo_entry` (`GET .../audit/seo/entries/{id}`, everything) and the
  body sentences in `entries preview`'s `warnings` (spec
  `docs/superpowers/specs/2026-10-24-agent-editing-and-seo-design.md`, section
  6). A new rule goes there, not into a surface. Lengths read `SeoLimits`
  (the editor's counters do too), count code points, and `title_long`
  measures what the themes' `permalink.vm` prints: the meta title when
  non-empty, else the *unescaped* entry title, plus " — " and the weblog
  name only when the whole fits in `TITLE_MAX` (`UtilitiesModel#titleWithName`);
  a theme that changes its `<title>` changes `EntrySeoChecks.pageTitle` with
  it. `missing_meta_title` fires only when the title cannot stand in (over
  `TITLE_MAX`, or none): flagging every entry without one taught agents told
  to publish warning-free to copy the title in (Bing scan, 2026-11-11). List
  thumbnails (journal `_day.vm`, the front page) carry `$utils.pictureAlt`:
  the image's alt text, else the post title, never `alt=""`.
  `SeoBody` reads HTML through the OWASP lexer like `Excerpts`, never a
  regex, and is pure: it says which entry anchors and image sources it needs
  resolved, and `ui.restapi.v1.SeoBodies` looks them up (published? which
  media file?) and lets a failed lookup propagate, since a check that could
  not run must not read as passed. `image_alt_missing` recognises the
  `[image]` fallback by `GalleryMarkup.fileNameAsAlt`, so the two cannot
  drift; `alt=""` is decorative and never reported.
  `featured_image_repeated` was retired 2026-11-07 (spec "pictures by
  default"): travel and portfolio now leave out the hero when the text shows
  the featured image (`WeblogEntryWrapper.isFeaturedImageInText`), and the
  first picture is the featured image by default, so the body showing it is
  the usual case. `image_not_responsive` is a plain `<img>` of a weblog file with
  resized copies (`RenditionSupport.isLadderEligible` and wider than the
  narrowest rung) and no `srcset`: `[image]` and `[gallery]` always write
  one for such a file, so its absence means hand-written markup. Preview
  still accepts `featuredImageId` and ignores it.
  `image_hotlinked` (0.9.1) is an `<img src>` on a host that is not ours:
  absolute http(s) or protocol-relative, host compared exactly and in lower
  case against `EntryImports.ownHosts` (the site's and the weblog's, custom
  domain included) -- the same set `importExternalImages` uses, so the
  warning names what a save would import. Only the authority is parsed
  (`SeoBody.hostOf`), so a space in the path cannot hide the host; a host
  that cannot be read is skipped. It is a body check, so `audit/seo` (which
  renders no body) does not list it.
  `importExternalImages` writes a standalone Markdown image (a top-level
  paragraph of its own, no title) as `[image id=".." alt=".."]`
  (`ExternalImages.Ref.standalone`), so its own imports pass the check;
  HTML tags keep the src-only rewrite. The shortcode's `<figure>` is an HTML
  block that runs to the next blank line, so the rewrite inserts one before
  a line that follows the image directly.
- **Cache expiry.** Weblog pages and feeds expire only through
  `weblog.lastModified`, so saving a shared business touches `lastModified` of
  every weblog using it (`BusinessManager.saveBusiness`); otherwise their cards
  and JSON-LD would stay stale. The exception is `SiteWideCache` (the front
  page's blog), which ignores `lastModified` and is dropped only by
  `CacheManager.invalidate(...)`; every save (the Businesses screen and
  `/v1/admin/businesses`) therefore calls `BusinessRules.invalidateUsers`,
  which invalidates each weblog from `BusinessManager.getWeblogsUsing` after
  the flush. Unit-tested only (`BusinessManagerTest`, `BusinessRecordRulesTest`,
  `BusinessesApiTest`): `BusinessProfileIT` does
  not cover cache expiry. The record's field rules are `BusinessRules`, shared
  by both surfaces (docs/dev/api.md, "Business profiles").

### Breadcrumbs (0.9.1)

Every post page emits one more `application/ld+json` block after the article
block (and the typed one, when there is one): a `BreadcrumbList` of the site
front page, the blog, the post's category, the post. The showSeoHead macro
calls `$utils.breadcrumbJsonLd`, which collects the steps and hands them RAW
to `BreadcrumbJsonLd` (`business/jsonld`); `JsonLdWriter` is the one escape,
so a title with a quote or `</script>` stays inside its string.

- Addresses are absolute and come from the url strategy (context path and
  custom domains hold). The front page is `DiscoveryModel.siteHomeUrl`, named
  by `site.name` (else "Front page"); the last step is the page's canonical
  URL, else the permalink.
- The post is named by its own title (unescaped from storage), not its SEO
  meta title.
- A step with no name or address is dropped, as is a step at the same address
  as the one before it; a post of the site space has no blog step; fewer than
  two steps emit nothing.
- A test that counts a permalink's ld+json blocks must allow for this one
  (`SeoHeadRenderingTest.isBreadcrumbs`, `EditorSeoIT` expects three).
- Not on list pages or search results. A static page has one only when it has
  a parent (sites phase 6, next section): top-level pages, front pages at the
  root, and posts emit exactly what they always did.

### Page breadcrumbs (sites phase 6)

A child page (it has a parent, of any status, and is not a front page served at
the root) shows visible crumbs and emits one more `ld+json` block, a
`BreadcrumbList`. One producer, `PageTrail.steps` (`business/jsonld`), feeds both
(`$utils.pageTrail` for the macro as name/url maps, `$utils.pageBreadcrumbJsonLd`
for the JSON), so they cannot disagree. Steps: the site front page (PLATFORM mode
only: not when `blog.hasSiteChrome()`), the blog (not the site space), each
PUBLISHED ancestor top first (a draft or trashed one is omitted), the page.
Names are the raw blog name and raw page titles, never the SEO meta title; every
address comes from the URL strategy and the last is the canonical. `BreadcrumbJsonLd`'s
rules apply: a step at the same address as the one before is dropped (so a
front-page ancestor merges into the blog step), fewer than two steps is no trail.
The showSeoHead macro emits the block when `$seoPage` has a trail; "the showPageTrail
macro" renders `nav.page-trail[aria-label=weblog.breadcrumbs] > ol`, each step but
the last a link, the last a `span[aria-current=page]`, all through
`$utils.escapeHTML`, in each theme's `page.vm` and the fallback `page.vm`, called
at the end of the line above the title so a page with no trail renders byte for
byte as before (a macro on its own line would add its indent). Quiet styling is
per theme (`.page-trail` in each `*-custom.css`; the fallback emits a few inline
rules only for a page with a parent).

## Travel (Stage 2 Wave 3)
- Three shortcodes in `business/shortcodes`, registered in
  `ShortcodeExpander.builtIn(...)` like `[image]`/`[gallery]`: `[map]` with
  `[pin lat lng label]` children (or `auto="<dir>"` mapping a directory's
  GPS-bearing photos, same private-directory refusal as `[gallery]`), `[faq]`
  with `[q]`/`[a]` pairs (both sides are Markdown, rendered through
  `BlockMarkup.inlineBody`: one paragraph loses its `<p>`, several keep theirs;
  the JSON-LD side uses the same rendering, then strips to plain text), and `[cta href label note]` (absolute http(s)
  only, UTM-tagged).
- `MapPins.parse` / `FaqBlocks.parse` are the single source of truth for both
  the shortcode renderers and the JSON-LD head emission, so map and itinerary
  cannot drift.
- Leaflet 2.0.0-beta.6 (npm, user-approved beta; the webjar stops at an
  alpha) ships via `#showMapAssets`, the map twin of `#showGalleryAssets`;
  OSM tiles, no API key. 2.0 is ES-module only with no image files and no
  factory functions, so `app/frontend/build.mjs` bundles `src/map.js` into a
  global-`L` IIFE `pressroom-ui/scripts/pressroom-map.js` plus
  `pressroom-map.css` (both git-ignored build outputs, loaded with `?v=`
  like the content bundle, and exempted by exact name in
  `ControlPlaneHostFilter` so they stay on custom domains). The macro builds
  with constructors (`new L.Map`, `new L.Marker`); the default marker is an
  inline `data:` SVG, so no icon-path workaround exists. That `data:` image
  is why every theme head's CSP carries `img-src * data:`, pinned by
  `MapAssetsRenderingTest`/`PortfolioThemeRenderingTest`/`TravelThemeRenderingTest`.
  Bumping Leaflet is a `package.json` pin change; read its MIGRATION.md.
- Per-entry structured-data type (`WeblogEntry.jsonLdType` + geo/event
  columns, V008): `EntryJsonLd` emits TouristAttraction/TouristTrip/Event/
  FAQPage as a SECOND `ld+json` block; the BlogPosting block is always
  emitted unchanged, so entries keep author/date/headline.

## Plugin System
- **The entry-plugin seam has nothing registered, on purpose.**
  `ConvertLineBreaksPlugin` (the only `WeblogEntryPlugin` ever shipped,
  `pressroom.properties` `plugins.page`), the "Plugins to apply" card and
  the per-weblog default are deleted;
  `weblogentry.plugins`/`weblog.defaultplugins` drop via V021 (idempotent),
  discarding live `"ConvertLineBreaks"` data. `PluginManagerImpl` and
  `WeblogEntryPlugin` **stay** (`EntryRenderer` asks
  `PluginManager.getWeblogEntryPlugins` per render);
  `EntryRenderer` is the only render pipeline (the old
  `applyWeblogEntryPlugins` seam is deleted) and applies every registered
  plugin unconditionally. See Entry editing.

## Shortcodes
`com.wikantik.pressroom.business.shortcodes` — `ShortcodeExpander` expands
`[name attr="v"]body[/name]` **unconditionally** in `EntryRenderer`, immediately before sanitization.

- `[image id=".." caption=".." alt=".."]` emits a responsive
  `<figure><picture>` (the media chooser pastes it).
- `[gallery dir=".." row=".." max=".."]` renders a media directory as a
  justified grid (`GalleryMarkup`, flex-grow `--ar` CSS from
  `#showGalleryGridStyles`) with a PhotoSwipe lightbox (`#showGalleryAssets`;
  EXIF overlay, captions); refuses private directories.
- `[video url=".." caption=".."]` (YouTube/Vimeo) matches the url against a
  provider allowlist and never fetches; it emits an inert placeholder `<div>`
  (`HTMLSanitizer` strips iframes) and `#showEmbedAssets` click-injects the
  real `<iframe>` once a reader opts in — nothing from the provider before that
  except the placeholder's thumbnail `<img>` (e.g. `i.ytimg.com`). Each theme
  CSP carries the provider's `frame-src`, pinned byte-for-byte by three
  rendering tests (as `img-src * data:` is).
- **`[video id= poster= captions= lang= label=]` and `[audio id=]`** (Sites
  phase 5) render the browser's own player for an uploaded file: one
  `VideoShortcode` handles both video forms (a non-blank `url`, or neither
  attribute, takes the embed path above, byte for byte unchanged; `url` wins
  when both are given), `AudioShortcode` the audio one, sharing `AvMarkup`.
  Markup: `figure.media.media-video > video.media-player[controls preload=metadata
  playsinline title poster] > source[src type] + track[kind=captions src srclang
  label] + a.media-fallback`, then `figcaption.media-caption` from the body
  (Markdown through `BlockMarkup.body`); audio is the same without poster,
  playsinline and track. Media resolve through `PublicMedia` (public, this
  weblog, the right kind by stored type: `MediaKinds`); every URL is
  `URLStrategy.getMediaFileURL`, root-relative, never from the request. An
  unresolvable `id` renders `""` and reports the read; a bad `poster` or
  `captions` drops only that part; a blank `id` leaves the text as written.
  `poster` is the 960 rendition of an author-chosen image; `lang` must look
  like a language tag, else the weblog's locale (its language alone when the
  whole tag does not fit, as for `ja_JP_JP`), else `en`; `label` defaults to
  `shortcode.video.captions` and is cut at 40 code points.
  **Fixed attributes**: `controls`, `preload="metadata"`, `playsinline`
  (video) are always written, in the long form the sanitizer re-serialises to
  (`controls="controls"`), and an author cannot add `autoplay`, `loop`,
  `muted` or anything else: the handler ignores them and the sanitizer drops
  them.
  **Sanitizer table** (`HTMLSanitizer`, pinned by `HTMLSanitizerMediaTest`):
  `video`/`audio` (`controls` and `preload` forced: missing ones added,
  `preload` only `metadata` or `none`), `playsinline` and `poster` on video
  only, `source src`, `track` with `kind` (`captions`/`subtitles`), `srclang`
  (a language tag), `label` (at most 40) and `src`. Every `src`/`poster`
  must be a root-relative media route, `/<segments>/mediaresource/<id>`
  (lower case, no scheme, host, `//`, `..`, `.`, `%`, backslash, space or
  look-alike slash), with only `?w=NN..NNNN` (and `?t=true` on a poster).
  Event handlers, `autoplay`, `loop`, `muted`, `crossorigin`, `controlslist`,
  `width`/`height`, `data-*`, `srcset` on video and every other element are
  refused. The global attributes (`class id lang dir title style`) apply as
  everywhere.
  **CSP**: every shipped theme template (and the four default weblog
  templates) carries `media-src 'self'` directly after `img-src * data:`,
  pinned by `ThemeMediaCspTest` and the rendering tests; `ThemeVideoRenderingTest`
  renders both players through each shared theme. The players' styles ride
  in the showBlockStyles macro (`--pb-*` only, with fallbacks).
- `[contact]`/`[subscribe]` use the same placeholder-div pattern (an inert slot
  `<div>`, never a `<form>`; `#showAudienceAssets` injects the real form — see
  Audience). `[contact]` carries a server-built `data-endpoint`; `[subscribe]`
  carries `data-list-uuid` and renders nothing without a uuid-shaped list uuid.
  On the site space `[contact]` renders no slot but a visible notice
  (`div.contact-form-unavailable`, key `shortcode.contact.siteSpace`):
  `ContactController` refuses the site space, so a form there would lose
  every message. A site inbox is a later follow-up.
- **Shortcodes in Markdown code.** The expander runs before CommonMark and
  knows nothing of Markdown code, so a registered tag in a fenced block (backtick
  or tilde), an indented code block or an inline code span is expanded like any
  other, and the HTML it produced then shows as code (CommonMark escapes it).
  `[[name ...]]` is the way to show a tag's own text. Pinned by
  `ShortcodeInCodeRenderingTest` and by shared cases in `parser-fixtures.json`
  (the optional `cards` field lists the `[firstLine, lastLine]` of each card the
  Rich editor's `cardScan.ts` must find; the Java test ignores it). Rich follows
  the expander: a column-0 whole-line tag in a fence is a card, an indented or
  mid-line one is text.
- **`[file id= title=]`** (Sites phase 4): a download card for any public
  media file of the weblog (`FileShortcode`, built like a page block:
  `BlockMarkup`, `PublicMedia`, styled in `showBlockStyles`). `DocumentKind`
  picks the icon and label from the content type, then the extension; every
  card, a PDF's too, shows that type icon (there are no document previews:
  media.md, "No document previews"). The title's link is the card's only link
  and its stretched hit area. The size is formatted
  from integers (`1.2 MB`), never through a locale. A private, foreign or
  unknown id renders nothing; a blank id leaves the text as written.
- **Page blocks** (`[hero]`, `[features]`/`[feature]`, `[cards]`/`[card]`,
  `[timeline]`/`[event]`, `[posts]`, `[section]`; Sites phase 3). They work in
  pages and posts alike, because they are ordinary shortcodes. Reference for
  authors and agents: `docs/api/README.md`, "Page blocks". Developer notes:
  - **Where they live.** `BlockShortcodes` registers the six handlers;
    `BlockSchemas` reads `block-schemas.json`, the single source of the field
    schemas (the editor's TypeScript mirror `blockSchemas.ts` is drift-tested
    against it); `BlockMarkup`, `BlockChildren`, `BlockLinks`, `BlockIcons`,
    `PublicMedia` and `ImageMarkup` are the shared helpers; the three
    container blocks extend `ChildListShortcode`. Copy none of that skeleton
    into a new block.
  - **The markup contract** is the class names the base block styles style
    (`weblog.vm`, the showBlockStyles macro, whose comment lists the markup;
    table of properties and contrast in themes-and-templates.md). A handler
    and the CSS change in one commit; `BlockClassContractTest` fails on a
    class emitted and not styled, or styled and not emitted. A card's link is
    on its title only (its stretched hit area covers the card; links in the
    body sit above it). The hero picture loads eagerly and is decorative
    (`alt=""`) when it sits behind the text.
    Only `div span p h2 h3 ul ol li a img picture source figure figcaption`
    plus `class` are used, so every block survives `HTMLSanitizer` unchanged
    (`BlockAssertions.assertSurvivesSanitizer` in each handler test). Output is
    `"\n\n" + html + "\n\n"` (`BlockMarkup.finish`), each blank line inside
    it a `<!---->` so a CommonMark HTML block does not end early (CRLF and
    fenced code with blank lines included).
  - **Markdown inside a block** is rendered by `BlockMarkup.body` with the
    same `MarkdownRenderer` the rest of the entry uses, then the whole entry
    goes through the sanitizer as always: a block body renders exactly like
    the same text outside (`BlockMarkupTest.bodyRendersExactlyLikeTheSameTextOutsideTheBlock`).
    A child's body is Markdown too.
  - **Children are not registered shortcodes** (like `[pin]` and `[q]`): the
    expander leaves `[feature]`, `[card]`, `[event]` as written and the
    container parses them out of its body with the expander's own grammar
    (`BlockChildren`). A body that is anything but whitespace and well-formed
    children (prose between cards, a different tag, a child that never closes)
    is malformed: the whole block stays as written text.
  - **Malformed means text left as written** (a handler returns null, never
    throws). Required: `hero` and `section` need a non-blank body; each child
    needs `title`; `features`, `cards`, `timeline` need at least one child.
    A missing optional input drops only that part: an image id that is
    unknown, private or another weblog's renders the block without the image
    and reports the read through `ShortcodeReads`, as `[image]` does.
  - **Every author-derived class suffix goes through `BlockMarkup.choice`**
    (`side`, `tone`, `columns`, `style`): a value outside the documented set
    falls back to the default (or no class), so an author never injects a
    class name. Unknown icon names go through `BlockIcons` against
    `block-icons.txt`: an unknown name renders no icon. Text values go through
    `BlockMarkup.esc`; no block emits `style=` or a colour an author chose.
  - **Facts worth knowing.** `[hero]` takes its button target from `href`
    (resolved by `BlockLinks`: a published page slug, with or without one
    leading slash, an http(s) URL, `mailto:` or `#fragment`; `tel:` is refused
    because the sanitizer would strip it); when `href` does not
    resolve it falls back to `file=`, a media id of any type (a PDF, a CV)
    served by permalink; no target, no button. `[posts]` lists this weblog's
    published posts newest first: `count` default 3, a value of 0 or below
    clamps to 1, garbage falls back to 3, above 12 clamps to 12; an unknown
    `category` or a blog with no posts renders the empty string (no heading).
    `[posts]` renders no excerpt (it reads no post text, so it cannot recurse);
    a post without a title is linked by its date.
    `tone` is `soft|strong|accent`; `side` is `right|left|behind`.
  - **`[subpages]`** (sites phase 6) is the seventh handler, `SubpagesShortcode`:
    no attributes, no form (a plain snippet card, no schema). It lists the host
    page's PUBLISHED, show-in-nav children in nav order (`getPublishedChildren`),
    class `pb-subpages > ul.pb-subpages-list > li.pb-subpage (a.pb-subpage-title,
    p.pb-subpage-desc)`. In a post, with no children, for a page with no id (an
    unsaved preview) or on a lookup failure it renders `""` (the failure is
    logged and reported as `readFrom(null)`, so it is never cached). It reads
    only its own weblog, so a child's save moves the `lastModified` that expires
    it; the editor preview's scratch page carries the stored page's id.
  - **Nesting.** `[section]` holds any blocks and prose: the expander
    expands depth-first, so an inner block is HTML by the time the section
    renders. Beyond the expander's depth limit (10) the inner text stays as
    written; a hundred cards render without recursion trouble.
  - **Freshness.** A `[posts]` list is kept in the entry HTML cache until
    `weblog.lastModified` moves; saves, publishes, category renames and
    deletes, and the scheduled-publish task all move it
    (`PostsShortcodeFreshnessTest`). A failed lookup reports `readFrom(null)`
    so the degraded text is never cached.
  - **Forms.** Insert on a block opens a form (admin-ui.md, "Block forms").
    A new block must add its card (`ShortcodeCard` with its `schema`), its
    entry in `block-schemas.json` and `blockSchemas.ts`, and a case in the
    shared `block-forms.json`.
  - **Shared test fixtures.** `shortcodes/parser-fixtures.json` pins the
    expander grammar for Java (`ShortcodeParserFixturesTest`, which runs
    `walk` with silent handlers) and TypeScript (`shortcodeParser.test.ts`).
    To add a case, append an object to `cases` with `name`, `names` (the
    registered tag names), `text` and `expect` (each tag the walk reports, inner
    first: `name`, `attributes` as pairs, `body` or null); when the body holds
    an escape (`[[x]]`) the Java walk reports it unescaped, so also give
    `written` (the body as written) for the TypeScript side. Run both suites.
    `shortcodes/block-forms.json` is the editor's form contract, read by
    `blockModel.test.ts` and `BlockFormFixturesTest`: each entry has `block`,
    `values`, `extras` and `text`, plus `note` (why the case exists), and for a
    container `items` (each `lead`, `values`, `extras`) and `tail`; the Java
    reader treats an absent value as empty and substitutes a real media id for
    `m1`, `m2`, `m3`.
- `[[name ...]]` / `[[/name]]` escape a registered shortcode to literal text;
  unknown names and malformed input pass through byte-for-byte.
- New handlers implement `ShortcodeHandler` and register in
  `ShortcodeExpander.builtIn(...)`; the required `ShortcodeCard` (label + snippet) feeds the
  editor's Insert menu, so a new shortcode cannot ship undiscoverable.
- **A published entry's expanded HTML is kept** (`EntryHtmlCache`, see
  themes-and-templates.md, "Entry HTML cache") until its weblog's
  `lastModified` moves, so a handler's output may depend only on the entry,
  its own weblog's data, and the site/context url. A handler that reads
  anything else overrides the four-argument `render(..., ShortcodeReads)`
  and reports it: `[image]` reports its media file's weblog (the id is
  global, so it may be another weblog's, whose changes never move this
  stamp), and `[image]`/`[gallery]`/`[map]` report `readFrom(null)` when a
  lookup throws (the expander does too when a handler throws), so the
  degraded "left as written" output is never kept. A
  reported foreign or null read makes that render uncached.
