# Sites phase 6: page hierarchy (design)

**Date:** 2026-11-28. **Status:** designed by delegation ("Design phase 6 as well as
you can yourself"). Every decision is made here with its reason. The ones an owner
might want to revisit are listed under "Calls I made", and none of them blocks
building. Parent spec: `2026-11-28-sites-from-pages-design.md` ("Phase 6",
"Constraints", "Anti-goals", and Phase 1's "The menu"). Read with
`2026-10-25-site-pages-front-door-design.md` (site pages, `PageReference`), and
with `docs/dev/entries.md` "Pages" and `docs/dev/routing.md`.

## Why

jakefear.com wants `/services/photography`, and Maiia's site wants `/work/weddings`.
Today a page lives at exactly `/<slug>`, the menu is one level, and a section page
has no way to say what sits under it. The roadmap fixes four things for this phase:
a page may have a parent, which gives nested addresses, one level of menu
dropdowns, breadcrumbs and BreadcrumbList JSON-LD. The clash with the
`handle/slug` page-reference form must also be settled, and strands stay as they
are.

## Goals

- A page of a blog, or of the site space, may name one parent page of the same
  weblog. Its address becomes `<parent path>/<slug>`.
- Each existing address keeps working. A page that moves (re-parented, renamed,
  or with a renamed parent) answers 301 from where it was.
- Menus get one level of dropdown, in all five themes, keyboard-operable with no
  script. (Amended by the whole-phase review: one small inline script closes an
  open dropdown on Escape or an outside click; criterion 13.)
- A child page shows visible breadcrumbs and emits BreadcrumbList JSON-LD.
- Full parity across the editor, the Pages screen, the REST API and MCP.
- **Nothing changes for an existing blog until an owner gives a page a parent.**
  No row has a parent at upgrade, and every rendering golden stays byte-identical.

## Non-goals

- Trees deeper than two levels (see Data, "Depth").
- Dropdown items that are not child pages: categories, outside URLs or arbitrary
  pages under a menu heading (see Menu, and "Calls I made").
- Hover-opened menus, script-driven menus and mega-menus.
- Moving a page to another blog or between a blog and the site space.
- Previous/next between sibling pages. That is what strands do.
- A page-tree endpoint. The page list carries `parent` and `path`, which is
  enough to build a tree.
- Site-page write access over the API (still the front-door spec's open
  follow-up). Site pages get hierarchy through the admin UI only.
- Posts with parents. Posts keep their chronology, categories and strands.

## Anti-goals

- A second slug namespace, or any stored reference whose meaning changes on
  upgrade.
- A dropdown, breadcrumb or child list that links to a 404 (a draft, trashed or
  deleted page).
- An address the cache can serve for a page that has moved, or two live
  addresses for one page.
- A redirect rule that shadows live content (`RedirectServingTest`'s invariant
  holds).
- Content structure moved into the database. The parent is a page *setting* (it
  sits beside the slug, nav order and strand flag) and decides only the address,
  the menu and the crumbs. Nothing inside a page's text moves into rows.

## Approaches considered

**A. A parent column, slugs still unique per weblog, the path computed (chosen).**
`pressroom_weblogpage.parent_id` holds the parent. The slug stays unique across
the whole weblog (the existing `(weblogid, slug)` index). A page's path is its
ancestors' slugs plus its own, computed at the time it is needed. Because the
last segment alone identifies the page, every slug-keyed lookup in the codebase
keeps its meaning:
- `getPageBySlug`
- `BlockLinks`
- `PageReference` and `site.privacy.page`
- `site.frontpage.page`
- the API's `slug`
- `recordRename`

A request is resolved by its last segment and then checked against the real
path. The cost is that two sections cannot both have a child slugged `faq`.

**B. Slugs unique among siblings, with a stored path unique per weblog.** This
gives the most freedom in addresses. But every slug lookup above becomes
ambiguous and must move to paths. Stored references (the privacy setting, block
`href`s in page text, `site.frontpage.page`) would need a migration. Each rename
would have to rewrite every descendant's stored path. Rejected: the cost lands
on everything that works today, for one naming freedom that small sites rarely
need.

**C. Slashes in the slug (`services/photography`), with no parent column.** This
needs the least data. But it breaks the slug-shape rule (`SLUG_HAS_SLASH`), the
`PageReference` grammar and the per-segment reserved checks. Renaming a section
would rename every child, and nothing records that a parent exists (string
prefixes only), so neither the menu nor the crumbs could be built safely.
Rejected.

## The design

### Data

- **Column:** `pressroom_weblogpage.parent_id varchar(48) NULL`, FK to
  `pressroom_weblogpage(id) ON DELETE SET NULL`, with an index on it.
  `WeblogPage.parent` is a `ManyToOne` to `WeblogPage` (pojo to pojo; nothing
  imported from the business tier). A null parent means a top-level page.
- **Same weblog only.** `PageRules.parentProblem` checks this, and `savePage`
  re-checks it as a `WebloggerException` backstop, as it does for slugs. The
  parent must be a live (not trashed) page of the page's own weblog, and is
  resolved through `WeblogOwnership.page`. An unknown, foreign or trashed id, or
  the page itself, is one refusal: `parent.invalid`, a 400 on `parent`. One
  answer for all of these, so a token learns nothing about another blog.
- **Depth: two levels** (`PageRules.MAX_DEPTH = 2`: a top-level page and its
  children). A page may take a parent only when:
  1. the parent has no parent itself, and
  2. the page has no children of any status, the trash included (as strand parts
     count the trash).
  Otherwise the save is refused with `parent.tooDeep` (400 on `parent`). Why two:
  - It matches the menu exactly (an item plus one dropdown level), so every page
    in the tree can be reached from a menu.
  - Crumbs stay short (Blog › Section › Page).
  - Both target sites need exactly this.
  The data model does not limit depth. The ancestor walk in `parentProblem` is
  generic: it refuses cycles and fails closed on a chain longer than
  `MAX_DEPTH + 1` (corrupted data). Raising the limit later changes a constant,
  the menu rule and tests, with no migration.
- **Cycles** are refused by the same walk: a page can never be its own ancestor
  (`parent.invalid`). At depth two the only cycle reachable through the rules is
  the page naming itself, and any other is already caught as `tooDeep`. The walk
  is still generic, so raising the depth cannot open a hole.
- **Lifecycle of a parent.** "Children" below means its direct children, whatever
  their status.

  | Parent event | Children |
  |---|---|
  | Unpublished (draft) | Unchanged: they keep their parent, status and address and stay served. |
  | Trashed | Unchanged, as above. The trashed parent keeps its slug, so their addresses stay valid. |
  | Restored | Nothing to do: they never left. (The parent returns as a draft, as every restore does.) |
  | Deleted for good (`removePage`, including the trash purge) | Re-parented to the deleted page's own parent (at depth two, top level) in the same transaction, by a bulk update. That update evicts or refreshes managed children, as `clearStrandByPage` does. The FK's `SET NULL` is only a backstop. The old addresses 301 (see "Old addresses"). |
  | Re-parented or renamed | Children follow: their paths are computed, so they move with it, and their old addresses 301. |
  | Weblog removed (`removePages`) | The bulk delete with the self-FK `SET NULL` needs nothing extra (test it). |

  A published child of an unpublished or trashed parent is served at its address,
  stays in the sitemap and in search, and its crumbs omit the parent (see
  Breadcrumbs). It drops out of the fallback nav and out of its parent's dropdown,
  because both are reached only through the parent. The Pages screen marks such a
  row ("Parent is not published").
- **Front door pages.** A blog's front page (`weblog.front_page_id`) and the site's
  front-door page (`site.frontpage.page`) may be parents, and may be children.
  Nothing is special about their paths: a child of front page `home` is
  `/home/<child>`. The front page itself is still served at the root, with its own
  path rendering it (blog) or answering 301 to `/` (site), at any depth. Every
  link to a front page is still the root (`getWeblogStaticPageURL(Weblog,
  WeblogPage, …)`). The editor's parent picker shows the resulting address, so an
  owner sees `/home/x` before choosing it. The front page has no visible crumbs.
- **Revisions** hold title and content only. Restoring one never changes a page's
  parent, as it never changes its slug.
- **Strands coexist untouched.** A strand page may have a parent (that moves its
  address: the strand bar and "All parts" links follow through the URL strategy)
  and may have child pages. Parts are posts and never have parents. A strand is
  ordered parts; hierarchy is addresses, the menu and crumbs. The two relations
  never read each other. Site pages still have no strands.

### Addresses

- **Path:** `WeblogPage.getPath()` is the ancestors' slugs, then the page's own,
  joined by `/`. Examples: `services/photography`; `about` for a top-level page.
  This is the weblog-relative address before the URL strategy adds the root.
  - On the main host: `<ctx>/<handle>/services/photography`.
  - On a custom domain: `https://<domain><ctx>/services/photography`.
  - Site space on the site host: `<ctx>/guides/berlin`.
  - The front page: the root, as today.
- **The URL strategy is the one builder.** `MultiWeblogURLStrategy.
  getWeblogStaticPageURL(Weblog, WeblogPage, boolean)` emits the path, with each
  segment encoded separately (`URLUtilities.encode`). The front-door rules come
  first, unchanged. `PreviewURLStrategy` inherits it.
- **The slug-string overload** (`getWeblogStaticPageURL(Weblog, String, boolean)`)
  stays for a slug that names no page: `PageReference`'s "not yet" case. Every
  caller that holds a page moves to the page overload:
  - the frontpage theme's `_header.vm` site tabs (`$url.staticPage($navPage.slug)`
    becomes `$url.staticPage($navPage)`)
  - `weblog.vm`'s second nav loop (about line 2814)
  - `AdminUrls` line 77, where it has the page

  A test greps `themes/` and `WEB-INF/velocity/` for `staticPage(` with a `.slug`
  argument and fails on any match.
- **Uniqueness stays per weblog**, for any depth and any status (a draft or trashed
  page holds its slug, as today). No index changes. The cost and the reason are
  under Approach A.
- **Every slug rule applies to every page, whatever its depth.** These are
  `ReservedSlugs`, `LocaleSegment.isLocale`, no `/`, the length limit and, for the
  site space, `checkSiteSlug` (not a blog handle, a protected path or `sitemap-*`).
  The rules were per segment already. Applying them at every depth means any page
  can always be moved to the top level without a rename, and no segment of any
  path is ever a context word, a locale or a blog handle. A legacy page whose slug
  fails today's rules (saved before they existed) cannot be chosen as a parent
  (`parent.invalid`). Its own address is unchanged. `WeblogCreationRules` is
  unchanged: it already reads every site page of any status, so a child site
  page's slug blocks a blog handle as a top-level one does.

### Resolving a request

The rule: **a page path is one to `MAX_DEPTH` slug-shaped segments under a
weblog's root, whose first segment is not a context word. The last segment
identifies the page, and the rest must equal its real ancestors.**

- **`WeblogRequestMapper` (main host and custom domain).** `calculateForwardUrl`
  forwards an unknown context with exactly one data segment (`/<a>/<b>`, after the
  optional locale) to the page servlet. This uses a new `PAGE_PATH` forward
  target: context and data kept, locale kept. It no longer declines. Data holding
  a further `/` (deeper than `MAX_DEPTH`) still declines, which is the existing
  redirect seam, so `/2019/05/old.html` and other migrated deep paths behave
  exactly as before. A trailing slash on a page path is `slashMisplaced` (404,
  redirect seam), as `/about/` is today. POST still declines.

  Why this cannot clash with an existing route:
  - The first segment after the handle (and locale) is a context word
    (`entry`, `date`, `category`, `page`, `tags`, `feed`, `search`, `resource`,
    `mediaresource`, `media`, `rsd`, `posts`) or a page slug, and slugs can never
    be context words.
  - A locale is read before any of that, and slugs are never locale-shaped.
  - `/posts/<x>` stays declined.
  - `/page/<template>`, the theme stylesheet and media keep their context routes.
- **`WeblogPageRequest`.** In `parseContextArgument`, the `default` branch no longer
  throws for an unknown context. It sets `pagePath` (`a/b`, each segment
  decoded with `decodeOrReject`) and `pageSlug` (the last segment). Either segment
  being reserved, or blank, is the `InvalidRequestException` it is today.
  `getWeblogPageContent()` resolves `pageSlug` among the PUBLISHED pages, exactly
  as today, then compares the page's `getPath()` with `pagePath`. A top-level
  request has `pagePath == pageSlug`, so the comparison covers `/about` for a page
  now at `/company/about` too.
  - On a match, the page is the content.
  - On a mismatch, the content is null (the page servlet's decided 404). The
    request remembers the page as `movedPage`.
- **`PageServlet`.** At the existing `selectTemplate == null` exit, after the
  redirect rules have had their chance (`RedirectResponder.answer` first: an
  owner's explicit rule wins), a request with a `movedPage` answers **301** to
  `getWeblogStaticPageURL(weblog, movedPage, true)` plus the original query
  string. This is still a decided-404 seam, not a fifth one. A 301 is never
  cached.
- **Cache key.** `CacheKeys` (shared by `WeblogPageCache` and `SiteWideCache`)
  writes the requested `pagePath` as one encoded segment: `/pageslug/<encode(path)>`,
  with `/` encoded as `%2F`. A top-level page's key is therefore unchanged. A
  mismatched path never hits the bytes of the page's real path. A moved page's old
  cached bytes expire because the move went through `savePage` and moved
  `lastModified`.
- **Front doors.** `WeblogPageRequest.resolveFrontDoor()` sets `pagePath` to the
  front page's path, so the root keeps "the cache key and template branch of its
  page address". `FrontDoor.forwardPath` forwards the site front door as
  `.../page/site-space/<full path>`. A nested front-door page must render at `/`
  with no redirect loop (criterion 9).
- **Site host.** In `siteHostClaim`, after the restricted-word, site-space-handle
  and blog checks (a blog handle still wins), a path of 2..`MAX_DEPTH` segments
  with no trailing slash is offered to the site page lookup, as a lone segment is
  today. `answeredAsSitePage` generalises to a path:
  - Segment shapes are checked first, with no query for a reserved or
    locale-shaped segment.
  - The last segment must be a PUBLISHED site page.
  - When that page is the front-door page (`isFrontDoorPage`, last segment), the
    answer is 301 to `<ctx>/`.
  - When its path matches, the request is forwarded as
    `/pressroom-ui/rendering/page/site-space/<path>`.
  - When it does not match, the answer is 301 to its address.
  - Otherwise it declines (404).

  Site pages have no redirect rules today, and this changes nothing there. The
  site space's handle form (`/site-space/a/b`) stays a 404.

### Old addresses keep working

- **Moves need no rule.** Any address whose last segment is a published page's slug
  answers 301 to that page's real address (above). That one rule covers:
  - re-parenting (`/photography` to `/services/photography`, and back);
  - a renamed parent (`/services/photography` to `/work/photography`);
  - a deleted parent (`/services/photography` to `/photography`);
  - any number of repeated moves.

  It grows no rule table and never forms a chain.
- **A rename of the page's own slug still mints the `SLUG_HISTORY` rule**, now in
  path form. `recordRename(weblog, "/" + oldPath, "/" + newPath)`, where `oldPath`
  is built from `loadedSlug` and a new `loadedParentId` post-load snapshot, and
  `newPath` from the saved state. It runs in the same transaction and keeps the
  existing delete, re-point and mint order, so A→B→A still converges to one rule.
  A save that changes both the parent and the slug mints one rule, from the old
  path to the new path.
- **A re-parent without a rename** re-points existing rules whose target is the old
  path to the new path, and mints nothing. An old `/old-b → /b` rule then reaches
  `/a/b` in one hop. Descendants' rules are not re-pointed: they still arrive in
  two hops, which is acceptable at this depth and keeps the change small.
- Pinned: `RedirectServingTest.aRuleCanNeverShadowLiveContent` is extended to a
  nested page path. At a mismatch, rules are consulted before the inferred 301,
  so an owner's rule for an old path always wins.

### Page references (the `handle/slug` clash)

**A reference names a page by its slug, never by its address.** The grammar is
unchanged:
- `slug` is a page of the site space;
- `handle/slug` is a page of that blog, wherever the page sits in its tree;
- anything with two or more `/` is not a reference (`PageReference.parse` already
  answers empty).

Because slugs stay unique per weblog, a slug names one page at any depth, so no
new form is needed and no stored value is migrated:
- `site.privacy.page=wikantik/privacy` keeps resolving to the same page, now
  linked at its nested address if it has a parent;
- the front-door spec's planned `page="travel/start-here"` means blog `travel`,
  page `start-here`.

The clash the roadmap names cannot occur. A first segment is either a blog handle
or a site-page slug, never both (the shared namespace, checked on both sides). So
`guides/berlin`, written by someone who meant the site address `/guides/berlin`,
is read as blog `guides`, finds no blog, and is refused at save. Global Config's
existing validation applies, with its message extended: "Name a page by its slug:
`berlin` for a site page, `<blog>/<slug>` for a blog's page." Reserved and
locale-shaped words never reach the lookup as path segments, because a reference
has no path segments. `PageReference.absoluteUrl` already goes through the page
overload, so it emits the nested address with no code change beyond the strategy.

**Block `href`s** (`BlockLinks.resolve`) accept, in addition to today's `slug` and
`/slug`, a page's full path (`services/photography` or `/services/photography`).
It is resolved by the last segment and accepted only when the page's `getPath()`
equals the value. A bare child slug (`photography`) keeps resolving and links to
the nested address. A path that does not match is dropped, as an unknown slug is
today.

### Menu: one level of dropdown

- **Data shape: a page item can show its children.** `weblog_menu_item` gains
  `show_children boolean NOT NULL DEFAULT false`. On a PAGE item, `true` renders
  the page's children as a dropdown under it. On any other kind it is refused
  (`items[i].children`, 400, `ProblemCode.MENU_CHILDREN_NOT_PAGE`). Why this
  rather than child rows:
  - The page tree is the one source of truth, so a page moved under Services
    appears in that dropdown without a second edit.
  - The site space, which has no Menu screen, gets dropdowns from the same tree.
  - Sibling order is set once, on the Pages screen.

  Explicit child items can be added later as a `parent_item_id` beside this
  boolean, without breaking it.
- **Which children appear:** the parent's children that are PUBLISHED and
  `showInNav`, in `navOrder`, excluding the front page (which the blog's name links
  already). They are taken from the remembered `getPublishedPages` list, never by a
  query per item. `showInNav` is how an owner keeps a "thank you" page out of the
  dropdown. A dropdown with no visible children renders as a plain item. An item
  whose page is not published is skipped with its dropdown, as today.
- **No menu rows (the fallback nav):**
  - `PageModel.getNavPages` returns only top-level nav pages (parent null).
  - A new `getNavChildren(WeblogWrapper, WeblogPage)` gives each one's dropdown by
    the same "which children" rule.
  - With no parents anywhere, the output is byte-identical
    (`NavGoldenCharacterisationTest` stays green untouched).
  - This is also the site space's nav (frontpage theme tabs).
- **Model:** `MenuLink` gains `children` (`List<MenuLink>`, empty when none;
  JavaBean `getChildren()`, since Velocity does not see record accessors) and
  `currentSection` (a child is the page being served). `aria-current="page"` stays
  on the exact page only.
- **Markup (theme markup, not sanitized):** a parent with visible children renders
  its link, then a disclosure:

  ```html
  <li class="page-nav-item menu-item has-sub"><a href="…">Services</a><details class="nav-sub" name="nav-sub"><summary><span class="nav-sub-caret" aria-hidden="true"></span><span class="nav-sub-label">Pages under Services</span></summary><ul><li class="page-nav-item menu-item"><a href="…">Photography</a></li>…</ul></details></li>
  ```

  - The parent stays a real link, and the caret is a separate control. This is the
    disclosure-navigation pattern: Tab reaches the link, then the summary, and
    Enter or Space opens it, all with no script. One small inline script, the
    showNavSubScript macro, adds what a `details` element lacks: Escape closes an
    open dropdown and returns focus to its summary, and a click outside closes it.
    It is emitted once, inside a nav that drew a dropdown, and never otherwise;
    without it the dropdown still opens and closes from its summary.
  - The summary's text is visually hidden by the theme's existing hidden-text class
    and comes from a new message key, `weblog.nav.subpagesOf` (all bundles,
    escaped argument).
  - `name="nav-sub"` makes the dropdowns exclusive where supported. Elsewhere it is
    harmless.
  - It is never rendered `open`.

  The shared macro emits this in one place, for both menu links and fallback nav
  pages (journal, portfolio, travel, site and the fallback `templates/weblog/page.vm`).
  The frontpage theme's tabs (`fd-tabs`, which uses `<a>` siblings, not `<li>`)
  wrap a parent with children as `<div class="fd-tab-group">` (inline-flex; a span
  may not hold a `<details>`) holding the link and the same `<details>`. Comments name macros as "the showX macro", never bare.
- **Styling (each theme's stylesheet):**
  - In a horizontal nav, the open `<ul>` is an absolutely positioned panel under
    its item.
  - In a drawer or narrow layout it flows inline, indented.
  - The **site theme**: in the inline and centred headers the panel drops below
    the item. In the minimal header, and in every header at 40rem and below (the
    CSS-only checkbox drawer), the list flows inside the drawer. The checkbox
    toggle is untouched, and `<details>` works inside it.
  - Focus is visible on the summary in every palette (the existing focus ring
    token).
- **Limits:** `MenuRules.MAX_ITEMS` (50) is unchanged (children are not rows). The
  number of children is not capped at render, because truncating would hide pages
  silently. The Menu screen and the Pages screen show a hint above 10 children.

### Breadcrumbs

- **Where:** on a page that has a parent (any status) and is not the front page
  being served at the root. Top-level pages, posts and lists are unchanged, so
  every existing blog renders exactly as before.
- **Steps (one producer for both outputs):**
  1. the site front page (`DiscoveryModel.siteHomeUrl`, named `site.name`), only in
     `PLATFORM` mode (`!hasSiteChrome()`, the phase 1 rule);
  2. the blog, except for the site space;
  3. each **published** ancestor, top first;
  4. the page.

  These are passed to `BreadcrumbJsonLd`. Its existing rules then apply: a step at
  the same address as the one before it is dropped, so a front-page ancestor merges
  into the blog or site step, and fewer than two steps emit nothing. Names: blog
  name, page titles (raw, never the SEO meta title). Addresses: absolute, from the
  URL strategy. The last step is the page's canonical URL.
- **JSON-LD:** a new `$utils.pageBreadcrumbJsonLd(page, canonical, homeLabel)` beside
  `breadcrumbJsonLd`. The showSeoHead macro emits its `ld+json` block on static
  pages. Update `content-features.md` ("Not on … static pages" becomes "child
  pages only").
- **Visible:** a shared macro (refer to it as "the showPageTrail macro") renders
  `<nav class="page-trail" aria-label="…"><ol>…</ol></nav>` above the page title in
  each theme's `page.vm` (journal, portfolio, travel, site, frontpage) and the
  fallback page template. It uses the same steps. Each step but the last is a link,
  and the last is text with `aria-current="page"`. All text goes through
  `$utils.escapeHTML`, and a new key `weblog.breadcrumbs` gives the label. It is
  styled quietly per theme.

### Sitemaps, canonicals, search, child lists, cache

- **Sitemaps** (`SeoController.appendPages`, the site-pages sitemap): unchanged
  code. The `loc` comes from the strategy, so it is the nested address. A published
  child of an unpublished parent is listed, because it is served.
- **Canonicals** (`PageModel.getCanonicalUrl`): unchanged code, through the
  strategy. A page's old addresses never render (they 301), so no duplicate exists.
- **Search:** no index change. Result URLs are built at query time
  (`SearchResultsModel`) through the strategy.
- **`[subpages]` block (included).** A section page otherwise has to keep its links
  to its children by hand, and they go stale. `[subpages]` (no required attributes,
  unknown ones kept) renders a list of the current page's PUBLISHED, `showInNav`
  children in `navOrder`. Each entry is the title linked to its address, plus the
  search description when it has one. Details:
  - It is built through `BlockMarkup`, class `pb-subpages`, styled by the base
    block styles on every theme.
  - In a post, in a page with no such children, or on a lookup failure (logged,
    then `reads.readFrom(null)`), it renders an empty string.
  - It reads only its own weblog. That is no foreign read, because a child's save
    moves the same `lastModified`.
  - It has a `ShortcodeCard` (inserts `[subpages]`, no form) and is added to the TS
    parser fixtures. Its output passes the sanitizer unchanged.
  - The editor preview's scratch page (`PageRules.previewScratch`) carries the
    stored page's id, so the preview lists the right children.

  It is named `subpages`, not `children`, to avoid confusion with `BlockChildren`.
- **Cache expiry:** every change that moves an address or a dropdown goes through
  `savePage` or `removePage`, which save the weblog and move `lastModified`:
  - a parent set or cleared;
  - a rename;
  - a trash, restore or publish;
  - a delete for good (the re-parenting runs inside it).

  A menu save moves it as today. Nothing else is remembered.

### Admin

- **Pages screen (`PagesList.tsx`):**
  - A tree: top-level pages in `navOrder`, each followed by its children
    (indented, same columns), children in `navOrder`.
  - A live child whose parent is in the trash is listed at the top level with a
    "Parent in trash" mark. A child of a draft parent sits under it with
    "Parent is not published".
  - Up/down and drag move a row **within its siblings only**. Dropping onto
    another group is refused visually.
  - After a move, the screen renumbers the whole weblog's `navOrder` in tree
    pre-order (each parent, then its children) and PATCHes only the changed pages,
    which is today's mechanism. `navOrder` stays one 0-based sequence per blog,
    and the API is unchanged.
  - The trash prompt for a page with children names the count. Their fate: they
    stay published at their addresses, and if the page is deleted for good they
    move to the top level. The prompt uses `ConfirmDialog`.
  - `Routes`' CSS marker for the screen is unchanged. Any new selector is added,
    not renamed.
- **Page editor (`PageEditor.tsx`), Settings rail: a "Parent page" select.**
  - Options: "None (top level)", then this weblog's top-level live pages other
    than this one, in `navOrder`, drafts marked.
  - Disabled with a note when the page has children ("This page has subpages, so
    it stays at the top level").
  - Under it, the address the page will have, built from the parent's `path` and
    the slug field.
  - It works the same for the site space (`weblogs/site-space/pages`).
  - The server's `parent.invalid` / `parent.tooDeep` show on the field.
- **Menu screen (`Menu.tsx`):** a PAGE row whose page has children shows a "Show
  its subpages as a dropdown" checkbox, checked by default when the row is added.
  The hint above 10 children appears there.

### API and MCP

- **`PageView`** gains:
  - `parent`: the parent's id, absent when top level;
  - `path`: the weblog-relative address, e.g. `services/photography`, the same
    whether or not the page is a front page (`absoluteUrl` and `frontDoor` already
    say where it is served).
- **`PageWrite`** gains `parent` (a page id). `clear: ["parent"]` makes the page
  top level (`PAGE_CLEAR`; null is never a value, as for `frontPage`). Rules:
  `PageRules.parentProblem`, shared with the editor. Problem codes:
  `parent.invalid` and `parent.tooDeep`, 400s on `parent`. A foreign id is
  `parent.invalid`, never a 404 or 403 of its own (the API answers 404 only for
  the page addressed by the route). `@Schema` descriptions carry the depth rule.
- **Menu:** `MenuDtos.MenuItem` gains `children` (Boolean; omitted means false,
  so an existing agent's `PUT` keeps its menu exactly).
- **MCP:** `pages create` / `update` take `parent`, and `clear` takes `parent`.
  `pages list` / `get` return `parent` and `path`. `weblogs set_menu` items take
  `children`. `McpInstructions.TEXT` is at its budget, so the tool schemas carry
  the descriptions. `ToolSchemasTest`, `McpToolCatalogTest`, the README tool table
  (`McpDocsTest`) and `docs/api/README.md` ("Pages", "Menu", and a new paragraph
  on paths and old addresses) are updated.
- **Parity:** `FormBodyParityTest` / `EditableFieldManifest` gain `parent` (page
  form ↔ `PageWrite.parent`) and the menu `children`. No route is added
  (`ApiRouteTableTest` count unchanged).
- **SA decision log:** the new fields are optional and additive. No other
  repository has to change, and none is known to read page addresses
  structurally, so this binds nothing (phase 1's reasoning for the menu). If a
  sibling agent (wiki-content-agent, blogger-agent) is changed to rely on `parent`
  or `path`, that change adds the `SA-<n>` entry.

### Migration

`bin/db/migrations/V065__page_parent.sql`. Phase 5 adds V064 (the quota-default
raise). **Re-check the next free number on master before writing it.** The
migration is idempotent and changes no existing row:

```sql
ALTER TABLE pressroom_weblogpage ADD COLUMN IF NOT EXISTS parent_id varchar(48) NULL
    REFERENCES pressroom_weblogpage(id) ON DELETE SET NULL;
CREATE INDEX IF NOT EXISTS pwp_parent_idx ON pressroom_weblogpage (parent_id);
ALTER TABLE weblog_menu_item ADD COLUMN IF NOT EXISTS show_children boolean NOT NULL DEFAULT false;
```

It carries the usual header (spec link, prerequisites V041 and V059). All three
appliers read it. `database.md` gets one line.

## Acceptance criteria

Each criterion is run at both context paths (`/` and `-Dit.context.path=pressroom`)
where it involves a URL, and on a custom domain where it says so.

1. A page given a published parent `services` and slug `photography` answers 200 at
   `<ctx>/<handle>/services/photography` on the main host, and at
   `<ctx>/services/photography` on its blog's custom domain. A site page under
   `guides` answers at `<ctx>/guides/berlin` on the site host. `/site-space/guides/berlin`
   is 404.
2. Its old top-level address `/photography` answers 301 to the nested address, with
   the query string kept. After the page is moved back to the top level, the
   nested address answers 301 to `/photography`.
3. Renaming the parent `services` → `work` makes `/services` answer 301 to `/work`
   (a minted rule) and `/services/photography` answer 301 to `/work/photography`
   (no rule minted for the child).
4. A redirect rule whose origin is `/services/photography` is never consulted while
   that page is live there. When the page lives elsewhere, the rule wins over the
   inferred 301. A rule with a two-segment origin that names no page still answers
   after this phase, and a three-segment unknown path still reaches the mapper's
   decline seam.
5. `/<handle>/x/photography` (wrong parent) answers 301 to the real address and is
   never served or cached. `/<handle>/services/photography/` is 404.
   `/<handle>/services/nope` is 404, or a matching rule's 301.
6. Every existing route still resolves as before: entry, date, category, tags (both
   forms), feeds, `/search`, `/page/<template>` and the theme stylesheet,
   resource, mediaresource, `/posts` (and `/posts/x` declined), locale roots and
   `/<handle>/<locale>/<slug>`. This holds on the main host and on a custom domain.
   The existing mapper and page-request tests stay green, plus new cases for
   `/<locale>/services/photography`.
7. Saving a parent is refused with `parent.invalid` (400 on `parent`, same body
   every time) for another blog's page, a trashed page, an unknown id and the page
   itself. It is refused with `parent.tooDeep` when the parent has a parent, or the
   page has a child of any status, trash included. All of these are refused on the
   screen and through the API and MCP.
8. Every slug rule applies at depth two. A child slugged `entry`, `de`, a blog
   handle (site space), or `sitemap-x` (site space) is refused with today's codes.
   Creating a blog whose handle equals a child site page's slug is refused.
9. A nested page can be a blog front page and the site front door. The root
   renders it (200, no redirect loop) and its own path rendering or 301 behaves as
   for a top-level front page. A child of a front page `home` is served at
   `/home/<child>`.
10. Trashing or unpublishing a parent leaves its published children served at
    their addresses and listed in the sitemap. Their crumbs omit the parent, and
    they are absent from the fallback nav and the parent's dropdown. Restoring and
    republishing the parent brings both back. Deleting the parent for good
    re-parents its children to the top level (row check), and their old addresses
    301. Removing the weblog with nested pages succeeds.
11. With no page having a parent, every theme's nav, the frontpage tabs and the
    fallback page template are byte-identical to today
    (`NavGoldenCharacterisationTest` unchanged).
12. A menu PAGE item with `children: true` whose page has published, show-in-nav
    children renders, in each of the five themes (the site theme in all three
    header styles), the parent link followed by `details.nav-sub > summary` and the
    children's links in `navOrder`. A draft, trashed or hidden child is absent,
    nothing leaks a Velocity reference, and `children: true` on a non-PAGE item is a
    400 on `items[i].children`. An omitted `children` round-trips as false.
13. Browser IT, at 1280px and 390px, site theme minimal header and journal: from
    the keyboard alone, Tab reaches the parent link and then the summary. Enter
    opens it, the first child link takes focus on the next Tab, and following it
    loads the child page. Inside the CSS-only drawer at 390px the same works after
    the drawer is opened from its label. Opening and closing from the summary
    needs no script. Escape closes an open dropdown and returns focus to its
    summary, and a click outside it closes it: one small inline script does that,
    at both context paths. A CSP-checking test confirms it is the only new script,
    inline (allowed by the themes' existing `script-src 'self' 'unsafe-inline'`;
    no CSP change), with no request, no URL and no inline handler, emitted once
    in a nav that holds a dropdown and never in one without. (Amended by the
    whole-phase review; it first read "No script is involved".)
14. A child page emits exactly one more `ld+json` block, a BreadcrumbList:
    - `PLATFORM` mode: site front page, blog, parent, page;
    - `SITE` mode: blog, parent, page;
    - site space: site front page, parent, page;
    - with a front-page parent: the parent step merged away.

    Visible crumbs show the same steps, with escaped titles and the last carrying
    `aria-current="page"`. A top-level page has neither (existing ld+json counts
    hold).
15. Sitemaps, the canonical link, search results, the strand bar, "All parts", the
    privacy link, the editor's view link and `PageView.absoluteUrl` all show the
    nested address. A strand page with a parent keeps its parts, Part N of M and
    steps.
16. `site.privacy.page=wikantik/privacy` and a bare site slug keep resolving after
    the upgrade, and to the nested address once that page has a parent.
    `guides/berlin` (a site path) is refused at save with the new message. A block
    `href="/services/photography"` links the page, `href="photography"` links its
    nested address, and `href="/x/photography"` drops the link.
17. Setting or clearing a parent, renaming, trashing, restoring and deleting each
    change the next render of a cached page that shows the address or the dropdown
    (`lastModified` moved).
18. `[subpages]` on `services` lists its published, show-in-nav children in
    `navOrder` with titles and descriptions, renders an empty string in a post or
    with no children, has an Insert card, and its output passes the sanitizer
    unchanged.
19. API and MCP round-trip `parent` (set, change, `clear`) and return `path`. The
    menu round-trips `children`. `FormBodyParityTest`, `ToolSchemasTest` and
    `McpDocsTest` pass, and the route count is unchanged.
20. The Pages screen shows the tree, moves rows within siblings only (renumbering
    `navOrder` in pre-order), and marks children of trashed or draft parents. The
    editor's parent select offers only valid parents, is disabled for a page with
    children, and shows the resulting address.
21. `V065` (or the next free number) applies twice without error through
    `migrate.sh`, `DatabaseInstaller` and the test harness.

## Calls I made (an owner may revisit)

- **Two levels, not three.** This matches the one-level dropdown. Raising it is a
  constant plus tests.
- **Slugs stay unique across a weblog.** Two sections cannot both have `faq`. This
  is what keeps every stored reference, `site.frontpage.page` and every slug lookup
  unchanged.
- **References stay slug-based** (`slug`, `handle/slug`). A path is never a
  reference, so there is no new form and no migration.
- **Moves 301 by the last segment, with no rule minted.** Only a slug rename mints
  a rule (now in path form). An owner's explicit rule beats the inferred 301.
- **Dropdowns come from the page tree** (`show_children` on a PAGE item), not from
  hand-built child items. So there is no dropdown of categories or links for now.
- **Children of an unpublished or trashed parent stay served** and drop out of the
  nav and dropdowns. On delete for good they move up to the top level. (The
  alternatives were cascading the trash or refusing it.)
- **Front pages may be parents, with nothing special in their paths** (`/home/x`).
  The picker shows the address.
- **Every slug rule applies at every depth**, including the site space's
  handle-namespace rule for child site pages. A page can always move to the top
  level.
- **Crumbs only on child pages.** Top-level pages are unchanged.
- **`[subpages]` is included**, small and attribute-free.
- **The parent is set in the editor**, and the Pages screen orders within siblings
  only. There is no drag-to-re-parent.
- **No SA entry**: the API change is additive and optional.

## Left to the builder

- Fetch type of `WeblogPage.parent` (one hop either way) and where `getPath()` is
  memoised, if anywhere.
- The exact markup of the frontpage tab group and each theme's dropdown CSS, within
  the rules above. Visually-hidden class names per theme.
- Message wording (`weblog.nav.subpagesOf`, `weblog.breadcrumbs`, the editor and
  screen strings, the extended privacy-reference message) in all bundles, under
  the i18n ratchets.
- Whether `parentProblem` lives in `PageRules` or a sibling, and the split into
  tasks and worktrees. Routing tasks run the browser suite at both context paths
  (CLAUDE.md).
- Updating `docs/dev/entries.md` ("Pages"), `routing.md`, `themes-and-templates.md`,
  `content-features.md` (Breadcrumbs) and `api.md` as each part lands. The plan
  file is deleted when the phase ships.
