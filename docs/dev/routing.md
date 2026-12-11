# Routing: redirects and virtual hosts

Developer notes moved out of `CLAUDE.md` (which is sent with every
request) so they are read only when this area is being changed. Section
names are unchanged, so an older "see CLAUDE.md, <section>" pointer
resolves through the index at the end of `CLAUDE.md`.

## The site root

`/` reaches `index.jsp` (the welcome file; the dispatcher serves `*.rol`
only), which forwards wherever `FrontDoor.forwardPath` says. With
`site.frontpage.page` set, that is the site page of that slug
(`/pressroom-ui/rendering/page/site-space/<path>`, the page's full path with
each segment encoded, so a front door under a parent forwards as
`.../site-space/guides/berlin`) when it is published, and
the discovery front page when it is not (deleted, a draft, a failed lookup):
`/` is never a 404 or a 500 (a locale-shaped slug, saved before such slugs
were refused, falls back too: the page servlet would read it as a locale).
Global Config keeps a stale stored slug as a selected "unpublished" option so
an unrelated save does not clear it; a change to the site name, short name or
description (like the front door, privacy link and absolute URL) touches every
weblog and the site space so cached pages expire. Unset, with `site.frontpage.weblog.handle` set, it
forwards to that weblog's rendering. Both empty, it forwards to the
discovery front page, `/pressroom-ui/rendering/page/site-space/page/discovery`
(`FrontDoor.DISCOVERY`): the site space's `discovery` template, fed by
`$discovery` (`DiscoveryModel`, the picker's selection wrapped), in the
shared `templates/weblog/discovery.vm`, the same page whatever the site's
theme (a forked theme may still ship its own `discovery`; no bundled theme
does since the 2026-11-03 redesign; themes-and-templates.md).
Its canonical is the site root (`PageModel.getCanonicalUrl`), and with no
eligible weblog it shows the directory's empty message (`siteDirectory.empty`).

The fallback is the directory instead, `/pressroom-ui/siteDirectory.rol`
(`SiteDirectoryController`, a public page with the site description and the
enabled, active weblogs by name, plus a "choose a front page" link for an
admin), only when there is no site space to render discovery in: before
bootstrap, before the site space exists, or when looking it up fails. `/`
used to forward to the setup page, which is admin-only, so on a site with no
front page every reader got the sign-in form.

Site pages answer at `/<slug>` and, under a parent, `/<parent>/<slug>` on
the site host: `WeblogRequestMapper`, after the reserved-path and blog-handle
checks fail (a blog handle wins), on a path of one to `PageTree.MAX_DEPTH`
segments with no trailing slash, looks the LAST segment up among the site
space's PUBLISHED pages (`FrontDoor.publishedSitePage`, the rule `/` uses
too). In a two-segment path each segment's shape is checked first (not
reserved, not locale-shaped, not blank), with no lookup for one that fails;
a lone segment is looked up as it always was. When the page's path
(`WeblogPage.getPath()`) is the one asked for, the request is forwarded as
`/pressroom-ui/rendering/page/site-space/<path>`, segments as they came; when
it is not (the page moved, or was asked for under the wrong parent), the
answer is a 301 to its address from the URL strategy. A published child of a
draft or trashed parent is served at its path. A draft holds its
slug against blogs but declines here and 404s like any unknown path; as the
front door's page it must not answer a permanent 301 to a root showing the
directory. Never on a custom domain, where `/<slug>` is that blog's Page. The
front door's own (published) slug answers 301 to `<ctx>/`, at any depth. The lookup costs
no query once warm: the published pages are remembered by id, the site space
through the handle cache, and its absence by `JPAWeblogManagerImpl` until
`getOrCreateSiteSpace` creates one. "Is this the front door's
page" is one comparison, `WebloggerRuntimeConfig.isFrontDoorPage` (the
property trimmed, the slug exact), shared by the mapper, `FrontDoor` and
the URL strategy, so the 301 and the links never disagree. `PageServlet`
serves the site space only to a FORWARD dispatch, and only a
`WeblogPageRequest` (and the resource, media and search requests) parses
its hyphenated handle, and each of those servlets has the same FORWARD
gate, so `/pressroom-ui/rendering/{page,feed,search,...}/site-space/...`
requested directly is a 404. The handle form `/site-space/<a>/<b>` is a 404
as before.

The site space's ASSETS keep the handle. Its pages live at the root, but the
url strategy (`MultiWeblogURLStrategy.assetRoot`) builds the theme
stylesheet and custom templates, theme resources and media files as
`<ctx>/site-space/{page,resource,mediaresource}/...`, because they reuse the
per-weblog asset routes; at the root, `<ctx>/page/x.css` would be the site
page "page" with more after it, and every site page rendered unstyled with
broken `[image]`s. The mapper forwards exactly those three contexts under the
handle (with data, no locale, no trailing slash, GET) to the page, resource
and media servlets; every other `/site-space/...` url (the bare handle, a
slug, entry, feed, search, category, tags, date, and `page/discovery`,
whose one address is `/`) declines and 404s (the site's search has its own address, `/search`, below).
`WeblogResourceRequest` and `WeblogMediaResourceRequest` admit the handle
like `WeblogPageRequest`, and `ResourceServlet`/`MediaResourceServlet` carry
the same FORWARD gate as `PageServlet`. Under the handle the `page/`
context serves the theme stylesheet's link and the discovery template only
(`PageServlet.selectTemplate`; discovery reaches it only through `/`'s
forward, since the mapper declines it), so frontpage's `directory` template
is not a site address. The preview strategy's root already
names the handle, so its `assetRoot` adds nothing.

Site-wide search answers at exactly `<ctx>/search` (with or without `?q=`)
on the site host: the address `MultiWeblogURLStrategy.getWeblogSearchURL`
already built for the site space (its root has no handle), and so the
"Search the whole site" link and the front page's search box. The mapper
checks it BEFORE the reserved-word skip (`search` stays in
`pressroomProtectedUrls`, so no blog can take the handle) and forwards it
through `calculateForwardUrl` to `/pressroom-ui/rendering/search/site-space`
when the tier is bootstrapped and a site space exists. It declines, the 404
it was before, with no site space, before bootstrap, when that lookup
throws, for a POST, and for `/search/`, `/search/<anything>`,
`/<locale>/search` and `/site-space/search`. On a custom domain `/search`
is that blog's own search, and `/<handle>/search` is unchanged.
`WeblogSearchRequest` admits the site-space handle and `SearchServlet`
carries the same FORWARD gate as `PageServlet`, so the search servlet's own
path with the handle is a 404. The page itself: discovery.md, "Site search".

Empty is a real choice, not a gap: Global Config's front-page menu starts
with "None", and a save never fails over that field. With no weblogs the
menu used to render with no options, which a browser does not submit, and
the save refused every other setting with "Property
site.frontpage.weblog.handle is null".

## A blog's front door and `/posts`

A blog can make one of its own published pages its root (design:
`docs/superpowers/specs/2026-11-15-ordering-strands-pages-design.md`).

- **State**: `weblog.front_page_id` (V049, `varchar(48)`, FK to
  `pressroom_weblogpage` `ON DELETE SET NULL`), `Weblog.frontPageId`. A front
  door is active **exactly when it is set** (`Weblog.hasFrontDoor()`, which is
  also false for the site space: the site root stays with `FrontDoor`). It is
  kept truthful at the write, in `JPAWeblogPageManagerImpl`: saving the front
  page with any status but PUBLISHED, or removing it (`removePage`,
  `removePages`), clears the id in the same save and bumps `lastModified`.
  Republishing does not restore it. The set side is checked by
  `WeblogSettingsRules.checkFrontDoor` (a published page of this blog; a
  draft, another blog's and an unknown id are one refusal).
- **The request path never trusts the id**: `WeblogPageRequest.resolveFrontDoor()`
  (called by `PageServlet` just before `generateKey`, so the root takes the
  cache key and template branch of the page's own address; it sets the page
  path to the front page's full path, so a front page under a parent shares
  the key of `/<handle>/<parent>/<slug>`) looks the id up among
  `getPublishedPages(weblog)` and falls back to the post list when it does not
  resolve (a row changed behind the app's back, a lookup failure). **Never a
  404 at a blog root.**
- **Only the plain root renders the page**: no pathInfo, no locale, no view,
  and no `page` > 0, `cat`, `date` or `entry`. A root carrying a listing
  parameter still lists, so old paging and category links keep working.
- **`/<handle>/posts`** always lists posts, front door or not, and takes the
  root's query parameters (`page`, `cat`, `date`; never `entry`/`anchor`). It
  is not a new `context`: the request's context stays null, so everything that
  asks "is this the home listing" (pins, the "All" category, the default
  template) holds. `posts` is in `ReservedSlugs.RESERVED` and is a
  `WeblogRequestMapper.FORWARD_TARGETS` key (every reserved word is a key);
  `/posts/` is a 404 (`slashMisplaced`), `/posts/<x>` is declined.
- **Canonical URLs**: the listing's canonical is the URL strategy's collection
  URL (`getWeblogCollectionURL`): the root with no front door, `/posts` with
  one, paging kept (`/posts?page=N`), so `/` with `?page=2` canonicalises to
  `/posts?page=2`. The front page's URL (`getWeblogStaticPageURL(weblog, page,
  true)` overload, which compares against the id because the slug cannot say)
  is the root while it is the front door; `/<handle>/<slug>` still renders it,
  with the root as canonical.
- **Sitemap** (`SeoController`): the root is listed once, only while the front
  page is indexable and not canonical elsewhere; with a front door `/posts` is
  listed too; the front page never appears at its slug. When the id resolves
  to no published page, only `/posts` is listed (the root's canonical is
  `/posts` then). The site-pages sitemap is unaffected.
- **Always the listing**: locale roots (`/<handle>/<locale>/`) list posts even
  with a front door, and the theme preview (`PreviewURLStrategy`,
  `/preview/<handle>/...`) does not resolve the front door either: its root
  lists posts, and its collection URL is `/preview/<handle>/posts?theme=...`
  once a front door is set. Both are deliberate and unchanged behaviour, not
  gaps.
- **Virtual hosts and context paths**: nothing assumes `/<handle>/`; the
  mapper keeps locale and context for `posts` as for other forward targets,
  and the browser suite (`FrontDoorIT`) is run at both context paths.

## Nested page paths (sites phase 6)

A page under a parent answers at its path: `<ctx>/<handle>/services/photography`
on the main host, `<ctx>/services/photography` on a custom domain (spec
`docs/superpowers/specs/2026-11-28-sites-phase6-page-hierarchy-design.md`).

- **Mapper**: `calculateForwardUrl` forwards an unknown context with exactly one
  data segment (`/<a>/<b>`, after the optional locale) as the `PAGE_PATH`
  target: context, data and locale kept. It still declines a deeper path
  (the migration seam: `/2019/05/old.html` is unchanged) and a path with a
  segment no page could carry (reserved, blank, malformed encoding:
  `WeblogPageRequest.isPageSegment`), so the redirect seam answers those as
  before. `/posts/<x>` stays declined, a trailing slash is `slashMisplaced`,
  POST declines. No clash is possible: a first segment is a context word or a
  slug, and slugs are never context words or locales.
- **Two-segment probes cost a page lookup now.** `/<handle>/wp-admin/setup.php`
  and the like used to be the mapper's decline (the rules, then the plain
  container 404). They now forward to `PageServlet`, which looks the last
  segment up among the published pages (one database lookup, memoized for the
  request; a cache miss, since a 404 is never cached) and, finding none, answers the decided 404
  with the weblog's name and address for the error page (the themed 404, as
  for `/<handle>/<unknown-slug>`). The rules are still consulted first at that
  seam, so nothing an owner wrote stops answering. A deeper probe
  (`/<handle>/a/b/c`) is still declined by the mapper.
- **Page request**: the `default` branch of `parseContextArgument` sets
  `pagePath` (`a/b`, each segment decoded) and `pageSlug` (the last segment);
  a top-level slug's path is the slug. A segment that is reserved, blank, or
  decodes to a slash is an `InvalidRequestException` at either depth (a slash
  would make `/a%2Fb` read as the path `a/b`). `getWeblogPageContent()`
  resolves the slug among the PUBLISHED pages as before, then compares the
  page's `getPath()` with the path asked for: a mismatch is no content and the
  page is remembered as `getMovedPage()`. A draft is neither.
- **The moved page's 301**: at `PageServlet`'s `selectTemplate == null` exit,
  AFTER the redirect rules (an owner's rule wins), a request with a moved page
  answers 301 to `getWeblogStaticPageURL(weblog, page, true)` plus the
  reader's query string (`RedirectResponder.originalQueryString`). That covers
  a re-parent and its reverse, a renamed or deleted parent and a wrong parent,
  with no rule minted and no chain. It is still the decided-404 seam, not a
  new one, and it returns before anything is rendered or cached.
- **Cache key**: `CacheKeys` writes the requested path as one encoded
  segment, `/pageslug/<encode(path)>` (`/` as `%2F`), so a top-level key is
  unchanged and a wrong parent never reads the bytes of the real path. A
  moved page's old bytes expire because the move went through `savePage`.
- **Locale**: a two-segment path after a locale (`/de/a/b`) now reaches the
  page servlet instead of the mapper's decline, which consulted the rules
  with the locale. So `PageServlet`'s seam asks for the path as the reader
  wrote it first (`/de/a/b`), then without the locale (`/a/b`, as it always
  did for `/<locale>/<slug>`): a migrated localised rule still answers.
  A side effect: `/de/old` now also consults a rule sourced at `/de/old`
  before `/old`. The moved page's 301 drops the locale on purpose
  (`/de/photography` 301 to `/services/photography`): multi-locale weblogs are
  gone, so a locale view is never served (`PageServlet.rejectionReason`) and
  keeping the locale would 301 the reader onto a 404
  (`PageServletMovedPageTest.aLocalisedOldAddressAnswersTheServedAddressWithoutTheLocale`).
- **Encoded segments**: the mapper decodes the raw URI once to judge a
  segment's shape; the page request decodes the container-decoded path once
  more, as it always did for a top-level slug. So `/<handle>/a%2Fb` and
  `/<handle>/a/b%252Fc` are plain 404s (no rule consulted): no slug holds a
  `/`, and an encoded slash must never share a cache key with a real path.
- **Old addresses on every host**: the inferred 301 is absolute, from the URL
  strategy (`site.absoluteurl`, or `https://<domain><ctx>` for a custom
  domain), as is the site host's mismatch 301; the site front door's 301 stays
  `<ctx>/` from the request. A conditional GET of a moved address can still
  answer 304 before the 301, as on any 404 path. `PageHierarchyIT` drives all
  of this against the WAR at `/` and `/pressroom`.

## Redirects (301s for URLs that would otherwise 404)

`pressroom_weblog_redirect` (V028) maps one weblog-relative path to another
(301). Spec: `docs/superpowers/specs/2026-08-24-url-redirects-design.md`;
`docs/api/README.md`'s API section is the admin surface (deliberately no JSP
screen).

- **A rule is consulted ONLY where a 404 is already decided.** Four seams,
  all via `RedirectResponder.answer`: `PageServlet`'s
  `selectTemplate == null` and `rejectionReason != null` exits,
  `WeblogRequestMapper`'s two `sendError(SC_NOT_FOUND)` sites and its
  `calculateForwardUrl == null` decline. So a rule cannot shadow live content
  (`RedirectServingTest.aRuleCanNeverShadowLiveContent`, and its nested-path
  twin). At `selectTemplate == null` the rules go first and the moved page's
  inferred 301 second ("Nested page paths"). **Never add a
  fifth call site that has not already decided to 404.** The mapper's decline
  holds only by argument, so it is pinned too.
- **Every failure around a redirect degrades to the decided 404, never a
  500.**
- **The Location derives from the WEBLOG, never the request**:
  `URLStrategy.getWeblogURL` root + target + the original query string (via
  `PageServlet`'s forward attributes). Custom domains and the context path
  are the strategy's, never reimplemented.
- **One hop, enforced from both ends at save time** (a rule may neither
  begin where one ends nor end where one begins), plus open-redirect
  refusals: `//` prefix, schemes, query strings, backslash, control chars,
  external targets. Paths are normalized alike at save and match
  (leading `/`, trailing slashes stripped): `/old` and `/old/` are one rule.
- **Renaming a page's slug mints a `SLUG_HISTORY` rule** via
  `WeblogRedirectManager.recordRename`, from `savePage` in the SAME
  transaction, in order: delete rules on either slug, re-point rules
  targeting the old slug at the new one (or one-hop breaks under repeated
  renames), then mint; A→B→A converges to one rule. The old slug is
  `WeblogPage.loadedSlug`, a JPA post-load snapshot.
- **Entry anchors are immutable after create, so there is no entry-side hook** —
  The entry editor has no anchor field; `createAnchor` fires only when unset. The API's
  `anchor` sets one at create only (`EntryFieldRules.isValidAnchor`).
  Migrated permalinks are manual rules. An anchor is unique per weblog
  (V035's index plus a lock at create; `database.md`, "Entry anchors").
- **Hit bookkeeping is best-effort**: `recordHit` is one JPQL
  `UPDATE ... hit_count = hit_count + 1` (no load-modify-store) in its own
  try/catch. `hitCount`/`lastHitAt` are on the API list.
- **Every served redirect and rule mutation logs one INFO line on logger
  `pressroom.redirects`** (`WeblogRedirectManager.LOG_NAME`): rule id, origin,
  requested URI + query string, target, referer, user-agent — the last
  two attacker-controlled: `{}` slots only, nothing after them.
- **JPA trap**: `getNamedQuery` sets `FlushModeType.COMMIT` (queries never
  see pending writes), so `recordRename`'s mint-after-remove validation reads
  through `getNamedQueryCommitFirst` (AUTO), or a legal rename is refused for
  colliding with a rule just deleted. The hot `resolve` path stays no-flush
  on purpose.
- `removeWeblog` cascades `WeblogRedirect.removeByWeblog`;
  `WeblogOwnership.redirect` is the fifth by-id ownership member, used by
  `RedirectsApi` (404 never 403, POST permission, no update verb — delete and
  recreate).

## Virtual hosts (per-weblog custom domains)

A weblog with `weblog.custom_domain` set is served at that hostname's root:
`https://berlin.thelocalwiki.com/entry/x`, not
`https://blog.example.com/berlin/entry/x`. Spec:
`docs/superpowers/specs/2026-08-18-virtual-host-support-design.md`.

- **Resolution is host-first in `WeblogRequestMapper`, and the forward url
  still carries the handle**, so `PageServlet`, `WeblogPageRequest`, pagers,
  models and caches never learn vhosts exist. `VirtualHostRegistry` holds the
  hostname→handle map in memory (invalidated in `saveWeblog`/`removeWeblog`
  and again after their commit; since 2026-11-03 a build that an
  invalidation overtook, or one made inside a unit of work with uncommitted
  changes, answers its own read and is not kept, so a reader that started
  before a commit can no longer reinstall the old map),
  so it works before `PersistenceSessionFilter` and `ControlPlaneHostFilter`
  can sit at filter order **35**, ahead of Spring Security (40), whose login
  302 would otherwise mint a session and CSRF token on the custom domain.
- **A weblog answers on one hostname; its `www` twin is a 301.** When a Host
  matches no weblog but its twin does (`www.` added, or taken off while more
  than one label remains), `ControlPlaneHostFilter` answers a 301 to
  `https://<custom domain>` plus the request URI (context path included) and
  query, ahead of the control-plane rule, so an operator may route both
  spellings to the origin. Never for the site's own host, and not at all
  while `site.absoluteurl` is unset (the site host is then unknown).
  `VirtualHostRegistry.twinHostFor` holds the rule.
- **Generated urls derive from the WEBLOG, never the request**:
  `WeblogPageCache` keys on the handle and `#showSeoHead` bakes absolute
  canonical/`og:url` values into those bytes, so a request-derived url would
  stamp one host's canonical onto the other. All ten weblog-content url
  methods root through `MultiWeblogURLStrategy.getWeblogURL`;
  `AbstractURLStrategy`'s six `/pressroom-ui/` methods are control plane and
  must **not** become domain-aware.
- **Reserved handles.** `pressroomProtectedUrls` (read by `ProtectedPaths.site()`, so weblog creation and
  site-page slugs share it, and by the mapper) also reserves `scripts`, `styles`, `error`, `admin`, `login`,
  `logout`, `feed`, `actuator` and `sso`; none is in `appProtectedUrls`. A weblog that already holds a
  newly reserved handle is no longer served at `/<handle>` on the site host (the mapper skips the first
  segment); creation rules never touch it, and its custom domain still works.
- **`appProtectedUrls` is a strict subset of `pressroomProtectedUrls`**, which
  mixes application paths (`pressroom-ui`, `api`, `themes`, `webjars`,
  `robots.txt`, `sitemap.xml`, `newsletter`) with weblog request contexts
  (`page`, `search`, `resource`, legacy `flavor`/`rss`/`atom`/`language`). On
  the site host a context is the SECOND segment (`/<handle>/page/x`); on a
  custom domain it is the FIRST, so reserving it there declines
  `/page/<theme>.css` and renders every vhost page unstyled. Only
  `appProtectedUrls` applies in vhost mode; only the `isWeblog()` half of the
  guard is skippable.
- **A custom-domain url still carries the servlet context path**: under a
  prefix its root is `https://host/pressroom/`, not `https://host/`.
  `getWeblogURL`, the mapper's path-form 301 and `SeoController.robots()`
  got this wrong; `ControlPlaneHostFilter` is right because
  `site.absoluteurl` carries the context path by convention.
- **`/pressroom-ui/rendering/**` and `/newsletter/**` are exempt from the
  control-plane redirect.** `ContactController`
  (`/pressroom-ui/rendering/contact.rol`) and `NewsletterController`
  (`/newsletter/subscribe`) are `fetch`-posted under `connect-src 'self'`; a
  redirect to the site host is cross-origin (CSP-blocked; a POST 301 has no
  body), breaking every `[contact]`/`[subscribe]` on vhost weblogs.
- **`site.absoluteurl` is required once any weblog has a custom domain**,
  read directly (`getPropertyWithConfigFallback`: the row, then
  `PRESSROOM_SITE_ABSOLUTEURL`) — never `getAbsoluteContextURL()`, whose
  `InitFilter` fallback can itself be a custom domain. Unset, the filter
  serves rather than redirects: never a loop.
- **One blog, one address.** A blog with a custom domain is served only
  there: on the main address its path form (`/<handle>/...`) answers the 301
  below before any rendering, so its bytes are never rendered or cached in
  platform form (`OneBlogOneAddressTest`), and `/pressroom-ui/**` asked for
  on the domain is 301'd to the main address (`ControlPlaneHostFilter`).
  That is what lets the chrome mode be a function of the weblog alone.
- **Chrome mode: a custom-domain blog is a site** (sites phase 1). Its pages
  carry no platform chrome (site bar, sign-in and account links, reader
  controls, More from the site, other blogs in Nearby and search, the
  colophon's version, the comment form), decided from the weblog
  (`Weblog.hasSiteChrome()`, never the request), so both hosts share one
  cached page, the owner's preview on the main address renders as the site
  (`SiteChromePreviewTest`), and setting or clearing the domain flips the
  next render (`SiteChromeDomainFlipTest`). No per-blog opt-out; the site
  space is never a site. Templates: `themes-and-templates.md`, "Site
  chrome".
- **The owner's preview plays a custom-domain blog's video and audio from
  the preview's own media route.** The preview (the preview servlet and the
  editor's entry and page preview routes) runs on the main address, where the
  domain's `/mediaresource/<id>` is nobody's and the path form 301s to the
  domain. So a render inside `PreviewRendering` gives a custom-domain blog's
  players `<ctx>/pressroom-ui/authoring/preview/<handle>/mediaresource/<id>`
  (`AvMarkup`; the shape `PreviewURLStrategy` gives every media URL, and one the
  sanitizer admits), which `PreviewServlet` forwards to the media servlet for
  the weblog's editors and 404s for anyone else. Such a render is never kept:
  `EntryRenderer` neither reads nor writes its entry cache inside one, and the
  preview never passes the page or feed caches. The published page keeps
  `/mediaresource/<id>` (`CustomDomainPreviewMediaTest`; in a browser,
  `VideoAudioIT.theOwnersPreviewOfACustomDomainBlogPlaysItsVideo`).
- The path form 301s (never `sendRedirect`, whose 302 tells crawlers not to
  transfer ranking). The site sitemap index **omits** custom-domain weblogs:
  an index may only reference its own host's sitemaps.
