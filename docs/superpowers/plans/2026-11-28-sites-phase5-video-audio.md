# Sites Phase 5: Video and Audio Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** `[video id= poster= captions=]` and `[audio id=]` render native same-origin players from uploaded MP4/WebM/MP3/M4A/OGG (+ `.vtt` captions), seekable everywhere (HTTP Range), behind a narrow sanitizer allow-list and `media-src 'self'` in every theme, with a separate configurable `uploads.av.maxsize` (90 MB), a 3 GB per-blog quota default, streaming import by URL, editor forms and operator docs.

**Architecture:** Plain block handlers built through `BlockMarkup`, `PublicMedia`, `ImageMarkup` (phase 3/4 conventions) emit root-relative `/<handle>/mediaresource/<id>` URLs; `HTMLSanitizer` admits `video audio source track` only through per-attribute policies and forces `controls`/`preload`; `MediaResourceServlet` gains single-range 206/416 support after every existing refusal; the media import path streams to a temp file instead of a `byte[]`. A `MediaKinds` table is the one place that maps extension/type to video, audio or captions.

**Tech Stack:** Java 25, Spring Boot 4.2, OWASP HTML sanitizer, Velocity, EclipseLink/PostgreSQL migrations, React/TypeScript (Vitest), JUnit + Mockito + Testcontainers, Selenide ITs.

**Spec:** `docs/superpowers/specs/2026-11-28-sites-phase5-video-audio-design.md` (read all of it, including "What Jake said"). Parent: `docs/superpowers/specs/2026-11-28-sites-from-pages-design.md` ("Phase 5", "Constraints", "Anti-goals"). Phase 4's shape: `docs/superpowers/plans/2026-11-28-sites-phase4-documents.md`.

**Base:** phase 4 is about to merge. Start from master once `git merge-base --is-ancestor sites-p4 master` is true; until then read phase 4 with `git show sites-p4:<path>`. The `site` theme (phase 2) is already on master, so the CSP sweep covers five themes (21 files today). **PDF previews are dropped from phase 4**: on `sites-p4` the servlet still has `PreviewFiles`/`?pv=`; whatever master holds after the drop is the base. Never reintroduce a preview path. If the drop changes `MediaResourceServlet`, re-read it before Task 2.

## Global Constraints

- `CLAUDE.md` binds every task: TDD (watch each test fail for the expected reason; a characterisation test says so in its javadoc), master only, **no agent pushes** (a dispatched agent may commit locally at the end; the dispatcher never commits unless told), never two `mvn -pl app test` in one tree. Heavy builds: `flock /tmp/claude-1000/pressroom-build.lock timeout 2400 mvn -pl app test ...`; single-class `mvn -pl app test -Dtest=X` and single-file vitest (`cd app/frontend && PATH=$PWD/node:$PATH node/node node_modules/vitest/vitest.mjs run <file>`) need no lock. Never run npm by hand.
- Gates: JaCoCo LINE 0.9720 / BRANCH 0.9260, plus package rules rendering L 0.90 / B 0.82 and the security boundary (sso, comments, API auth, v1, MCP; the spec also counts the sanitizer and servlet) L 0.96 / B 0.90; diff coverage ~90%; PMD 7.29.0, CPD @110 tokens, SpotBugs 4.10.5 + find-sec-bugs 1.14.0 all zero (findings get fixes; a one-off is suppressed at the site with a reason); `-Xlint:all` with `failOnWarning`; i18n ratchets assert `Set.of()` and every new key goes in all eight bundles; SLF4J Throwable last; vitest floors lines 98.2 / branches 91.3; eslint `--max-warnings=0`.
- Hazards checked before "done": Velocity leniency, no bare macro names in comments (write "the showBlockStyles macro", never the macro's literal name with `#`), undeclared JSP prefixes, named `@RequestParam`s, **theme CSP pinned byte-for-byte by tests** (change tests and templates in one commit), `Routes` CSS markers untouched.
- **Sanitizer is the only content boundary** and a security boundary: pin exactly what is allowed with a test that tries each forbidden thing (Task 3). Never widen beyond the spec table.
- Handlers: markup only through `BlockMarkup.tag/esc/choice/finish`; media only through `PublicMedia.resolve(weblogger, weblog, id, imagesOnly, reads)`; unresolvable id renders `""` and reports via `ShortcodeReads`; blank `id` returns null (text as written); URLs from `URLStrategy.getMediaFileURL` root-relative, never the request; schema in `block-schemas.json` + mirror `blockSchemas.ts`, `shortcodeCards.ts`, case in `block-forms.json`; classes pinned by `BlockClassContractTest`; styles only `--pb-*` with fallbacks.
- Range must keep every existing refusal (unknown id / foreign weblog / private directory, all 404, never 403) and run only after them and after the 304 check.
- API/MCP parity: anything the editor does a token can. `McpInstructions` is at 2,999/3,000 characters: any addition must trim an equal amount (`McpInstructionsTest`); prefer changing only tool descriptions in `McpToolCatalog`.
- No autoplay/loop/muted in any form; no external media URLs; `[video url=]` unchanged byte for byte; `tel:` stays refused.
- Binding from Jake: `uploads.av.maxsize` (default 90 MB) and `uploads.dir.maxsize` (default 3 GB) are runtime settings (Global Config, API, MCP); the quota raise follows V061: **raise only an install still on `1024.00`; keep any value the site set**. Posters are author-chosen images only.
- **Migrations:** master/phase 4 hold V058-V062; a per-site favicon change planned in parallel takes the next free number. **Reserve V064 for phase 5 and re-check at task start** (`ls bin/db/migrations | tail`; if V064 is taken, take the next free number and say so in the commit). Idempotent; three appliers read the same files.
- Phase 5 needs **no SA decision entry** by the spec (nothing binds another repo), except: if Task 4's meta `Limits` fields or the new setting name are read by another product, add `SA-<n>` to `SimpleAgilityDecisionLog` in the same work. None is expected.
- Worktrees live in `.claude/worktrees/`, base pinned and verified per `docs/dev/build-and-ci.md` "Parallel agents in worktrees" (rev-parse plus the `comm -12` overlap check) before dispatch. "After Tn" means the base contains Tn. At most 4 tasks at once.

## Review Focus

Inputs the spec implies but no acceptance criterion names; each has a pinning test in the owning task.

1. **Hostile or odd Range values**: `bytes=0-99999999999999999999` (overflow), `bytes=-0`, `bytes=5-3`, spaces, a negative start, `bytes=0-0,5-9`, a repeated header. All answer 200 whole or 416, never an exception or 500. Task 2 `overflowingRangeIsIgnored`, `invertedRangeIsIgnored`, `zeroSuffixIs416`.
2. **A stale `MediaFile.length` row** (row says 100 MB, disk holds 10 MB): `Content-Length`/`Content-Range` must describe the bytes actually sent. Task 2 `rangeUsesTheLengthOnDisk`.
3. **A hand-written `<video style="background:url(//evil/x)">`** or `<video poster>` with a query other than `w=`/`t=true`, or `<source src>` with `%2e%2e`: all stripped. Task 3 `styleWithExternalUrlIsDropped`, `posterWithOtherQueryIsDropped`, `percentEncodedTraversalIsDropped`.
4. **An import whose body is HTML but claims `video/mp4`, a temp file left behind on refusal or cancellation, a slow-drip body**: refused by bytes; temp file deleted in `finally`; the existing deadline applies. Task 7 `htmlClaimingVideoIsRefused`, `tempFileIsDeletedOnEveryExit`, `slowBodyHitsTheDeadline`.
5. **A user-set `uploads.file.maxsize` above 2047 MB** overflowed `int` in `FileContentManagerImpl.canStore`; and an AV file whose content type is missing (`octet-stream`, `.m4a` as `audio/x-m4a`) must still count as AV for the limit and serve inline. Task 4 `fileLimitAbove2GbDoesNotOverflow`, `octetStreamMp4UsesTheAvLimit`; Task 1 `m4aVariantsCanonicalise`.

## File Structure

- **Create (Java):** `business/MediaKinds.java` (kind + canonical type table); `ui/rendering/servlets/ByteRanges.java` (parse, decide, copy); `business/shortcodes/AvMarkup.java` (shared figure/player markup), `business/shortcodes/AudioShortcode.java`; `business/fetch/FetchedFile.java` (temp-file result).
- **Modify (Java):** `business/shortcodes/VideoShortcode.java` (add `(Weblogger)` constructor and the `id` branch; the `url` path untouched), `ShortcodeExpander.builtIn` (pass the weblogger; register `AudioShortcode`), `util/HTMLSanitizer.java`, `ui/rendering/servlets/MediaResourceServlet.java`, `MediaResponseHeaders.java` (`text/vtt` in `PASSIVE`), `ui/controllers/MediaUploads.java` (canonical type; `maxAvBytes()`; stream `Source`), `business/FileContentManagerImpl.java` (kind-aware limit, `long`), `business/ContentHashes.java` (stream form), `business/fetch/RemoteImageFetcher.java`, `ui/restapi/MediaImports.java`, `ui/restapi/v1/MediaApi.java` and `MetaDtos.Limits`/`MetaApi` (limits), `ui/restapi/mcp/McpToolCatalog.java` (description only).
- **Modify (resources/webapp):** `config/runtimeConfigDefs.xml`, `business/shortcodes/block-schemas.json`, `WEB-INF/velocity/weblog.vm` (the showBlockStyles macro and its markup comment), all theme templates carrying the CSP meta, the eight message bundles, `bin/db/migrations/V064__upload_quota_3gb.sql` (new).
- **Modify (frontend):** `editor/blockSchemas.ts`, `editor/shortcodeCards.ts`, `editor/mediaInsert.ts`, `screens/media/MediaChooser.tsx` (kind filters), `screens/media/MediaUpload.tsx` (effective limit), openapi `schema.d.ts` (generated).
- **Tests/fixtures:** `app/src/test/resources/shortcodes/block-forms.json`; `BlockClassContractTest`, `BlockThemeRenderingTest`, `BlockStylesThemeContractTest`, `ThemeCspCoverageTest`, the per-theme rendering tests that carry the `frame-src` constant (Journal, Portfolio, Travel, Frontpage, Site, `PreviewShellRenderingTest`, `AnalyticsTrackingRenderingTest`, `MapAssetsRenderingTest`).
- **Docs (Task 9):** `docker_deployment.md`, `docs/dev/media.md`, `content-features.md`, `api.md`, `docs/api/README.md`, `docs/releases/<next>.md`.
- Java root `app/src/main/java/com/wikantik/pressroom/`; tests mirror it; React under `app/frontend/src/admin/`.

## Parallel plan

| Group | Tasks | Starts from | Disjoint because |
|---|---|---|---|
| A | T1 `MediaKinds`, T2 Range + vtt header, T3 sanitizer | master (after phase 4) | T1 new class + `MediaUploads.effectiveContentType`; T2 servlet, `ByteRanges`, `MediaResponseHeaders`; T3 `HTMLSanitizer` and its tests |
| B | T4 limits + V064 + meta; T5 handlers + styles; T7 streaming import | T4 after T1; T5 after T1 + T3; T7 after T1 + T4 | T4 `FileContentManagerImpl`, `runtimeConfigDefs.xml`, migration, meta; T5 shortcodes package, `weblog.vm` showBlockStyles, schemas JSON; T7 fetch package, `MediaImports`, `MediaApi`, MCP catalog (T4 also edits `MediaUploads`, hence the order) |
| C | T6 CSP sweep | after T5, **runs alone** | touches every theme template including `weblog.vm` |
| D | T8 editor + forms | after T4 + T5 | frontend only; shares schema/form fixtures with T5 |
| E | T9 docs, T10 integration + browser IT | after all | docs only; one IT class and one cross-theme test |

Start T1, T2, T3 together, then T4 and T5 as T1/T3 land, T7 after T4. Dispatch T6 only when nothing else is touching templates.

---

### Task 1: `MediaKinds` and canonical stored types (group A)

**Files:**
- Create: `business/MediaKinds.java`; test `business/MediaKindsTest.java`
- Modify: `ui/controllers/MediaUploads.java` (`effectiveContentType`); test `MediaUploadsTest`

**Interfaces:**
- Produces:
  - `public enum MediaKinds.Kind { VIDEO, AUDIO, CAPTIONS, NONE }`
  - `public static Kind kindOf(String contentType, String fileName)` (stored type base, case-folded and parameter-stripped, then extension; unknown is `NONE`)
  - `public static String canonicalType(String contentType, String fileName)` (the type from the table below, else null)
  - `public static boolean isAv(String contentType, String fileName)` (VIDEO or AUDIO)

  Table (spec "Accepted files"): `mp4 m4v` video/mp4; `webm` video/webm; `mp3` audio/mpeg; `m4a` audio/mp4; `ogg oga opus` audio/ogg; `vtt` text/vtt. Type aliases map to the same kinds: `audio/x-m4a`, `audio/m4a` to audio/mp4; `audio/mp3`, `audio/x-mp3` to audio/mpeg; `video/x-m4v`, `application/ogg` is NOT mapped (extension decides).

- [ ] **Step 1: Write failing tests** `MediaKindsTest`: `eachExtensionMapsToItsKindAndCanonicalType` (the whole table, upper-case extension too), `typeBeatsExtension` (`audio/mpeg` named `x.mp4` is AUDIO), `m4aVariantsCanonicalise` (`audio/x-m4a` gives `audio/mp4`), `parametersAndCaseFolded` (`VIDEO/MP4; codecs=avc1` is VIDEO), `unknownAndNullAreNone` (null/blank/`application/pdf`/`x.pdf`/no extension), `octetStreamFallsBackToExtension`. `MediaUploadsTest.vttAndM4aGetCanonicalStoredTypes`: a part named `a.vtt` claiming `application/octet-stream` and one named `b.m4a` with no type are stored as `text/vtt` and `audio/mp4`; `anHtmlNamedVideoStaysAsClaimed` (a `.html` file claiming `video/mp4` is stored with the claimed type, unchanged: serving rules, not this table, decide).
- [ ] **Step 2: Run** `mvn -pl app test -Dtest=MediaKindsTest,MediaUploadsTest`; expect compile failure then red.
- [ ] **Step 3: Implement** `MediaKinds` as pure static maps (`Locale.ROOT`-free ASCII fold as `MediaResponseHeaders.baseType` does; copy its reason into any SpotBugs `IMPROPER_UNICODE` suppression). In `MediaUploads.effectiveContentType(claimed, fileName)`: when the claimed type is missing or `application/octet-stream`, and `MediaKinds.canonicalType(null, fileName)` is non-null, return it; otherwise today's behaviour.
- [ ] **Step 4: Run both classes green**, then the existing `MediaUploads*Test` set.
- [ ] **Step 5: Commit** `feat(media): MediaKinds table and canonical stored types for video, audio, captions`.

### Task 2: Byte ranges and captions header (group A)

**Files:**
- Create: `ui/rendering/servlets/ByteRanges.java`; test `ByteRangesTest`
- Modify: `MediaResourceServlet.java`, `MediaResponseHeaders.java`; tests `MediaResourceServletRangeTest` (new, copy the fixture style of `MediaResourceServletAccessTest`), `MediaResponseHeadersTest`

**Interfaces:**
- Produces:
  - `final class ByteRanges` with `sealed interface Decision permits Whole, Slice, Unsatisfiable`; `record Slice(long first, long last)`.
  - `static Decision decide(String rangeHeader, String ifRangeHeader, long length, long lastModifiedMillis)`
  - `static void copy(InputStream in, OutputStream out, long skip, long count) throws IOException` (`skipNBytes`, then exactly `count` bytes with the existing 8 KB buffer; never buffers the slice)

- [ ] **Step 1: Write failing `ByteRangesTest`** (length 1000 unless stated): `firstBytes` (`bytes=0-99` gives Slice(0,99)), `middle`, `openEnded` (`bytes=900-` gives 900..999), `suffix` (`bytes=-100` gives 900..999), `lastByte` (`bytes=999-999`), `singleByte` (`bytes=0-0`), `endClampedToLength` (`bytes=0-5000` gives 0..999), `startPastEndIs416` (`bytes=1000-`), `zeroSuffixIs416`, `emptyFileIs416` (length 0, any range), `multiRangeIsWhole` (`bytes=0-1,5-9`), `malformedIsWhole` (`bytes=abc`, `bytes=`, empty, `bytes=1-2-3`), `otherUnitIsWhole` (`items=0-1`), `overflowingRangeIsIgnored` (`bytes=0-99999999999999999999`, whole), `invertedRangeIsIgnored` (`bytes=5-3`, whole), `suffixLargerThanFileIsWholeFile` (`bytes=-5000` gives 0..999), `ifRangeDateMatchHonoursRange`, `ifRangeDateMismatchIsWhole`, `ifRangeEtagFormIsWhole` (`"abc"` and `W/"abc"`), `ifRangeMatchesToTheSecond` (millis differ, same second, honoured), `copyWritesExactlySlice` (and `copyNeverReadsPastCount` with a counting stream), `copyStopsOnShortFile`.
- [ ] **Step 2: Write failing servlet tests** `MediaResourceServletRangeTest`: `rangeAnswers206WithContentRange` (headers `Content-Range: bytes 0-99/N`, `Content-Length: 100`, `Accept-Ranges: bytes`, same `Content-Type`, `Last-Modified`, `X-Content-Type-Options: nosniff`, body bytes exact), `fullGetCarriesAcceptRangesAndContentLength`, `openEndedSuffixLastByteClamped`, `rangePastEndIs416WithStarSlashLength` (no body), `emptyFile416`, `multiRangeIsFull200`, `malformedIsFull200`, `ifRangeMatchIsPartial`, `ifRangeMismatchIsFull`, `ifRangeEtagIsFull`, `notModifiedStillWinsOverRange` (304), `privateDirectoryAnonymousIs404WithAndWithoutRange` (and the 404 body carries no length), `privateDirectoryEditorGets206WithPrivateNoStore`, `foreignWeblogIdIs404WithRange`, `unknownIdIs404WithRange`, `imageIgnoresRange` (200, no `Accept-Ranges`), `thumbnailAndRenditionIgnoreRange` (`?t=true`, `?w=480` with Range: 200 whole, byte-identical to today), `pdfAndOtherFilesIgnoreRange`, `audioAndVideoAreRangeable` (mp4, webm, mp3, m4a, ogg), `vttIsServedWholeWithoutRange` (inline `text/vtt`, Range ignored), `headMatchesGetHeaders` (if the base servlet routes HEAD to `serve`; otherwise pin today's HEAD behaviour and say so in the javadoc), `rangeUsesTheLengthOnDisk` (row length differs from the file: `Content-Length`/`Content-Range` follow the disk), `readerGoingAwayMidSliceIsNotAnError`. `MediaResponseHeadersTest.vttIsInlineWithNosniff`: `apply(response, "text/vtt")` sets no `Content-Disposition` and no `Content-Security-Policy`; `htmlIsStillAnAttachmentUnderSandbox`; `uploadedHtmlClaimingVttParametersFoldsCase` (`TEXT/VTT; charset=utf-8` inline).
- [ ] **Step 3: Run** the three classes; expect red for the stated reasons.
- [ ] **Step 4: Implement** `ByteRanges` per the spec rules (single range only; every doubt is `Whole`; parse numbers with `Long.parseLong` guarded, overflow means ignore). In `MediaResourceServlet.serve`, after the 304/`Last-Modified` code and only when `served` is the original (no `?t=`, `?w=` rendition, no preview) and `MediaKinds.isAv(contentType, name)`: set `Accept-Ranges: bytes`, take the length from the file on disk (use the `FileContent`/`File` length the content manager exposes; fall back to `MediaFile.getLength()` only if it has none; the test above decides), call `decide`, and for `Slice` open the stream, `copy`, set 206 headers; for `Unsatisfiable` send 416 with `Content-Range: bytes */N`. `PASSIVE` gains `text/vtt`. No `Cache-Control` is added to public AV responses (decision: left alone; recorded in `media.md` by Task 9).
- [ ] **Step 5: Run green**, then `MediaResourceServlet*Test` and `MediaResponseHeadersTest` whole.
- [ ] **Step 6: Commit** `feat(media): HTTP byte ranges for video and audio, captions served inline`.

### Task 3: Sanitizer allow-list for media (group A, security boundary)

**Files:**
- Modify: `util/HTMLSanitizer.java`
- Test: `util/HTMLSanitizerMediaTest.java` (new; the existing `HTMLSanitizerTest` must pass untouched)

**Interfaces:**
- Produces: `HTMLSanitizer.sanitize` keeps exactly the table below; no new public API.

Allowed (spec table, and nothing else): `video` (`controls preload playsinline poster src` + globals), `audio` (`controls preload src` + globals), `source` (existing `srcset sizes type media` + `src`), `track` (`kind srclang label src`).

- [ ] **Step 1: Write failing tests** (each fails first; assert exact output strings, not just `contains`):
  - Allowed: `shortcodeStyleVideoSurvivesUnchanged` (`<video class="media-player" controls preload="metadata" playsinline poster="/h/mediaresource/p1?w=960"><source src="/h/mediaresource/v1" type="video/mp4"><track kind="captions" src="/h/mediaresource/c1" srclang="de" label="Deutsch"><a ...>x</a></video>`), `audioSurvivesUnchanged`, `figureWrapperSurvives`, `globalAttributesStayOnVideo` (class id lang dir title, a safe `style`), `videoInsideAnchorStillSanitized`, `posterWithTrueThumbnailQuerySurvives` (`?t=true`), `pictureSourceWithSrcsetUnchanged` (existing behaviour).
  - Forced values: `missingControlsIsAddedOnVideoAndAudio`, `controlsValueNormalisedToControls`, `preloadAutoBecomesMetadata`, `preloadMissingBecomesMetadata`, `preloadNoneKept`, `preloadMetadataKept`, `playsinlineNormalised`.
  - Refused (one test each, attribute or element gone, rest of the element intact): `autoplayDropped`, `loopDropped`, `mutedDropped`, `crossoriginDropped`, `controlslistDropped`, `disablepictureinpictureDropped`, `disableremoteplaybackDropped`, `widthAndHeightDropped`, `dataAttributesDropped`, `srcsetOnVideoDropped`, `defaultOnTrackDropped`, `onerrorOnVideoDropped`, `onloadstartOnAudioDropped`, `onerrorOnSourceDropped`, `scriptInsideVideoRemoved`, `iframeInsideVideoStripped`, `embedAndObjectInsideVideoStripped`.
  - URL policy refused (`src` gone, also for `poster`): `absoluteHttpsSrcDropped` (`https://evil/x.mp4`), `protocolRelativeSrcDropped` (`//evil/x.mp4`), `javascriptSrcDropped`, `dataSrcDropped` (`<audio src="data:audio/mp3;base64,...">`), `blobSrcDropped`, `pathOutsideMediaRouteDropped` (`/h/other/v1`), `dotDotDropped`, `percentEncodedTraversalIsDropped` (`%2e%2e`), `fragmentDropped`, `nonWQueryDropped` (`?x=1`), `posterWithOtherQueryIsDropped`, `queryWTooShortOrLongDropped` (`w=1`, `w=12345`), `trackSrcHttpsDropped`, `sourceSrcProtocolRelativeDropped`, `idOver64CharsDropped`, `backslashAndWhitespaceDropped`, `uppercaseSchemeJavascriptDropped`, `entityObfuscatedJavascriptDropped` (`&#x6A;avascript:`), `emptySrcDropped`.
  - Track: `kindCaptionsAndSubtitlesKept`, `kindMetadataDropped`, `kindChaptersDropped`, `kindDescriptionsDropped`, `srclangPatternEnforced` (`de`, `pt-BR` kept; `x y`, `<b>`, 20-char tag dropped), `labelLongerThan40Dropped`, `hostileLabelIsEncoded` (`"><script>`).
  - `styleWithExternalUrlIsDropped` (`style="background:url(//evil/x)"` on video), and `noOtherElementBehaviourChanged` (the full existing `HTMLSanitizerTest` plus a table-driven check that `canvas`, `embed`, `object`, `iframe`, `form`, `input`, `link`, `meta`, `base`, `svg` are still removed).
- [ ] **Step 2: Run** `mvn -pl app test -Dtest='HTMLSanitizer*Test'`; expect the allowed tests red (elements stripped today) and the forced ones red.
- [ ] **Step 3: Implement** in `HTMLSanitizer`: `allowElements("video","audio","track")`; a private `AttributePolicy MEDIA_URL` (whole-string match of `/(?:[A-Za-z0-9._~-]+/)*mediaresource/[A-Za-z0-9-]{1,64}` with optional `?w=\d{2,4}` or, poster only, `?t=true`; reject on any other character; evaluate the raw decoded attribute value as the OWASP engine hands it, so entity-obfuscated forms cannot slip through) applied to `src` on `video audio source track` and `poster` on `video`; `controls`/`playsinline` as boolean via a value-normalising policy; `preload` matching `metadata|none`; `track` `kind` matching `captions|subtitles`, `srclang` matching `[a-z]{2,3}(-[A-Za-z0-9]{2,8})*`, `label` max 40; one `ElementPolicy` for `video`/`audio` that adds `controls` and `preload="metadata"` when absent after attribute filtering. `allowStandardUrlProtocols()` stays; the media-URL policy is stricter and runs for these attributes. Do not allow `src` on any other element than listed. Pin the allowed set in a class comment so the next reader sees the table.
- [ ] **Step 4: Run green**, then `HTMLSanitizer*Test` whole and `BlockAssertions`-based tests (`mvn -pl app test -Dtest='*Shortcode*Test,HTMLSanitizer*'`).
- [ ] **Step 5: Commit** `feat(security): sanitizer admits same-origin video, audio, source and track, narrowly`.

### Task 4: Upload limits, V064, Global Config and meta (group B, after T1)

**Files:**
- Create: `bin/db/migrations/V064__upload_quota_3gb.sql` (number re-checked at task start)
- Modify: `config/runtimeConfigDefs.xml`, `business/FileContentManagerImpl.java`, `ui/controllers/MediaUploads.java`, `ui/restapi/v1/MetaApi.java` + `MetaDtos`, the eight bundles (`configForm.maxAvSize`, and the `error.upload.filemax` wording if it names a fixed kind), `docs/api` snapshot/`schema.d.ts` (generated)
- Test: `FileContentManagerTest` (extend), `MediaUploadsTest`, `UploadLimitsMigrationTest` (new, follows however `V061`'s migration is tested; find it with `git grep -l V061 app/src/test`), `MetaApiTest`, the Global Config/MCP settings tests that enumerate runtime properties (find with `git grep -l "uploads.file.maxsize" app/src/test`)

**Interfaces:**
- Consumes: `MediaKinds.isAv(contentType, fileName)` (Task 1).
- Produces: runtime property `uploads.av.maxsize` (float MB, default `90.00`, in the `uploadSettings` display group after `uploads.file.maxsize`); default of `uploads.dir.maxsize` becomes `3072.00`; `public static long MediaUploads.maxAvBytes()`; `MediaUploads.maxBytesFor(String contentType, String fileName)`; `MetaDtos.Limits` gains `uploadFileBytes` and `uploadAvBytes` (long) for the upload screen.

- [ ] **Step 1: Write failing tests:** `defaultsArePinned` (`runtimeConfigDefs` yields file 25.00, av 90.00, dir 3072.00), `avFileUsesTheAvLimit` (60 MB `.mp4` accepted with defaults), `sixtyMbPdfIsRefusedNamingTwentyFive` (`error.upload.filemax` args name `25.00`), `ninetyFiveMbMp4IsRefusedNamingNinety`, `captionsUseTheFileLimit` (a 30 MB `.vtt` is refused naming 25), `octetStreamMp4UsesTheAvLimit`, `sitesOwnFileLimitIsKept` (`uploads.file.maxsize` set to 7 stays 7 for a PDF; AV still 90), `avLimitIsEditableAtRuntime` (set `uploads.av.maxsize` to 200, a 150 MB mp4 passes; this is the Global Config path), `fileLimitAbove2GbDoesNotOverflow` (set `uploads.file.maxsize` to 3000; a 100 MB PDF is not refused), `replaceUsesTheSameKindAwareLimit` (`canReplace`), `quotaCountsAvBytes`. Migration: `raisesOnlyAnInstallStillOn1024`, `keepsASiteSetValue` (e.g. `2048.00`, `20.00`, `1024.50`), `secondRunChangesNothing`, `noRowIsNoOp`. Runtime settings: `globalConfigApiListsAvMaxsize`, `mcpConfigToolCanSetAvMaxsize` (parity: whatever lists/sets `uploads.file.maxsize` also lists/sets the new one), `metaReportsEffectiveLimits`.
- [ ] **Step 2: Run** and watch them fail (unknown property / default 1024).
- [ ] **Step 3: Implement.** `canStore` picks `maxFileMB` from `uploads.av.maxsize` when `MediaKinds.isAv(contentType, fileName)` and from `uploads.file.maxsize` otherwise (captions use the file limit); compute bytes as `long`, never `int`; the message arg is the limit that applied. `MediaUploads.maxBytesFor` mirrors the rule for callers that check before storing. Migration (V061's pattern, with its header comment style): `UPDATE pressroom_properties SET value = '3072.00' WHERE name = 'uploads.dir.maxsize' AND value = '1024.00';` An install with no `uploads.av.maxsize` row is seeded by `initializeMissingProps` at start (test it: `missingAvRowIsSeededWithNinety`). Copy bundle keys into all eight files (English text may stand in non-English files, as phase 3/4 did).
- [ ] **Step 4: Run green**: the classes above, `MessageKeyTest`, `MessagePlaceholderContractTest`, `MessageFormatRegressionTest`, then the migration appliers' test (`DatabaseInstaller`, harness).
- [ ] **Step 5: Commit** `feat(media): uploads.av.maxsize (90 MB), per-blog quota default 3 GB, limits in meta`.

### Task 5: `[video id=]` and `[audio id=]` handlers, schemas and styles (group B, after T1 and T3)

**Files:**
- Create: `business/shortcodes/AvMarkup.java`, `AudioShortcode.java`; tests `VideoMediaShortcodeTest`, `AudioShortcodeTest`
- Modify: `VideoShortcode.java`, `ShortcodeExpander.java` (`builtIn`), `block-schemas.json`, `weblog.vm` (showBlockStyles macro + markup comment), eight bundles (`shortcode.video.captions`, `shortcode.video.download`, `shortcode.audio.label`, `shortcode.audio.download`, field labels as the schema needs), `BlockClassContractTest`, `BlockThemeRenderingTest`, `BlockStylesThemeContractTest`, `VideoShortcodeTest` (unchanged; run), `ShortcodeExpanderTest` (cards listed)

**Interfaces:**
- Consumes: `MediaKinds.kindOf/canonicalType` (T1); sanitizer table (T3, for the survive tests); `PublicMedia.resolve`; `GalleryMarkup.fileNameAsAlt`; `URLStrategy.getMediaFileURL(weblog, id, false)` root-relative.
- Produces: `public VideoShortcode(Weblogger)` (the no-arg constructor stays, and then `id` alone returns null); `public AudioShortcode(Weblogger)`; `AvMarkup.figure(boolean video, String src, String type, String poster, Track track, String title, String captionHtml, String fallbackText)`; `record AvMarkup.Track(String src, String lang, String label)`. Classes emitted: `media media-video media-audio media-player media-caption media-fallback`.

Decisions (spec "Left to the builder"): **one registered `video` handler dispatching on attributes**: `url` non-blank runs the existing code path untouched; else `id` non-blank runs the new path; else null. The Video card's form carries both `url` and `id` fields (embed URL for YouTube/Vimeo or an uploaded file); `url` and `id` together means `url` wins. `ShortcodeContext` is checked for a feed/email flag: if it exists, the handler emits only the fallback link there (`rendersFallbackLinkInFeeds`); if it does not, root-relative output is accepted and the test `rendersRootRelativeUrlsEverywhere` pins that.

- [ ] **Step 1: Write failing tests.** `VideoMediaShortcodeTest`: `mp4RendersTheFigure`, `webmRendersWithVideoWebmType`, `figureSurvivesTheSanitizerUnchanged` (`BlockAssertions.assertSurvivesSanitizer`, with poster and captions), `playerHasControlsPreloadMetadataPlaysinlineNeverAutoplay` (asserts the absence of `autoplay loop muted`), `posterUsesThe960Rendition` (`poster="/h/mediaresource/p1?w=960"`), `unresolvablePosterDropsOnlyThePoster` (unknown, private, other weblog's, non-image), `captionsAddOneTrack` (`kind="captions" srclang="de" label="Deutsch"` for `lang="de" label="Deutsch"`), `badCaptionsIdDropsOnlyTheTrack` (unknown, private, foreign, wrong kind), `langPatternElseWeblogLanguage` (`lang="x y"` uses the weblog's), `labelDefaultsFromMessageKeyInWeblogLocale`, `labelLongerThan40IsTruncatedOrDefaulted` (decide: truncated at 40), `titleDefaultsToFileNameAsWords`, `titleIsEncodedOnce` (`<script>`, quotes, `&`, non-ASCII), `bodyIsTheCaption` (Markdown through `BlockMarkup.body`), `unknownIdRendersEmptyAndReportsTheRead` (`ShortcodeReads` records the owner; degraded output not cached), `privateIdRendersEmptyAndReports`, `foreignIdRendersEmptyAndReports`, `wrongKindRendersEmpty` (an audio, image or vtt id in `[video]`), `blankIdLeavesTextAsWritten` (null), `idWithNoWeblogContextRendersEmpty`, `fixedAttributesCannotBeSetByTheAuthor` (`[video id= autoplay loop muted preload="auto" controls="false"]` output unchanged from the plain one), `urlWithoutIdIsTheOldHandler`, `urlWinsWhenBothGiven`, `youtubeOutputIsByteIdentical` (characterisation test: javadoc says it passes against the old code; compare with a literal captured from `sites-p4`), `ShortcodeExpanderTest.videoRegistersOnce`. `AudioShortcodeTest`: `mp3M4aOggRenderAudioControlsPreloadMetadata` (types `audio/mpeg`, `audio/mp4`, `audio/ogg`), `survivesTheSanitizer`, `videoIdRendersEmpty` (and reports), `imageIdRendersEmpty`, `noPosterNoTrackAttributesAreIgnored`, `bodyIsTheCaption`, `blankIdLeavesTextAsWritten`, `unknownPrivateForeignRenderEmptyAndReport`. `BlockClassContractTest`: add `[video]`/`[audio]` variants (with poster, captions, caption body) to `EVERY_VARIANT` so the emitted `media*` classes equal the styled ones. `BlockThemeRenderingTest`/`BlockStylesThemeContractTest`: the new classes are present in the shared macro, only `--pb-*` properties with fallbacks are used (`videoRulesUseOnlyPbProperties`), and no new `--pb-` property is introduced.
- [ ] **Step 2: Run** the new classes plus `VideoShortcodeTest`; expect red for the stated reasons (no handler, no classes).
- [ ] **Step 3: Implement.** `AvMarkup.figure` builds the markup in the spec through `BlockMarkup`; the player gets `title` from the title. Card for `video` becomes `.withSchema()` with fields `id`, `poster`, `captions`, `lang`, `label`, `url`, body; `audio` card `.withSchema()` with `id` and body. `ShortcodeExpander.builtIn` constructs `new VideoShortcode(weblogger)` and `new AudioShortcode(weblogger)`. Styles in the showBlockStyles macro, spec "Block styling": video `width:100%; height:auto; aspect-ratio:16/9; background:var(--pb-ink,#000); border-radius:var(--pb-radius,6px)`, audio `width:100%`, caption `color:var(--pb-ink-soft,...)`, figure margin from `--pb-gap`; update the macro's markup comment (never the macro's literal name).
- [ ] **Step 4: Run green**: the new tests, `BlockClassContractTest`, `BlockThemeRenderingTest`, `BlockStylesThemeContractTest`, `ShortcodeExpander*Test`, `VideoShortcodeTest`, the i18n ratchets, and the Velocity grep (`grep -rn "showBlockStyles" app/src/main/webapp`).
- [ ] **Step 5: Commit** `feat(sites): [video id=] and [audio id=] block handlers and styles`.

### Task 6: `media-src 'self'` in every theme (group C, alone, after T5)

**Files:**
- Modify: every file `grep -rn "Content-Security-Policy" app/src/main/webapp/themes` finds (21 on master with the `site` theme: five themes times `weblog permalink page searchresults preview`, plus `frontpage/_header.vm`; the grep decides, not this list), and the pinned CSP constants in the rendering tests listed in File Structure
- Test: `ThemeCspCoverageTest` (extend), per-theme rendering tests, new `ThemeMediaCspTest`

- [ ] **Step 1: Write failing tests:** `everyShippedThemePolicyAllowsOwnOriginMedia` (every template's policy contains `media-src 'self'` directly after `img-src * data:;`), `noThemeAllowsMediaFromAnyOtherSource` (the only `media-src` token is `'self'`: no `*`, no `https:`, no `data:`, no second `media-src`), `changedLinesEqualMatches` (the count of templates with the CSP equals the count of templates with `media-src`), `renderedPagePolicyPermitsThePlayerSource` per theme (render a page with a `[video]` through the real theme rendering fixtures and assert the policy's `media-src` covers the player's origin, i.e. `'self'` with a root-relative `src`), and update each pinned constant in the rendering tests (red until the templates change).
- [ ] **Step 2: Run** `mvn -pl app test -Dtest='ThemeCspCoverageTest,ThemeMediaCspTest,*ThemeRenderingTest,FrontpageRenderingTest,PreviewShellRenderingTest,AnalyticsTrackingRenderingTest,MapAssetsRenderingTest'`; red.
- [ ] **Step 3: Implement:** insert `media-src 'self';` directly after `img-src * data:;` in each template; the diff is one phrase per file. Admin/installer JSPs and `MediaResponseHeaders` per-response policies are untouched; custom imported themes are not edited. Base pinned and verified per `build-and-ci.md` before dispatch: no other task may be editing templates.
- [ ] **Step 4: Run green** (command above plus `ThemeManager*Test` and the full theme rendering set under the lock).
- [ ] **Step 5: Commit** `feat(themes): media-src 'self' in every shipped theme's policy`.

### Task 7: Streaming import by URL for video, audio and captions (group B, after T1 and T4)

**Files:**
- Create: `business/fetch/FetchedFile.java`; tests `FetchedFileTest`
- Modify: `business/fetch/RemoteImageFetcher.java`, `business/ContentHashes.java`, `ui/controllers/MediaUploads.java` (`Source.of(String, String, Path, long)`), `ui/restapi/MediaImports.java`, `ui/restapi/v1/MediaApi.java`, `ui/restapi/mcp/McpToolCatalog.java` (description only: lists the types), `docs/api` snapshot; tests `RemoteImageFetcherTest`, `MediaImportsTest`, `MediaApiTest`, `McpToolCatalogTest`, `ContentHashesTest`

**Interfaces:**
- Consumes: `MediaKinds` (T1), `MediaUploads.maxAvBytes()`/`maxFileBytes()` (T4).
- Produces:
  - `public record FetchedFile(String fileName, String contentType, Path path, long size, String sha256Hex) implements AutoCloseable` (`close()` deletes the temp file quietly).
  - `public FetchedFile RemoteImageFetcher.fetchMedia(String rawUrl, long fileMaxBytes, long avMaxBytes, String preferredName) throws FetchRefusal` (same address/port/redirect/deadline rules as `fetchFile`; streams the body to a temp file while hashing; reads the first 4,096 bytes, sniffs, then applies the cap: `avMaxBytes` when the bytes are AV (leading-bytes recognition below), else `fileMaxBytes`; refuses at the first byte over the cap that applies; never allocates a body-sized array).
  - `public static String ContentHashes.sha256Hex(InputStream)`.
  - `MediaImports.importFile` uses `fetchMedia` for every file import (so a PDF import streams too); `importImage` keeps `byte[]` (images stay at the file limit).

Recognition by leading bytes only, never by header or URL: `ftyp` box at offset 4 gives MP4 or M4A (brand `M4A `/`M4B ` gives audio/mp4, else video/mp4); EBML `1A 45 DF A3` gives WebM; `ID3` or MPEG frame sync (`FF Ex/Fx`) with a plausible header gives MP3; `OggS` gives OGG; `WEBVTT` (optional BOM) followed by whitespace gives captions. The canonical type and extension are then set from `MediaKinds`; unrecognised bodies fall back to today's `fetchFile` rules (sniffed image/PDF, header type, URL extension) and the upload rules decide.

- [ ] **Step 1: Write failing tests** (`RemoteImageFetcherTest`, reusing its local-server fixtures): `importsMp4WebmMp3M4aOggAndVttByBytes` (each with a lying header and a lying URL extension), `htmlClaimingVideoIsRefused` (200 `text/html` body under `video/mp4` header: not stored as video; goes through the forbidden-extension rule as before), `exeNamedMp4IsNotRecognised`, `privateAddressIsRefused`, `portOtherThan80Or443IsRefused`, `redirectLoopIsRefused`, `oversizeAvIsRefusedAtTheFirstByteOver` (cap 90 MB; use a small cap in the test: a body of cap+1 bytes is refused after reading cap+1, not after the whole body; Content-Length over cap refused before the body), `nonAvOversizeUsesTheFileLimit` (a PDF past 25 MB, under 90, is refused naming 25 while an MP4 of the same size passes), `contentLengthLiesLowStillCapped`, `slowBodyHitsTheDeadline`, `tempFileIsDeletedOnEveryExit` (success then `close`, refusal, cancellation, exception mid-body: the temp directory is empty), `tempFileUsedAndNoBodySizedArray` (assert the returned `path` exists and, in a test with a 64 MB-equivalent body at a lowered `-Xmx` guard or by asserting `fetchMedia` never calls `readUpTo`/`ByteArrayOutputStream`: pin whichever is deterministic and say which in the javadoc), `hashMatchesTheBytes` (`sha256Hex` equals `ContentHashes.sha256Hex(byte[])` of the same body). `MediaImportsTest`: `importedMp4IsStoredWithCanonicalTypeAndExtension`, `sameBytesMatchTheExistingFile` (dedupe by hash without reading the file twice into memory), `importRefusedLogsOutcomeRefused`, `quotaExceededIsReportedAsQuota`, `importOfForbiddenExtensionIsRefusedByUploadRules`. `MediaApiTest`/`McpToolCatalogTest`: `restImportAcceptsVideoUrl`, `mcpMediaImportDescriptionListsTheTypes` (mp4, webm, mp3, m4a, ogg, vtt), `mcpInstructionsStillWithin3000` (`McpInstructionsTest`: untouched, runs).
- [ ] **Step 2: Run** the classes; red.
- [ ] **Step 3: Implement** `fetchMedia` over the existing `download` plumbing (a sibling to `readCapped` that writes to `Files.createTempFile` under `java.io.tmpdir` with owner-only permissions, `DigestInputStream`, deleting the file on any throw; the "not closed here" comment about the response stream applies). `MediaUploads.Source` gains the `Path` factory (`openStream` = `Files.newInputStream`); confirm `MediaFile.setInputStream` consumers stream to disk and do not buffer (`JPAMediaFileManagerImpl`; if one buffers a `byte[]`, fix it, never enlarge a buffer). `MediaImports.run` closes the `FetchedFile` in `finally`.
- [ ] **Step 4: Run green**, plus `EntryImports*Test` (image imports unchanged) and the SSRF test set.
- [ ] **Step 5: Commit** `feat(media): import video, audio and captions by URL, streamed to a temp file`.

### Task 8: Editor Insert cards, forms and chooser (group D, after T4 and T5)

**Files:**
- Modify: `editor/blockSchemas.ts`, `editor/shortcodeCards.ts`, `editor/mediaInsert.ts`, `screens/media/MediaChooser.tsx`, `screens/media/MediaUpload.tsx`, the EntryEditor/PageEditor `choose` callers if the signature changes, openapi `schema.d.ts`; `app/src/test/resources/shortcodes/block-forms.json`
- Test: `blockSchemas.test.ts`, `mediaInsert.test.ts`, `MediaChooser.test.tsx`, `MediaUpload.test.tsx`, `shortcodeCards.test.ts`; Java `BlockFormFixturesTest`, `BlockSchemasMirrorTest` (whichever pins JSON against TS)

**Interfaces:**
- Consumes: schemas from T5 (`block-schemas.json` is the source; the TS mirror matches byte for byte per the existing mirror test); `meta.limits.uploadFileBytes`/`uploadAvBytes` (T4).
- Produces: `mediaInsertText(media: Pick<MediaChoice, 'id' | 'isImage' | 'contentType' | 'name'>): string | null` (`[video id=".."]`, `[audio id=".."]`, `[image ..]`, `[file ..]`; a `.vtt` returns null, not insertable alone); `MediaChooser` prop `kinds?: 'video' | 'audio' | 'captions' | 'image'` filtering the list by `MediaKinds`-equivalent content types.

- [ ] **Step 1: Write failing tests:** `mediaInsert.test.ts`: `videoFileInsertsVideoShortcode` (mp4, webm, `video/x-m4v`), `audioFileInsertsAudioShortcode` (mp3, m4a incl. `audio/x-m4a`, ogg), `vttIsNotInsertable`, `extensionFallbackWhenTypeMissing`, `imageAndFileUnchanged` (the phase 4 cases pass untouched), `unsafeIdStillThrows`. `shortcodeCards.test.ts`: `insertMenuListsVideoAndAudioCardsWithForms`. `blockSchemas.test.ts`: `videoAndAudioSchemasMirrorTheJson`, `videoFormHasIdPosterCaptionsLangLabelUrlAndCaption`, `audioFormHasIdAndCaption`, `videoFieldsUseChoosersFiltered` (id video-only, poster image, captions `.vtt` only). `block-forms.json` cases (read by Java and Vitest): `video with poster, captions, lang, label and a caption body`, `video url only (embed) round-trips`, `video with an unknown attribute keeps it` (e.g. `autoplay` typed by hand survives the form round-trip as an extra, and the form never writes it itself), `audio with a caption`. `MediaChooser.test.tsx`: `videoKindShowsOnlyVideoFiles`, `captionsKindShowsOnlyVtt`, `selectingAVideoInsertsVideoShortcode`. `MediaUpload.test.tsx`: `showsTheAvLimitForAnMp4` (90 MB), `showsTheFileLimitForAPdf` (25 MB), `refusesLocallyAboveTheLimitWithTheSameMessage` (no request sent, the message names the applicable limit and mentions the LAN route is in the docs), `showsNothingWhenMetaHasNoLimits`. Caption nudge (Question 6 working answer: nudge, no warning): `captionsFieldHelpNudgesWithoutBlocking` (help text present; the form can be submitted without captions).
- [ ] **Step 2: Run** the vitest files alone (`vitest.mjs run <file>`); then red Java fixtures test.
- [ ] **Step 3: Implement** the TS mirror exactly from the JSON, chooser filters from content types (video: `video/*`; audio: `audio/*`; captions: `text/vtt` or `.vtt`), the limit text beside the file input from meta, using the `error.upload.filemax` wording for the refusal. Bundle strings for new labels go through the existing front-end message mechanism and the eight server bundles if the schema labels live there.
- [ ] **Step 4: Run green**: touched vitest files, then the whole vitest run under the lock to check floors (lines 98.2 / branches 91.3) and eslint with `--max-warnings=0`; `BlockFormFixturesTest` and the mirror test in Java.
- [ ] **Step 5: Commit** `feat(admin): Insert menu Video and Audio, chooser kinds, upload limit shown`.

### Task 9: Operator and author docs, release note (group E, after all)

**Files:**
- Modify: `docker_deployment.md`, `docs/dev/media.md`, `docs/dev/content-features.md`, `docs/dev/api.md`, `docs/api/README.md`, `docs/releases/<next>.md` (latest existing is 0.19.0; use the file the release flow names for this change), `docs/dev/README.md` only if an index line is needed

- [ ] **Step 1:** `docker_deployment.md`: a "Large uploads" paragraph beside "Behind a tunnel or a proxy" (the tunnel's 100 MB body cap, the 90 MB default and why, raising `uploads.av.maxsize` in Global Config, uploading over the LAN at `http://<host>:<SITE_HTTP_PORT>` in the admin or `curl -F` with an API token); **verify by hand on the LAN origin that login, CSRF and the SPA work, and document what does not** (generated links follow the absolute URL setting, not the upload origin). "Backup and restore": media volumes grow by video size; `backup.sh` tars `mediafiles`/`uploads` into one `volumes-<timestamp>.tar.gz` and compression does nothing for MP4/WebM/MP3; formula `disk >= media + BACKUP_RETENTION_DAYS x media`; check `df` on docker1 before enabling video; the tar of live multi-GB files lengthens the backup window. Cloudflare terms note (short first-party clips, longer embedded; re-check current terms).
- [ ] **Step 2:** `docs/dev/media.md`: the `MediaKinds` table, Range rules and the decisions (single range only, `If-Range` date only, 416, no `Cache-Control` added, length from disk), `uploads.av.maxsize`, quota 3 GB and V064, no derived files for video (replace/delete already removes the one file), captions inline, streaming import and temp files. `content-features.md` "Shortcodes": both shortcodes, the sanitizer table, the fixed attributes, CSP `media-src 'self'` in every shipped theme. `api.md`: media import types, limits in `meta`, MCP description. `docs/api/README.md` "Page blocks": both shortcodes, types, size limits, and the web-ready advice (H.264/AAC, 1080p at most, about 5 Mbit/s, `ffmpeg -i in.mov -c:v libx264 -preset slow -crf 23 -vf scale=-2:1080 -c:a aac -b:a 128k -movflags +faststart out.mp4`).
- [ ] **Step 3:** Release note: video and audio, `uploads.av.maxsize`, **the per-blog default rises to 3 GB for installs that never set it** (and that backups grow with it), the 25 MB file default unchanged.
- [ ] **Step 4: Run** `grep -rn "uploads.av.maxsize" docs docker_deployment.md` (every doc agrees on 90 and 3072) and the docs-lint tests if any (`mvn -pl app test -Dtest='*Docs*Test,*Readme*Test'`).
- [ ] **Step 5: Commit** `docs: video and audio, large uploads, backup growth`.

### Task 10: Integration and browser IT (group E, after all)

**Files:**
- Create: `app/src/test/java/com/wikantik/pressroom/it/VideoAudioIT.java` (follow the existing IT harness in `docs/dev/browser-its.md`; both context paths)
- Modify: `app/src/test/java/.../ui/rendering/ThemeVideoRenderingTest.java` (new, cross-theme)

- [ ] **Step 1: Write failing tests.** `ThemeVideoRenderingTest`: for each shared theme (journal, portfolio, travel, frontpage, site) render a post with `[video id= poster= captions=]` and `[audio id=]` through the real pipeline: `playerSurvivesSanitizerInEveryTheme`, `policyPermitsOwnOriginMediaInEveryTheme` (criterion 8's rendered-page clause), `theStylesheetStylesTheFigureInEveryTheme`, `usesOnlyPbProperties`. `VideoAudioIT`: `pageWithAVideoShowsAPlayer` (a small generated MP4/WebM fixture, uploaded through the real upload path), `rangedRequestReturns206` (an HTTP request with `Range: bytes=0-99`, then `Content-Range` and body length 100), `seekingDoesNotFail` (play to one second, set `currentTime`, read it back, `error` null), `figureStaysWithinItsColumnAt360And1280` (`scrollWidth <= clientWidth` for the page and the figure), `privateMediaIs404ToAnAnonymousBrowser`, `uploadScreenShowsTheAvLimit`, `insertMenuInsertsVideoShortcode`. Both `-Dit.context.path` values (`/` and `pressroom`).
- [ ] **Step 2: Run** the unit class, then `flock /tmp/claude-1000/pressroom-build.lock timeout 2400 mvn verify -Pit -Dit.test=VideoAudioIT` (and again with `-Dit.context.path=pressroom`); expect red until everything is merged, then green.
- [ ] **Step 3:** Fix only test-fixture problems here; a product defect found goes back to the owning task (reopen it), never patched ad hoc.
- [ ] **Step 4: Full gates, once, under the lock:** `mvn clean verify` (JaCoCo floors and both package rules, PMD, CPD, SpotBugs, `-Xlint`, vitest floors), `bin/check-diff-coverage.sh`, `QualityGatePomTest`. Expected: all green; a mechanical-sweep diff-coverage miss is accepted, never padded with assertion-free tests.
- [ ] **Step 5: Commit** `test(it): video and audio across themes and both context paths`. File the field report (`file_agent_report`, workspace `pressroom`) at the end of the phase.

---

## Acceptance criteria coverage

| # | Test(s) |
|---|---|
| 1 | T5 `mp4RendersTheFigure`, `webmRendersWithVideoWebmType`, `figureSurvivesTheSanitizerUnchanged`, `playerHasControlsPreloadMetadataPlaysinlineNeverAutoplay` |
| 2 | T5 `posterUsesThe960Rendition`, `captionsAddOneTrack`, `unresolvablePosterDropsOnlyThePoster`, `badCaptionsIdDropsOnlyTheTrack`, `unknownIdRendersEmptyAndReportsTheRead`, `blankIdLeavesTextAsWritten` |
| 3 | T5 `mp3M4aOggRenderAudioControlsPreloadMetadata`, `videoIdRendersEmpty` |
| 4 | T5 `youtubeOutputIsByteIdentical`, `VideoShortcodeTest` unchanged |
| 5 | T3 whole class, existing `HTMLSanitizerTest` untouched, `noOtherElementBehaviourChanged` |
| 6 | T2 `ByteRangesTest`, `MediaResourceServletRangeTest` (incl. `thumbnailAndRenditionIgnoreRange`, `privateDirectoryAnonymousIs404WithAndWithoutRange`) |
| 7 | T2 `vttIsInlineWithNosniff`, `htmlIsStillAnAttachmentUnderSandbox`; T1 `vttAndM4aGetCanonicalStoredTypes` |
| 8 | T6 `everyShippedThemePolicyAllowsOwnOriginMedia`, `noThemeAllowsMediaFromAnyOtherSource`, pinned constants; T10 `policyPermitsOwnOriginMediaInEveryTheme` |
| 9 | T5 `BlockClassContractTest`, `videoRulesUseOnlyPbProperties`; T10 `figureStaysWithinItsColumnAt360And1280`, `usesOnlyPbProperties` |
| 10 | T4 `avFileUsesTheAvLimit`, `sixtyMbPdfIsRefusedNamingTwentyFive`, `ninetyFiveMbMp4IsRefusedNamingNinety`, `sitesOwnFileLimitIsKept`, `defaultsArePinned`; T8 `showsTheAvLimitForAnMp4` |
| 11 | T7 `importsMp4WebmMp3M4aOggAndVttByBytes`, SSRF refusals, `oversizeAvIsRefusedAtTheFirstByteOver`, `htmlClaimingVideoIsRefused`, `tempFileUsedAndNoBodySizedArray` |
| 12 | T8 `insertMenuListsVideoAndAudioCardsWithForms`, chooser and `block-forms.json` cases (Java + Vitest) |
| 13 | T9 steps 1-4 (doc greps) |
| 14 | T10 `VideoAudioIT` (`rangedRequestReturns206`, `seekingDoesNotFail`), both context paths |
| 15 | T10 step 4 |
| Jake: configurable limits, quota raise | T4 `avLimitIsEditableAtRuntime`, `globalConfigApiListsAvMaxsize`, `mcpConfigToolCanSetAvMaxsize`, migration tests |

## Self-review notes

- Spec said "no migration"; Jake's binding (quota follows V061) requires V064, reserved with a re-check at task start.
- The spec says the site theme lives on `sites-p2`; it is already on master, so T6 counts five themes.
- The spec's "suggested groups" are followed, except styles move into T5 (the class contract test is bidirectional) and the CSP sweep stays alone in T6.
