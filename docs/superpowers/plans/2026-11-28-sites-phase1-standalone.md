# Sites Phase 1: Standalone Sites Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A blog with a custom domain renders as a self-contained site (no platform chrome), with an owner-controlled menu and a privacy-page setting.

**Architecture:** Chrome mode is a pure function of the weblog (`custom_domain` set means `SITE`), read by the Velocity macros and three Java models, so the per-handle page cache stays correct. The menu is rows in `weblog_menu_item` behind a manager, a v1 API pair, MCP actions and a React screen; `showPageLinks` and `showWeblogCategoryLinksList` consult it so no theme template changes. The privacy page is a `weblog.privacy_page_id` column resolved in `Colophon`.

**Tech Stack:** Java 25, Spring Boot 4.2, JPA/EclipseLink, PostgreSQL 18, Velocity, React/TypeScript (Vitest), JUnit + Testcontainers.

**Spec:** `docs/superpowers/specs/2026-11-28-sites-from-pages-design.md`, section "Phase 1", and its "Acceptance criteria / Phase 1" (numbered 1-9 there; 9 is listed third).

## Global Constraints

- Repo rules in `/home/jakefear/source/pressroom/CLAUDE.md` bind every task: TDD (see the failing test fail for the expected reason; characterisation tests say so in javadoc), master only, **no agent pushes**, a dispatched agent may commit its own work locally; never commit unless the dispatcher says so.
- Read the area's `docs/dev/` file before changing it: `routing.md` "Virtual hosts", `themes-and-templates.md` (Colophon, Blog root/nav), `entries.md` "Pages", `admin-ui.md`, `api.md`, `content-features.md`.
- Gates: JaCoCo floors (LINE 0.9720 / BRANCH 0.9260, rendering and security-boundary package rules), diff coverage ~90%, PMD/CPD/SpotBugs zero violations, javac `-Xlint:all` zero warnings, SLF4J Throwable last, i18n ratchets assert `Set.of()` (new message keys go into all eight bundles).
- Builds: heavy runs are `flock /tmp/claude-1000/pressroom-build.lock timeout 1800 mvn -pl app test ...`; single-class `mvn -pl app test -Dtest=Name` runs need no lock. Never two `mvn -pl app test` in one tree.
- Velocity is lenient: a reference to a removed Java member prints as literal text. Grep `app/src/main/webapp/themes` and `app/src/main/webapp/WEB-INF/velocity` after any member change. Never write a zero-argument macro bare in a comment (write "the showX macro"). `StrictReferences` / `ThemeReferenceLeakTest` must stay green.
- Name every `@RequestParam` / `@PathVariable`.
- Migrations: `bin/db/migrations/V<NNN>__*.sql`, idempotent (`IF NOT EXISTS`), next free after V057. **Reserved here: V058 (Task 3, privacy), V059 (Task 6, menu).** Re-check `ls bin/db/migrations | tail` at task start.
- Rendered pages expire only through `weblog.lastModified` (`Weblog.touchLastModified`, `CacheManager.invalidate(weblog)`). Every new setting or row that changes a render bumps it.
- MCP/API parity: a new admin form field joins the API body in the same change (`FormBodyParityTest`, `EditableFieldManifest`); `McpInstructions` stays under 3,000 chars (`McpInstructionsTest`); new routes appear in the OpenAPI document and snapshot (`OpenApiSnapshotTest`), `docs/api/README.md` and `docs/dev/api.md`.
- Generated files `app/frontend/src/admin/api/schema.d.ts` and the OpenAPI snapshot are regenerated, never hand-merged. Tasks 3 and 6 both change them, so Task 3 starts after Task 6 merges.
- The author never reaches the sanitizer-free path; menu labels and URLs are escaped at emission (`$utils.escapeHTML`, `fn:escapeXml`).
- No code may assume a context path. Mode follows the weblog everywhere, previews included. No per-blog opt-out. The site space is never in `SITE` mode.
- Worktrees: pin and verify the base first (`docs/dev/build-and-ci.md`, "Parallel agents in worktrees"); the spec and this plan must be committed on that base.

## Review Focus

Inputs the spec implies and no acceptance criterion names; each has a test in the owning task.

1. A blog whose custom domain is set or cleared after its pages were cached must flip modes on the next request (Task 4: `changingTheCustomDomainChangesTheNextRender`).
2. Reader sign-in on (`ssoEnabled`, `readerStateOn`) must not leak the provider button, reader script, places script or follow stub into `SITE` pages (Task 4: `ssoOnLeaksNothingIntoASitePage`).
3. A frontpage-themed blog on a custom domain must not offer the Directory tab or a directory page listing the install's blogs (Task 4: `frontpageThemeSiteHasNoDirectory`).
4. Search on a custom domain never shows other blogs' hits even with `showMoreFromSite` on, and Nearby never mixes in other blogs (Task 5).
5. Hostile menu input: label markup, over-long labels, more than 50 items, `javascript:`/`data:`/protocol-relative URLs, a page or category id belonging to another blog (Task 6: `MenuRulesTest`; Task 7 renders label markup escaped).
6. A privacy page that names another blog's page, a site page, a trashed page or the front door (Task 3).

## Executor notes: the canonical list of platform pieces (Task 1 verifies and amends)

Inventory done while planning (macros in `app/src/main/webapp/WEB-INF/velocity/weblog.vm` unless noted). `SITE` removes each; Task 1's sweep test fails the build for any hit not on its allow-list.

| # | Piece | Where | Removal in SITE |
|---|---|---|---|
| 1 | Site bar (blogs list, home link, account links) | the showSiteBar macro; called in journal/portfolio/travel `weblog.vm`, `page.vm`, `permalink.vm`, `searchresults.vm` | macro emits nothing |
| 2 | Account / sign-in links | the showAccountLinks macro (site bar, `showSiteMasthead`), the showYouMenu macro, the showGoogleSignIn macro, the showSignInReturnScript macro | emit nothing |
| 3 | Follow control (masthead and article-end) | the showFollowControl macro | emits nothing |
| 4 | Continue reading / From blogs you follow | the showReaderRows macro | emits nothing |
| 5 | Reader script, stub and `pressroom-reader.js`/`.css`, sign-in assets | the showReaderScript macro (inside colophon), the showGoogleSignInAssets macro | emit nothing |
| 6 | Save control | the showSaveControl macro, called in the showAfterEntry macro | emits nothing |
| 7 | Comment form, sign-in prompt, comment script | the showComments macro | see Open Question A |
| 8 | "More from the site" aside and "Places you've been" (and its recording span/script) | the showMoreFromSite macro, the showPlacesYouveBeen macro, the showPlacesNudge macro; both called by the colophon | emit nothing |
| 9 | Colophon account links (Sign in / Main Menu / Sign out), `colophon-version`, `colophon-released` | the showColophon macro | omitted; copyright and privacy stay |
| 10 | Nearby posts from other blogs, `entry-more-blog` | `FurtherReading` (`otherBlogsPostsAround`, `showsOtherBlogs`), the showAfterEntry macro | own blog only (Task 5) |
| 11 | Search "other blogs" group and fallback | `SearchResultsModel.findInBlogView` (`OTHER_BLOGS` scope), `showSearchResults` | none requested (Task 5) |
| 12 | BreadcrumbList "Home" crumb pointing at the install front page | `UtilitiesModel.breadcrumbJsonLd`, `DiscoveryModel.siteHomeUrl` | crumb list starts at the blog (Task 5) |
| 13 | Frontpage theme top bar: brand link to `$url.absoluteSite`, sign-in / You menu / Main Menu / Sign out, "Directory" tab and `directory.vm` | `themes/frontpage/_header.vm`, `directory.vm`, `_blogdirectory.vm` | top bar loses account links; Directory tab and page removed (Task 4) |
| 14 | Site masthead/footer (site search page only, `showSiteMasthead`, `showSiteFooter`: `siteDirectory.rol`) | site space only | verify no blog reaches it; list stays for the sweep |
| 15 | `showPageMenu` (legacy `rNavigationBar`: `$url.site/`, login, logout, editSettings) | defined in `weblog.vm`, **no caller found** | confirm unused; if unused, leave and allow-list with that reason |

Seen and deliberately kept (allow-list with reasons): favicon `$url.absoluteSite/favicon.svg` (a static asset, not a link; see Open Question D); `$url.site/webjars|themes|pressroom-ui/scripts` assets; the subscribe form's `$url.site/newsletter/subscribe` endpoint and `/pressroom-ui/rendering/contact.rol` (exempt from the control-plane redirect by design); the privacy link when it falls back to `site.privacy.page` (absolute main-address URL by spec). Existing themes on disk: **frontpage, journal, portfolio, travel** (four; the spec's "five" is a miscount, no `site` theme until phase 2).

## File Structure

- Create: `pojos/WeblogMenuItem.java`, `pojos/WeblogMenuItem.orm.xml`, `business/WeblogMenuManager.java`, `business/jpa/JPAWeblogMenuManagerImpl.java`, `business/MenuRules.java`, `ui/restapi/v1/MenuApi.java`, `ui/restapi/dto/MenuDtos.java`, no new rendering model (menu rendering goes through `PageModel.getMenu(WeblogWrapper)`); React `screens/Menu.tsx`; migrations V058, V059; tests named per task.
- Modify: `Weblog.java`, `WeblogWrapper.java`, `Weblog.orm.xml`, `Colophon.java`, `weblog.vm`, `themes/frontpage/{_header,directory,_blogdirectory}.vm`, `FurtherReading.java`, `SearchResultsModel.java`, `DiscoveryModel.java`, `UtilitiesModel.java`, `PageModel.java`, `WeblogConfigBean.java`, `WeblogSettingsRules.java`, `AdminDtos.java`, `EditableFieldManifest.java`, `McpToolCatalog.java`, `persistence.xml`, `Weblogger`/`WebloggerImpl`, `router.tsx`, `railTable.ts`, `WeblogSettings.tsx`, the eight message bundles, docs (`routing.md`, `themes-and-templates.md`, `api.md`, `docs/api/README.md`, `admin-ui.md`).
- Package root for Java: `app/src/main/java/com/wikantik/pressroom/`; tests mirror it under `app/src/test/java/...`.

## Parallel plan

- **Group 1 (parallel, disjoint files):** Task 1 (tests only), Task 2 (`Weblog.java`, `WeblogWrapper.java`), Task 6 (menu backend, V059).
- **Group 2 (parallel, after Task 1 + Task 2, and Task 3 after Task 6):** Task 3 (privacy; follows Task 2 for `Weblog.java`, follows Task 6 for generated OpenAPI files), Task 4 (`weblog.vm` strip + frontpage theme), Task 5 (Java models).
- **Group 3 (parallel, after Group 2):** Task 7 (menu rendering: `weblog.vm`, `PageModel`; follows Tasks 4 and 6), Task 8 (menu screen; follows Tasks 3 and 6 for bundles and `schema.d.ts`).
- **Task 9** last (traceability, docs sweep, full gates).

---

### Task 1: Inventory sweep, platform-piece guard and RED rendering tests

**Files:**
- Create: `app/src/test/java/com/wikantik/pressroom/ui/rendering/SiteChromeFixture.java`, `SiteChromeRenderingTest.java`, `SitePlatformPiecesSweepTest.java`, `NavGoldenCharacterisationTest.java`, `app/src/test/resources/com/wikantik/pressroom/ui/rendering/nav-golden-{journal,portfolio,travel,frontpage}.html`
- Modify: this plan's executor notes table (amend the inventory if the sweep finds more; note the diff in the report).

**Interfaces:**
- Consumes: `RenderingTestSupport`, the setup style of `SiteBarRenderingTest` and `ThemeColophonRenderingTest` (servlet render of `/pressroom-ui/rendering/page|search`).
- Produces: `SiteChromeFixture` with `Weblog blog(String handle, String theme, boolean customDomain)`, `String render(Weblog, PageType)` where `enum PageType {FRONT_DOOR, PAGE, POSTS, ENTRY, CATEGORY, SEARCH}`, `static final List<String> PLATFORM_MARKERS` (CSS classes and attributes: `site-bar`, `-account`, `-sign-in`, `colophon-account`, `colophon-version`, `colophon-released`, `more-from-site`, `places-been`, `data-places-record`, `reader-follow`, `data-reader`, `fd-topbar-links`, `entry-more-blog`, `search-all`, comment form markers) and `static final List<String> PLATFORM_LINK_ALLOW` (the kept list above). Tasks 4, 5, 7 reuse it.

- [ ] **Step 1: Characterise today's nav (passes at once).** `NavGoldenCharacterisationTest.navOfABlogWithoutMenuMatchesGolden` (javadoc: written against old code, passes immediately, pins AC4 "nav identical to today"): for each of the four themes, a blog with published nav pages, a front door and two categories renders the home page; assert the `<nav>` fragment (`qj-nav`, `pf-nav`, `tg-nav`, `fd-tabs` blocks) equals the golden resource. Create the goldens from current output; commit nothing.
- [ ] **Step 2: Write `SitePlatformPiecesSweepTest.noTemplatePieceLinksOutsideTheBlogUnlessListed`.** Scan every `*.vm` under `webapp/themes` and `webapp/WEB-INF/velocity` for `absoluteSite`, `$url.site`, `discovery.`, `$url.login`, `$url.logout`, `login`, `ssoEnabled`, `isUserAuthenticated`, `siteDirectory`; every hit's (file, macro) must be in an allow-list inside the test with a one-line reason (the table above). A new hit fails the build with the file and line.
- [ ] **Step 3: Write `SiteChromeRenderingTest`** (RED until Tasks 4 and 5):
  - `everyPageTypeOfACustomDomainBlogCarriesNoPlatformPiece`: themes x `PageType`, blog with custom domain, SSO and reader state on, a signed-in and a signed-out render: no `PLATFORM_MARKERS`, no `<a href>` outside the blog's own address and `PLATFORM_LINK_ALLOW`.
  - `theSameBlogWithoutACustomDomainStillRendersEveryPiece`: same matrix, custom domain null: site bar, sign-in (signed out), colophon version, follow control (reader state on), comment form (entry page) are present.
  - Stage only; mark `@Disabled("enabled by Task 4/5")` is NOT allowed: leave it failing in the worktree and say so in the report.
- [ ] **Step 4: Run** `mvn -pl app test -Dtest='SitePlatformPiecesSweepTest,NavGoldenCharacterisationTest'` : sweep and golden PASS; `-Dtest=SiteChromeRenderingTest`: the first test FAILS on the platform markers, the second PASSES (characterisation of today).
- [ ] **Step 5: Commit** tests only (`test(sites): platform-piece inventory sweep and chrome rendering tests`) when the dispatcher says to.

Parallel: with Tasks 2 and 6. Tasks 4, 5, 7 follow it.

---

### Task 2: Chrome mode on the weblog (AC 2)

**Files:**
- Modify: `pojos/Weblog.java`, `pojos/wrapper/WeblogWrapper.java`
- Test: `pojos/WeblogChromeModeTest.java`, `ui/rendering/OneBlogOneAddressTest.java`

**Interfaces:**
- Produces: `boolean Weblog.hasSiteChrome()` = not the site space and `customDomain` non-blank (trimmed); `boolean Weblog.mayShowOtherBlogs()` = `!hasSiteChrome() && !Boolean.FALSE.equals(showMoreFromSite)`; same two on `WeblogWrapper` (`isSiteChrome()`, `isMayShowOtherBlogs()`, so templates read `$model.weblog.siteChrome`). Tasks 3, 4, 5, 7 consume these names.

- [ ] **Step 1: Failing unit test** `WeblogChromeModeTest`: `hasSiteChromeIsTrueOnlyForAnAddressedNonSiteSpaceBlog` (null, "", "  ", "a.example.com", site-space handle with a domain set -> false/false/false/true/false); `mayShowOtherBlogsIsFalseOnASiteEvenWhenTheSettingIsOn`; `mayShowOtherBlogsFollowsTheSettingOffASite` (TRUE, null, FALSE -> true, true, false); wrapper delegates both.
- [ ] **Step 2: Run, see it fail** (methods missing), implement both on `Weblog`, delegate in `WeblogWrapper`, run to pass.
- [ ] **Step 3: Characterisation test (AC 2)** `OneBlogOneAddressTest.aCustomDomainBlogsPathFormAnswers301AndIsNeverRenderedOrCached` (javadoc: passes against current code): with `WeblogRequestMapper` and a registered domain, `GET /<handle>/entry/x`, `/<handle>/`, `/<handle>/page/x` on the main address answer 301 with `https://<domain><ctx>/...`; the forward target is never set, and `WeblogPageCache` holds no key for the handle afterwards. Add the `ControlPlaneHostFilter` line: `/pressroom-ui/app/` on the domain 301s to `site.absoluteurl`.
- [ ] **Step 4: Run both classes** with `-Dtest=WeblogChromeModeTest,OneBlogOneAddressTest`: PASS.
- [ ] **Step 5: Commit** (`feat(sites): chrome mode follows the weblog's custom domain`).

Parallel: with Tasks 1 and 6. Task 3 follows (same `Weblog.java`).

---

### Task 3: Privacy-page setting and resolution (AC 3)

**Files:**
- Create: `bin/db/migrations/V058__weblog_privacy_page.sql` (`ALTER TABLE weblog ADD COLUMN IF NOT EXISTS privacy_page_id varchar(48) NULL REFERENCES pressroom_weblogpage(id) ON DELETE SET NULL;`)
- Modify: `Weblog.orm.xml`, `Weblog.java` (`privacyPageId`), `WeblogWrapper.java`, `WeblogConfigBean.java` (`privacyPageId`), `WeblogSettingsRules.java` (reason `PRIVACY_PAGE`), `AdminDtos.java` (`WeblogView`/`WeblogPatch` field `privacyPage`, clearable; `FRONT_PAGE_BEAN_FIELD` pattern: bean name `privacyPageId`), `WeblogSettingsApi.java` (`apiField`), `Colophon.java`, `EditableFieldManifest.java`, `WeblogSettings.tsx`, bundles (`weblogSettings.privacyPage`, `.privacyPage.none`, `weblogSettings.error.privacyPage`), `docs/dev/{themes-and-templates,api,entries}.md`, `docs/api/README.md`
- Test: `business/ColophonPrivacyTest.java`, `ui/controllers/WeblogSettingsRulesPrivacyTest.java`, `ui/rendering/PrivacyLinkRenderingTest.java`, `ui/restapi/v1/WeblogSettingsApiPrivacyTest.java`, `WeblogSettings.test.tsx`, `FormBodyParityTest` (existing)

**Interfaces:**
- Consumes: Task 2's `Weblog` (same file), Task 6's regenerated OpenAPI files.
- Produces: `Colophon.of(Weblogger, Weblog, Clock)` now resolves `privacyUrl` as: (1) `weblog.privacyPageId` page when it exists in this weblog and is PUBLISHED, via `urls.getWeblogStaticPageURL(blog, page, true)`; (2) else the install's `site.privacy.page` as today; (3) else null. Resolution is per call, never writes. A blog's own front-door-clearing code is not copied: unpublish/trash never clears `privacyPageId` (only the FK's delete does).

- [ ] **Step 1: Failing tests.**
  - `ColophonPrivacyTest`: `chosenPublishedPageWins`, `draftChosenPageFallsBackToSitePrivacyPage`, `trashedChosenPageFallsBackThenNoLinkWhenSiteUnset`, `noSettingNoSiteReferenceMeansNull`, `restoredAndRepublishedPageBringsTheLinkBackWithoutTouchingTheSetting` (asserts `getPrivacyPageId()` unchanged throughout), `pageOfAnotherBlogStoredByHandIsIgnored`.
  - `WeblogSettingsRulesPrivacyTest`: `privacyPageMustBeAPublishedPageOfThisBlog` (other blog's page, site page id, trashed, draft refused with `Reason.PRIVACY_PAGE`; blank accepted; the front-door page accepted).
  - `PrivacyLinkRenderingTest` (AC 3, per theme): custom-domain blog with chosen page shows `.colophon-privacy` linking it; trash it, render shows the `site.privacy.page` absolute main-address URL; unset that, no `.colophon-privacy`; restore and republish, link returns. Rendering changes only through `lastModified`: the test renders through the page cache and asserts the second render changed after each step.
  - `WeblogSettingsApiPrivacyTest`: PATCH `privacyPage` sets it, `clear: ["privacyPage"]` removes it, bad id is 400 on field `privacyPage`, GET shows it.
  - `WeblogSettings.test.tsx`: select lists published pages plus "none", saving sends `privacyPage`.
- [ ] **Step 2: Run each, confirm they fail for the expected reason** (missing property / column).
- [ ] **Step 3: Implement** the migration, mapping, field, bean, rule, DTO, `Colophon` resolution and the settings row (the select sits beside the front-door row, hidden for the site space). Mirror every `frontPage` touch point listed by `grep -rn frontPageId app/src/main`, except the unpublish-clears behaviour.
- [ ] **Step 4: Regenerate** `openapi` snapshot and `schema.d.ts` per `docs/dev/build-and-ci.md`; run `-Dtest='Colophon*Test,WeblogSettings*Test,PrivacyLinkRenderingTest,FormBodyParityTest,OpenApi*Test,ThemeColophon*Test'` then the frontend test for `WeblogSettings`: PASS.
- [ ] **Step 5: Docs** in the files listed; **commit** (`feat(sites): per-blog privacy page with site fallback`).

Parallel: with Tasks 4 and 5, after Tasks 2 and 6 (Task 6 first: generated files).

---

### Task 4: Strip the platform pieces in SITE mode (AC 1, 8, 9)

**Files:**
- Modify: `WEB-INF/velocity/weblog.vm` (the macros in rows 1-9 of the table), `themes/frontpage/_header.vm`, `themes/frontpage/directory.vm`, `themes/frontpage/_blogdirectory.vm`, `docs/dev/themes-and-templates.md`, `docs/dev/routing.md`
- Test: `SiteChromeRenderingTest` (Task 1; goes green with Task 5), `SiteChromePreviewTest.java`, `SiteChromeEmptyBlogTest.java`, `ThemeColophonTest`/`ThemeColophonRenderingTest` (extend)

**Interfaces:**
- Consumes: Task 1 fixture and markers; `$model.weblog.siteChrome` (Task 2; every macro already receives `$weblog` or `$model.weblog`, so each guards with `#if(!$weblog.siteChrome)`; the preview models also hold `$model.weblog`).
- Produces: nothing new for other tasks. Template rule recorded in docs: a new platform piece must guard on `siteChrome` and join `PLATFORM_MARKERS`.

- [ ] **Step 1: Failing tests** (beyond Task 1's):
  - `SiteChromePreviewTest.previewOfACustomDomainBlogRendersInSiteModeOnTheMainAddress` and `previewAndRenderOfABlogWithoutCustomDomainArePlatformModeOnEveryTheme` (AC 9; preview shell via `PreviewServlet`/`preview.vm` with `previewModels`; assert no `colophon-version`/`-account` for the custom-domain blog and both present for the other).
  - `SiteChromeEmptyBlogTest.emptyCustomDomainBlogRendersWithoutErrorOnEveryThemeAndPageType` (AC 8: no logo, no menu, no pages, no posts, no tagline; HTTP 200 or the page type's normal empty answer, no `$`/`#` Velocity literal in the output via `StrictReferences`).
  - `changingTheCustomDomainChangesTheNextRender` (Review Focus 1: render cached in PLATFORM, PATCH `customDomain` through `WeblogSettingsApi`, next render is SITE; and back).
  - `ssoOnLeaksNothingIntoASitePage` (Focus 2), `frontpageThemeSiteHasNoDirectory` (Focus 3: no `Directory` tab and no other-blog list; `/page/directory` on the site renders the posts list or a 404, never the directory).
  - `ColophonRenderingSiteKeepsCopyrightAndPrivacy`: `colophon-copyright` and `colophon-privacy` stay, `colophon-account`, `-version`, `-released`, `-sign-in` go.
- [ ] **Step 2: Run, confirm FAIL** on the platform markers.
- [ ] **Step 3: Implement** in `weblog.vm`: guard the showSiteBar, showAccountLinks, showYouMenu, showGoogleSignIn, showSignInReturnScript, showGoogleSignInAssets, showFollowControl, showReaderRows, showReaderScript, showSaveControl, showMoreFromSite, showPlacesYouveBeen, showPlacesNudge macros; in the showColophon macro skip the account span, version and released spans when `siteChrome`; handle the showComments macro per Open Question A (proposed: approved comments stay read-only, no form, no sign-in text, no comment script). Frontpage `_header.vm`: brand link and account block guarded; the Directory tab and `directory.vm` guarded (site: tab absent; directory template emits the posts view). No theme `.vm` call sites change for journal/portfolio/travel.
- [ ] **Step 4: Run** `-Dtest='SiteChrome*Test,SiteBarRenderingTest,MoreFromSiteRenderingTest,ThemeColophon*Test,ReaderControlsRenderTest,GoogleSignInRenderTest,CommentsSectionRenderingTest,FrontpageHeaderRenderingTest,PageNavRenderingTest'`: PASS except the Task-5-dependent cases (Nearby, search others, breadcrumb), named in the report. Then grep `webapp/themes` and `WEB-INF/velocity` for any member removed (none expected).
- [ ] **Step 5: Docs; commit** (`feat(sites): a custom-domain blog renders without platform chrome`). The release note (Task 9) says existing custom-domain blogs lose the site bar.

Parallel: with Tasks 3 and 5 (disjoint files). Task 7 follows (same `weblog.vm`).

---

### Task 5: Java models stop reaching other blogs in SITE mode (AC 1)

**Files:**
- Modify: `ui/rendering/model/FurtherReading.java` (`showsOtherBlogs` uses `mayShowOtherBlogs`), `SearchResultsModel.java` (`findInBlogView` uses it), `DiscoveryModel.java` (`moreFromSite`), `UtilitiesModel.java` (`breadcrumbJsonLd` omits the site crumb when `blog.hasSiteChrome()`)
- Test: `FurtherReadingTest`, `SearchResultsModelTest`, `DiscoveryModelTest`, `UtilitiesModelTest` (add cases), `SiteChromeRenderingTest` (turns green with Task 4)

**Interfaces:**
- Consumes: `Weblog.mayShowOtherBlogs()`, `Weblog.hasSiteChrome()` (Task 2).

- [ ] **Step 1: Failing tests:** `FurtherReadingTest.nearbyOnASiteNeverMixesInOtherBlogs`; `SearchResultsModelTest.siteChromeBlogViewAsksNoOtherBlogsEvenWithShowMoreFromSiteOn` (verify the index is never called with `Scope.OTHER_BLOGS`); `DiscoveryModelTest.moreFromSiteIsEmptyOnASite`; `UtilitiesModelTest.breadcrumbOnASiteStartsAtTheBlog` (first crumb is the blog's root URL, no `site.name` crumb) and `breadcrumbOnPlatformBlogIsUnchanged` (characterisation).
- [ ] **Step 2: Run, see them fail;** implement by replacing the `getShowMoreFromSite` reads with `mayShowOtherBlogs()`; run the four classes: PASS.
- [ ] **Step 3: Run** `-Dtest=SiteChromeRenderingTest` (with Task 4 merged): both tests PASS. Commit (`feat(sites): models show nothing from other blogs in site mode`).

Parallel: with Tasks 3 and 4. Needs Task 2.

---

### Task 6: Menu backend: rows, rules, API, MCP (AC 5, 6 backend, 7)

**Files:**
- Create: `bin/db/migrations/V059__weblog_menu_item.sql`, `pojos/WeblogMenuItem.java`, `pojos/WeblogMenuItem.orm.xml`, `business/WeblogMenuManager.java`, `business/jpa/JPAWeblogMenuManagerImpl.java`, `business/MenuRules.java`, `ui/restapi/dto/MenuDtos.java`, `ui/restapi/v1/MenuApi.java`
- Modify: `META-INF/persistence.xml`, `Weblogger.java` + `WebloggerImpl.java` (`getWeblogMenuManager()`), `McpToolCatalog.java` (two actions), `ProblemCode.java` (+ `ProblemCodeCatalogTest` and docs), `WeblogRemoval` if the FK cascade is not enough, `docs/dev/api.md`, `docs/api/README.md`, OpenAPI snapshot, `schema.d.ts`
- Test: `MenuRulesTest`, `JPAWeblogMenuManagerImplTest` (real DB), `MenuApiTest`, `McpMenuActionsTest`, `ApiAuthorizationMatrixTest` rows

**Interfaces:**
- Produces: table `weblog_menu_item(id varchar(48) pk, weblog_id varchar(48) not null references weblog(id) on delete cascade, position int not null, label varchar(80) null, kind varchar(16) not null, page_id varchar(48) null references pressroom_weblogpage(id) on delete cascade, category_id varchar(48) null references weblogcategory(id) on delete cascade, url varchar(2048) null, unique(weblog_id, position))`; `enum MenuKind {PAGE, POSTS, CATEGORY, URL}`; record `MenuItem(String label, MenuKind kind, String page, String category, String url)` in `MenuDtos`; `interface WeblogMenuManager { List<WeblogMenuItem> getMenu(Weblog) throws WebloggerException; void replaceMenu(Weblog, List<MenuItem>) throws WebloggerException; /* one transaction, touchLastModified, saveWeblog */ }`; `MenuRules.check(Weblog, List<MenuItem>, WeblogPageManager, categories) -> List<ItemError(int index, String field, ProblemCode)>` with limits **at most 50 items, label at most 80 chars, URL at most 2048, scheme exactly `http`, `https` or `mailto` (case-insensitive), no `//`-relative, no userinfo, `page` must be a page id of this weblog (any status), `category` a category id of this weblog, `kind` fields exclusive**. API: `GET /v1/weblogs/{handle}/menu` -> `{items:[MenuItem...]}`; `PUT` body `{items:[...]}` replaces all, 400 with per-index errors (`field` like `items[2].url`); both `@AdminScoped`, `requireActionWeblog` (another blog's handle: 404). MCP: `weblogs` actions `get_menu` and `set_menu` with those routes.

- [ ] **Step 1: Failing tests:**
  - `MenuRulesTest` (Review Focus 5): `outsideUrlSchemeMustBeHttpHttpsOrMailto` for `javascript:`, `data:`, `ftp:`, `//evil.example`, `https://u:p@h`, blank, 2049 chars (AC 5); `labelOver80CharsRefused`; `moreThan50ItemsRefused`; `pageOfAnotherBlogRefused`; `categoryOfAnotherBlogRefused`; `kindFieldsMustMatch` (a PAGE item with a url refused); `validMenuAcceptedWithPostsItem`.
  - `JPAWeblogMenuManagerImplTest`: `replaceKeepsOrderAndPositions`, `replaceWithEmptyListClearsMenu`, `replaceMovesLastModifiedForward` (AC 6), `deletingAPageCascadesItsItem`, `deletingAWeblogRemovesItsRows`.
  - `MenuApiTest`: `getPutRoundTrip` (AC 7), `putRefusesBadSchemeWith400OnTheItemsIndex` (`items[1].url`, AC 5), `putReportsEveryItemErrorByIndex`, `anotherBlogsMenuIs404OnGetAndPut` (AC 7), `putMovesLastModified` (AC 6), `nonAdminTokenRefused`, `siteSpaceHandleIs404`.
  - `McpMenuActionsTest`: `getMenuAndSetMenuRoundTrip` (AC 7); existing catalog-vs-routes parity tests and `McpInstructionsTest` stay green.
- [ ] **Step 2: Run, confirm FAIL;** implement bottom-up (migration, mapping, manager, rules, DTO, API, MCP, ProblemCodes with message keys in all bundles).
- [ ] **Step 3: Regenerate** OpenAPI snapshot and `schema.d.ts`; run `-Dtest='Menu*Test,JPAWeblogMenuManagerImplTest,OpenApi*Test,ProblemCode*Test,ApiAuthorizationMatrixTest,McpToolCatalog*Test,McpInstructionsTest,MessageKeyTest'`: PASS. The migration applies through all three appliers (`DatabaseInstaller` test and harness cover it).
- [ ] **Step 4: Docs; commit** (`feat(sites): per-blog menu rows, API and MCP`).

Parallel: with Tasks 1 and 2 (touches none of their files). Tasks 3, 7, 8 follow it.

---

### Task 7: Menu rendering (AC 4, 6 render, 8 with dangling items)

**Files:**
- Modify: `WEB-INF/velocity/weblog.vm` (the showPageLinks and showWeblogCategoryLinksList macros), `ui/rendering/model/PageModel.java`, `docs/dev/themes-and-templates.md`
- Test: `MenuNavRenderingTest.java`, `PageModelMenuTest.java`, `NavGoldenCharacterisationTest` (Task 1; must stay green)

**Interfaces:**
- Consumes: `WeblogMenuManager.getMenu` (Task 6), Task 4's `weblog.vm` state.
- Produces: `List<MenuLink> PageModel.getMenu(WeblogWrapper)` where `record MenuLink(String label, String href, boolean current, boolean external)` is empty when the blog has no menu rows; resolves each row at render: PAGE (published only; href `urls.getWeblogStaticPageURL(blog, page, false)`, label override else page title), POSTS (label override else `weblog.nav.posts`, href `$url.posts`), CATEGORY (label override else category name, href category URL), URL (label required; `external=true`, rendered `rel="noopener"`); anything unresolvable is skipped. Template rule: with a menu (`$model.getMenu($weblog)` non-empty) the showPageLinks macro emits those items as `li.page-nav-item.menu-item`, and the showWeblogCategoryLinksList macro emits nothing (no empty list); with no menu both macros are exactly today's.

- [ ] **Step 1: Failing tests:**
  - `PageModelMenuTest`: `noRowsMeansEmptyMenu`; `itemsComeBackInPositionOrderWithLabels`; `labelOverrideBeatsPageTitle`; `trashedDraftOrDeletedPageIsSkipped`; `removedCategoryIsSkipped`; `postsItemUsesRootWhenNoFrontDoorAndPostsWhenFrontDoor`; `currentFlagMarksTheServedPage`.
  - `MenuNavRenderingTest` (per theme, both modes): `withNoMenuRowsTheNavIsTodaysNav` (restates the golden comparison on the platform blog and also on a `SITE` blog, AC 4); `withMenuRowsTheNavShowsExactlyThoseItemsInOrderWithLabels` (no Posts, no categories, no other nav pages unless listed); `aDanglingItemIsAbsentAndThePageStillRenders` (AC 4/8); `labelMarkupIsEscaped` (`<b>x</b>` and `&` in labels and URLs, Review Focus 5); `savingTheMenuChangesTheNextRenderOfACachedPage` (AC 6: render through `WeblogPageCache`, `replaceMenu`, second render differs, `lastModified` moved); `aMenuAppliesInBothChromeModes`.
- [ ] **Step 2: Run, confirm FAIL;** implement `getMenu` in `PageModel` (reuse `WeblogOwnership`-free lookups via the managers; one query for rows, batch page/category resolution, no per-row query: `RenderLookupQueryCountTest` must stay green) and the two macros.
- [ ] **Step 3: Run** `-Dtest='PageModelMenuTest,MenuNavRenderingTest,NavGoldenCharacterisationTest,PageNavRenderingTest,RenderLookupQueryCountTest,ThemeReferenceLeakTest'`: PASS. Grep both template trees for the macros' callers.
- [ ] **Step 4: Commit** (`feat(sites): the menu drives the nav when a blog has one`).

Parallel: with Task 8. After Tasks 4 and 6.

---

### Task 8: Menu admin screen (AC 5 screen side)

**Files:**
- Create: `app/frontend/src/admin/screens/Menu.tsx`, `Menu.test.tsx`
- Modify: `router.tsx` (`weblogs/:handle/menu`, `scoped('weblog')`), `routes/railTable.ts` and `editor-menu.xml` (a "Menu" entry under the weblog's settings group; `rail.test.ts` pins both), `routes/visibility.ts` if the rail rules need it, the eight bundles (`menu.*` keys), `docs/dev/admin-ui.md`
- Test: `Menu.test.tsx`, `rail.test.ts`, Routes CSS-marker test, MessageKey ratchets

**Interfaces:**
- Consumes: Task 6's generated `schema.d.ts` client (`GET`/`PUT /v1/weblogs/{handle}/menu`), the ordering pattern of `PagesList.tsx` (`move(from,to)`, drag handle, `page-order-up|down`; reuse its helper rather than copy if it can be lifted into `lib/` without touching `PagesList` behaviour, else copy).
- Produces: route and screen `Menu` with CSS marker `menu-screen` pinned in `Routes` tests.

- [ ] **Step 1: Failing tests** (`Menu.test.tsx`): `showsTheSavedItemsInOrder`; `addsAPageCategoryPostsAndOutsideItem` (target pickers load the blog's published pages and categories); `moveUpMoveDownAndDragReorder`; `removeDropsTheRow`; `saveSendsTheWholeListInOrder`; `refusesAnOutsideUrlThatIsNotHttpHttpsOrMailtoBeforeSending` and `showsTheServersPerItemErrorOnTheRightRow` (AC 5, using `javascript:alert(1)`); `labelsOver80CharsAreRefused`; `unsavedChangesWarnOnLeave` if `PagesList` does the same. Rail test: the new route is in the XML and the table.
- [ ] **Step 2: Run** `npm --prefix app/frontend test -- Menu` (heavy build load can time out Vitest: re-run alone): FAIL, implement, PASS; run lint (`dangerouslySetInnerHTML` stays forbidden).
- [ ] **Step 3: Browser IT** `MenuIT` (docs/dev/browser-its.md): add two items, reorder, save, view the blog; run at both context paths per the routing hazard. Only if the dispatcher asks for `mvn verify -Pit` in this task; otherwise Task 9 runs it.
- [ ] **Step 4: Commit** (`feat(sites): menu screen in the blog settings`).

Parallel: with Task 7. After Tasks 3 and 6 (bundles, `schema.d.ts`).

---

### Task 9: Traceability, docs sweep and gates

**Files:**
- Modify: `docs/dev/routing.md` ("Virtual hosts": one blog, one address; chrome mode), `docs/dev/themes-and-templates.md`, `docs/dev/api.md`, `docs/dev/admin-ui.md`, release notes (`CHANGELOG`/release-notes file used by `bin/release.sh`: existing custom-domain blogs lose the site bar, follow, sign-in links, comment form, version line; privacy link; menu), `CLAUDE.md` (one line under hazards only if a new silent failure was found; keep under ~15 KB)
- Test: none new except the traceability check below.

- [ ] **Step 1: Traceability.** Run each named test and list it against the AC: 1 `SiteChromeRenderingTest`; 2 `OneBlogOneAddressTest`; 3 `PrivacyLinkRenderingTest`; 9 `SiteChromePreviewTest`; 4 `NavGoldenCharacterisationTest` + `MenuNavRenderingTest`; 5 `MenuRulesTest` + `MenuApiTest` + `Menu.test.tsx`; 6 `JPAWeblogMenuManagerImplTest` + `MenuNavRenderingTest`; 7 `MenuApiTest` + `McpMenuActionsTest`; 8 `SiteChromeEmptyBlogTest`. Any name missing or `@Disabled` is a defect.
- [ ] **Step 2: Full gates** `flock /tmp/claude-1000/pressroom-build.lock timeout 3000 mvn clean verify` (JaCoCo floors measured without `cwebp` on `PATH`; PMD/CPD/SpotBugs zero), then `mvn verify -Pit` at `/` and `-Dit.context.path=pressroom`.
- [ ] **Step 3: Delete finished ledgers.** When all of Phase 1 has shipped, delete this plan (git keeps it), per CLAUDE.md. Do **not** push; report that a push is needed.
- [ ] **Step 4: Field report** via `file_agent_report` (skill `agent-field-report`; `workspace` pressroom).

Last; serial.

---

## Open Questions (proposed answers; executors use the proposal unless Jake rules otherwise)

- **A. Approved comments in SITE mode.** The spec removes "comment sign-in and the comment form" and says nothing of already-approved comments. Proposal: keep approved comments read-only (they are the blog's content), emit no form, sign-in text or comment script. Task 4 `commentsOnASiteAreReadOnly` pins it.
- **B. "Five" shared themes.** Only four exist (frontpage, journal, portfolio, travel). Proposal: plan and test all four; the `site` theme arrives in phase 2.
- **C. Frontpage-themed blog on a custom domain.** Its Directory tab and page list the install's blogs. Proposal: remove both in SITE mode (Task 4).
- **D. Favicon.** Pages link `$url.absoluteSite/favicon.svg` (the platform's). Not a link to another blog; proposal: keep in phase 1, blog icon on SITE is a phase-2 item.
- **E. Menu limits and keys.** Proposal: at most 50 items, label at most 80 chars, URL at most 2048; category targets stored by id (survive a rename); label required for URL items, optional otherwise.
- **F. SA entry.** Phase 1 binds no other repository (menu API/MCP are Pressroom-internal). Proposal: no `SA-<n>` entry now; add one at the launch milestone as the spec says.
