# Per-site favicon Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A blog may name a favicon (a public image of its own media); every theme head uses it when usable and today's platform tag otherwise.

**Architecture:** Exact copy of the site-logo path: `Weblog.faviconId` column, a `WeblogSettingsRules` check through `WeblogOwnership.publicImage` (unchanged stored id not re-judged), API field plus clear list plus MCP, a MediaChooser control on the Site look screen, and a render-time `PageModel.getFavicon(WeblogWrapper)` re-check. One head macro replaces the 19 hard-coded `<link>` tags.

**Tech Stack:** Java 25, Spring Boot, EclipseLink (`Weblog.orm.xml`), Velocity themes, React admin (`SiteLook.tsx`), PostgreSQL migrations.

**Spec:** `docs/superpowers/specs/2026-11-28-sites-from-pages-design.md`, "Site favicon (added 2026-11-28)" and "Decisions after the build" item 10.

## Global Constraints

- Migration is **V063__weblog_favicon.sql** (idempotent: `ADD COLUMN IF NOT EXISTS`). V058-V062 are taken (V061/V062 by phase 4), phase 5 reserves V064. **Re-check `ls bin/db/migrations` at task start** and take the next free number if V063 is gone.
- Validation is `WeblogOwnership.publicImage`: foreign, private, missing or non-image ids are refused 400 on the field without revealing existence; re-checked at render.
- An unset or unusable favicon renders byte-identical to today: `<link href="$url.absoluteSite/favicon.svg" rel="icon" type="image/svg+xml" />`. A raster favicon declares its content type; SVG keeps `image/svg+xml`.
- On a custom domain a usable blog favicon is served from the blog's own address (the media permalink on that domain), never the platform's.
- Saving bumps `weblog.lastModified` (rendered pages expire only through it).
- CLAUDE.md applies to every task: TDD (watch each test fail for the right reason), gates (JaCoCo, PMD, CPD, SpotBugs, `-Xlint:all`), i18n ratchets (`MessageKeyTest` etc. against `Set.of()`), MCP/API parity incl. `FormBodyParityTest`, `McpInstructions` is at 2,999/3,000 chars so field text goes in `@Schema` descriptions only, Velocity hazards (no bare `#macro` names in comments, grep themes when removing members), no context-path assumptions.
- Heavy builds only as `flock /tmp/claude-1000/pressroom-build.lock timeout 2400 mvn -pl app test -Dtest=...`. Commit locally per task; **no agent pushes**.

## Review Focus

- Favicon id deleted, made private, or moved to another blog after save: head falls back to the platform tag, page still renders (test in Task 4).
- Stored favicon id re-saved unchanged after the file became private: save not refused (the logo rule; Task 1).
- Non-image media id (a PDF): refused on save, ignored at render (Tasks 1, 4).
- Raster (PNG) favicon: `type="image/png"` emitted, never `image/svg+xml` (Task 4).
- Another theme selected: favicon still applies (it is not a `site`-theme-only setting; Task 4).

## File Structure

- Model: `Weblog.java`, `Weblog.orm.xml`, `WeblogConfigBean.java`, `WeblogSettingsRules.java`, `V063` migration.
- API/MCP: `AdminDtos.java`, `ProblemCode.java`, `RuleProblems.java`, `ApplicationResources*.properties`, `openapi.json`, docs.
- UI: `frontend/src/admin/screens/SiteLook.tsx` (beside the logo).
- Render: `PageModel.java`, a `showFavicon` macro beside the shared head macros, the 19 head templates, `SitePlatformPiecesSweepTest`.

## Parallelism

Task 1 first (everything depends on its names). Then **Tasks 2, 3 and 4 run in parallel in worktrees**, each pinned to the commit of Task 1 and verified per `docs/dev/build-and-ci.md` "Parallel agents in worktrees" (overlap check). Their files are disjoint. The build lock serialises the maven runs.

---

### Task 1: Model, migration and rules

**Files:**
- Create: `bin/db/migrations/V063__weblog_favicon.sql`
- Modify: `pojos/Weblog.java` (field, accessors, `setData` copy beside `siteLogoId`, ~l.76/341/593), `Weblog.orm.xml` (basic `faviconId`, beside `siteLogoId` l.122), `WeblogConfigBean.java` (`favicon` property, copy in/out beside `siteLogo`, trimToNull on write), `WeblogSettingsRules.java` (`checkFavicon`, `Reason.FAVICON`)
- Test: `WeblogSiteSettingsOrmTest` (extend), `WeblogSettingsRulesSiteTest` (extend), `WeblogConfigBeanSiteTest` (extend)

**Interfaces:**
- Produces: `String Weblog.getFaviconId()/setFaviconId(String)`; `String WeblogConfigBean.getFavicon()/setFavicon(String)`; `WeblogSettingsRules.Reason.FAVICON`, violation field `"favicon"`, message key `weblogSettings.error.favicon`.

- [ ] **Step 1: Failing tests.** `faviconIdRoundTripsThroughTheOrm`; `aFaviconThatIsAPublicImageOfThisBlogIsAccepted`; `aForeignPrivateMissingOrNonImageFaviconIsRefusedOnTheFaviconField` (four cases, one message, no existence leak); `anUnchangedStoredFaviconIsNotRejudged` (stored id now private, same id resubmitted: no violation); `aBlankFaviconClearsIt`; `beanCopiesFaviconBothWays`.
- [ ] **Step 2: Run, confirm they fail** (compile errors first, then assertion failures once stubs exist).
- [ ] **Step 3: Implement** the column, mapping, bean property and `checkFavicon(WeblogConfigBean, Context, List<Violation>)` as a copy of `checkSiteLogo` (l.192) using `WeblogOwnership.publicImage`. Add `weblogSettings.error.favicon=Choose an image from this blog's public media, or none.` to the base bundle and every locale file the logo key is in (copy the logo's translation approach).
- [ ] **Step 4: Run** the three classes plus `MessageKeyTest`, `MessagePlaceholderContractTest`, and the migration/DB harness test; PASS.
- [ ] **Step 5: Commit** `feat(favicon): weblog.faviconId, migration V063 and the settings rule`.

### Task 2: API and MCP (parallel with 3, 4)

**Files:**
- Modify: `AdminDtos.java` (`WeblogSettingsPatch`/`WeblogDetail` record `favicon` component beside `siteLogo` ~l.306/458/527/615; add `"favicon"` to the clear list at l.479 and to the description of the clearable fields at l.462), `ProblemCode.java` (`FAVICON_INVALID("favicon.invalid", INVALID_REQUEST, 0)`), `RuleProblems.java` (`case FAVICON -> ProblemCode.FAVICON_INVALID`), bundle `api.problem.favicon.invalid=favicon must be the id of a public image of this blog.` (all locales), `frontend/src/admin/api/openapi.json`, `docs/dev/api.md` (~l.775-783), `docs/api/README.md` beside `siteLogo`
- Test: `WeblogSettingsApiSiteLookTest`, `McpSiteLookTest`, `ProblemCodeCatalogTest`, `RuleProblemsTest`, `EditableFieldManifest`, `FormBodyParityTest`, `WeblogsApiTest` (extend each)

**Interfaces:**
- Consumes: Task 1 `WeblogConfigBean.setFavicon`, `Reason.FAVICON`.
- Produces: API/MCP field `favicon` (media id string; `clear: ["favicon"]`).

- [ ] **Step 1: Failing tests.** `patchSetsFaviconAndGetReturnsIt`; `aForeignOrPrivateOrNonImageFaviconIs400FaviconInvalidOnTheField`; `clearFaviconRemovesIt`; `savingAFaviconBumpsLastModified`; `mcpUpdateSettingsAcceptsAndReturnsFavicon`; `mcpToolSchemaDescribesFavicon` (description lives in `@Schema`); `EditableFieldManifest` lists `favicon`; parity tests green; `McpInstructions` length test still `<= 3000`.
- [ ] **Step 2: Run, confirm they fail.**
- [ ] **Step 3: Implement** the DTO component, mapping to the bean (`setIfPresent(patch.favicon(), bean::setFavicon)`), clear handling, problem code and doc text. Do not touch `McpInstructions`.
- [ ] **Step 4: Run** the listed classes plus `ProblemCodeCatalogTest` and the OpenAPI drift test; PASS.
- [ ] **Step 5: Commit** `feat(favicon): API and MCP field, favicon.invalid`.

### Task 3: Settings screen (parallel with 2, 4)

**Files:**
- Modify: `frontend/src/admin/screens/SiteLook.tsx` (a favicon block directly beneath the logo block, l.41-95: same `useMediaFile`, `MediaChooser` restricted to images, Clear button, `feedback('favicon')`; the field joins the screen's values type and save payload), `WeblogSettings.tsx` only if it lists `siteLogo` for a reason (check l. with `grep siteLogo`), bundle labels for the control (all locales), `docs/dev/admin-ui.md`
- Test: `SiteLook.test.tsx` (extend the existing logo tests), `SiteLookMessageKeysTest`

**Interfaces:**
- Consumes: API field `favicon` (Task 2 shape; mock it in the Vitest fixture, the screen is built against the OpenAPI type once Task 2 merges).

- [ ] **Step 1: Failing Vitest tests.** `showsTheChosenFaviconPreview`; `chooseFaviconSetsValueFromTheMediaChooser`; `clearFaviconSendsEmptyString` (mirrors the logo clear); `faviconFieldErrorRendersUnderTheControl`; `chooserOffersImagesOnly`.
- [ ] **Step 2: Run `npx vitest run SiteLook` alone, confirm failures.**
- [ ] **Step 3: Implement** by copying the logo block; keep `Routes` CSS markers untouched; weight-not-size, caps-label header style as the logo's.
- [ ] **Step 4: Run** Vitest for the file and `SiteLookMessageKeysTest`; PASS. Rebuild-and-IT is left to the final sweep.
- [ ] **Step 5: Commit** `feat(favicon): favicon picker on the Site look screen`.

### Task 4: Render path, every head, sweep (parallel with 2, 3)

**Files:**
- Modify: `PageModel.java` (`public MediaFileWrapper getFavicon(WeblogWrapper faviconWeblog)`, next to `getSiteLogo`, same `publicImage` check, null on failure), the shared macro file that holds the head macros (add `#macro(showFavicon $weblog)`), and the 19 head templates (replace the hard-coded `<link ... favicon.svg ...>`): `themes/{journal,portfolio,travel,site}/{weblog,page,permalink,searchresults}.vm`, `themes/frontpage/_header.vm`, `WEB-INF/velocity/templates/weblog/{page,discovery,site-search}.vm`. Where `discovery.vm`/`site-search.vm` have no blog in scope, they keep the literal platform tag and the plan notes it in the sweep reason.
- Test: new `FaviconHeadRenderingTest`; `SitePlatformPiecesSweepTest`; `ThemePolishTest` (unchanged, must stay green)

**Interfaces:**
- Consumes: Task 1 `Weblog.getFaviconId`.
- Produces: `#showFavicon($model.weblog)` emitting `<link href="<permalink>" rel="icon" type="<contentType>" />` when usable, else the exact platform tag.

- [ ] **Step 1: Characterisation test first (passes against old code; say so in its javadoc):** `unsetFaviconRendersTheTodayTagOnEveryHead` renders each of the 19 heads for a blog with no favicon and asserts the exact string `<link href="…/favicon.svg" rel="icon" type="image/svg+xml" />` appears once. Commit it green before changing templates.
- [ ] **Step 2: Failing tests.** `aPublicSvgFaviconUsesTheBlogImageWithSvgType`; `aPublicPngFaviconDeclaresImagePng`; `aDeletedPrivateForeignOrNonImageFaviconFallsBackToThePlatformTag` (four cases, page renders 200); `faviconAppliesUnderEveryTheme`; `onACustomDomainTheFaviconIsServedFromTheBlogsOwnAddress` (href starts with the custom host, no platform host); `getFaviconReturnsNullWhenLookupFails`; `faviconChangeBumpsLastModifiedSoCachedPageUpdates` (use the cache test fixture pattern in `docs/dev/themes-and-templates.md`).
- [ ] **Step 3: Run, confirm the new tests fail and the characterisation test passes.**
- [ ] **Step 4: Implement** `getFavicon`, the macro and the 19 replacements. Check how the media permalink is built on a custom domain (`urlStrategy`); if it points at the platform host, use the blog's own absolute media URL there. The macro must emit the blog's contentType (`MediaFile.getContentType`), escaped with `$utils.escapeHTML`. Zero-argument-macro and comment hazards: no bare `#showFavicon` in comments.
- [ ] **Step 5: Sweep.** In `SitePlatformPiecesSweepTest.allowed()` change the favicon reason (l.102-111) to cover only the fallback, e.g. "favicon fallback `$url.absoluteSite/favicon.svg` when the blog names none (SA favicon spec)", and delete the comment claiming "per-site favicon is an open item". Add a probe/assertion that on a custom domain with a usable favicon no platform favicon URL appears. Grep `app/src/main/webapp/themes` and `WEB-INF/velocity` for any remaining literal `favicon.svg` outside the macro and the two platform-only templates. Update `docs/dev/themes-and-templates.md`.
- [ ] **Step 6: Run** `FaviconHeadRenderingTest`, `SitePlatformPiecesSweepTest`, `ThemePolishTest`, `PageRoutingTest`, `ThemeReferenceLeakTest`, `SiteChromeEmptyBlogTest`; PASS.
- [ ] **Step 7: Commit** `feat(favicon): every theme head uses the blog favicon when usable`.

### Final (top-level session, after the three merge)

- [ ] Full `mvn -pl app test` once under the lock (gates, diff coverage); `mvn verify -Pit` at both context paths for the Site look screen; Decision Log: the favicon binds no other repository, so no SA entry is expected (re-check). File the field report.
