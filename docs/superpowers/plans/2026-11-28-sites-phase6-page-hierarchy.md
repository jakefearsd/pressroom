# Sites Phase 6: Page Hierarchy Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A page may name one parent page of its weblog, giving nested addresses (`/services/photography`), 301s from old addresses, one level of CSS-only menu dropdowns, breadcrumbs with BreadcrumbList JSON-LD, a `[subpages]` block, and full editor / Pages screen / API / MCP parity.

**Architecture:** `pressroom_weblogpage.parent_id` (self-FK), slugs still unique per weblog, path computed from ancestors (`WeblogPage.getPath()`); a request resolves by its last segment and 301s on a path mismatch. Depth is two levels (`PageRules.MAX_DEPTH = 2`); the menu gets `show_children` on PAGE items and dropdowns come from the page tree.

**Tech Stack:** Java 25 / Spring Boot 4.2 / EclipseLink / PostgreSQL 18, Velocity themes (journal, portfolio, travel, site, frontpage + fallback `templates/weblog/page.vm`), React admin (`app/frontend/src/admin`), Selenide ITs.

**Spec:** `docs/superpowers/specs/2026-11-28-sites-phase6-page-hierarchy-design.md` (read all of it; implementers read it alongside their task).

**Base:** plan against master (V063 is the last migration there). Phase 5 lives on branch `sites-p5` (V064) and merges before or during this phase. **Re-check the next free migration number at Task 1 start** (V065 if V064 has landed; otherwise still V065, leaving V064 to phase 5; never reuse V064). Phase-5 files that may overlap this phase (rebase/merge conflicts to expect, resolve by keeping both sides):
`ApplicationResources*.properties` (all 8 bundles), `app/frontend/src/admin/screens/pages/PageEditor.tsx`, `app/frontend/src/admin/editor/shortcodeCards.ts`, `blockSchemas.ts`, `app/frontend/src/admin/api/openapi.json`, `block-schemas.json`, `src/test/resources/shortcodes/block-forms.json`, `ShortcodeExpander.java`, `BlockMarkup.java`, `HTMLSanitizer.java`, `ProblemCode.java`, `McpToolCatalog.java` + `McpToolCatalogTest`, `ApiExceptionHandler.java`, `weblog.vm`, `templates/weblog/page.vm`, `themes/journal/page.vm`, `themes/frontpage/_header.vm`, `BlockStylesThemeContractTest`, `docs/api/README.md`, `docs/dev/api.md`, `docs/dev/content-features.md`, `docs/dev/admin-ui.md`. Before dispatching Task 1 (and again before Task 4/5/6), run `git log master..sites-p5 --oneline` and the worktree base check in `docs/dev/build-and-ci.md` ("Parallel agents in worktrees"); a non-empty overlap means discard and redo on the right base.

## Global Constraints

Every task inherits these (CLAUDE.md and the spec):

- TDD: failing test first, watch it fail for the expected reason. Characterisation tests say so in javadoc. A check that could not run is not a pass; fail closed.
- Gates, all must be green at the end of each task: JaCoCo LINE 0.9720 / BRANCH 0.9260, rendering package L 0.90 / B 0.82, security boundary (sso, comments, API auth, v1, MCP) L 0.96 / B 0.90; diff coverage ~90%; PMD 7.29.0 / CPD@110 / SpotBugs zero violations (one-off suppression at the site with a reason, never a wider exclusion); javac `-Xlint:all` `failOnWarning`; SLF4J Throwable last and unconsumed; vitest floors lines 98.2 / branches 91.3; eslint; i18n ratchets (`MessageKeyTest`, `MessagePlaceholderContractTest`, `MessageFormatRegressionTest` assert `Set.of()`, never add to an offender set; new keys in all 8 bundles).
- No code may assume a context path. Any routing or URL change is tested at both `/` and `-Dit.context.path=pressroom`.
- Velocity is lenient: grep `app/src/main/webapp/themes` and `WEB-INF/velocity` after deleting/renaming a member a `.vm` can reach; a bare zero-arg macro in a comment is invoked, write "the showX macro"; JSP undeclared prefix renders literally. Velocity does not see record accessors: use JavaBean getters.
- Name every `@PathVariable` / `@RequestParam` (no `-parameters`).
- Rendered pages expire only through `weblog.lastModified`; every address- or dropdown-moving change goes through `savePage`/`removePage`.
- API answers 404, never 403, for anything the caller may not see; `parent.invalid` is one uniform 400 body. MCP/API parity: `FormBodyParityTest` / `EditableFieldManifest`, `ToolSchemasTest`, `McpToolCatalogTest`, `McpDocsTest`; `McpInstructions.TEXT` is at 2,999/3,000 chars: put descriptions in tool schemas, any text addition must trim equal text.
- Old `.rol` admin URLs live on (`LegacyAdminRedirects`); never restyle an admin screen by renaming a selector (`Routes` marker); add selectors only.
- Migrations: idempotent, never edit an applied one; three appliers (`migrate.sh`, `DatabaseInstaller`, test harness).
- Heavy builds: `flock /tmp/claude-1000/pressroom-build.lock timeout 2400 mvn ...`. A single class: `mvn -pl app test-compile surefire:test -Dtest=Class` (plain `-Dtest` triggers npm test). Never two `mvn -pl app test` in one tree (shared `app/target/`); parallel tasks run in separate worktrees under `.claude/worktrees/`, base pinned to master HEAD and verified.
- No agent pushes. Each task ends with one local commit by its implementer (only the top-level session pushes, when asked). Co-Authored-By line per the session's attribution reminder.
- Proportion: this plan gives signatures, test names and assertions, not bodies.

## Review Focus

Failure modes the spec implies; each has a test in the owning task (tagged):

1. A legacy child whose own slug or whose chain is corrupt (cycle, chain longer than `MAX_DEPTH + 1`) must fail closed, never loop or serve (T1 `PageRulesParentTest.corruptChainFailsClosed`).
2. Percent-encoded / mixed-case / non-ASCII slugs and `%2F` in a path segment: no second address, no cache poisoning, no 500 (T2 `WeblogPageRequestPathTest.encodedSegments`, `CacheKeysTest.slashInPathNeverCollides`).
3. A moved page redirecting while its old URL is in the render cache or CDN: 301 never cached, query string kept (T2 `PageServletMovedPageTest`).
4. Dropdown/crumb/`[subpages]` link to a draft, trashed or deleted child or ancestor (T3 `NavDropdownThemeRenderingTest.hiddenChildrenAbsent`, T4 `SubpagesBlockTest.draftAndTrashedExcluded`, `PageTrailRenderingTest.draftAncestorOmitted`).
5. Title or slug containing HTML/quotes in crumbs, dropdown labels, aria text and JSON-LD (T3/T4 escaping tests).
6. A page already in the trash (or a restore-as-draft) holding children, then purge or weblog delete (T1 `PageParentLifecycleTest`).

## Task graph

```
Group A:  T1 (foundation)
Group B (parallel worktrees, all off T1): T2 routing | T3 menu+nav+themes | T4 breadcrumbs+[subpages] | T5 API+MCP
Group C:  T6 admin UI (after T5; may start while T2-T4 finish)
Group D:  T7 integration: browser ITs at both context paths, docs, full gates (after T2-T6 merged)
```

Merge order after B: T5, T2, T3, T4. T3 and T4 both edit the five themes' `page.vm`/CSS and the 8 message bundles in different regions (T3: nav markup, `weblog.nav.subpagesOf`; T4: crumb markup above the title, `weblog.breadcrumbs`); expect textual conflicts only, resolved by keeping both. Max four concurrent tasks.

---

### Task 1: Data model, rules, persistence, addresses (Group A)

**Files:**
- Create: `bin/db/migrations/V065__page_parent.sql` (exact SQL in spec "Migration"; header: spec link, prerequisites V041 and V059)
- Modify: `pojos/WeblogPage` (`parent` ManyToOne + `getPath()`; the pojo imports no business-tier type), `pojos/WeblogMenuItem` (`showChildren` boolean), persistence mapping (`persistence.xml`/orm if present), `ui/controllers/PageRules.java`, `business/jpa/JPAWeblogPageManagerImpl.java` (savePage backstop, `loadedParentId` snapshot, `recordRename` path form, re-point on re-parent, `removePage` re-parent children by bulk update + refresh/evict like `clearStrandByPage`, `removePages`), `business/WeblogRedirectManager`/`JPAWeblogRedirectManagerImpl` (re-point by target), `business/MultiWeblogURLStrategy.java` (`getWeblogStaticPageURL(Weblog, WeblogPage, boolean)` emits path, per-segment `URLUtilities.encode`; front-door rules first), `ui/controllers/AdminUrls.java` (line ~77 to page overload), `themes/frontpage/_header.vm` + `WEB-INF/velocity/weblog.vm` (second nav loop) + fallback templates (`$url.staticPage($navPage)`), `business/shortcodes/BlockLinks.java`, `business/PageReference.java` + Global Config privacy-reference message (extended text from spec), `ui/controllers/WeblogCreationRules.java` (verify only), `docs/dev/database.md` (one line), `docs/dev/entries.md` ("Pages").
- Test: `PageRulesParentTest`, `PageParentLifecycleTest`, `PageParentRenameRuleTest`, `MultiWeblogURLStrategyNestedTest`, `StaticPageCallerSweepTest`, `NestedAddressSurfacesTest`, `BlockLinksTest` (extend), `PageReferenceTest` (extend), `WeblogCreationRulesTest` (extend), `MigrationV065Test` (name per existing migration tests).

**Interfaces:**
- Produces (relied on by T2-T6):
  - `WeblogPage.getParent(): WeblogPage`, `setParent(WeblogPage)`, `getPath(): String` (ancestors' slugs + own, `/`-joined; `about` top-level); `WeblogMenuItem.isShowChildren()/setShowChildren(boolean)`.
  - `PageRules.MAX_DEPTH = 2`; `static Optional<ProblemCode|String> parentProblem(WeblogPage page, String parentId, ...)` returning `parent.invalid` or `parent.tooDeep` (generic ancestor walk: refuses self/cycle, fails closed on chain > `MAX_DEPTH + 1`; parent resolved through `WeblogOwnership.page`, same weblog, live only, legacy-bad-slug parent invalid); `PageRules.previewScratch` carries stored page id.
  - `WeblogPageManager` (existing impl): `getChildren(WeblogPage parent)` (any status, trash included) and `getPublishedChildren(WeblogPage parent)` ordered by `navOrder`; hasChildren check used for `tooDeep`.
  - `getWeblogStaticPageURL(Weblog, WeblogPage, boolean)` is the only builder for a page that exists.
  - `ProblemCode.PARENT_INVALID`, `PARENT_TOO_DEEP` (codes `parent.invalid`, `parent.tooDeep`, 400 on field `parent`; coordinate with phase 5's `ProblemCode` edits, append only).

- [ ] **Step 1: Re-check migration number** (`ls bin/db/migrations`; V065 unless taken). Write `MigrationV065Test`: applies twice via all three appliers, no existing row changes (criterion 21). Run, expect FAIL (file missing), add the migration, expect PASS.
- [ ] **Step 2: Write failing `PageRulesParentTest`** (criteria 7, 8, Review Focus 1): `invalidForForeignBlogPage`, `invalidForTrashedParent`, `invalidForUnknownId`, `invalidForSelf` (all four produce identical problem body), `tooDeepWhenParentHasParent`, `tooDeepWhenPageHasChildOfAnyStatusIncludingTrash`, `legacyBadSlugParentInvalid`, `corruptChainFailsClosed`, `cycleRefused`, `slugRulesApplyAtDepthTwo` (child slugged `entry`, `de`, blog handle in site space, `sitemap-x` in site space refused with today's codes). Run, expect FAIL; implement `parentProblem`; PASS.
- [ ] **Step 3: Write failing `PageParentLifecycleTest`** (criterion 10 row checks, 17 lastModified, Review Focus 6): parent trash/unpublish/restore leave children's parent/status/path unchanged; `removePageReparentsChildrenToGrandparent`; trash purge likewise; managed children refreshed (no stale `getParent()`); `removePagesWithNestedPagesSucceeds` (weblog removal); each of set parent, clear parent, rename, trash, restore, publish, delete moves `weblog.lastModified`; `savePageRejectsForeignParentWithWebloggerException` (backstop). Implement in `JPAWeblogPageManagerImpl`; PASS.
- [ ] **Step 4: Write failing `PageParentRenameRuleTest`** (criteria 2-4 data half): rename of own slug mints `SLUG_HISTORY` `/old/path -> /new/path`; parent+slug change mints one rule old path to new path; re-parent alone mints nothing and re-points rules whose target was the old path; renamed parent mints a rule for the parent and none for descendants; A->B->A converges to one rule. Implement `loadedParentId` snapshot and path-form `recordRename`; PASS.
- [ ] **Step 5: Write failing `MultiWeblogURLStrategyNestedTest`** (criteria 1 addresses, 9 links, 15): main host `<ctx>/<handle>/services/photography`, custom domain `<ctx>/services/photography`, site space `<ctx>/guides/berlin`; each segment encoded separately; front page of any depth links to the root; slug overload unchanged; `PreviewURLStrategy` inherits. Run at ctx `""` and `/pressroom`. Implement; PASS.
- [ ] **Step 6: Write failing `StaticPageCallerSweepTest`** (greps `themes/` and `WEB-INF/velocity/` for `staticPage(` with a `.slug` argument, fails on any match) and `NestedAddressSurfacesTest` (criterion 15: sitemap `loc` via `SeoController.appendPages` and site-pages sitemap, canonical link, search result URL, strand bar and "All parts" links, privacy link, `PageView.absoluteUrl` seam, editor view link all show nested address; strand page with a parent keeps its parts, Part N of M). Move callers to the page overload; PASS.
- [ ] **Step 7: Write failing reference tests** (criteria 16, 8): `PageReferenceTest.slugAndHandleSlugResolveAtAnyDepth`, `.nestedUrlEmitted`, `.pathWithTwoSlashesNotReference`; Global Config test `guidesSlashBerlinRefusedWithNewMessage` (message: "Name a page by its slug: `berlin` for a site page, `<blog>/<slug>` for a blog's page."); `BlockLinksTest`: `/services/photography` and `services/photography` link when `getPath()` equals, `photography` links nested address, `/x/photography` dropped; `WeblogCreationRulesTest.handleEqualToChildSitePageSlugRefused`. Implement; PASS.
- [ ] **Step 8: Run gates for the module** (`flock ... mvn -pl app test`), fix PMD/SpotBugs findings; docs lines. Commit locally.

---

### Task 2: Request resolution, 301s, cache, front doors, site host (Group B, worktree)

Depends on T1. Files disjoint from T3-T5.

**Files:**
- Modify: `ui/rendering/WeblogRequestMapper.java` (new `PAGE_PATH` forward target, `calculateForwardUrl`, `siteHostClaim`/`answeredAsSitePage` generalised to a path), `ui/rendering/util/WeblogPageRequest.java` (`pagePath`, `pageSlug`, `movedPage`, `resolveFrontDoor` sets front page path), `ui/rendering/servlets/PageServlet.java` (301 at `selectTemplate == null` after `RedirectResponder.answer`), `ui/rendering/util/cache/CacheKeys.java` (`/pageslug/<encode(path)>`), `ui/rendering/FrontDoor.java` (`forwardPath` full path), `docs/dev/routing.md`.
- Test: `WeblogRequestMapperPagePathTest`, `SiteHostPagePathTest`, `WeblogPageRequestPathTest`, `PageServletMovedPageTest`, `CacheKeysTest` (extend), `FrontDoorNestedTest`, `RedirectServingTest` (extend), `PageHierarchyCacheTest`, existing `WeblogRequestMapperTest`/`WeblogPageRequestTest`/`WeblogRequestMapperProtectedUrlsTest` stay green untouched.

**Interfaces:**
- Consumes: `WeblogPage.getPath()`, `getParent()`, T1 URL strategy.
- Produces: `WeblogPageRequest.getPagePath(): String`, `getMovedPage(): WeblogPage` (null unless a published page's last segment matched with a different path).

- [ ] **Step 1: Write failing mapper tests** (criteria 1, 5, 6; both contexts, main host + custom domain): `twoSegmentUnknownContextForwardsToPagePath`, `localePlusTwoSegments` (`/<locale>/services/photography`), `threeSegmentsDeclinesToRedirectSeam` (`/2019/05/old.html` unchanged), `trailingSlashIsSlashMisplaced404`, `postDeclines`, `postsXStaysDeclined`, and a table test that every existing route (entry, date, category, tags both forms, feed, search, `/page/<template>`, stylesheet, resource, mediaresource, `/posts`, locale roots, `/<handle>/<locale>/<slug>`) resolves as before. Run (FAIL), implement, PASS.
- [ ] **Step 2: Write failing `WeblogPageRequestPathTest`** (Review Focus 2): `defaultBranchSetsPagePathAndLastSegmentSlug`, `reservedOrBlankSegmentIsInvalidRequest`, `encodedSegments` (`%2F`, mixed case, non-ASCII), `matchReturnsPage`, `mismatchReturnsNullContentAndRemembersMovedPage`, `topLevelPathEqualsSlug`, `frontDoorSetsFrontPagePath`. Implement; PASS.
- [ ] **Step 3: Write failing `PageServletMovedPageTest`** (criteria 2, 5; Review Focus 3): `oldTopLevelAnswers301ToNestedWithQuery`, `nestedAnswers301ToTopLevelAfterMoveBack`, `wrongParentAnswers301AndIsNeverCachedOrServed`, `unknownSecondSegment404`, `matchingRuleWins301OverInferred`, `301NeverCached`. Extend `RedirectServingTest.aRuleCanNeverShadowLiveContent` to nested path; `twoSegmentRuleNamingNoPageStillAnswers` (criterion 4); three-segment unknown reaches mapper decline seam. Implement; PASS.
- [ ] **Step 4: Write failing cache tests** (criteria 5, 17; Review Focus 2): `CacheKeysTest.topLevelKeyUnchanged`, `.slashInPathNeverCollides` (`a/b` vs `a%2Fb`), `.mismatchedPathNeverHitsRealPathBytes`; `PageHierarchyCacheTest` renders a cached page then sets/clears parent, renames, trashes, restores, deletes and asserts the next render changes. Implement; PASS.
- [ ] **Step 5: Write failing front-door tests** (criterion 9): `FrontDoorNestedTest.nestedBlogFrontPageRendersAtRootNoLoop`, `nestedSiteFrontDoorRendersAtRootNoLoop`, `siteFrontDoorPageAtDepthAnswers301ToRoot`, `childOfFrontPageHomeServedAtHomeChild`. Implement `FrontDoor.forwardPath`; PASS.
- [ ] **Step 6: Write failing `SiteHostPagePathTest`** (criteria 1, 5, 10): `guidesBerlinForwardsToSiteSpacePath`, `siteSpaceHandleFormStays404` (`/site-space/guides/berlin`), `blogHandleStillWins`, `reservedOrLocaleSegmentNoQuery`, `mismatchedPath301ToAddress`, `unpublishedLast404`, `trailingSlash404`, `publishedChildOfDraftParentServed`. Implement; PASS.
- [ ] **Step 7: Gates for the worktree; docs `routing.md`; commit locally.** (Browser ITs at both contexts run in T7.)

---

### Task 3: Menu dropdowns, nav and themes (Group B, worktree)

Depends on T1. Does not touch API/MCP (T5 owns `children` on DTOs and the `MENU_CHILDREN_NOT_PAGE` refusal).

**Files:**
- Modify: `ui/rendering/model/PageModel.java` (`getNavPages` top-level only, new `getNavChildren(WeblogWrapper, WeblogPage)`), `MenuLink` (find its home: `PageModel`/menu model; add `getChildren(): List<MenuLink>`, `isCurrentSection()`), shared Velocity macro for nav (one place: `WEB-INF/velocity/weblog.vm` / theme macro file), `themes/{journal,portfolio,travel,site}/` header/nav markup and stylesheets incl. site theme's three header styles + 40rem CSS drawer, `themes/frontpage/_header.vm` (`<span class="fd-tab-group">`), `templates/weblog/page.vm`, new key `weblog.nav.subpagesOf` (all 8 bundles, escaped argument).
- Test: `NavDropdownThemeRenderingTest` (per theme), `NavDropdownCspTest`, `NavGoldenCharacterisationTest` (unchanged, must stay green), `PageModelNavChildrenTest`, `MenuLinkChildrenTest`.

**Interfaces:**
- Consumes: `WeblogMenuItem.isShowChildren()`, `getPublishedChildren`.
- Produces: `PageModel.getNavChildren(WeblogWrapper, WeblogPage): List<WeblogPageWrapper>`; menu rendering honours `showChildren`; markup exactly per spec (`<li class="page-nav-item menu-item has-sub"><a>…</a><details class="nav-sub" name="nav-sub"><summary><span class="nav-sub-caret" aria-hidden="true"></span><span class="nav-sub-label">Pages under X</span></summary><ul>…</ul></details></li>`, never `open`).

- [ ] **Step 1: Write failing `PageModelNavChildrenTest`** (criteria 10, 11): `navPagesExcludesChildren`, `childrenAreCorrectPublishedShowInNavInNavOrder`, `frontPageChildExcluded`, `draftTrashedHiddenChildAbsent`, `childOfDraftParentAbsentFromFallbackNav`, `noParentsAnywhereByteIdentical`, one `getPublishedPages` read (no query per item). Run (FAIL); implement; PASS. Confirm `NavGoldenCharacterisationTest` unchanged and green.
- [ ] **Step 2: Write failing `NavDropdownThemeRenderingTest`** parameterised over journal, portfolio, travel, site (inline, centred, minimal headers), frontpage and fallback page template (criterion 12): menu PAGE item with `showChildren` renders link then `details.nav-sub > summary` and children links in navOrder; dropdown with no visible children renders plain; unpublished page item skipped with dropdown; no `$` or `#` Velocity leak; `hiddenChildrenAbsent`; title with quotes/HTML escaped in links and in the summary label (Review Focus 5); `aria-current="page"` only on exact page, `currentSection` on parent when a child is served. Implement macro and per-theme markup; PASS.
- [ ] **Step 3: Write `NavDropdownCspTest`** (criterion 13 no-script half): theme templates contain no new `<script>`/inline handler; the site drawer checkbox toggle untouched.
- [ ] **Step 4: CSS** per theme per spec "Styling" (absolute panel in horizontal nav, inline indented in drawer/narrow, site theme minimal header and <=40rem flow inside drawer, visible focus on summary using the existing focus ring token). Extend the existing theme-stylesheet contract tests (`BlockStylesThemeContractTest` style) to assert selectors `.nav-sub`, `.nav-sub summary:focus-visible` exist in every theme. i18n: add `weblog.nav.subpagesOf` to all 8 bundles; ratchets green.
- [ ] **Step 5: Gates for the worktree; `themes-and-templates.md` update; commit locally.**

---

### Task 4: Breadcrumbs and `[subpages]` block (Group B, worktree)

Depends on T1.

**Files:**
- Create: crumb producer `business/jsonld/PageTrail.java` (steps: site front page in PLATFORM mode only, blog except site space, each PUBLISHED ancestor top first, the page), `business/shortcodes/SubpagesShortcode.java` (class `pb-subpages`, via `BlockMarkup`).
- Modify: `Utilities` ($utils) `pageBreadcrumbJsonLd(page, canonical, homeLabel)` beside `breadcrumbJsonLd`, the showSeoHead macro (emit on static pages), "the showPageTrail macro" in the shared macro file, each theme `page.vm` (journal, portfolio, travel, site, frontpage) and `templates/weblog/page.vm`, per-theme quiet styling, `weblog.breadcrumbs` key (8 bundles), `ShortcodeExpander` registration, `business/shortcodes/ShortcodeCard.java` + `app/frontend/src/admin/editor/shortcodeCards.ts` card (inserts `[subpages]`, no form), TS parser fixtures (`src/test/resources/shortcodes/*.json`, `app/frontend/test/admin/editor/shortcodeCards.test.ts`), `docs/dev/content-features.md` ("Not on … static pages" becomes "child pages only").
- Test: `PageTrailTest`, `PageBreadcrumbJsonLdTest`, `PageTrailRenderingTest`, `SubpagesBlockTest`, `ShortcodeCardTest` (extend), shortcodeCards vitest.

**Interfaces:**
- Consumes: `WeblogPage.getParent()`, `getPublishedChildren`, T1 strategy, `BreadcrumbJsonLd` (existing dedupe: same address as previous dropped, fewer than two steps emits nothing).
- Produces: `PageTrail.steps(Weblog, WeblogPage, DiscoveryModel/mode): List<Step(name, url)>`; `$utils.pageBreadcrumbJsonLd`.

- [ ] **Step 1: Write failing `PageTrailTest` + `PageBreadcrumbJsonLdTest`** (criteria 10, 14): PLATFORM child = site home, blog, parent, page; SITE mode = blog, parent, page; site space = site home, parent, page; front-page parent merged away; draft/trashed ancestor omitted (Review Focus 4); top-level page and front page at root emit nothing and exactly one extra `ld+json` for a child; names are blog name and raw page titles (never SEO meta title); last step is canonical. Run (FAIL); implement; PASS.
- [ ] **Step 2: Write failing `PageTrailRenderingTest`** per theme + fallback: `nav.page-trail[aria-label]` with `<ol>`, last step text with `aria-current="page"`, others links, hostile title (`<script>"&`) escaped via `$utils.escapeHTML` and JSON-escaped in ld+json (Review Focus 5), top-level page output byte-identical to current golden, no Velocity leak. Implement macro and markup; PASS.
- [ ] **Step 3: Write failing `SubpagesBlockTest`** (criterion 18): lists published show-in-nav children in navOrder with title link and search description; empty string in a post, with no children, and on lookup failure (logged, `reads.readFrom(null)`); `draftAndTrashedExcluded`; unknown attributes kept; preview scratch page lists the stored page's children; output passes `HTMLSanitizer` unchanged (compare before/after); card present in `ShortcodeCardTest`; vitest parser fixture + card test. Implement; PASS (run `npm test` coverage floors).
- [ ] **Step 4: i18n and CSS** (`weblog.breadcrumbs`, quiet crumb style per theme, `.pb-subpages` in base block styles on all themes; extend the theme/block-styles contract test). Ratchets green.
- [ ] **Step 5: Gates for the worktree (mvn + vitest + eslint); docs; commit locally.**

---

### Task 5: REST API and MCP (Group B, worktree)

Depends on T1 (parent column, `parentProblem`, `ProblemCode`). Owns every API/MCP file, including the menu `children` field.

**Files:**
- Modify: `ui/restapi/dto/PageDtos.java` (`PageView.parent`, `PageView.path`; `PageWrite.parent` with `@Schema` depth rule; `PAGE_CLEAR` accepts `parent`), page controller in `ui/restapi/v1` (write path uses `PageRules.parentProblem`, resolves through `WeblogOwnership.page`), `ui/restapi/dto/MenuDtos.java` (`MenuItem.children` Boolean, omitted = false), `ui/controllers/MenuRules.java` (`items[i].children` 400 on non-PAGE), `ProblemCode.java` (`MENU_CHILDREN_NOT_PAGE`; append only, phase 5 also edits), `ui/restapi/mcp/McpToolCatalog.java` (pages create/update `parent`, `clear` takes `parent`, list/get return `parent` and `path`; `weblogs set_menu` items take `children`), menu persistence mapping of `showChildren`, `openapi.json` regenerated, `docs/api/README.md` (Pages, Menu, new paragraph on paths and old addresses), `docs/dev/api.md`, README tool table.
- Test: `PageApiParentTest`, `MenuApiChildrenTest`, `McpPageParentTest`, `FormBodyParityTest` + `EditableFieldManifest` (add `parent`, menu `children`), `ToolSchemasTest`, `McpToolCatalogTest`, `McpDocsTest`, `ApiRouteTableTest` (count unchanged), `ProblemCodeCatalogTest`, `McpInstructionsTest` (stays <= 3,000).

**Interfaces:**
- Consumes: T1 `parentProblem`, `ProblemCode.PARENT_INVALID/PARENT_TOO_DEEP`.
- Produces: JSON fields `PageView{parent?, path}`, `PageWrite{parent?}`, `clear:["parent"]`, `MenuItem{children?}`; the openapi.json T6 compiles against.

- [ ] **Step 1: Write failing `PageApiParentTest`** (criteria 7, 19): set, change, `clear:["parent"]` round-trip; `path` returned (`services/photography`; same for a front page); foreign, trashed, unknown, self all return byte-identical `parent.invalid` 400 on `parent` (token learns nothing); `parent.tooDeep` both directions incl. trashed child; page addressed by route not visible is 404 (never 403); null is not a value. Run (FAIL); implement; PASS.
- [ ] **Step 2: Write failing `MenuApiChildrenTest`** (criterion 12 API half): `childrenTrueOnNonPageIs400OnItemsIChildren`, omitted `children` PUT round-trips as false and an existing agent's PUT preserves menu, `childrenTrueOnPageRoundTrips`, `MAX_ITEMS` unchanged. Implement; PASS.
- [ ] **Step 3: Write failing `McpPageParentTest`** and parity: `pages create/update` with `parent`, `clear`, list/get return `parent`/`path`, `set_menu children`; `FormBodyParityTest`/`EditableFieldManifest` rows for `parent` (page form to `PageWrite.parent`) and menu `children`; `ToolSchemasTest`, `McpToolCatalogTest`, `McpDocsTest` pass; `McpInstructionsTest` length <= 3,000; `ApiRouteTableTest` count unchanged. Implement in tool schemas only (no TEXT growth); PASS.
- [ ] **Step 4: Regenerate `openapi.json`** by the repo's documented command; commit it with the code. Gates (mvn security-boundary floors); commit locally. (No SA entry: additive and optional; note this in the commit message.)

---

### Task 6: Admin UI (Group C, after T5)

**Files:**
- Modify: `app/frontend/src/admin/screens/pages/PagesList.tsx` (tree, sibling-only move, pre-order renumber PATCHing only changed pages, marks, trash prompt with child count via `ConfirmDialog`), `screens/pages/PageEditor.tsx` (Settings rail "Parent page" select, disabled note, resulting-address line, server errors on field; works for `weblogs/site-space/pages`), `screens/Menu.tsx` ("Show its subpages as a dropdown" checkbox, default checked when row added, hint above 10 children), admin i18n strings (`app/frontend/src/admin/i18n`), `docs/dev/admin-ui.md`. `Routes` markers unchanged; add selectors only. PageEditor and `openapi.json` also changed by phase 5: merge, don't overwrite.
- Test: `app/frontend/test/admin/screens/pages/pagesTree.test.tsx`, `pageEditorParent.test.tsx`, `menuChildren.test.tsx`, plus a pure `pageTree.ts` helper test.

**Interfaces:**
- Consumes: T5 API fields (`parent`, `path`, `children`, errors `parent.invalid`/`parent.tooDeep`).
- Produces: `pageTree.ts`: `buildTree(pages): TreeRow[]`, `preorderRenumber(rows): {id, navOrder}[]` (changed only), `validParents(pages, self): Page[]`.

- [ ] **Step 1: Write failing `pageTree` tests** (criterion 20): children under parent in navOrder, child of trashed parent at top level with "Parent in trash", child of draft parent with "Parent is not published", renumber is one 0-based sequence in pre-order and returns only changed pages. Run `npx vitest run <file>` (FAIL); implement; PASS.
- [ ] **Step 2: Write failing `pagesTree.test.tsx`**: up/down and drag move within siblings only, cross-group drop refused visually, PATCH set equals changed pages, trash prompt names the child count and the fate, a hostile title is rendered as text.
- [ ] **Step 3: Write failing `pageEditorParent.test.tsx`**: options are None plus this weblog's top-level live pages other than self (drafts marked), disabled with note when the page has children, address line from parent `path` + slug field, server `parent.invalid`/`parent.tooDeep` shown on the field, same behaviour on the site-space route. Implement; PASS.
- [ ] **Step 4: Write failing `menuChildren.test.tsx`**: checkbox only on PAGE rows whose page has children, default checked on add, sends `children`, hint above 10 children. Implement; PASS.
- [ ] **Step 5: vitest full run (floors lines 98.2 / branches 91.3), eslint, `mvn` frontend build gate; commit locally.**

---

### Task 7: Integration, browser ITs at both context paths, docs, full gates (Group D)

Depends on T2-T6 merged into one tree (merge order above).

**Files:**
- Create: `it-selenium/src/test/java/com/wikantik/pressroom/it/PageHierarchyIT.java`, `NavDropdownIT.java`.
- Modify: `RouteSweepIT`, `PageIT` (extend where natural), `docs/dev/{entries,routing,themes-and-templates,content-features,api,admin-ui,browser-its}.md` final pass, `docs/releases/` entry if the 0.19.0 notes are still open (merge with phase 5's text).
- Test: the ITs above.

- [ ] **Step 1: Write `PageHierarchyIT`** (criteria 1, 2, 5, 9, 10, 15, 16, 17 end to end): create parent and child through the React editor, assert 200 nested address, old address 301 keeping query, wrong parent 301, trailing slash 404, front-door nested page at `/`, trash parent keeps child served and removes it from dropdown, `[subpages]` and crumbs visible, sitemap shows nested `loc`. Run `mvn verify -Pit` at `/` and with `-Dit.context.path=pressroom`; both must pass.
- [ ] **Step 2: Write `NavDropdownIT`** (criterion 13) at 1280px and 390px, site theme minimal header and journal: Tab reaches parent link then summary, Enter opens, next Tab focuses first child, following loads child page; at 390px the same inside the CSS drawer after opening it from its label. Both context paths.
- [ ] **Step 3: Full gates once**: `flock ... mvn clean verify` (JaCoCo floors incl. rendering and security packages, diff coverage via `bin/check-diff-coverage.sh`, PMD/CPD/SpotBugs, -Xlint), vitest + eslint, i18n ratchets. Fix anything red by fixes, never wider exclusions or assertion-free tests.
- [ ] **Step 4: Sweep** `grep -rn "staticPage(" themes WEB-INF/velocity` for `.slug`, grep `getNavPages` callers, and confirm `NavGoldenCharacterisationTest` is untouched in `git diff`.
- [ ] **Step 5: Commit locally; hand to the one whole-phase review** (no per-task reviews). Delete this plan file when the phase ships.

---

## Acceptance criteria to test map

| # | Test(s) |
|---|---|
| 1 | T1 `MultiWeblogURLStrategyNestedTest`; T2 `WeblogRequestMapperPagePathTest`, `SiteHostPagePathTest`; T7 `PageHierarchyIT` |
| 2 | T1 `PageParentRenameRuleTest`; T2 `PageServletMovedPageTest.oldTopLevelAnswers301ToNestedWithQuery`, `.nestedAnswers301ToTopLevelAfterMoveBack` |
| 3 | T1 `PageParentRenameRuleTest.renamedParentMintsRuleForParentOnly`; T2 `PageServletMovedPageTest` (child 301 to `/work/photography`) |
| 4 | T2 `RedirectServingTest.aRuleCanNeverShadowLiveContent` (nested), `PageServletMovedPageTest.matchingRuleWins301OverInferred`, `.twoSegmentRuleNamingNoPageStillAnswers`, mapper decline seam test |
| 5 | T2 `PageServletMovedPageTest.wrongParent...`, `WeblogRequestMapperPagePathTest.trailingSlash...`, `.unknownSecondSegment404` |
| 6 | T2 mapper table test + existing mapper/page-request tests green + `/<locale>/services/photography` cases |
| 7 | T1 `PageRulesParentTest`; T5 `PageApiParentTest`, `McpPageParentTest`; T6 `pageEditorParent.test.tsx` |
| 8 | T1 `PageRulesParentTest.slugRulesApplyAtDepthTwo`, `WeblogCreationRulesTest.handleEqualToChildSitePageSlugRefused` |
| 9 | T2 `FrontDoorNestedTest`; T7 `PageHierarchyIT` |
| 10 | T1 `PageParentLifecycleTest`; T2 `SiteHostPagePathTest.publishedChildOfDraftParentServed`; T3 `PageModelNavChildrenTest`; T4 `PageTrailTest`; T7 `PageHierarchyIT` |
| 11 | T3 `NavGoldenCharacterisationTest` (unchanged) + `PageModelNavChildrenTest.noParentsAnywhereByteIdentical` |
| 12 | T3 `NavDropdownThemeRenderingTest`; T5 `MenuApiChildrenTest` |
| 13 | T7 `NavDropdownIT`; T3 `NavDropdownCspTest` |
| 14 | T4 `PageBreadcrumbJsonLdTest`, `PageTrailRenderingTest` |
| 15 | T1 `NestedAddressSurfacesTest`, `MultiWeblogURLStrategyNestedTest`; T7 `PageHierarchyIT` |
| 16 | T1 `PageReferenceTest`, Global Config message test, `BlockLinksTest` |
| 17 | T1 `PageParentLifecycleTest.lastModifiedMoves...`; T2 `PageHierarchyCacheTest` |
| 18 | T4 `SubpagesBlockTest`, `ShortcodeCardTest`, shortcodeCards vitest |
| 19 | T5 `PageApiParentTest`, `MenuApiChildrenTest`, `McpPageParentTest`, `FormBodyParityTest`, `ToolSchemasTest`, `McpDocsTest`, `ApiRouteTableTest` |
| 20 | T6 `pageTree` tests, `pagesTree.test.tsx`, `pageEditorParent.test.tsx`, `menuChildren.test.tsx` |
| 21 | T1 `MigrationV065Test` (all three appliers, twice) |

## Self-review notes

- Spec coverage: data, addresses, resolution, old addresses, references, menu, breadcrumbs, sitemaps/canonicals/search (T1 `NestedAddressSurfacesTest`), `[subpages]`, cache, admin, API/MCP, migration each map to a task above. SA decision log: none (additive), recorded in the T5 commit message.
- `MenuLink` and `PageModel` edits by T3 and T4 are in different methods; the `SeoController` canonical needs no code change (verified by T1 test).
