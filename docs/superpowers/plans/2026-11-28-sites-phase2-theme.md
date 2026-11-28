# Sites Phase 2: The Site Theme and Its Settings Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Phase 2 starts only after phases 1 and 3 are both merged to master.** It is planned against their stated interfaces (below), which are not on master yet. Task 0 of the dispatcher: confirm `Weblog.hasSiteChrome()`, `PageModel.getMenu(WeblogWrapper)`, the `Colophon` privacy resolution (phase 1) and `BlockStylesThemeContractTest`, `showBlockStyles` (phase 3, Task 2) exist on the base; if a name differs, fix this plan's names first.

**Goal:** A new shared `site` theme that makes a blog look like a small standalone website, with six closed-list settings (palette, typeface pair, header style, logo, density, image treatment) editable in the blog's settings, the API and MCP.

**Architecture:** Settings are six columns on `weblog` read through one value class (`SiteSettings`) whose enums are the closed lists; an unknown stored value reads as the default. The theme is one static stylesheet holding every palette and type pair as classes; each page's `<body>` carries the classes for that blog's choices (`$model.weblog.siteClasses`), so the stylesheet is shared and nothing author-typed reaches CSS. The theme maps its palette tokens onto phase 3's `--pb-*` contract once, on `body.st`. Settings travel through the existing settings PATCH (`WeblogPatch`), so API, MCP and the React screen share one rule path.

**Tech Stack:** Java 25, Spring Boot 4.2, JPA/EclipseLink, PostgreSQL 18, Velocity, CSS custom properties, self-hosted woff2 (OFL), React/TypeScript (Vitest), JUnit + Testcontainers.

**Spec:** `docs/superpowers/specs/2026-11-28-sites-from-pages-design.md`, section "Phase 2" and "Acceptance criteria / Phase 2" (criteria 1, 2, 3, 5; **criterion 4 and the bullet "Block styling on every theme" belong to phase 3's plan, Task 2**). The look is the approved reference cards in `docs/design/site/` (`site-palettes.html` carries the token list in its `<!-- tokens -->` comment; `site-headers.html`; the two home-page cards for composition).

## Dependencies on the other phases (stated interfaces)

- **Phase 1** (`docs/superpowers/plans/2026-11-28-sites-phase1-standalone.md`): `boolean Weblog.hasSiteChrome()` / `$model.weblog.siteChrome` (mode follows the weblog; custom domain set means `SITE`). The menu is rendered by the showPageLinks macro (emits `li.page-nav-item.menu-item` items when the blog has menu rows, from `PageModel.getMenu(WeblogWrapper)`) and the showWeblogCategoryLinksList macro (emits nothing when a menu exists), so the site theme calls both and builds no menu markup of its own. The privacy link is `Colophon`'s, shown by the showColophon macro. In `SITE` mode the showSiteBar, showFollowControl, showReaderRows, showSaveControl, showComments (form), showMoreFromSite and showPlacesYouveBeen macros emit nothing; the site theme calls them exactly where journal does, so the pre-launch view on the main address matches the launched one. Phase 1 Task 1's platform-piece sweep scans every theme directory: the `site` theme must pass it with no allow-list entry. Phase 1 reserves migrations V058 and V059.
- **Phase 3** (shipped; its plan `docs/superpowers/plans/2026-11-28-sites-phase3-blocks.md` is deleted, `git log -- <that path>` recovers it): the `--pb-*` contract (Global Constraints "Class and property contract"; Task 2's table: `--pb-ink`, `--pb-ink-soft`, `--pb-surface`, `--pb-line`, `--pb-accent`, `--pb-accent-ink`, `--pb-radius`, `--pb-gap`, `--pb-font-heading`, `--pb-tone-soft-bg`, `--pb-tone-soft-ink`, `--pb-tone-strong-bg`, `--pb-tone-strong-ink`, `--pb-tone-accent-bg`, `--pb-tone-accent-ink`: 15). `BlockStylesThemeContractTest.everySharedThemeSetsEveryBlockProperty` scans every directory under `webapp/themes`, so the `site` theme must pass it. Block styles themselves, the `pb-` classes and the icons are phase 3's, not rebuilt here.

## Global Constraints

- Repo rules in `/home/jakefear/source/pressroom/CLAUDE.md` bind every task: TDD (see the failing test fail for the expected reason; a characterisation test says so in its javadoc), master only, **no agent pushes**; a dispatched agent may commit locally at the end of its task, the dispatcher never commits unless told.
- Read the area's `docs/dev/` file first: `themes-and-templates.md` (Theme System, Themes, Templates, The colophon, Blog root and the nav, Content assets), `admin-ui.md`, `api.md` ("New-weblog needs", "MCP endpoint"), `routing.md` ("Virtual hosts").
- Gates: JaCoCo floors (LINE 0.9720 / BRANCH 0.9260, rendering and security-boundary package rules), diff coverage ~90%, PMD/CPD/SpotBugs zero, javac `-Xlint:all` zero warnings, SLF4J Throwable last, i18n ratchets assert `Set.of()` (new message keys go into all eight bundles), vitest floors lines 90 / branches 80, eslint `--max-warnings=0`.
- Builds: heavy runs are `flock /tmp/claude-1000/pressroom-build.lock timeout 2400 mvn -pl app test ...` (also `mvn verify`, the whole suite, the frontend bundle); single-class `mvn -pl app test -Dtest=X` and single-file vitest (`cd app/frontend && PATH=$PWD/node:$PATH node/node node_modules/vitest/vitest.mjs run <file>`) need no lock. Never two `mvn -pl app test` in one tree; never run npm by hand.
- **Closed lists only.** Every setting is a named choice; no free colour, font, size or CSS value from an author, anywhere. Palettes (8): `CHALK` (default), `HARBOR`, `LINEN`, `SAGE`, `PLUM`, `NEWSPRINT`, `SLATE` (dark), `EMBER` (dark). Type pairs (6): `SYSTEM` (default), `STUDIO`, `EDITORIAL`, `PLEX`, `GALLERY`, `WARM`. Header styles (3): `INLINE` (default), `CENTRED`, `MINIMAL`. Density (2): `COMFORTABLE` (default), `COMPACT`. Image treatment (2): `ROUNDED` (default), `SQUARE`. Logo: a media id of this blog, optional. Wire and stored form is the enum name; input is parsed case-insensitively (`StoredEnums.parse`, as `PageWidth`).
- **Settings are kept when the theme changes**, validated on every save, and ignored at render by any theme but `site` (no `st-` class on another theme's page). An unknown stored value renders as that setting's default and never errors.
- Saving bumps `lastModified` (`saveWeblog`/`touchLastModified`); rendered pages expire only through it.
- Same permission as the settings screen (`WeblogPermission.ADMIN` on the blog); no new role, no new route.
- MCP/API parity: new form fields join `WeblogPatch` and `EditableFieldManifest` in the same change (`FormBodyParityTest`); `McpInstructions` stays under 3,000 chars; the OpenAPI snapshot is regenerated (`-Dtest=OpenApiSnapshotTest -Dopenapi.snapshot.update=true`), `schema.d.ts` is generated (never hand-merged).
- Velocity is lenient: a reference to a missing Java member prints as literal text; grep `app/src/main/webapp/themes` and `WEB-INF/velocity` after any member change. Never write a zero-argument macro bare in a comment (write "the showColophon macro"). Hex colours in `.vm` and theme CSS are safe only because no macro is named like one.
- **Every theme template calls the showColophon macro** (or `#includeTemplate`s a partial that does): `ThemeColophonTest`. Each theme page with a `<head>` carries the literal CSP meta tag (`ThemeCspCoverageTest`); the site theme's policy is journal's byte for byte (it includes `font-src 'self'`). `ContentAssetsRenderingTest` scans sources: every head that calls the map assets also calls the showContentAssets macro.
- Escaping: `$model.weblog.name` is pre-escaped (emit bare); page titles raw (`$utils.escapeHTML`); entry titles stored escaped (bare); menu labels and every logo attribute escaped at emission.
- Fonts are self-hosted under the CSP `font-src 'self'`: urls are `$url.site/themes/site/fonts/<file>` (`$url.site` is the relative context path, so same-origin on every host, custom domain included). IBM Plex (the `PLEX` pair) reuses the existing `/webjars/ibm__plex-*` files exactly as `journal-custom.css` declares them; nothing new is vendored for it. Fonts are OFL: every vendored family ships its licence file and a `NOTICE.txt` entry.
- No code may assume a context path.
- Migrations: `bin/db/migrations/V<NNN>__*.sql`, idempotent (`IF NOT EXISTS`), next free after phase 1's V059, so **V060**. Re-check `ls bin/db/migrations | tail` at task start and renumber if anything landed since.
- Worktrees: parallel tasks run in `.claude/worktrees/` with the base pinned and verified first (`docs/dev/build-and-ci.md`, "Parallel agents in worktrees": rev-parse plus the `comm -12` overlap check). The base must contain the spec, this plan, and phases 1 and 3. Tasks marked "after Tn" start from a base containing Tn.
- No `SA-<n>` entry: nothing here binds another repository (the settings ride Pressroom's own settings API). The launch milestones add one later, as the spec says.

## Review Focus

Inputs the spec implies and no acceptance criterion names; each has a pinning test in the owning task.

1. **A null, blank, hand-edited or since-removed stored value** (a row written before a list changed) reads as the default and never throws or leaks a literal into the page. Task 1 `SiteSettingsTest.nullBlankAndUnknownReadAsTheDefault`; Task 5 `aStoredUnknownValueRendersTheDefaultLook`.
2. **A logo that is not usable**: another blog's id, a private folder's, a deleted file, a non-image (a PDF), or an id left behind after the file was made private. Wordmark only, no broken `<img>`; the logo is decorative (`alt=""`) because the name sits beside it. Task 5 `aLogoThatIsNotUsableRendersTheWordmark`; Task 1 `siteLogoMustBeAPublicImageOfThisBlog`.
3. **A hostile blog name** (`<script>`, `&`, quotes) in the wordmark, the page title and the footer: escaped exactly once. Task 5 `theWordmarkAndTitleEscapeTheBlogNameOnce`.
4. **Switching away from `site` and back**: other themes carry no `st-` class and no site font links; switching back restores the look; the switch bumps `lastModified`. Task 6 `settingsSurviveASwitchAwayAndBack`, `otherThemesIgnoreSiteSettings`.
5. **A cached page after a settings save**: the next render differs (palette class changed). Task 2 `savingASiteSettingChangesTheNextRenderOfACachedPage`.
6. **Dark palettes and the content assets**: callouts and code blocks resolve `light-dark()` from the theme's `color-scheme`, so a dark palette must set `color-scheme: dark` and a light one `light`. Task 4 `darkPalettesDeclareColorSchemeDark`, `everyPaletteIsLegible` (WCAG ratios).

## File Structure

- **Create (Java):** `pojos/SiteSettings.java` (value class holding the six fields, with nested enums `Palette`, `TypePair`, `HeaderStyle`, `Density`, `ImageStyle`, each `of(String)` lenient and `parse(String)` strict like `PageWidth`; `siteClasses()`).
- **Create (webapp):** `themes/site/theme.xml`, `weblog.vm`, `permalink.vm`, `searchresults.vm`, `page.vm`, `_day.vm`, `preview.vm`, `_header.vm`, `_footer.vm`, `site-custom.css`, `site-preview.png`, `fonts/*.woff2`, `fonts/licenses/*`, `fonts/font-faces.txt`; `bin/vendor-site-fonts.sh`.
- **Create (db):** `bin/db/migrations/V060__weblog_site_settings.sql`.
- **Create (React):** `screens/SiteLook.tsx` (the settings section, one component), `screens/siteLookLabels.ts`.
- **Modify:** `pojos/Weblog.java`, `Weblog.orm.xml`, `pojos/wrapper/WeblogWrapper.java`, `ui/controllers/editor/WeblogConfigBean.java`, `ui/controllers/WeblogSettingsRules.java`, `ui/restapi/ProblemCode.java`, `ui/restapi/dto/AdminDtos.java`, `ui/rendering/model/PageModel.java`, `ui/restapi/EditableFieldManifest.java` (test tree), `screens/WeblogSettings.tsx`, the eight message bundles, `NOTICE.txt`, `ThemeCspCoverageTest`, the theme-matrix tests listed in Task 6, docs (Task 8 only).
- Java root `app/src/main/java/com/wikantik/pressroom/`; tests mirror under `app/src/test/java/...`; React under `app/frontend/src/admin/`.

## The class contract (Tasks 1, 4, 5 share it; a rename edits all in one commit)

`$model.weblog.siteClasses` returns one space-separated string, in this order, lower-case: `st-pal-<palette> st-tp-<pair> st-hd-<header> st-<density>` (`st-compact` only when COMPACT, nothing when COMFORTABLE) `st-square` (only when SQUARE). Templates add `st` and `st-wide` themselves: `<body class="st $model.weblog.siteClasses#if($model.weblog.wideLayout) st-wide#end">`. Theme vocabulary: `st-skip`, `st-header`, `st-header-in`, `st-wordmark`, `st-logo`, `st-name`, `st-menu`, `st-menu-toggle`, `st-menu-btn`, `st-main`, `st-wrap`, `st-prose`, `st-reading`, `st-entries`, `st-entry`, `st-view`, `st-footer`, `st-search`. Tokens keep the cards' names (`--s-paper`, `--s-surface`, `--s-ink`, `--s-ink-soft`, `--s-line`, `--s-accent`, `--s-accent-ink`, `--s-band`, `--s-font-head`, `--s-font-body`, `--s-head-weight`, `--s-head-tracking`, global spacing/type/shape tokens); card classes `pr-*` are not used (blocks are phase 3's `pb-*`). Mapping onto the contract, set once on `body.st`: ink, ink-soft, surface, line, accent, accent-ink from the same-named `--s-*`; `--pb-radius: var(--s-radius)`; `--pb-gap: var(--s-gap)`; `--pb-font-heading: var(--s-font-head)`; soft tone = `--s-band` bg with `--s-ink` text; strong tone = `--s-ink` bg with `--s-paper` text; accent tone = `--s-accent` bg with `--s-accent-ink` text.

## Parallel plan

| Group | Tasks (parallel inside a group, disjoint files) | Must follow |
|---|---|---|
| 1 | T1 settings model, storage, rules; T3 vendored fonts | nothing |
| 2 | T2 API and MCP; T4 the stylesheet | T2 after T1; T4 after T3 |
| 3 | T5 the theme templates; T7 the settings section (React) | T5 after T1 and T4; T7 after T2 |
| 4 | T6 matrix membership and theme switching | after T5 |
| 5 | T8 docs, traceability, full gates | after T6 and T7 |

Disjointness: T1 owns `Weblog*`, the bean, rules, `ProblemCode`, migration, bundles (error keys); T2 owns `AdminDtos`, the manifest, snapshot; T3 owns `themes/site/fonts/**`, `bin/vendor-site-fonts.sh`, `NOTICE.txt`, `ThemeCspCoverageTest`; T4 owns `themes/site/site-custom.css`; T5 owns the other `themes/site/*`, `theme.xml`, `PageModel`; T6 owns only test files; T7 owns the React files and its bundle keys; T8 owns docs.

## Acceptance-criteria map

| Criterion | Test (task) |
|---|---|
| 1. Each setting accepts only its listed values (400), a stored unknown renders as the default | `WeblogSettingsRulesSiteTest.eachSettingRefusesAValueOutsideItsList` (T1), `WeblogSettingsApiSiteLookTest.anUnknownValueIs400OnItsOwnField` (T2), `SiteSettingsTest.nullBlankAndUnknownReadAsTheDefault` (T1), `SiteThemeRenderingTest.aStoredUnknownValueRendersTheDefaultLook` (T5) |
| 2. Every page type, every header style, every palette, no Velocity literal | `SiteThemeRenderingTest.everyPageTypeRendersInEveryHeaderStyleAndPalette` (T5) |
| 3. A foreign, private or deleted logo renders the wordmark | `SiteThemeRenderingTest.aLogoThatIsNotUsableRendersTheWordmark` (T5) |
| 4. Blocks styled on every theme | not here: phase 3 Task 2. `SiteStylesheetTest.bodyStSetsEveryBlockProperty` (T4) is the site theme's half and is what makes phase 3's `everySharedThemeSetsEveryBlockProperty` pass for `site` |
| 5. Settings in the API body and MCP | `FormBodyParityTest` with the manifest rows (T2), `McpSiteLookTest.weblogsUpdateCarriesTheSixSiteFields` (T2), `OpenApiSnapshotTest` (T2) |

---

### Task 1: Settings model, storage and rules (AC 1)

**Parallel group 1, with T3. Follows:** nothing (phase 1 merged).

**Files:**
- Create: `pojos/SiteSettings.java`, `bin/db/migrations/V060__weblog_site_settings.sql`
- Modify: `pojos/Weblog.java`, `pojos/Weblog.orm.xml` (resources path `com/wikantik/pressroom/pojos/Weblog.orm.xml`), `pojos/wrapper/WeblogWrapper.java`, `ui/controllers/editor/WeblogConfigBean.java`, `ui/controllers/WeblogSettingsRules.java`, `ui/restapi/ProblemCode.java`, the eight `ApplicationResources*.properties`
- Test: `pojos/SiteSettingsTest.java`, `pojos/WeblogSiteSettingsOrmTest.java`, `ui/controllers/WeblogSettingsRulesSiteTest.java`, `ui/controllers/editor/WeblogConfigBeanSiteTest.java`, `ui/restapi/ProblemCodeCatalogTest` and `RuleProblemsTest` (extend), `pojos/wrapper/WeblogWrapperSiteTest.java`

**Interfaces:**
- Produces: `SiteSettings.Palette|TypePair|HeaderStyle|Density|ImageStyle` enums (names as in Global Constraints; `Palette.isDark()`; each `static X of(String)` lenient to the default, `static Optional<X> parse(String)` strict, case-insensitive); `Weblog` string properties `sitePalette`, `siteTypePair`, `siteHeader`, `siteDensity`, `siteImages`, `siteLogoId` (getters/setters like `pageWidth`; defaults the enum names; `siteLogoId` null) plus `SiteSettings Weblog.siteSettings()` (lenient view); `WeblogConfigBean` properties `sitePalette`, `siteTypePair`, `siteHeader`, `siteDensity`, `siteImages`, `siteLogo` (the bean names the logo `siteLogo`, so no rename row); `String WeblogWrapper.getSiteClasses()`; `WeblogSettingsRules.Reason` values `SITE_PALETTE`, `SITE_TYPE_PAIR`, `SITE_HEADER`, `SITE_DENSITY`, `SITE_IMAGES`, `SITE_LOGO`, each with a `ProblemCode` and a `weblogSettings.error.site*` bundle key (follow `PAGE_WIDTH` through `Reason`, `ProblemCode`, the message key and its catalog tests). Tasks 2, 5, 7 consume these names.
- Storage decision (spec left it open): six columns on `weblog`, not jsonb and not a table. It is "one settings record per blog" (the weblog row), follows the `page_width` precedent end to end (orm, bean, `copyTo`, rules, DTO), and needs no new manager or cascade.

- [ ] **Step 1: Failing tests.**
  - `SiteSettingsTest`: `nullBlankAndUnknownReadAsTheDefault` (each enum's `of` for null, `""`, `"  "`, `"neon"` returns the default); `parseIsCaseInsensitiveAndStrict` (`"harbor"` yields `HARBOR`, `"neon"` empty); `onlySlateAndEmberAreDark`; `siteClassesOfTheDefaultsIs` asserting `"st-pal-chalk st-tp-system st-hd-inline"` and of `SLATE/GALLERY/CENTRED/COMPACT/SQUARE` asserting `"st-pal-slate st-tp-gallery st-hd-centred st-compact st-square"`.
  - `WeblogSiteSettingsOrmTest` (Testcontainers, like `WeblogSettingsApiTest` fixtures): the six values round-trip through `saveWeblog`; a fresh weblog has the defaults and a null logo; the migration applied twice is a no-op (the harness applies the files; add the idempotence assertion the way `V054`'s tests do, or by running the SQL a second time).
  - `WeblogSettingsRulesSiteTest`: `eachSettingRefusesAValueOutsideItsList` (a bean with `sitePalette="neon"` yields one violation with `Reason.SITE_PALETTE` on field `sitePalette`, likewise the other four); `siteLogoMustBeAPublicImageOfThisBlog` (another blog's media id, a private-directory image, a deleted id and a non-image file each yield `SITE_LOGO`; this blog's public image and null/blank yield none; an unchanged stored id is not re-judged: `checkImageId`'s `stored` rule); `defaultsAreAccepted`.
  - `WeblogConfigBeanSiteTest`: `copyFromAndCopyToRoundTripTheSixFields`; `copyToStoresAnUnparsableValueAsTheDefault` mirroring `PageWidth.of` in `copyTo`.
  - `WeblogWrapperSiteTest`: `siteClassesReadsTheStoredChoices`; `anUnknownStoredValueGivesTheDefaultClass`.
- [ ] **Step 2: Run, confirm FAIL** for the expected reason (missing classes and members): `mvn -pl app test -Dtest='SiteSettingsTest,WeblogSettingsRulesSiteTest,WeblogConfigBeanSiteTest,WeblogWrapperSiteTest,WeblogSiteSettingsOrmTest'`.
- [ ] **Step 3: Implement.** `SiteSettings` (enums plus `siteClasses()`; reuse `StoredEnums.parse`). `V060`: six `ALTER TABLE weblog ADD COLUMN IF NOT EXISTS` (`site_palette varchar(12) DEFAULT 'CHALK' NOT NULL`, `site_type_pair varchar(12) DEFAULT 'SYSTEM' NOT NULL`, `site_header varchar(12) DEFAULT 'INLINE' NOT NULL`, `site_density varchar(12) DEFAULT 'COMFORTABLE' NOT NULL`, `site_images varchar(12) DEFAULT 'ROUNDED' NOT NULL`, `site_logo_id varchar(48) NULL`; check the media id column length in the media table and match it), header comment as `V053`'s, no `lastmodified` stamp (no existing blog's render changes, because only the `site` theme reads them). `Weblog`/orm/bean/wrapper as specified; add the six to `Weblog.copyFrom` (line ~328 neighbourhood). `WeblogSettingsRules`: one `simple(...)` check per list via `parse(...).isEmpty()`, and the logo check through `WeblogOwnership.publicImage(weblogger, id, weblog)` using the Context's `Weblogger`, skipped when the value equals the stored one.
- [ ] **Step 4: Eight bundles** get the six error keys (English until translated); `MessageKeyTest` and `MessagePlaceholderContractTest` stay green. Extend `ProblemCodeCatalogTest`/`RuleProblemsTest` rows. Run the classes from Step 2 plus those two and `WeblogSettingsProblemCodesTest`: PASS.
- [ ] **Step 5: Commit** (`feat(sites): site theme settings stored on the weblog, closed lists, rules`).

---

### Task 2: Settings over the API and MCP (AC 1 API side, AC 5)

**Parallel group 2, with T4. Follows:** T1.

**Files:**
- Modify: `ui/restapi/dto/AdminDtos.java` (`WeblogView`, `WeblogPatch`, `applyPatch`, `WEBLOG_CLEAR`, `withoutAdminOnlyFields`), `ui/restapi/v1/WeblogSettingsApi.java` (only if the logo needs the `apiField` rename: it does not), `app/src/test/resources/...` OpenAPI snapshot (regenerated)
- Modify (test tree): `ui/restapi/EditableFieldManifest.java`
- Test: `ui/restapi/v1/WeblogSettingsApiSiteLookTest.java`, `ui/restapi/mcp/McpSiteLookTest.java`, `FormBodyParityTest` and `OpenApiSnapshotTest` (existing)

**Interfaces:**
- Consumes: Task 1's bean properties, rules and `Weblog` members.
- Produces: `WeblogPatch`/`WeblogView` components `sitePalette`, `siteTypePair`, `siteHeader`, `siteDensity`, `siteImages` (all `String`, enum names on the wire) and `siteLogo` (`String` media id, clearable with `clear:["siteLogo"]`). Each carries a `@Schema` description naming its allowed values (`allowableValues` set from the enum names, so `schema.d.ts` gets literal unions that Task 7 types against) and `defaultValue`. `GET /v1/weblogs/{handle}` returns them always (the default when never set) and `withoutAdminOnlyFields` keeps them (read-only members see the look).

- [ ] **Step 1: Failing tests.**
  - `WeblogSettingsApiSiteLookTest` (pattern of `WeblogsApiTest`/`WeblogSettingsProblemCodesTest`): `aPatchStoresAndReturnsTheSixValues`; `anUnknownValueIs400OnItsOwnField` (each of the five, expecting the problem code from T1 and `field` equal to the API name); `aLogoOfAnotherBlogIs400OnSiteLogo`; `clearingTheLogoRemovesIt`; `omittingTheFieldsLeavesThemUntouched`; `aReadOnlyMemberSeesTheLook`; `savingASiteSettingChangesTheNextRenderOfACachedPage` (Review Focus 5: with the blog on the `site` theme only after Task 5, so here assert the mechanism on any theme: `lastModified` moved and `CacheManager`'s page cache misses; the end-to-end render assertion is repeated in T5's test once the theme exists).
  - `McpSiteLookTest.weblogsUpdateCarriesTheSixSiteFields`: the `weblogs` tool's `update` action input schema lists the six properties with their descriptions (read it the way `McpToolCatalogTest` does).
  - Manifest rows: add the six names to `weblogSettings()` in `EditableFieldManifest` (the bean properties map to them with no rename; `siteLogo` is the bean and API name). `FormBodyParityTest` is the test: it fails until DTO and manifest agree.
- [ ] **Step 2: Run, see FAIL:** `mvn -pl app test -Dtest='WeblogSettingsApiSiteLookTest,McpSiteLookTest,FormBodyParityTest'`.
- [ ] **Step 3: Implement** the DTO components, `applyPatch` (through the same `enumName(..., X::parse)` helper `pageWidth` uses, so an unparsable value reaches the bean and the rules refuse it), `WEBLOG_CLEAR.field("siteLogo", b -> b.setSiteLogo(null))`, `WeblogView.from` mapping from `weblog.siteSettings()`. No route is added, so `McpCoverageTest`/`McpDocsTest` need nothing.
- [ ] **Step 4: Regenerate** the OpenAPI snapshot (`mvn -pl app test -Dtest=OpenApiSnapshotTest -Dopenapi.snapshot.update=true`), then run the Step 2 classes plus `OpenApiSnapshotTest`, `McpCoverageTest`, `McpDocsTest`, `McpInstructionsTest`: PASS. `schema.d.ts` is regenerated by the frontend build (`mvn -pl app -DskipTests generate-resources`), never edited.
- [ ] **Step 5: Commit** (`feat(sites): site look settings in the weblog API body and MCP`).

---

### Task 3: Vendored fonts (self-hosted, OFL)

**Parallel group 1, with T1. Follows:** nothing.

**Files:**
- Create: `bin/vendor-site-fonts.sh`, `app/src/main/webapp/themes/site/fonts/*.woff2`, `.../fonts/licenses/<Family>-OFL.txt`, `.../fonts/font-faces.txt`
- Modify: `NOTICE.txt`, `app/src/test/java/.../ui/rendering/servlets/ThemeCspCoverageTest.java`
- Test: `ui/rendering/servlets/SiteFontsTest.java`

**Interfaces:**
- Produces: the font files under `themes/site/fonts/`, and `font-faces.txt`, the complete `@font-face` block the script generates (family, weight range, `font-display: swap`, `unicode-range` latin, `src: url("$url.site/themes/site/fonts/<file>") format("woff2")`), which Task 4 pastes into `site-custom.css`. Family names exactly as the cards' tokens spell them: `Inter`, `Source Serif 4`, `Source Sans 3`, `Cormorant Garamond`, `Jost`, `DM Serif Display`, `DM Sans`. Plex is not vendored: Task 4 copies `journal-custom.css`'s Plex `@font-face` blocks.

The implementer downloads (this plan downloads nothing). The script, in the style of phase 3's `bin/vendor-block-icons.sh`: takes the pinned npm package versions as arguments or a header table, fetches `https://registry.npmjs.org/<pkg>/-/<name>-<version>.tgz` with curl into a fresh empty temp directory, extracts, copies only the **latin-subset woff2** files, plus each package's OFL licence text into `fonts/licenses/`, fails when a listed file is missing, and writes `font-faces.txt`. Source packages (the Fontsource repackaging, each OFL-1.1): `@fontsource-variable/inter`, `@fontsource-variable/source-serif-4`, `@fontsource-variable/source-sans-3`, `@fontsource-variable/cormorant-garamond`, `@fontsource-variable/jost`, `@fontsource-variable/dm-sans` (variable `wght` axis, normal), and static `@fontsource/dm-serif-display` (400, normal). Italics: variable italic files for Source Serif 4, Source Sans 3 and Cormorant Garamond only; the rest synthesise oblique. Latin only: a non-Latin glyph falls back through each stack to the system face (an accepted limitation, noted in the docs task). Record the pinned versions in the script header and `NOTICE.txt` (family, copyright holder as in the licence file, OFL-1.1 notice, upstream URL).

- [ ] **Step 1: Failing test `SiteFontsTest`:** `everyFontFileHasALicenseAndANoticeEntry` (each `*.woff2` family maps to a file in `fonts/licenses/` containing "SIL OPEN FONT LICENSE", and `NOTICE.txt` names the family); `fontFacesTxtUrlsAllExist` (every `url(".../themes/site/fonts/x.woff2")` resolves to a file); `everyFontFaceIsSwapAndWoff2`; `theFontsStayUnderTheBudget` (total bytes of `fonts/*.woff2` at most 1,200,000, recorded in the script header: the budget is a cost to readers on every first visit, and the stylesheet only requests the pair a blog uses); `noFontFileIsOrphaned` (every file is referenced by `font-faces.txt`).
- [ ] **Step 2: Run, see FAIL** (directory absent): `mvn -pl app test -Dtest=SiteFontsTest`.
- [ ] **Step 3: Write and run `bin/vendor-site-fonts.sh`**; commit its output, licences and `NOTICE.txt`.
- [ ] **Step 4: Extend `ThemeCspCoverageTest`** (its `@font-face` rule checks `/webjars/` fonts on the classpath) with the same check for a `/themes/<id>/fonts/` font url: it must exist under `src/main/webapp`, and the theme must carry `font-src 'self'`. Its existing webjar case stays unchanged. Run `-Dtest='SiteFontsTest,ThemeCspCoverageTest'`: PASS.
- [ ] **Step 5: Commit** (`feat(themes): vendored OFL fonts for the site theme`).

---

### Task 4: The site stylesheet: palettes, type pairs, headers, the `--pb-*` mapping

**Parallel group 2, with T2. Follows:** T3 (for `font-faces.txt`); the class contract above stands in for T1.

**Files:**
- Create: `app/src/main/webapp/themes/site/site-custom.css`
- Test: `ui/rendering/servlets/SiteStylesheetTest.java`

**Interfaces:**
- Consumes: `font-faces.txt` (Task 3); the class contract and `--pb-*` mapping above.
- Produces: the classes and tokens in "The class contract". Task 5's templates emit exactly these class names.

The stylesheet is rendered through Velocity per blog like every theme stylesheet (no `$` or `#` of its own beyond the `$url.site` font urls). Contents, in order: the `@font-face` block (Plex copied from `journal-custom.css`, the rest from `font-faces.txt`); the eight palette classes `body.st.st-pal-<name>` setting the eight palette tokens **copied from the `<!-- tokens -->` comment of `docs/design/site/site-palettes.html`** and `color-scheme` (`light`, or `dark` for slate and ember); the six pair classes `st-tp-<name>` setting the four type tokens; the global tokens on `body.st` (type scale, `--s-space-1..8`, `--s-gap`, `--s-pad-x`, `--s-pad-section`, `--s-wrap`, `--s-measure`, `--s-radius`, `--s-img-radius`, hero tokens); `st-compact` (section padding 48px, gap 16px, line height 1.5) and `st-square` (both radii 0); `st-wide` widening `--s-wrap` and `--s-measure` the way `body.qj.qj-wide` does (read it and `PageWidthRenderingTest`); the `--pb-*` mapping on `body.st`; then the theme's own rules for the vocabulary list, from the cards: header inline/centred/minimal (cards `site-headers.html`: wordmark with optional `st-logo`, menu list, and the minimal header's "Menu" button opening a drawer), at 40rem and below every header collapses to the menu button and drawer; prose column at `--s-measure` with headings in `--s-font-head`; entry lists as stacked rows with the featured image on `--s-img-radius`; footer with business card, subscribe form, search and colophon in small muted type; visible focus rings; `.st-skip`. The menu toggle is CSS-only (a visually-hidden checkbox plus a label styled as the button; `input:focus-visible + label` shows focus), so no script and no CSP change. Borrow what is easy from the current sites' look (the résumé-calm prose and image-led stacks the two home cards show), nothing more.

- [ ] **Step 1: Failing tests `SiteStylesheetTest`** (read the stylesheet text, after rendering through the same Velocity path `BlockStylesThemeContractTest` uses to fetch a theme CSS):
  - `paletteTokensMatchTheApprovedCard`: parse the card's tokens comment (`../docs/design/site/site-palettes.html`, relative to `app/`) and assert each palette's eight values and each pair's four equal the stylesheet's (the drift guard between design and code).
  - `everyPaletteDeclaresAllEightTokensAndEveryPairAllFour`.
  - `darkPalettesDeclareColorSchemeDark`: slate and ember `color-scheme: dark`; the other six `light` (Review Focus 6).
  - `everyPaletteIsLegible`: WCAG ratios computed from the parsed hex values, at least 4.5 for ink on paper, ink on surface, ink on band, ink-soft on paper, accent on paper (links), accent-ink on accent. If an approved value fails, do not change it: stop and report the pair and ratio, because Jake approved those cards.
  - `bodyStSetsEveryBlockProperty`: `body.st` declares all 15 `--pb-*` names, each value references only `--s-*` tokens that every palette and pair class defines (this is the site theme's half of the phase 3 contract).
  - `lightDarkAlwaysFollowsAFallback` (same rule as `ContentAssetsRenderingTest`) and `noFreeFontOrColourFromTheMarkup`: every `font-family` names a token or a bundled family.
  - `compactAndSquareOverrideOnlyTheirTokens`; `wideRuleExists`.
  - `headerStylesAreAllStyled`: rules exist for `st-hd-inline`, `st-hd-centred`, `st-hd-minimal`, and the `st-menu-toggle:checked` drawer rule.
- [ ] **Step 2: Run, see FAIL:** `mvn -pl app test -Dtest=SiteStylesheetTest`.
- [ ] **Step 3: Write `site-custom.css`** to the contract.
- [ ] **Step 4: Run `SiteStylesheetTest` and `ThemeCspCoverageTest`:** PASS. Run `BlockStylesThemeContractTest` if phase 3 is on the base: its `site` row passes only after Task 5 adds `theme.xml`; note the expected state in the commit message.
- [ ] **Step 5: Commit** (`feat(themes): the site theme stylesheet, palettes, type pairs, header styles`).

---

### Task 5: The `site` theme templates (AC 1 render side, 2, 3)

**Parallel group 3, with T7. Follows:** T1 (wrapper members, settings) and T4 (class names, stylesheet).

**Files:**
- Create: `themes/site/theme.xml`, `weblog.vm`, `permalink.vm`, `searchresults.vm`, `page.vm`, `_day.vm`, `preview.vm`, `_header.vm`, `_footer.vm`, `site-preview.png`
- Modify: `ui/rendering/model/PageModel.java`
- Test: `ui/rendering/servlets/SiteThemeRenderingTest.java`, `ui/rendering/model/PageModelSiteLogoTest.java`

**Interfaces:**
- Consumes: `$model.weblog.siteClasses`, `$model.weblog.wideLayout`, `Weblog.siteLogoId` (T1); the class contract (T4); phase 1's macros (see Dependencies).
- Produces: `MediaFileWrapper PageModel.getSiteLogo(WeblogWrapper)` (null unless `WeblogOwnership.publicImage(weblogger, weblog.siteLogoId, weblog)` resolves at render time, so a deleted, privatised, foreign or non-image id gives null; never throws); theme id `site`, name "Site", `SharedThemeRules` offers it to every blog but the site space (no change to the rules: the site space's set is explicit and omits it, and every other blog is offered everything but `frontpage`).

Structure: each page template (`weblog`, `permalink`, `searchresults`, `page`) keeps its own `<head>` carrying journal's CSP literal byte for byte (policy with `font-src 'self'`), the title rule, `showSeoHead`, `showGalleryGridStyles`, `showGalleryAssets`, `showEmbedAssets`, `showAudienceAssets`, `showMapAssets`, `showContentAssets`, `showAnalyticsTrackingCode`, and `<link rel="stylesheet" href="$model.weblog.stylesheet">` (copy journal's head and keep the autodiscovery guard `#if(!$model.weblog.siteSpace)`). The body is `<body class="st $model.weblog.siteClasses...">`, then the skip link, then `#includeTemplate($model.weblog "_header")` and, at the end, `#includeTemplate($model.weblog "_footer")` (frontpage's `_header`/`_footer` are the precedent; `includeTemplate` is the macro at `weblog.vm:88`; both partials are `hidden`, `action="custom"` in `theme.xml`). `_header.vm`: the showSiteBar and showFollowControl macros first (no-ops in `SITE`), then `header.st-header`: a link to `$url.home` holding `img.st-logo` (only when `$model.getSiteLogo($model.weblog)` resolves; `alt=""`; the image is the media's `permalink`, with width and height when known) plus `span.st-name` with the blog name bare; then the menu toggle checkbox and label ("Menu"), then `nav.st-menu` containing the showWeblogCategoryLinksList macro and `<ul>` the showPageLinks macro (the same call order as journal; phase 1 makes both menu-aware, with no category list when a menu exists). `_footer.vm`: the search form (`#if(!$model.weblog.siteSpace)`, as journal's), the showSubscribeForm macro, the showBusinessCard macro (this is the "business card and contact links": the existing card carries phone and booking link), and last the showColophon macro. Heading rule: list pages `h1` is the blog name inside the header only on list pages and `p` on reading pages, as `ThemeChromeConsistencyTest` pins for the other themes; copy journal's. `_day.vm` and the pager, view blocks, strand parts, comments (`showComments`), after-entry (`showAfterEntry`), entry byline and excerpt follow journal's templates with `st-*` classes (journal is the model; `portfolio`'s list-in-runs is not copied). `preview.vm`: the shell with the same body classes (`st $model.weblog.siteClasses`) and the stylesheet, so the editor preview wears the blog's palette. `theme.xml` mirrors journal's (stylesheet `site-custom.css`; templates weblog, permalink, search, `_day`, `_page`, `_preview`, `_header`, `_footer`; `preview-image site-preview.png`). `site-preview.png` is a 1200x800 capture of the Chalk and Studio home from the dev server (or the approved home card), committed as a binary.

- [ ] **Step 1: Failing tests.**
  - `PageModelSiteLogoTest`: `aPublicImageOfThisBlogResolves`; `anotherBlogsPrivateDeletedOrNonImageIdGivesNull`; `noLogoGivesNull`.
  - `SiteThemeRenderingTest` (pattern of `PageWidthRenderingTest`: `RenderingTestSupport`, a weblog set to theme `site`): `everyPageTypeRendersInEveryHeaderStyleAndPalette` (AC 2: for each of 3 header styles x 8 palettes, render the front-door page, a `_page` static page, the posts list, a permalink, a category view and a search; each answers 200, has `st-hd-<style>` and `st-pal-<palette>` on the body, contains the menu exactly once, and leaks no Velocity literal: no `$` followed by a letter or `{`, no `#` followed by a lowercase word and `(`, outside `<script>` and `<style>`; reuse the helper in `ThemeReferenceLeakTest`); `aLogoThatIsNotUsableRendersTheWordmark` (AC 3: another blog's media id, a private-directory image, a deleted id and a PDF each give no `st-logo` image and still show `st-name`; a public image of this blog gives `img.st-logo` with `alt=""`); `aStoredUnknownValueRendersTheDefaultLook` (columns set directly to `"neon"` and `""`: `st-pal-chalk st-tp-system st-hd-inline`, status 200); `theWordmarkAndTitleEscapeTheBlogNameOnce` (a name `A & <b>x</b>`: `A &amp; &lt;b&gt;` once, never `&amp;amp;`, in `st-name`, `<title>` and the colophon); `withNoMenuTheNavIsCategoriesAndPages` and `withMenuRowsTheHeaderShowsExactlyTheMenu` (relies on phase 1's menu rows API: `WeblogMenuManager.replaceMenu`); `bodyCarriesWideClassOnlyForAWideBlog`; `siteModeRendersNoPlatformPiecesAndTheMainAddressStillDoes` (a custom-domain blog: no site bar, follow, sign-in; same blog without a domain: the pieces present); `previewShellCarriesTheSiteClasses`; `savingASiteSettingChangesTheNextRenderOfACachedPage` (through `WeblogPageCache`, change the palette via `saveWeblog`, second render has the new class); `everyPageTemplateCallsTheColophon` is `ThemeColophonTest`'s (Task 6).
- [ ] **Step 2: Run, confirm FAIL:** `mvn -pl app test -Dtest='PageModelSiteLogoTest,SiteThemeRenderingTest'`.
- [ ] **Step 3: Implement** `PageModel.getSiteLogo`, then the theme directory. After each template grep `app/src/main/webapp/themes/site` for `$model.weblog.` members that exist (Velocity leniency).
- [ ] **Step 4: Run** the Step 2 classes plus `ThemeCspCoverageTest`, `ThemeColophonTest`, `ContentAssetsRenderingTest`, `ThemeReferenceLeakTest`, phase 1's platform-piece sweep test and phase 3's `BlockStylesThemeContractTest`: PASS (the last two cover the new theme directory).
- [ ] **Step 5: Commit** (`feat(themes): the site theme: header styles, logo or wordmark, menu, footer card`).

---

### Task 6: The site theme joins the matrices; theme switching keeps the settings

**Parallel group 4. Follows:** T5.

**Files (tests only):** modify `ThemeReferenceLeakTest` (`CONTENT_THEMES`), `ThemeChromeConsistencyTest` (`ARTICLE_THEMES`), `PageWidthRenderingTest` (`PREFIX` map: `site` to `st`, and its `@ValueSource` lists), `ThemeColophonRenderingTest` (both theme lists), `ThemeColophonTest` (`NOT_A_PAGE` gains `_header`, `_footer`), `ContentAssetsRenderingTest` (a `site` case beside portfolio/travel), `ThemeManagerImplTest` (the `containsAll` list), `ThemeMatrixIT` (a `site` row, in the existing journal/portfolio/travel list). Create `ui/controllers/SiteThemeSwitchTest.java`.

**Interfaces:** consumes Task 5's theme; produces nothing.

- [ ] **Step 1: Failing tests** (each existing test, with `site` added, fails until the template or stylesheet satisfies it; run them first and record which fail and why before touching templates):
  - `SiteThemeSwitchTest`: `settingsSurviveASwitchAwayAndBack` (set non-default values, switch to `journal` through `SharedThemeRules.switchTo`, assert the six columns unchanged, switch back, rendered classes equal the originals); `otherThemesIgnoreSiteSettings` (a journal page carries no `st-` class and no `themes/site` link); `switchingBumpsLastModified`; `siteIsOfferedToOrdinaryBlogsButNotTheSiteSpace` (`SharedThemeRules.offered` true for a normal weblog, false for `isSiteSpace()`, and `offeredThemes` lists `site`); `theSiteThemeIsNotTheDefaultForNewBlogs` (a created blog still starts on `journal`).
- [ ] **Step 2: Run** `mvn -pl app test -Dtest='SiteThemeSwitchTest,ThemeReferenceLeakTest,ThemeChromeConsistencyTest,PageWidthRenderingTest,ThemeColophonRenderingTest,ThemeColophonTest,ContentAssetsRenderingTest,ThemeManagerImplTest'`; fix any template or stylesheet gap the matrix reveals in `themes/site/**` (the one case where this task edits Task 5's files; Task 5 is merged first).
- [ ] **Step 3: Run `ThemeMatrixIT`** with `flock /tmp/claude-1000/pressroom-build.lock timeout 2400 mvn verify -Pit -Dit.test=ThemeMatrixIT` at both context paths (`-Dit.context.path=pressroom`): PASS.
- [ ] **Step 4: Commit** (`test(sites): the site theme joins every theme matrix; settings survive a theme switch`).

---

### Task 7: The "Site look" section of the settings screen (AC 5, UI half)

**Parallel group 3, with T5. Follows:** T2 (generated `schema.d.ts` types, API behaviour). Also after T1 for bundle files.

**Files:**
- Create: `app/frontend/src/admin/screens/SiteLook.tsx`, `app/frontend/src/admin/screens/siteLookLabels.ts`
- Modify: `app/frontend/src/admin/screens/WeblogSettings.tsx` (`Values`, `valuesOf`, `buildPatch`, `CLEARABLE`, `SECTIONS`, the form body), the eight message bundles (labels and help)
- Test: `SiteLook.test.tsx`, `WeblogSettings.test.tsx` (extend, find it beside the screen or under `__tests__`), `siteLookLabels.test.ts`, a Java `SiteLookMessageKeysTest` for the bundles

**Interfaces:**
- Consumes: `WeblogView`/`WeblogPatch` fields from `schema.d.ts` (T2): `sitePalette`, `siteTypePair`, `siteHeader`, `siteDensity`, `siteImages`, `siteLogo`.
- Produces: `<SiteLook values onChange saved handle theme />`, a section headed "Site look" (id `settings-sitelook`, added to `SECTIONS` so the rail index lists it). Five labelled `<select>`s (quiet, no swatch art: the admin keeps weight, not size) and the logo row: current logo thumbnail (from the saved view), a "Choose image" button opening the existing `MediaChooser` with `imagesOnly`, and a "Remove" button. A help line says the look applies when the blog's theme is Site and is kept otherwise, and (when `saved.theme !== 'site'`) links to the Theme screen. Labels live in `siteLookLabels.ts` as `Record<Palette, string>` etc. keyed on the generated union types, so a value added to a Java enum fails `tsc` until it is labelled; the strings are bundle keys (`weblogSettings.site.palette.chalk`, ...).

- [ ] **Step 1: Failing tests.**
  - `SiteLook.test.tsx`: `rendersAChoiceForEveryListedValue` (options equal the union's values, in order); `changingASelectCallsOnChangeWithThatField`; `choosingAnImageSetsTheLogoId`; `removeClearsTheLogo`; `showsTheNotOnSiteThemeNoteOnlyWhenTheThemeIsNotSite`.
  - `WeblogSettings.test.tsx`: `buildPatchSendsOnlyChangedSiteFields`; `aClearedLogoGoesInClearNotAsABlank`; `unchangedSiteFieldsSendNothing`; `aServerErrorOnSitePaletteShowsOnThatField` (the screen's `field(...)` rendering of a 400 on `sitePalette`).
  - `siteLookLabels.test.ts`: `everyValueHasALabelKeyInTheBundle` (loads the English bundle text the way sibling tests do).
  - `SiteLookMessageKeysTest` (Java): every enum name of `SiteSettings` has `weblogSettings.site.<list>.<lower-case name>` in all eight bundles. List the composed keys whole in a header comment of the bundle file, as `MessageKeyTest` requires for run-time-built keys.
- [ ] **Step 2: Run, see FAIL** (single-file vitest each; Java class with `-Dtest=SiteLookMessageKeysTest`).
- [ ] **Step 3: Implement.** `PLAIN_TEXT` gains the five list fields; the logo joins `CLEARABLE`.
- [ ] **Step 4: Run** the vitest files, `tsc`/eslint through the lock-guarded build (`flock ... mvn -pl app -DskipTests generate-resources` then the frontend test command), `MessageKeyTest`, `SiteLookMessageKeysTest`: PASS. If the browser IT for the settings screen pins section order, update it in this task and run it under the lock (`docs/dev/browser-its.md`).
- [ ] **Step 5: Commit** (`feat(sites): Site look section on the settings screen`).

---

### Task 8: Docs, traceability and the full gates

**Parallel group 5. Follows:** T6 and T7.

**Files:** modify `docs/dev/themes-and-templates.md`, `docs/dev/api.md`, `docs/dev/admin-ui.md`, `docs/api/README.md`, `app/src/main/java/.../restapi/mcp/McpInstructions.java` only if budget allows, `docs/dev/README.md` index line if it lists theme facts. Test: none new (the docs tests that exist run).

- [ ] **Step 1: `themes-and-templates.md`:** add the `site` theme to "Theme System" (fifth shared theme, `st-*` vocabulary, light and dark palettes, bundled fonts and `font-src 'self'`, the vendoring script, the font budget, the Latin-only limitation) and a short section "The site theme": the six settings and their lists, the body-class mechanism and why (one shared stylesheet, no author CSS), the `--s-*` tokens and the `--pb-*` mapping, the CSS-only menu toggle, the partials `_header`/`_footer`, the logo rule (resolved at render, wordmark on any failure), the palette-vs-card drift test, "settings kept but ignored on other themes", not the new-blog default, not offered to the site space. Correct "four shared themes" wording where it counts them.
- [ ] **Step 2: `api.md`, `docs/api/README.md`, `admin-ui.md`:** the six fields on the settings PATCH (values, `clear:["siteLogo"]`, 400s on the field), the MCP `weblogs` update arguments, the Site look section and the label-union trick.
- [ ] **Step 3: Traceability.** Each acceptance criterion row of the map above names a test that exists and passes; list any drift in the task commit message.
- [ ] **Step 4: Full gates:** `flock /tmp/claude-1000/pressroom-build.lock timeout 2400 mvn clean install` (JaCoCo floors, PMD, CPD, SpotBugs, javac lint, vitest, eslint); then `flock ... mvn verify -Pit` (the browser suite, both context paths). A failing diff-coverage run on a mechanical sweep is expected and accepted (CLAUDE.md), never fixed with assertion-free tests.
- [ ] **Step 5: Commit docs** (`docs: the site theme and its settings`). The dispatcher merges; no agent pushes.

---

## Self-Review Notes

- **Spec coverage.** Theme (header styles, `page`, `weblog`, posts list, entry page, `_page`, footer with business card, contact links via the card, colophon): T4, T5. Palette, typeface pair, header style, logo, density, image treatment: T1 to T7. Closed lists, validation on every save, unknown renders default, saving bumps `lastModified`, kept across theme change, ignored by other themes, same permission: T1, T2, T5, T6. API body, MCP, settings screen: T2, T7. Fonts self-hosted: T3. Criteria 1, 2, 3, 5 each name a test; criterion 4 and the base block styles are phase 3's, with this theme's half (`--pb-*` on `body.st`) in T4. Not covered by design: auto-switching existing custom-domain blogs to `site`, a new-blog default of `site`, offering `site` to the site space.
- **Type consistency.** Bean `siteLogo` / entity `siteLogoId` / API `siteLogo`; the five lists keep one name through enum, column, bean, API and class (`sitePalette`, `siteTypePair`, `siteHeader`, `siteDensity`, `siteImages`); `getSiteClasses()` is the only class producer.
- **Proportion.** The plan carries signatures, class and token contracts, test names and assertions; CSS, templates and Java bodies are left to the implementers.
