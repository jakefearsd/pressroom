# Sites Phase 4: Documents Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Phase 4 starts from a master that already holds phases 1 and 3** (it does: `BlockMarkup`, `PublicMedia`, `BlockLinks`, `ImageMarkup`, `showBlockStyles`, `block-schemas.json`, `BlockClassContractTest`). Phase 2 (site theme) runs elsewhere and touches themes and weblog settings, not media; the only shared files are the eight message bundles, `openapi` snapshot, `docs/releases/*.md` and `schema.d.ts` (see "Merge notes").

**Goal:** A `[file id= title=]` download card (type icon, title, type label, size, PDF first-page thumbnail), a bounded background PDF preview renderer with a Maintenance backfill, a media chooser that inserts `[file]`, upload defaults of 25 MB per file and 1 GB per blog, and MCP `media import` for any allowed type.

**Architecture:** `[file]` is one more block handler built only through `BlockMarkup`, `PublicMedia` and `BlockIcons`, so it inherits phase 3's escaping, privacy and `ShortcodeReads` rules. A PDF's preview is a derived sibling file `<mediaId>_pv` (JPEG) beside `_sm` and the ladder, so it needs no column and no migration, follows the same "row and disk describe the same bytes" cleanup rules, and is served by `MediaResourceServlet` as `?pv=true`. `PdfPreviewRenderer` (pure, bounded, PDFBox with temp-file-only memory) is driven by `PdfPreviewWorker` (one daemon thread, bounded queue, 20 s watchdog), started after the upload row commits; a finished preview moves `weblog.lastModified`, which is what expires the kept entry HTML that shows the card.

**Tech Stack:** Java 25, Spring Boot 4.2, JPA/EclipseLink, Velocity, Apache PDFBox 3.0.5 (`org.apache.pdfbox:pdfbox`), React/TypeScript (Vitest), JUnit + Mockito + Testcontainers.

**Spec:** `docs/superpowers/specs/2026-11-28-sites-from-pages-design.md`, "Phase 4: documents" (including "Limits (my call)") and "Acceptance criteria / Phase 4" (criteria 1 to 5).

## Global Constraints

- Repo rules in `/home/jakefear/source/pressroom/CLAUDE.md` bind every task: TDD (see each test fail for the expected reason; a characterisation test says so in its javadoc), master only, **no agent pushes** (a dispatched agent may commit locally at the end of its task; the dispatcher never commits unless told). Hazards checked before "done": Velocity leniency (grep `app/src/main/webapp/themes` and `WEB-INF/velocity` after any member change), bare macro names in comments, undeclared JSP prefixes, named `@RequestParam`s, SLF4J Throwable last.
- Read first: `docs/dev/media.md` (whole, 9 KB), `docs/dev/content-features.md` "Shortcodes" (the "Page blocks" bullets), `docs/dev/admin-ui.md` "Block forms", `docs/dev/api.md` "MCP endpoint" and media, `docs/dev/quality-gates.md`.
- Gates: JaCoCo LINE 0.9720 / BRANCH 0.9260 plus the rendering (L 0.90 / B 0.82) and security-boundary (L 0.96 / B 0.90) package rules; diff coverage ~90%; PMD 7.29.0, CPD @110 tokens, SpotBugs 4.10.5 with find-sec-bugs 1.14.0, all zero. **PDFBox code must pass them: findings get fixes, never exclusions** (a one-off is suppressed at the site with a reason, as `RemoteImageFetcher` does); `-Xlint:all` with `failOnWarning`; i18n ratchets (`MessageKeyTest`, `MessagePlaceholderContractTest`, `MessageFormatRegressionTest`) assert `Set.of()`, new keys go into all eight bundles; vitest floors lines 90 / branches 80; eslint `--max-warnings=0`.
- Builds: heavy runs are `flock /tmp/claude-1000/pressroom-build.lock timeout 2400 mvn -pl app test ...` (also `mvn verify`, the whole suite, the frontend bundle). Single-class `mvn -pl app test -Dtest=X` and single-file vitest (`cd app/frontend && PATH=$PWD/node:$PATH node/node node_modules/vitest/vitest.mjs run <file>`) need no lock. Never two `mvn -pl app test` in one tree; never run npm by hand.
- **The row and the disk describe the same bytes** (`media.md`): every file this phase writes (`_pv`) is deleted wherever the original's derived files are (`deleteDerivedFilesQuietly`: replace content, delete), and never written from bytes the row no longer describes.
- **Bounded decoding**: `ImageDecoding.MAX_PIXELS` (64,000,000) is the one pixel bound; the PDF renderer reuses it (Task 1 makes its check callable), never a second constant.
- **Serving rules unchanged** (`MediaResponseHeaders`): PDF is inline, every other document an `attachment` under `sandbox`. The preview is served as `image/jpeg` through the same `apply`. Private directories answer 404 on the base path for `?pv=true` as for `?t=true`.
- **`[file]` follows phase 3's conventions**: markup only through `BlockMarkup.tag/link/esc` (class tokens `[a-z0-9-]+`; author-derived suffixes through `BlockMarkup.choice`); elements only from `div span p h2 h3 ul ol li a img picture source figure figcaption` plus `class`/`href`/`src`/`alt`/`width`/`height` as `ImageMarkup` already emits them; **the sanitizer is not widened**; media only through `PublicMedia.resolve(weblogger, weblog, id, false, reads)` (private or foreign: renders nothing, read reported); output through `BlockMarkup.finish`; styled in the showBlockStyles macro (`weblog.vm`, shared by every theme) using only the `--pb-*` properties; one `ShortcodeCard` with `.withSchema()`, an entry in `block-schemas.json` and its TS mirror `blockSchemas.ts`, a case in `block-forms.json`.
- Malformed means text left as written (handler returns null): `[file]` with a blank `id` attribute. An unresolvable id is not malformed: it renders `""`, as `[image]` does.
- No code may assume a context path. Generated URLs come from the weblog's `URLStrategy`, never the request.
- Migrations: **none in this phase** (the preview is a file, not a column). Phase 2 holds V060; if a task finds it needs a column after all, `ls bin/db/migrations | tail`, take the next free number (V061 or later), idempotent, and re-check at task start.
- Worktrees: parallel tasks run in `.claude/worktrees/` with the base pinned and verified first (`docs/dev/build-and-ci.md`, "Parallel agents in worktrees": rev-parse plus the `comm -12` overlap check). "After Tn" means the base contains Tn. Phase 4 has no SA decision entry: nothing here binds another repository (media import only widens, the response shape is unchanged).
- Dependency: add to `app/pom.xml` `org.apache.pdfbox:pdfbox:3.0.5` (it brings `pdfbox-io`, `fontbox`, `pdfbox-io`; exact set per `mvn dependency:tree`). The Java 25 pin (`docs/dev/architecture.md`: enforcer `[25,26)`, `<release>25`, PMD `targetJdk`, three workflows, two `temurin` images) is unaffected: PDFBox 3.0.x targets Java 8+, so no pin moves. Check at task start: (1) 3.0.5 is on Maven Central and not superseded by a security advisory (if a later 3.0.x exists, use the newest 3.0.x, never 2.x or 4.x); (2) PDFBox logs through `commons-logging`, which this build bridges to SLF4J (`jcl-over-slf4j`, `app/pom.xml` near line 322): confirm no second logging binding appears (`dependency:tree`, and the enforcer's banned/convergence rules); (3) `NOTICE.txt` gets the Apache-2.0 entry; (4) PDFBox scans system fonts and writes a `.pdfbox.cache` under the home directory unless told otherwise: set `-Dpdfbox.fontcache=<java.io.tmpdir>` (or the equivalent) in the renderer's static init and in `bin/` dev/prod launch only if the renderer cannot avoid it, and pin it in a test; `java.awt.headless=true` is already the production setting (confirm in `Dockerfile`).

## Review Focus

Inputs the spec implies and no acceptance criterion names; each has a pinning test in the owning task.

1. **A PDF replaced or deleted while its preview renders.** The worker must not write a preview from bytes the row no longer holds, and a deleted file leaves no `_pv`. Task 3 `staleRenderIsDiscardedWhenContentHashChanged`, `deletedFileLeavesNoPreview`; Task 2 `deleteAndReplaceRemoveThePreviewSibling`.
2. **A finished preview never reaches an already-rendered page.** The card was cached without a thumbnail; the worker must move `weblog.lastModified` or the page shows the type icon until something else does. Task 3 `finishedPreviewMovesLastModified`; Task 4 `cardShowsPreviewOnceItExists` (render, add preview, bump stamp, render again).
3. **A hostile or odd file name and title** in the card (`<script>`, quotes, `&`, non-ASCII, empty name, a name with no extension, a very long one): escaped exactly once, falls back to a readable title. Task 4 `titleAndNameAreEscapedOnce`, `titleFallsBackToFileNameAsWords`, `extensionlessAndEmptyNames`.
4. **A file whose stored content type is wrong or missing** (`octet-stream`, null, upper case, `application/pdf; charset=x`): the kind comes from the type, then the extension, and an unknown one is "other", never an error. Task 4 `kindFromTypeThenExtension`.
5. **Queue overflow and shutdown**: a burst of uploads beyond the queue neither blocks the upload nor loses the PDF permanently (backfill recovers it, the WARN says so), and the worker stops with the application. Task 3 `fullQueueRefusesWithAWarnAndNeverBlocks`, `shutdownStopsTheWorker`.
6. **A document import by URL whose body is an HTML page or an executable** (a 200 with `text/html`, or a `.exe` name): refused by the same allowed/forbidden extension rules uploads use, never stored because the type was widened. Task 7 `importRefusesAForbiddenExtension`, `importOfHtmlStoresAsAttachmentOnlyWhenAllowed`.

## File Structure

- **Create (Java), `business/`:** `PdfPreviewRenderer.java` (pure render, bounded), `PdfPreviewWorker.java` (queue, watchdog, commit-then-render), `PreviewFiles.java` (the `_pv` naming and presence rule, one place).
- **Create (Java), `business/shortcodes/`:** `FileShortcode.java`, `DocumentKind.java` (enum: kind from content type and extension, label key, icon name, class token).
- **Create (Java), `business/fetch/`:** `FetchedDocument.java`.
- **Create (frontend):** `app/frontend/src/admin/editor/mediaInsert.ts` (the one place a chosen file becomes insert text).
- **Modify (Java):** `business/jpa/JPAMediaFileManagerImpl.java` (submit after commit, `_pv` cleanup, backfill), `business/MediaFileManager.java`, `business/MaintenanceService.java`, `business/ImageDecoding.java` (`check` made public, nothing else), `business/URLStrategy.java` and its impls (`getMediaFilePreviewURL`), `pojos/wrapper/MediaFileWrapper.java` (`getPreviewURL()`, `isPreviewAvailable()`), `ui/rendering/util/WeblogMediaResourceRequest.java` (`pv`), `ui/rendering/servlets/MediaResourceServlet.java`, `business/shortcodes/BlockShortcodes.java`, `business/fetch/RemoteImageFetcher.java`, `ui/restapi/MediaImports.java`, `ui/restapi/v1/MediaApi.java`, `ui/restapi/dto/MediaDtos.java`, `ui/restapi/mcp/McpToolCatalog.java`.
- **Modify (resources/webapp):** `business/shortcodes/block-schemas.json`, `WEB-INF/velocity/weblog.vm` (the showBlockStyles macro and its markup comment), `runtimeConfigDefs.xml`, `block-icons.txt` only if an icon this phase needs is missing (`file-text` exists), the eight message bundles, `NOTICE.txt`, `app/pom.xml`.
- **Modify (frontend):** `editor/blockSchemas.ts`, `editor/shortcodeCards.ts`, `screens/EntryEditor.tsx` (`choose`), `screens/pages/PageEditor.tsx` (chooser `onSelect`), `screens/Maintenance.tsx` (copy only), openapi `schema.d.ts` (generated).
- **Modify (tests/fixtures):** `app/src/test/resources/shortcodes/block-forms.json`, `BlockClassContractTest`, `BlockStylesThemeContractTest` (only if it enumerates classes), `ThemeCspCoverageTest` (untouched: no CSP change; confirm).
- **Docs (Task 8 only):** `docs/dev/media.md`, `docs/dev/content-features.md`, `docs/dev/admin-ui.md`, `docs/dev/api.md`, `docs/api/README.md` ("Page blocks" and media import), `docs/releases/<next>.md`.
- Java root `app/src/main/java/com/wikantik/pressroom/`; tests mirror under `app/src/test/java/...`; React under `app/frontend/src/admin/`.

## Parallel plan

| Group | Tasks | Starts from | Disjoint because |
|---|---|---|---|
| A | T1 renderer, T2 preview storage and serving, T5 editor insert, T6 upload defaults, T7 MCP document import | master | T1 new files + pom; T2 servlet, wrapper, URL strategy, `_pv` cleanup; T5 frontend editors only; T6 `runtimeConfigDefs.xml` + one test; T7 fetch package, `MediaImports`, media API, MCP catalog. |
| B | T3 worker and backfill, T4 `[file]` handler | after T1 + T2 (T3), after T2 (T4) | T3 `JPAMediaFileManagerImpl`, `MaintenanceService`, `Maintenance.tsx`; T4 shortcodes package, `weblog.vm`, schemas, `blockSchemas.ts`, `shortcodeCards.ts`. |
| C | T8 integration, docs, release notes | after all | touches docs and one cross-cutting test class. |

At most 4 tasks run at once (memory rule); start T1, T2, T5, T7 first, then T6 with the first to finish.

---

### Task 1: PDF preview renderer (group A)

**Files:**
- Create: `business/PdfPreviewRenderer.java`
- Test: `business/PdfPreviewRendererTest.java`; fixtures `app/src/test/resources/pdf/` built in test code with PDFBox itself where possible (a one-page PDF, a two-page PDF, an encrypted PDF, a huge-MediaBox PDF, a truncated PDF), nothing binary checked in beyond what a test cannot generate
- Modify: `app/pom.xml` (dependency), `business/ImageDecoding.java` (`check(long,long)` becomes `public static`, its message and `TooLarge` unchanged), `NOTICE.txt`

**Interfaces:**
- Consumes: `ImageDecoding.check(long width, long height) throws ImageDecoding.TooLarge` (existing, now public); `RenditionSupport.encodeToBytes` is package-private, so encode the JPEG with `ImageIO` via a `RenditionSupport`-style helper in this class (JPEG quality 0.85, white background, RGB).
- Produces:
  - `public final class PdfPreviewRenderer`
  - `public static final long MAX_PDF_BYTES = 50L * 1024 * 1024;`
  - `public static final int MAX_WIDTH_PX = 1600;`
  - `public static byte[] render(File pdf) throws PreviewRefused, IOException` (JPEG bytes, page 1 only)
  - `public static final class PreviewRefused extends Exception` with `String reason()` (a short phrase safe for a log line: `"over 50 MB"`, `"encrypted"`, `"page too large"`, `"no pages"`, `"not a readable PDF"`)

- [ ] **Step 1: Write the failing tests** (`PdfPreviewRendererTest`):
  - `rendersPageOneAsAJpegNoWiderThan1600` (a 612x792 pt page: result decodes as JPEG, width <= 1600, width > 0, aspect ratio within 1% of 612:792)
  - `aNarrowPageIsNotUpscaledBeyondTwoXPointSize` (200x200 pt page: width <= 400)
  - `onlyPageOneIsRendered` (two pages with distinct content, an instrumented count of rendered pages through a package-private seam `renderPage` call count == 1, or compare against a one-page render byte for byte)
  - `refusesAboveTheSixtyFourMegapixelBound` (MediaBox 10000x10000 pt = 100 MP declared at 1 px/pt: `PreviewRefused` reason `page too large`, and nothing allocated: assert via a Runtime memory delta below 50 MB or, better, that `render` returns within 1 s)
  - `refusesAPageWhoseScaledSizeExceedsTheBound` (1 pt wide, 60,000,000 pt tall passes the declared check but its scaled raster would not: refused)
  - `refusesAFileOverFiftyMegabytes` (a sparse temp file 50 MB + 1 byte: refused by length before PDFBox opens it)
  - `refusesEncrypted` (a PDF saved with a non-empty password and one saved with an empty user password both refused: `encrypted`)
  - `refusesTruncatedAndNonPdf` (`not a readable PDF`, no stack-trace-dependent behaviour)
  - `refusesNoPages` (a zero-page document)
  - `usesTempFileOnlyMemory` (reflective or behavioural: the opened `PDDocument` was created with `IOUtils.createTempFileOnlyStreamCache()`; assert through a package-private factory method `openDocument(File)` whose returned document's `getDocument().getStreamCache`-equivalent is not the main-memory type; if PDFBox 3.0.5 offers no such accessor, assert `render` leaves zero `pdfbox*.tmp` files in `java.io.tmpdir` and that the source call site passes the function, pinned by a source-text test like `ImageDecodingTest` does)
  - `leavesNoTempFilesBehind` (also after a refusal)
  - `closesTheDocumentOnEveryPath` (a package-private `openDocument` seam returning a spy; closed on success, on refusal, on a render exception)
  - `neverWritesAFontCacheUnderHome` (set `user.home` to a temp dir for the test; no `.pdfbox.cache` appears after rendering a page with a non-embedded font)
  - `noPlainImageIoReadInMainCode` is already enforced by `ImageDecodingTest`; confirm it still passes (the renderer decodes nothing with ImageIO.read).
- [ ] **Step 2: Run to verify they fail** (`mvn -pl app test -Dtest=PdfPreviewRendererTest`): compile error, class missing.
- [ ] **Step 3: Add the dependency and implement `render`.** Order of checks: file length vs `MAX_PDF_BYTES`; `Loader.loadPDF(file, "", null, null, IOUtils.createTempFileOnlyStreamCache())` inside try-with-resources (`InvalidPasswordException` and `isEncrypted()` both map to `encrypted`; any other `IOException` or `RuntimeException` from parsing maps to `not a readable PDF`, catch narrowly and rethrow genuine `OutOfMemoryError` never); `getNumberOfPages() == 0`; page 1's `getCropBox()` (falls back to MediaBox) in points, honouring `/Rotate` for width and height; `ImageDecoding.check(w, h)` on the declared size, then scale = `min(2.0, 1600 / w)`, then `ImageDecoding.check` again on the scaled pixel size; `PDFRenderer.renderImage(0, scale, ImageType.RGB)`; encode JPEG. Set `PDFRenderer` to subsampling-free defaults; disable JavaScript and external actions (none are run by rendering, assert this by a PDF with a `/OpenAction` launching a URI that the test never sees contacted). Run find-sec-bugs locally on the class (`mvn -pl app verify -DskipTests` runs the gates; use `bin/quality-report.sh` for the site list) and fix findings in code.
- [ ] **Step 4: Run to verify they pass**, then run the three static gates for this class's package.
- [ ] **Step 5: Commit** (`feat(media): PDFBox first-page preview renderer, bounded like image decoding`).

---

### Task 2: Preview storage, URLs, serving, derived-file cleanup (group A)

**Files:**
- Create: `business/PreviewFiles.java`
- Modify: `business/jpa/JPAMediaFileManagerImpl.java` (`deleteDerivedFilesQuietly` only), `business/URLStrategy.java` + `AbstractURLStrategy`/`MultiWeblogURLStrategy`/`PreviewURLStrategy`, `pojos/wrapper/MediaFileWrapper.java`, `ui/rendering/util/WeblogMediaResourceRequest.java`, `ui/rendering/servlets/MediaResourceServlet.java`
- Test: `business/PreviewFilesTest.java`, `ui/rendering/servlets/MediaResourceServletPreviewTest.java`, additions to `business/jpa/MediaFileContentConsistencyTest.java`, `pojos/wrapper/MediaFileWrapperTest.java`, URL strategy tests

**Interfaces:**
- Consumes: `FileContentManager.getFileContent/saveFileContent/deleteFile`.
- Produces:
  - `PreviewFiles.fileId(String mediaFileId): String` (`id + "_pv"`)
  - `PreviewFiles.exists(FileContentManager, Weblog, String mediaFileId): boolean`
  - `PreviewFiles.write(FileContentManager, Weblog, String mediaFileId, byte[] jpeg)` (atomic via `saveFileContent`)
  - `URLStrategy.getMediaFilePreviewURL(Weblog weblog, String fileId, boolean absolute): String` (the media URL plus `?pv=true`)
  - `MediaFileWrapper.isPreviewAvailable(): boolean`, `MediaFileWrapper.getPreviewURL(): String` (null when none)
  - Servlet: `GET .../mediaresource/<id>?pv=true` answers `image/jpeg` from `_pv`, or the original PDF's headers never (no preview: 404, not the original, so an `<img>` never receives a PDF)

- [ ] **Step 1: Write the failing tests:**
  - `PreviewFilesTest.fileIdIsTheMediaIdWithPvSuffix`, `existsIsFalseForNoFile`
  - `MediaResourceServletPreviewTest.servesTheJpegPreviewWithNosniffAndInlineHeaders` (200, `Content-Type: image/jpeg`, `X-Content-Type-Options: nosniff`, no `Content-Disposition: attachment`)
  - `noPreviewAnswers404NotTheOriginal`
  - `aPrivateDirectoryPreviewIs404ForAReaderAndServedPrivateNoStoreToAnEditor` (mirrors the `?t=true` rules)
  - `anotherWeblogsFilePreviewIs404`
  - `previewRespectsLastModifiedAnd304`
  - `MediaFileContentConsistencyTest.deleteAndReplaceRemoveThePreviewSibling` (create a file plus `_pv`; `removeMediaFile` and `updateMediaFile(..., InputStream)` both leave no `_pv`)
  - `MediaFileWrapperTest.previewUrlIsNullWithoutAPreviewAndCarriesPvTrueWithOne`
- [ ] **Step 2: Run to verify they fail** (each class with `-Dtest=`).
- [ ] **Step 3: Implement.** `WeblogMediaResourceRequest` parses `pv` exactly as it parses `t`; `thumbnail` and `pv` together: `pv` wins is wrong, treat both set as `t` (documented). `deleteDerivedFilesQuietly` also deletes `PreviewFiles.fileId(id)`. `MediaResponseHeaders` is not changed: `image/jpeg` is already passive.
- [ ] **Step 4: Run to verify they pass**, plus `MediaResourceServletTest`, `MediaFileTest` unchanged and green.
- [ ] **Step 5: Commit** (`feat(media): a PDF's preview is a derived _pv sibling, served as ?pv=true`).

---

### Task 3: Background worker, commit-then-render, backfill (group B, after T1 + T2)

**Files:**
- Create: `business/PdfPreviewWorker.java`
- Modify: `business/jpa/JPAMediaFileManagerImpl.java` (`persistNewMediaFile`, `regenerateRenditions`), `business/MediaFileManager.java` (javadoc of `regenerateRenditions`), `business/MaintenanceService.java`, `screens/Maintenance.tsx` (copy keys only), the eight bundles (`maintenance.message.renditionsRegenerated` wording covers PDFs)
- Test: `business/PdfPreviewWorkerTest.java`, `business/jpa/PdfPreviewIntegrationTest.java` (Testcontainers, real row, real disk), `business/MaintenanceServiceTest`, `MediaRenditionRegenerationFailureTest` additions

**Interfaces:**
- Consumes: `PdfPreviewRenderer.render(File)`, `PdfPreviewRenderer.MAX_PDF_BYTES`, `PreviewFiles.write/exists`, `UnitOfWork.releasing(Weblogger, Runnable)`.
- Produces:
  - `public final class PdfPreviewWorker implements AutoCloseable` (constructed once by the JPA manager's owner, one per application; named daemon thread `pressroom-pdf-preview`, `ArrayBlockingQueue` capacity 256, a daemon `ScheduledExecutorService` watchdog like `RemoteImageFetcher`)
  - `boolean submit(Weblogger weblogger, String mediaFileId)`: false (and a WARN naming the file and "run Regenerate renditions to retry") when the queue is full; never blocks; no-op false for a non-PDF
  - `static Duration RENDER_LIMIT = Duration.ofSeconds(20)` (package-private, overridable by a test constructor argument)
  - `MediaFileManager.regenerateRenditions(Weblog)` also queues every PDF of the weblog that lacks a preview or whose preview is older than the file (`lastUpdated`), up to the queue's room; its returned count is images regenerated plus PDFs queued
  - Job steps (each in its own `UnitOfWork.releasing`): load the row, skip if absent or not `application/pdf` (type from the row, extension fallback as `DocumentKind` will, so share nothing yet: use `contentType` only here and let Task 4's kind handle labels), record `contentHash`, render, then **re-load the row and write only when it still exists and its `contentHash` equals the recorded one**, write `_pv`, `saveWeblog` (moves `lastModified`), `flush`.

- [ ] **Step 1: Write the failing tests:**
  - `PdfPreviewWorkerTest.rendersAfterSubmitAndWritesThePreview` (fake clock-free: latch on completion)
  - `fullQueueRefusesWithAWarnAndNeverBlocks` (capacity-1 test constructor, a blocked job; `submit` returns false within 1 s, a WARN names the media id)
  - `aRenderOverTheLimitIsAbandonedWithAWarn` (limit 200 ms, a renderer seam that sleeps; the log carries the file id and the words "worker may be lost until restart"; no `_pv` written even if the stuck render later returns, via the abandoned flag)
  - `everyRefusalLeavesTheFileServingAndLogsAWarnNamingTheFile` (parameterised over the Task 1 refusal reasons: row unchanged, file on disk unchanged, no `_pv`, WARN contains the media id)
  - `staleRenderIsDiscardedWhenContentHashChanged` (hash changed during the render: nothing written)
  - `deletedFileLeavesNoPreview`
  - `finishedPreviewMovesLastModified` (stamp strictly greater after the job)
  - `unitOfWorkIsReleasedWhenTheJobFails`
  - `shutdownStopsTheWorker` (`close()` returns, thread gone, further `submit` false)
  - `PdfPreviewIntegrationTest.uploadOfAPdfReturnsBeforeTheRenderAndThePreviewAppears` (the upload call does not wait: the test holds the renderer on a latch, upload returns, row and file committed, no `_pv` yet; release the latch, `_pv` appears) **(acceptance 2 support)**
  - `aMalformedEncryptedOversizedOrSlowPdfStoresAndServesNormally` (four PDFs through the real upload path: each stores, `MediaResourceServlet` serves the original `application/pdf` inline, `isPreviewAvailable()` false, one WARN naming the file each) **(acceptance 2)**
  - `backfillQueuesExistingPdfsWithoutAPreviewAndSkipsCurrentOnes`, `backfillReturnsImagesPlusQueuedPdfs`, `backfillOfAFullQueueQueuesWhatFitsAndSaysSo`
- [ ] **Step 2: Run to verify they fail.**
- [ ] **Step 3: Implement.** `persistNewMediaFile` submits **after** its `pressroom.flush()` (the row is committed there; the later `touchAfterDerivedData` flush only moves the stamp) and only when the committed row is a PDF. Wiring: the worker is a Spring singleton bean the manager receives like its other collaborators, created lazily so unit tests that build the manager directly pass a no-op `PdfPreviewWorker.disabled()` (a static factory whose `submit` returns false silently); `close()` is the bean's `destroy` method. The 20 s watchdog cancels the future and sets the job's `abandoned` flag; the worker thread is then possibly stuck, which the WARN says.
- [ ] **Step 4: Run to verify they pass**, then `mvn -pl app test -Dtest='Media*Test,PdfPreview*Test,Maintenance*Test'`.
- [ ] **Step 5: Commit** (`feat(media): PDF previews render after the upload commits on one bounded worker; backfill on Maintenance`).

---

### Task 4: `[file]` shortcode, card, form schema, styles (group B, after T2)

**Files:**
- Create: `business/shortcodes/FileShortcode.java`, `business/shortcodes/DocumentKind.java`
- Modify: `business/shortcodes/BlockShortcodes.java` (append `new FileShortcode(weblogger)` after `SectionShortcode`'s predecessor, keeping the Insert-menu order: `hero, features, cards, timeline, posts, section, file`), `block-schemas.json` (`file`: fields `id` media, `imagesOnly: false`, required; `title` text, optional; `child: null`), `editor/blockSchemas.ts` (mirror), `editor/shortcodeCards.ts` (`block('file', '[file id="" title=""]')` is wrong: the snippet must not be malformed, use `'[file id="media-id" title="Document title"]'` and give the form an Insert path; check how `hasForm` blocks with no body insert), `WEB-INF/velocity/weblog.vm` (showBlockStyles macro and its markup comment), eight bundles (`shortcode.file.label`, `block.file.id`, `block.file.title`, the five type labels `shortcode.file.kind.pdf|document|spreadsheet|slides|archive|other` and the size unit keys if not already present), `block-forms.json` (a `file` case with `note`)
- Test: `business/shortcodes/FileShortcodeTest.java`, `DocumentKindTest.java`, `BlockClassContractTest` (add `[file]` variants), `BlockFormFixturesTest` (picks up the new fixture), frontend `blockModel.test.ts`/`blockSchemas` drift test (existing), `shortcodeCards` drift test (existing)

**Interfaces:**
- Consumes: `PublicMedia.resolve`, `BlockMarkup.tag/link/esc/choice/finish`, `BlockIcons.span`, `GalleryMarkup.fileNameAsAlt(String)` (the "filename as words" rule, `media.md` Alt text; make it package-visible if it is private), `ImageMarkup.picture` is not used (the preview is a plain card thumbnail: see below), `MediaFileWrapper.getPermalink/getPreviewURL/isPreviewAvailable` (Task 2), `MediaFile.getLength/getContentType/getName`.
- Produces:
  - `enum DocumentKind { PDF, DOCUMENT, SPREADSHEET, SLIDES, ARCHIVE, OTHER }` with `static DocumentKind of(String contentType, String fileName)` (content type first, parameters and case folded, then extension; unknown or null is `OTHER`), `String token()` (`pdf`, `document`, `spreadsheet`, `slides`, `archive`, `other`), `String labelKey()`, `String icon()` (a name present in `block-icons.txt`: `file-text` for PDF and DOCUMENT, plus the nearest listed names for the others; if the list lacks a sensible one for spreadsheet, slides or archive, extend `block-icons.txt` and the CSS in this task, and `blockIcons.ts`; the drift tests pin all three)
  - `FileShortcode` (`getName() == "file"`, card with schema, `render` four-arg with `ShortcodeReads`)
  - Markup (classes all under `pb-file`, listed in the weblog.vm comment and styled): `div.pb-file.pb-file-<kind>` wrapping an optional `a.pb-file-link > div.pb-file-thumb > img` (preview, only for `isPreviewAvailable()`, `alt=""` as the title text sits beside it, `width`/`height` omitted, `loading` is not allowed by the sanitizer so omit), else `span.pb-icon.pb-icon-<name>` inside `div.pb-file-thumb`; `div.pb-file-body` with `h3.pb-file-title > a` (link on the title; the card's stretched hit area covers the card as phase 3 cards do), `p.pb-file-meta` holding `span.pb-file-type` (the type label, "PDF" for a PDF) and `span.pb-file-size` (`1.2 MB`, `340 KB`, `812 B`; locale-independent, one decimal above 1 KB, computed from `getLength()`; 0 or negative omits the size)
  - The link `href` is the media permalink, so serving rules (PDF inline, others attachment) apply unchanged.

- [ ] **Step 1: Write the failing tests:**
  - `FileShortcodeTest.pdfRendersACardWithPreviewTypeLabelSizeAndTitle` (a PDF media file with a preview: output contains `<img` with the `?pv=true` URL, text `PDF`, `1.2 MB` for 1,258,291 bytes, the title, link to the permalink) **(acceptance 1, preview part)**
  - `pdfWithoutAPreviewRendersTheTypeIconInstead` (`pb-icon-file-text`, no `<img`) **(acceptance 1 and 2: the fallback)**
  - `nonPdfRendersTheTypeIconAndNoThumbnailImage` (parameterised: docx, xlsx, pptx, zip, an unknown extension: the matching `pb-file-<kind>` class and label key text) **(acceptance 1, non-PDF part)**
  - `aPrivateOrForeignOrUnknownIdRendersNothing` (empty string for each; `ShortcodeReads.readFrom(owner)` recorded for the foreign one, `readFrom(null)` for a throwing lookup; the private file's read is also reported) **(acceptance 1, last sentence)**
  - `aBlankIdLeavesTheTextAsWritten` (returns null)
  - `titleAndNameAreEscapedOnce` (title `<script>&"'`, file name `a&b.pdf`: one level of encoding)
  - `titleFallsBackToFileNameAsWords` (`IMG_2034 resume-final.pdf` gives "IMG 2034 resume final"), `extensionlessAndEmptyNames`
  - `kindFromTypeThenExtension` (`DocumentKindTest`: null type + `.PDF`, `application/octet-stream` + `.docx`, `application/pdf; charset=x`, `APPLICATION/PDF`)
  - `sizeFormatting` (0, 1, 1023, 1024, 1536, 1,048,576, 25 MB, `Long.MAX_VALUE` no overflow)
  - `outputSurvivesTheSanitizerUnchanged` (`BlockAssertions.assertSurvivesSanitizer` on every variant)
  - `cardShowsPreviewOnceItExists` (render with no preview, then with; the second differs)
  - `fileInsideASectionAndInAPostRenders` (works in a `[section]` and in a post entry through the real expander)
  - `BlockClassContractTest.theHandlersEmitExactlyTheClassesTheBlockStylesName` extended: add a `[file]` per kind and one with a preview to `EVERY_VARIANT` (the fixture's media mock needs a PDF with a preview and one without); every `pb-file*` class is emitted and styled
  - `BlockStylesThemeContractTest` stays green on every theme directory (the `--pb-*` contract; no new property is introduced: the card uses `--pb-surface`, `--pb-line`, `--pb-ink`, `--pb-ink-soft`, `--pb-accent`, `--pb-radius`, `--pb-gap`)
  - Drift: the existing `blockSchemas` drift test and the `shortcodeCards` drift test fail until the TS mirror and card list match; `BlockFormFixturesTest.fileFixtureRendersItsBlock`
  - `blockForms.test.tsx`: Insert on `file` opens the form with a media field that allows non-images, Save writes `[file id="m1" title="CV"]`; Edit reopens it with both values and keeps an unknown attribute
- [ ] **Step 2: Run to verify they fail** (`-Dtest='FileShortcodeTest,DocumentKindTest'`; vitest for the frontend files).
- [ ] **Step 3: Implement** to the interfaces above. CSS in the showBlockStyles macro only, `.pb-file` rules scoped by `$pressroomContentScope` like the other blocks, a stretched title link over the card, the thumbnail at a fixed aspect so layout does not shift when the preview arrives; mobile single column at phone width; no hex colours, no `style=`. The macro's markup comment lists the new structure (never a bare macro name in it). Grep `themes` and `velocity` for any literal `$` member added.
- [ ] **Step 4: Run to verify they pass**, then `BlockClassContractTest`, `BlockStylesThemeContractTest`, `ThemeCspCoverageTest`, `MessageKeyTest`, vitest `blockModel`, `blockForms`, `blockSchemas`, `shortcodeCards`.
- [ ] **Step 5: Commit** (`feat(blocks): [file] download card with type icon, label, size and PDF preview`).

---

### Task 5: The media chooser inserts `[file]` for non-images (group A)

**Files:**
- Create: `editor/mediaInsert.ts`, `editor/mediaInsert.test.ts`
- Modify: `screens/EntryEditor.tsx` (`choose`, currently `markdownLink` for non-images; leave the new-from-media prefill as it is: spec scope is the chooser), `screens/pages/PageEditor.tsx` (the `onSelect` else-branch, which today builds `[name](url)` inline and duplicates the escaping), their tests

**Interfaces:**
- Consumes: `MediaChoice` (`id`, `name`, `url`, `isImage`).
- Produces: `export function mediaInsertText(media: MediaChoice): string`: `[image id="<id>"]` for an image, `[file id="<id>"]` for anything else (no `title=`: the card's fallback title is the file name as words). An id that contains a double quote cannot be written: ids are server-generated UUID-shaped, and the function throws `Error` for one with a quote or bracket (a programming error), covered by a test.

- [ ] **Step 1: Write the failing tests:**
  - `mediaInsert.test.ts`: `imageBecomesAnImageShortcode`, `aPdfBecomesAFileShortcode`, `anyNonImageBecomesAFileShortcode` (docx, zip, a null-ish content type), `aQuoteInTheIdIsRefused`
  - EntryEditor test: `choosingAPdfInsertsAFileShortcodeNotALink` (the existing chooser-choose test updated: `[file id="pdf-1"]` appears in the editor text and `[cv.pdf](` does not) **(acceptance 3)**
  - PageEditor test: same, `choosingAPdfInsertsAFileShortcodeNotALink` **(acceptance 3)**
  - `featuredImageStillOnlyTakesImages` unchanged and green (the chooser's `imagesOnly` behaviour is untouched)
- [ ] **Step 2: Run to verify they fail** (single-file vitest each).
- [ ] **Step 3: Implement** `mediaInsertText`; both editors call it; delete the now-unused `markdownLink` helper in `EntryEditor.tsx` only if nothing else uses it (grep), and delete the inline escaping in `PageEditor.tsx`.
- [ ] **Step 4: Run to verify they pass**, then the vitest suite for `editor/` and `screens/` (heavy: use the lock) and eslint `--max-warnings=0`.
- [ ] **Step 5: Commit** (`feat(editor): the media chooser inserts [file] for a document`).

---

### Task 6: Upload default limits (group A)

**Files:**
- Modify: `app/src/main/resources/com/wikantik/pressroom/config/runtimeConfigDefs.xml` (`uploads.file.maxsize` default `25.00`, `uploads.dir.maxsize` default `1024.00`; these are MB floats, per `MediaUploads.maxFileBytes` and `FileContentManagerImpl.canSave`)
- Test: `app/src/test/java/com/wikantik/pressroom/business/UploadLimitDefaultsTest.java`; update `MediaApiTest`, `AdminConfigCharacterisationTest`, `AdminApiBranchesTest`, `AdminProblemCodesTest`, `EntriesWriteApiImportsTest`, `EntryImportProblemCodesTest`, `ApiBodyLimitFilterTest` only where they hard-code the old 2 / 20 defaults (grep for `2.00`, `20.00`, `uploads.file.maxsize`; a test that sets its own value is untouched)
- Release note line goes in Task 8's file.

**Interfaces:**
- Produces: nothing code-facing; `WebloggerRuntimeConfig.getProperty("uploads.file.maxsize")` reads `25.00` on an install that never set one.

- [ ] **Step 1: Write the failing test** `UploadLimitDefaultsTest.defaultsAre25MbPerFileAnd1GbPerBlog` (parses `runtimeConfigDefs.xml`, asserts `uploads.file.maxsize` default is `25.00` and `uploads.dir.maxsize` is `1024.00`, and that `MediaUploads.maxFileBytes()` with no stored value equals `25 * 1024 * 1024`); `anInstallThatSetItsOwnValueKeepsIt` (a stored `2.00` still reads 2.00 through `WebloggerRuntimeConfig`: pins the "stored overrides default" rule that makes the upgrade note true); `springMultipartLimitIsAboveTheDefault` (`application.properties` `spring.servlet.multipart.max-file-size` parses to at least 25 MB, today 1,000,000,000 B, so the property never undercuts the default).
- [ ] **Step 2: Run to verify it fails** (`-Dtest=UploadLimitDefaultsTest`: 2.00 vs 25.00).
- [ ] **Step 3: Change the two defaults.** Check `docker_deployment.md` and `docs/dev/configuration.md` for the old numbers and fix them (grep `2 MB`, `20 MB`).
- [ ] **Step 4: Run to verify it passes**, then the listed tests that referenced the old defaults.
- [ ] **Step 5: Commit** (`feat(media): upload defaults rise to 25 MB per file and 1 GB per blog`).

---

### Task 7: MCP and REST `media import` accept any allowed type (group A)

**Files:**
- Create: `business/fetch/FetchedDocument.java` (record: `fileName`, `contentType`, `byte[] bytes`; or widen `FetchedImage` if its `kind()` can become a content type without churn: choose the smaller diff, keep `FetchedImage` for the entry-write image path)
- Modify: `business/fetch/RemoteImageFetcher.java` (a `fetchFile(String rawUrl, long maxBytes, String preferredName)` beside `fetch`: same SSRF, redirect, deadline and size rules, `Accept: */*`; content type from the sniff when it is an image or a PDF (`%PDF-` within the first 1024 bytes, as readers accept), else the response's `Content-Type` header trimmed of parameters, else from the extension via `MediaUploads.effectiveContentType`; a file name's extension comes from the sniffed type, else the URL path's, else none), `ui/restapi/MediaImports.java` (`importFile(...)` next to `importImage`, same hash-dedup and `store` path so all upload rules apply: allowed and forbidden extensions, quota, size), `ui/restapi/v1/MediaApi.java` (`POST /media/imports` calls `importFile`), `ui/restapi/dto/MediaDtos.java` (`MediaImport` descriptions: "A public http or https URL of a file of an allowed type"), `ui/restapi/mcp/McpToolCatalog.java` (tool and action text: "Add a file with import (a public URL); uploading files is REST-only"; the import action: "Import an image or document ..."), `McpInstructions` only if it mentions images-only (stay under 3,000 chars), `RemoteImageFetcher.NOT_AN_IMAGE` text unchanged for the image path, openapi snapshot (`-Dtest=OpenApiSnapshotTest -Dopenapi.snapshot.update=true`) and generated `schema.d.ts`
- Test: `business/fetch/RemoteImageFetcherTest` additions, `ui/restapi/MediaImportsTest`, `ui/restapi/v1/MediaApiTest`, `ui/restapi/mcp/McpCoverageTest`/`McpDocsTest` (docs strings), `McpToolCatalog` tests

**Interfaces:**
- Consumes: `MediaUploads.store(Source, ...)`, `MediaUploads.Source.of(name, contentType, bytes)`, `MediaUploads.maxFileBytes()`.
- Produces: `RemoteImageFetcher.fetchFile(String, long, String): FetchedDocument throws FetchRefusal`; `MediaImports.importFile(Weblogger, RemoteImageFetcher, Weblog, MediaFileDirectory, String url, String name, String altText): Imported throws ImportRefused, WebloggerException`. Entry writes keep calling `importImage` (images only: a body image URL that serves a PDF is still refused there).

- [ ] **Step 1: Write the failing tests:**
  - `RemoteImageFetcherTest.fetchFileReturnsAPdfWithItsSniffedType` (local server policy, as the existing tests)
  - `fetchFileUsesTheResponseTypeForANonSniffableBody`, `fetchFileKeepsEveryNetworkRule` (a private address, a redirect to one, a body over the cap, a slow server: the same refusals as `fetch`, parameterised against both methods)
  - `MediaImportsTest.importFileStoresAPdfAndReturnsItsRow`, `importOfTheSameBytesReturnsTheExistingFile` (content-hash dedup), `importRefusesAForbiddenExtension`, `importOfHtmlStoresAsAttachmentOnlyWhenAllowed` (an `.html` body with `uploads.types.forbid` default is refused; with it allowed it stores and `MediaResponseHeaders` still serves it as an attachment, pinned by one servlet assertion), `importRefusesOverTheFileLimit` (25 MB + 1)
  - `MediaApiTest.importOfAPdfByUrlReturnsAMediaViewWithPdfContentType`
  - **Acceptance 5, end to end** `MediaImportPdfFileShortcodeTest.importedPdfIdWorksInAFileShortcode` (REST import of a PDF served by a local test server, then the real `ShortcodeExpander` renders `[file id="<returned id>"]` for that weblog: the output contains the file's title and `PDF`) **(acceptance 5)**, and the same through the MCP dispatcher (`media` tool, action `import`, an agent-scoped token on a weblog it can edit) in `ui/restapi/mcp/McpMediaImportTest.mcpMediaImportOfAPdfStoresIt` **(acceptance 5)**
  - `McpDocsTest`: the catalog text no longer says images-only and the `media` tool's description still says uploads are REST-only
- [ ] **Step 2: Run to verify they fail.**
- [ ] **Step 3: Implement** to the interfaces. The in-memory body bound is `maxFileBytes()` (25 MB by default) per import, one request at a time per connection: accepted at this install's scale, recorded in the `fetchFile` javadoc. The log line keeps `pressroom.media.import` and its `outcome=` words.
- [ ] **Step 4: Run to verify they pass**, regenerate the OpenAPI snapshot and `schema.d.ts` (never hand-merge), run `OpenApiSnapshotTest`, `McpCoverageTest`, `FormBodyParityTest`.
- [ ] **Step 5: Commit** (`feat(api): media import takes any allowed file type from a public URL`).

---

### Task 8: Integration, criterion 4, docs, release notes (group C, after all)

**Files:**
- Modify: `docs/dev/media.md` (a "Documents and PDF previews" section: the `_pv` sibling, `?pv=true`, the worker, the limits and the abandoned-render WARN, backfill, the hash check), `docs/dev/content-features.md` (`[file]` in the Page blocks list: where it lives, the markup contract, kinds), `docs/dev/admin-ui.md` (Block forms: the `file` block; the chooser's `mediaInsertText`), `docs/dev/api.md` (media import), `docs/api/README.md` ("Page blocks": the `[file]` reference with its two attributes and the hero `file=` button; media import accepts documents), `docs/releases/<next>.md` (the draft 0.19.0 notes if still unreleased, else a new file the dispatcher names): one section "Uploads: new default limits" saying that an install which never set `uploads.file.maxsize` and `uploads.dir.maxsize`, production included, now gets 25 MB per file and 1 GB per blog on upgrade, that an install that set its own values keeps them, and why (2 MB refuses an ordinary résumé PDF); and a section on PDF previews and the Maintenance backfill. Also the `docs/dev/README.md` index only if a new `docs/dev` file was added (none is).
- Test: `app/src/test/java/com/wikantik/pressroom/business/shortcodes/DocumentsAcceptanceTest.java` (one class that reads as the spec's list), `DocsDriftTests` already in the build (`McpDocsTest`, any README-vs-handler test; run them)

**Interfaces:** consumes everything above; produces nothing.

- [ ] **Step 1: Write the tests** `DocumentsAcceptanceTest`, each named for its criterion and reusing the earlier tasks' fixtures through the real expander (no new production code expected; a failure here is a gap in an earlier task):
  - `criterion1PdfCardHasThumbnailLabelSizeAndTitle`, `criterion1NonPdfCardHasTheTypeIcon`, `criterion1PrivateOrForeignIdRendersNothing` (mirror of Task 4's, asserted through `ShortcodeExpander.builtIn`)
  - `criterion2BrokenPdfsStoreServeAndShowTheIcon` (delegates to Task 3's integration fixture: asserts the card for a stored malformed PDF shows the type icon)
  - `criterion3ChooserInsertsFileShortcode` is the frontend test of Task 5; this class holds a source-level guard `bothEditorsUseMediaInsertText` (neither editor file contains a `](` link built from a chosen media)
  - `criterion4HeroActionWithFileLinksTheFile` (`[hero action="Download résumé" file="cv-1"]` renders `<a class="pb-button" href=".../cv-1">` with the accented label escaped once; the existing `HeroShortcodeTest.actionWithFileLinksTheMediaPermalink` already pins the handler: this one goes through the expander and sanitizer and asserts the output survives unchanged) **(acceptance 4)**
  - `criterion5ImportedPdfWorksInFile` is Task 7's `MediaImportPdfFileShortcodeTest`; this class re-asserts only that the test exists by name (reflection) so a rename cannot drop it
- [ ] **Step 2: Run to verify they fail or pass as expected** (any failure points at an earlier task: fix there, not here).
- [ ] **Step 3: Write the docs and release-note text.** Update the stale statements the change makes false: grep `docs/` and the guide for "2 MB", "images only", "bare link" for non-images, "no PDF library".
- [ ] **Step 4: Full gates once, on the merged tree:** `flock /tmp/claude-1000/pressroom-build.lock timeout 2400 mvn clean install` (unit, JaCoCo with `cwebp` off `PATH`, PMD, CPD, SpotBugs, `-Xlint`, i18n ratchets), `bin/check-diff-coverage.sh` over the phase's range, vitest and eslint, then `mvn verify -Pit` at both context paths (`-Dit.context.path=pressroom`) with one browser IT added to `BlockFormsIT` or a new `DocumentsIT`: insert `[file]` through the Insert form for an uploaded PDF, preview shows the card, the link opens the PDF inline. Record measured JaCoCo numbers; if the floors can move up, say so to the dispatcher (do not move them in this task).
- [ ] **Step 5: Commit** (`docs(media): documents, PDF previews, upload defaults; phase 4 acceptance tests`).

---

## Merge notes (dispatcher)

- Bundles: Tasks 3 and 4 both add keys to all eight message bundles; append each task's keys under its own comment line so a textual merge is clean, then run `MessageKeyTest` on the merge.
- Task 7 and phase 2 both regenerate the OpenAPI snapshot and `schema.d.ts`: regenerate on the merged tree, never hand-merge.
- Task 3 changes `JPAMediaFileManagerImpl` after Task 2 changed one method in it: start Task 3 from a base containing Task 2.
- `docs/releases/<next>.md`: phase 1 started `0.19.0.md` as a draft; Task 8 appends, and phase 2's notes append beside it.

## Self-review

- **Spec coverage:** card (T4), PDF preview limits: after-commit single worker (T3), temp-file-only (T1), page 1 only and 64 MP and 1600 px (T1), 50 MB (T1), 20 s with WARN (T3); fallback to icon with a WARN (T3, criterion 2); PDFBox through all gates (T1, T8 gate run); backfill (T3); chooser (T5); `hero file=` (existing handler, T8 criterion 4 test); upload defaults with test and release note (T6, T8); MCP import any allowed type, uploads stay REST-only (T7). Criteria 1 to 5 map to: 1 `FileShortcodeTest.pdfRendersACardWithPreviewTypeLabelSizeAndTitle` / `nonPdfRendersTheTypeIconAndNoThumbnailImage` / `aPrivateOrForeignOrUnknownIdRendersNothing`; 2 `PdfPreviewIntegrationTest.aMalformedEncryptedOversizedOrSlowPdfStoresAndServesNormally`; 3 `choosingAPdfInsertsAFileShortcodeNotALink` (EntryEditor and PageEditor); 4 `HeroShortcodeTest.actionWithFileLinksTheMediaPermalink` plus `DocumentsAcceptanceTest.criterion4HeroActionWithFileLinksTheFile`; 5 `MediaImportPdfFileShortcodeTest.importedPdfIdWorksInAFileShortcode` and `McpMediaImportTest.mcpMediaImportOfAPdfStoresIt`.
- **Type consistency:** `PreviewFiles.fileId/exists/write` (T2) is what T3 calls; `MediaFileWrapper.isPreviewAvailable/getPreviewURL` (T2) is what T4 reads; `PdfPreviewRenderer.render/MAX_PDF_BYTES/PreviewRefused.reason` (T1) is what T3 calls; `mediaInsertText` (T5) is the only chooser insert path; `fetchFile`/`importFile` (T7) are not used by entry writes.
