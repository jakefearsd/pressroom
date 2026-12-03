# Rich editor, stage 1: fixes and the real-width preview. Implementation plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** The editor's preview shows a page as a visitor's desktop or phone would, the two panes find each other, a draft page has a full-page preview, and the evaluation's small defects are gone.

**Architecture:** The three-way editor mode becomes two settings (preview Off/Side/Full, width Phone/Desktop). The preview iframe is laid out at a device width and scaled to fit. A page previews in a page-shaped theme shell. The server marks where rendered blocks came from (a class per block, on request), and the editor maps those offsets through later edits for click-to-find and scroll sync. No Rich mode yet: the editor is Source throughout.

**Tech Stack:** React 19 + TypeScript (Vitest, Testing Library), CodeMirror 6, Spring Boot 4.2 / Java 25, commonmark-java 0.33.0, Velocity themes, Selenide browser ITs.

**Spec:** `docs/superpowers/specs/2026-12-02-rich-editor-phase1-design.md`, "Stage 1" (sections 1.1 to 1.11) and its acceptance criteria. Read it with this plan.

## Global Constraints

- Test first: write the failing test, run it, see it fail for the stated reason, then the code (CLAUDE.md).
- Never commit unless the task's last step says so; never push. Work on `master` unless dispatched into a worktree with a pinned base (`docs/dev/build-and-ci.md`, "Parallel agents in worktrees").
- One heavy Maven run at a time on this machine: `flock /tmp/claude-1000/pressroom-build.lock mvn ...`. A single `-Dtest=` class and a single Vitest file are exempt.
- Frontend commands run in `app/frontend`. One Vitest file: `npx vitest run test/admin/editor/<file>`. All frontend gates: `npm test`. Types and bundle: `npm run build`.
- One Java class: `mvn -pl app test -Dtest=<Class>`. One browser IT: `mvn verify -Pit -DskipUnitTests=true -Dit.test=<Class>`; add `-Dit.context.path=pressroom` for the second context path.
- Every new message key goes in all 8 `ApplicationResources*.properties` bundles (`MessageKeyTest`); a composed key is listed in a comment where it is composed.
- `window.pressroomGetEntryText`, `pressroomSetEntryText`, `pressroomUploadImages` stay.
- A selector an IT or `Routes` pins is renamed only together with its pin, in one commit.
- Name every `@RequestParam` and `@PathVariable`.
- A zero-argument Velocity macro is never written bare in a template comment.
- Rendered HTML never enters the admin document: only the sandboxed iframe receives it.
- The published HTML of any text is byte for byte what it is today.
- PMD, CPD, SpotBugs: zero violations; javac zero warnings; JaCoCo and Vitest floors hold; diff coverage about 90%.
- Device widths are exactly 1280 (Desktop) and 390 (Phone). The surface minimum height is 420px.

## Review Focus

1. **A pane narrower than 390px** (a small window in Side): the Phone frame scales down rather than overflowing sideways. Test in Task 2.
2. **A response that arrives after a newer one**, or after the author typed more: the older HTML is never shown, and a click maps to the right line of the current text. Tests in Task 6.
3. **Text with CRLF line ends, or a shortcode inside a code fence**: marks carry offsets into the text as submitted, and a fenced tag gets no mark. Tests in Task 5.
4. **A weblog on a custom theme, or a theme with no page shell**: the shared fallback serves and the preview still fills. Test in Task 4.
5. **A title with markup characters** (`<b>`, `&`): the shell shows them as text. Test in Task 4.

---

## File structure

| File | Responsibility |
|---|---|
| `app/frontend/src/admin/editor/previewSettings.ts` (new) | The two stored settings, their defaults, the migration from the old key |
| `app/frontend/src/admin/editor/previewScale.ts` (new) | Pure: device width and pane width to a scale and an offset |
| `app/frontend/src/admin/editor/previewSync.ts` (new) | Pure: map a rendered offset through later edits; anchors to scroll positions |
| `app/frontend/src/admin/editor/InsertMenu.tsx` (new) | The Insert menu, extracted from `EditorSurface.tsx` |
| `app/frontend/src/admin/editor/EditorSurface.tsx` | Hosts the controls; loses the mode logic and the menu markup |
| `app/frontend/src/admin/editor/PreviewPane.tsx` | The frame, its scale, the sequence number, the click and anchor messages |
| `app/frontend/src/admin/editor/shortcodeCards.ts` | `group` on every card |
| `app/src/main/webapp/pressroom-ui/styles/pressroom-editor.css` | Surface height, pane scrolling, the scaled frame |
| `.../business/shortcodes/SourceMap.java` (new) | Top-level replacements the expander made: source range to output range |
| `.../business/SourceMarks.java` (new) | Adds and strips the `pr-src-<offset>` class |
| `.../business/shortcodes/ShortcodeExpander.java`, `MarkdownRenderer.java`, `EntryRenderer.java` | A marked variant of each step |
| `.../ui/restapi/dto/EntryDtos.java`, `v1/PagesApi.java`, `v1/EntriesWriteApi.java` (or wherever entry preview lives) | `sourceMarks` on the preview request |
| `.../ui/rendering/servlets/PreviewServlet.java`, `ui/rendering/util/WeblogPreviewRequest.java` | `kind=page` shell; `previewPage=<id>` |
| `app/src/main/webapp/WEB-INF/velocity/templates/weblog/previewPage.vm` (new), `themes/site/previewPage.vm` (new), `themes/site/theme.xml` | The page shells |
| `app/src/main/webapp/WEB-INF/velocity/weblog.vm` | The shell script (title, inert links, click and anchor messages); timeline width |
| `app/frontend/src/admin/screens/pages/PageEditor.tsx`, `PagesList.tsx` | Full preview link; navigation fields |

---

### Task 0: Design the controls and the timeline (no code)

**Files:**
- Modify: `docs/design/editor/editor-writing-surface.html`
- Modify: `docs/design/site/site-blocks.html`

Standing ruling: the look is settled in the design project first.

- [ ] **Step 1:** In `editor-writing-surface.html`, replace the Write/Split/Preview control with two segmented controls in the same quiet style: "Preview: Off | Side | Full" and, shown only when the preview is on, "Phone | Desktop". Show the Insert menu with its two group labels, "Page blocks" and "Content", as caps-label headers.
- [ ] **Step 2:** In `site-blocks.html`, redraw the timeline at 1280px so its events fill the site column, with event text held to about 46rem.
- [ ] **Step 3:** Show both to Jake and wait for his yes before Task 1 and Task 9. Record his changes in the two files.
- [ ] **Step 4:** Commit: `docs(design): preview controls, grouped insert menu, wide timeline`.

---

### Task 1: Preview settings and a surface with a height

**Files:**
- Create: `app/frontend/src/admin/editor/previewSettings.ts`
- Modify: `app/frontend/src/admin/editor/EditorSurface.tsx`, `app/src/main/webapp/pressroom-ui/styles/pressroom-editor.css`
- Test: `app/frontend/test/admin/editor/previewSettings.test.ts`, `editorSurface.test.tsx`
- Modify (pins): every IT that names `#editorMode` or `[data-mode=...]` (`grep -rn "editorMode\|data-mode" it-selenium/src/test/java`), in the same commit

**Interfaces:**
- Produces:
  ```ts
  export type PreviewPlace = 'off' | 'side' | 'full';
  export type PreviewWidth = 'phone' | 'desktop';
  export interface PreviewSettings { place: PreviewPlace; width: PreviewWidth; }
  export const DEVICE_WIDTH: Record<PreviewWidth, number>; // { phone: 390, desktop: 1280 }
  export function readPreviewSettings(storage: Storage, contextPath: string): PreviewSettings;
  export function writePreviewSettings(storage: Storage, contextPath: string, s: PreviewSettings): void;
  ```
  Storage key `pressroom.editor.preview.v2:<contextPath>`, value JSON. The surface element carries `data-preview="off|side|full"`; the controls are `#editorPreviewPlace` and `#editorPreviewWidth`, each a `radiogroup` of buttons with `data-value`.

- [ ] **Step 1: Write the failing tests** in `previewSettings.test.ts`:
  - `defaults are off and desktop`: empty storage gives `{place:'off', width:'desktop'}`.
  - `the old mode migrates`: with `pressroom.editor.mode.v1:<ctx>` holding `write`, `split`, `preview`, the result's `place` is `off`, `side`, `full`; `width` is `desktop`.
  - `the new key wins over the old`.
  - `a corrupt or unknown value falls back to the defaults`.
  - `a storage that throws on read or write is tolerated` (returns defaults; write does not throw).
- [ ] **Step 2:** Run `npx vitest run test/admin/editor/previewSettings.test.ts`. Expected: FAIL, module not found.
- [ ] **Step 3:** Implement `previewSettings.ts`.
- [ ] **Step 4:** Run it. Expected: PASS.
- [ ] **Step 5: Write the failing surface tests** in `editorSurface.test.tsx`:
  - `the preview control has Off, Side and Full and stores the choice`.
  - `the width control shows only while the preview is on`.
  - `in Full the write pane is hidden and the editing tools are disabled` (`disabled` on every `.editor-tool` with a `data-cmd` other than `help`).
  - Update existing tests that click a mode button to the new controls.
- [ ] **Step 6:** Run `npx vitest run test/admin/editor/editorSurface.test.tsx`. Expected: FAIL on the new control ids.
- [ ] **Step 7:** In `EditorSurface.tsx`, replace `Mode`, `readMode` and the `#editorMode` group with the two controls from `previewSettings.ts`; pass `visible={place !== 'off'}` and `width` to `PreviewPane`. Message keys: `editor.preview` (group label), `editor.preview.off|side|full`, `editor.preview.width`, `editor.preview.width.phone|desktop`; remove `editor.mode*` from all bundles.
- [ ] **Step 8:** In `pressroom-editor.css`: `.editor-surface` is a column flex container with `height: max(420px, calc(100vh - <offset>))` (measure the offset of the surface top in the entry and page editors and use one token); `.editor-panes` takes the remaining height with `min-height: 0`; `.editor-write` and `.editor-preview-pane` each `overflow: auto; min-height: 0`; grid columns `1fr` for off and full, `minmax(0,1fr) minmax(0,1fr)` for side; the write pane is `display:none` in full. Replace every `[data-mode=…]` selector. Keep the 760px stacking rule for side.
- [ ] **Step 9:** Update the IT pins found by the grep to the new selectors (`MarkdownPreviewIT` and the block ITs switch to Side or Full through `#editorPreviewPlace [data-value=…]`).
- [ ] **Step 10:** Add to `MarkdownPreviewIT`: `previewFullIsAsTallAsTheSurface`: at a 1400x840 window, choose Full; the pane's height is at least 420 and at least the surface's inner height minus the toolbar and status line (spec criterion 1).
- [ ] **Step 11:** Run `npm test`, then `mvn verify -Pit -DskipUnitTests=true -Dit.test=MarkdownPreviewIT`. Expected: PASS.
- [ ] **Step 12:** Commit: `feat(editor): preview is a setting (off, side, full) and the surface fills the window`.

---

### Task 2: Real widths

**Files:**
- Create: `app/frontend/src/admin/editor/previewScale.ts`
- Modify: `PreviewPane.tsx`, `pressroom-editor.css`
- Test: `app/frontend/test/admin/editor/previewScale.test.ts`; IT in `MarkdownPreviewIT`

**Interfaces:**
- Consumes: `PreviewWidth`, `DEVICE_WIDTH` (Task 1).
- Produces:
  ```ts
  /** scale is min(1, paneWidth / deviceWidth); left centres the scaled frame; height is the unscaled frame height that fills paneHeight. */
  export function frameBox(deviceWidth: number, paneWidth: number, paneHeight: number):
      { scale: number; left: number; frameHeight: number };
  ```
  `PreviewPane` gains the prop `width: PreviewWidth`.

- [ ] **Step 1: Write the failing tests** in `previewScale.test.ts`:
  - `desktop in a 640px pane scales to 0.5`: `frameBox(1280, 640, 500)` is `{scale: 0.5, left: 0, frameHeight: 1000}`.
  - `phone in a 640px pane is 1:1 and centred`: `frameBox(390, 640, 500)` is `{scale: 1, left: 125, frameHeight: 500}`.
  - `phone in a 300px pane scales down` (Review Focus 1): scale is `300/390`, left 0.
  - `a zero-width pane gives scale 0 without dividing by zero or NaN`.
- [ ] **Step 2:** Run it. Expected: FAIL, module not found.
- [ ] **Step 3:** Implement `frameBox`.
- [ ] **Step 4:** Run it. Expected: PASS.
- [ ] **Step 5:** In `PreviewPane.tsx`, wrap the iframe in a `.editor-preview-stage`; observe the pane with `ResizeObserver`; set the iframe's `width` to the device width, `height` to `frameHeight`, and `transform: scale(scale)` with `transform-origin: 0 0` and `margin-left: left`. The pane itself no longer scrolls: the frame's own document does. Add a Vitest in `editorSurface.test.tsx`: `the frame takes the device width for the chosen width setting`.
- [ ] **Step 6:** Add to `MarkdownPreviewIT`: `theFrameViewportIsTheDeviceWidth`: in Side, with Desktop the iframe's `window.innerWidth` is 1280, with Phone 390, at two window widths (spec criterion 2).
- [ ] **Step 7:** Run the Vitest files and the IT. Expected: PASS.
- [ ] **Step 8:** Commit: `feat(editor): the preview is laid out at a device width and scaled to fit`.

---

### Task 3: The Insert menu

**Files:**
- Create: `app/frontend/src/admin/editor/InsertMenu.tsx`
- Modify: `shortcodeCards.ts`, `EditorSurface.tsx`
- Test: `app/frontend/test/admin/editor/insertMenu.test.tsx`, `shortcodeCards.test.ts`

**Interfaces:**
- Produces: `ShortcodeCard.group: 'blocks' | 'content'`; `<InsertMenu cards onPick={(card) => void} />`. The element ids `shortcodeInsertMenu` and `shortcodeInsertButton` and each item's `data-shortcode` stay (ITs pin them).
- Groups: `blocks` is hero, features, cards, timeline, posts, subpages, section; `content` is image, gallery, video, audio, file, map, cta, faq, contact, subscribe.

- [ ] **Step 1: Write the failing tests** in `insertMenu.test.tsx`:
  - `shows both group labels, blocks first`.
  - `Escape closes it and returns focus to the button`.
  - `a click outside closes it`.
  - `focus leaving the menu closes it`.
  - `ArrowDown and ArrowUp move between items, wrapping`.
  - `picking an item calls onPick once and closes`.
  And in `shortcodeCards.test.ts`: `every card has a group`.
- [ ] **Step 2:** Run both. Expected: FAIL.
- [ ] **Step 3:** Add `group` to every card; write `InsertMenu.tsx` (`role="menu"`, items `role="menuitem"`, group labels `role="presentation"` with the keys `editor.insert.group.blocks`, `editor.insert.group.content`); use it in `EditorSurface.tsx` and delete the inline menu and `menuOpen` state.
- [ ] **Step 4:** Run both and `editorSurface.test.tsx`. Expected: PASS.
- [ ] **Step 5:** Commit: `feat(editor): the Insert menu is grouped and closes on Escape, outside click and blur`.

---

### Task 4: A page-shaped shell, a live title, an inert preview

**Files:**
- Create: `app/src/main/webapp/WEB-INF/velocity/templates/weblog/previewPage.vm`, `app/src/main/webapp/themes/site/previewPage.vm`
- Modify: `themes/site/theme.xml`, `PreviewServlet.java`, `weblog.vm` (the preview shell script macro), `PreviewPane.tsx`, `PageEditor.tsx`
- Test: the servlet's existing test class (find with `grep -rl "shell" app/src/test/java | grep -i preview`), a new `PagePreviewShellRenderingTest`, `editorSurface.test.tsx`, `MarkdownPreviewIT` or `PageIT`

**Interfaces:**
- Produces:
  - `GET /pressroom-ui/authoring/preview/{handle}/?shell=true&kind=page` renders the theme template named `_previewPage`, else the shared `templates/weblog/previewPage.vm`. Without `kind=page` the behaviour is today's.
  - Both page shells contain `<article id="previewArticle">` and an element `#previewTitle`.
  - The `pressroom-preview` message accepts an optional `title: string`; the shell sets `#previewTitle.textContent`.
  - `previewShellUrl(contextPath, handle, kind)` in `PreviewPane.tsx`; `PreviewPane` gains the optional prop `title`.
- The `site` shell is `page.vm` with the article emptied: header include, `main.st-main#main`, `article.st-page.st-wrap`, `h1.st-h1#previewTitle`, `div.st-prose.st-page-prose.pressroom-content#previewArticle`, footer include; the same head as `themes/site/preview.vm` (CSP with `frame-ancestors 'self'`, no audience assets).
- The shared shell is `preview.vm` with a wide column: `max-width` taken from the theme's own page width if it exposes one, else 72rem, and an `h1#previewTitle`.

- [ ] **Step 1: Write the failing rendering tests** in `PagePreviewShellRenderingTest` (model it on the existing `*ThemeRenderingTest` classes):
  - `siteThemePageShellHasTheHeaderTheTitleAndThePageArticle`: the response contains the site header's nav, `id="previewTitle"`, and `class="st-page st-wrap"` around `id="previewArticle"`.
  - `everyBundledThemeReturnsAPageShell`: journal, travel, portfolio, frontpage and site each answer 200 with `id="previewArticle"` and `id="previewTitle"` (spec criterion 4).
  - `aCustomThemeFallsBackToTheSharedPageShell` (Review Focus 4).
  - `withoutKindTheShellIsUnchanged`: `?shell=true` alone is byte for byte what it is today (capture before changing anything).
  - `thePageShellCspMatchesThePageTemplateExceptFrameAncestors`.
- [ ] **Step 2:** Run it. Expected: FAIL (no such template; `kind` ignored).
- [ ] **Step 3:** In `PreviewServlet`, read `kind` beside `shell` and pass it to `selectTemplate`; add `previewPageShell(Weblog)` using `TemplateLookup.namedOr(tmpWebsite, themeManager, "_previewPage", "templates/weblog/previewPage.vm")`. Write the two templates and declare `_previewPage` in `themes/site/theme.xml` as `_preview` is declared.
- [ ] **Step 4:** Run it. Expected: PASS.
- [ ] **Step 5: Write the failing shell-script tests.** In the Vitest file that exercises the shell script if one exists (`grep -rn "pressroom-preview" app/frontend/test`), else as IT cases in `PageIT`:
  - `aTitleWithMarkupShowsAsText`: posting `title: '<b>A & B</b>'` leaves `#previewTitle` with that text and no `b` element (Review Focus 5).
  - `aLinkClickDoesNotNavigateTheFrame`: after clicking a link in the preview, the iframe's `location.href` is unchanged (spec criterion 5).
  - `aFormSubmitInThePreviewIsPrevented`.
- [ ] **Step 6:** In the preview shell script macro in `weblog.vm`: set the title when `data.title` is a string; add one capturing `click` listener on `document` that calls `preventDefault()` for a click inside `a[href]` or on a submit control, and one `submit` listener that prevents it.
- [ ] **Step 7:** In `PreviewPane.tsx` add `title` to the posted message and `kind` to the shell URL; in `PageEditor.tsx` pass `title={form.title}` through `EditorSurface`. Vitest in `editorSurface.test.tsx`: `a page preview frames the page shell and posts the title`.
- [ ] **Step 8:** Add to `PageIT`: `aHeroPreviewsSideBySideAtDesktopAndStackedAtPhone`: on a `site`-theme weblog, a page whose text is `[hero side="left" image="<seeded id>"]…[/hero]`, in Side: at Desktop the hero image's left edge is left of the text's and their tops overlap; at Phone the text is below the image (spec criterion 3). And `thePreviewTitleFollowsTheTitleField` (criterion 4).
- [ ] **Step 9:** Run the Java test, the Vitest file and `PageIT`. Expected: PASS.
- [ ] **Step 10:** Commit: `feat(preview): a page previews in the theme's page layout, with a live title and inert links`.

---

### Task 5: Source marks from the server

**Files:**
- Create: `app/src/main/java/com/wikantik/pressroom/business/shortcodes/SourceMap.java`, `app/src/main/java/com/wikantik/pressroom/business/SourceMarks.java`
- Modify: `ShortcodeExpander.java`, `MarkdownRenderer.java`, `EntryRenderer.java`, `EntryDtos.java` (`PreviewRequest`), `PagesApi.java`, the entry preview route (the class holding `entriesPreview`), `app/frontend/src/admin/api/openapi.json` and the generated `schema.d.ts`
- Test: `app/src/test/java/com/wikantik/pressroom/business/SourceMarksTest.java`, `SourceMarkedRenderingTest.java`, the API tests for the two preview routes

**Interfaces:**
- Produces:
  ```java
  /** Top-level tag replacements, in order: [sourceFrom, sourceTo) became [outFrom, outTo). */
  public final class SourceMap {
      public void add(int sourceFrom, int sourceTo, int outFrom, int outTo);
      /** The source offset for an offset of the expanded text; inside a replacement, that replacement's sourceFrom. */
      public int toSource(int outOffset);
  }
  public final class SourceMarks {
      public static final String PREFIX = "pr-src-";
      /** Adds class pr-src-<offset> to the first element of an HTML fragment (into an existing class attribute, else a new one); text with no element is returned unchanged. */
      public static String onFirstElement(String html, int sourceOffset);
      /** Removes every pr-src-<n> class token and any class attribute left empty: the inverse of what marking adds. */
      public static String strip(String html);
  }
  // ShortcodeExpander
  public String expand(ShortcodeContext content, String text, ShortcodeReads reads, SourceMap map);
  // MarkdownRenderer
  public static String render(String markdown, SourceMap map); // marks top-level blocks
  // EntryRenderer
  public String renderMarked(ShortcodeContext content, String text);
  public String pageContentMarked(WeblogPage page);
  ```
  `PreviewRequest` gains `Boolean sourceMarks` (`@Schema`: "When true, each top-level block of the HTML carries a class pr-src-<offset>, the offset of its source in the submitted text. For editors; default false."). Absent or false: today's response exactly.
- Rules:
  - A top-level tag the expander replaces is marked on the first element of its output, with the offset of the tag's opening bracket.
  - A top-level Markdown block (a child of the commonmark `Document`, other than an `HtmlBlock`) is marked with `map.toSource(<its start offset in the expanded text>)`. Build the parser for the marked path with `IncludeSourceSpans.BLOCKS` and an `AttributeProvider`.
  - Offsets are UTF-16 code-unit offsets into the text as submitted, so CRLF counts as two.
  - The marked path never touches `EntryHtmlCache` or any cached rendering.

- [ ] **Step 1: Write the failing unit tests** in `SourceMarksTest`:
  - `addsAClassToAnElementWithNone`: `onFirstElement("<div>x</div>", 7)` is `<div class="pr-src-7">x</div>`.
  - `joinsAnExistingClass`: `<ol class="pb-timeline">` becomes `<ol class="pr-src-7 pb-timeline">`.
  - `leavesTextWithNoElementAlone`.
  - `skipsALeadingCommentOrWhitespace`.
  - `stripIsTheInverse`: for each case above, `strip(onFirstElement(x, n))` equals `x`.
  - `stripLeavesAnAuthorsOwnClassesAlone`.
  And for `SourceMap`: `toSource` before, inside, between and after two replacements of different lengths.
- [ ] **Step 2:** Run `mvn -pl app test -Dtest=SourceMarksTest`. Expected: FAIL, classes missing.
- [ ] **Step 3:** Implement `SourceMap` and `SourceMarks`.
- [ ] **Step 4:** Run it. Expected: PASS.
- [ ] **Step 5: Write the failing pipeline tests** in `SourceMarkedRenderingTest` (real expander and sanitizer, as `EntryRendererTest` builds them):
  - `strippedMarkedHtmlEqualsUnmarkedHtml`: for every case in `app/src/test/resources/shortcodes/block-forms.json`, every case in `parser-fixtures.json`, and a prose corpus (heading, paragraph, bullet list, ordered list, quote, table, fence, raw HTML block, an image), `SourceMarks.strip(renderMarked(ctx, text))` equals `render(ctx, text)` (spec criterion 6).
  - `eachTopLevelBlockCarriesItsOffset`: for `"# One\n\n[timeline]\n[event title=\"a\"]x[/event]\n[/timeline]\n\nTwo\n"`, the HTML has `pr-src-0` on the `h1`, `pr-src-7` on the timeline's root and `pr-src-58` on the last `p` (compute 58 from the string in the test, do not hard-code it).
  - `crlfOffsetsCountBothCharacters` (Review Focus 3).
  - `aTagInsideACodeFenceGetsNoMark` and `anEscapedTagGetsNoMark` (Review Focus 3).
  - `aNestedBlockInsideASectionIsMarkedToo`.
  - `theMarkedPathLeavesTheEntryCacheUntouched`.
- [ ] **Step 6:** Run it. Expected: FAIL, `renderMarked` missing.
- [ ] **Step 7:** Implement the four-argument `expand` (the existing overloads delegate with a null map and behave as today), the two-argument `MarkdownRenderer.render`, and `renderMarked` / `pageContentMarked` in `EntryRenderer`. A nested block is marked with its own offset by the expander when a map is present.
- [ ] **Step 8:** Run `SourceMarkedRenderingTest`, `EntryRendererTest`, `MarkdownRendererTest` and the `shortcodes` test package. Expected: PASS.
- [ ] **Step 9: Write the failing API tests** beside the existing preview route tests:
  - `previewWithoutSourceMarksIsUnchanged`.
  - `previewWithSourceMarksCarriesTheClasses`, for a page and for an entry, existing and new.
- [ ] **Step 10:** Add `sourceMarks` to `PreviewRequest` and branch in both preview routes. Regenerate the OpenAPI snapshot the way `docs/dev/build-and-ci.md` ("API snapshot") says and commit `openapi.json` with it.
- [ ] **Step 11:** Run the API tests and `npm run build`. Expected: PASS.
- [ ] **Step 12:** Commit: `feat(preview): the preview can mark where each rendered block came from`.

---

### Task 6: The panes find each other

**Files:**
- Create: `app/frontend/src/admin/editor/previewSync.ts`
- Modify: `PreviewPane.tsx`, `EditorSurface.tsx`, `CodeMirrorField.tsx` (expose what is needed), `weblog.vm` (shell script)
- Test: `app/frontend/test/admin/editor/previewSync.test.ts`, `editorSurface.test.tsx`, `PageIT`

**Interfaces:**
- Consumes: `sourceMarks` on the preview request (Task 5); the page shell (Task 4).
- Messages (all checked for origin and for `event.source`, as today):
  - editor to shell: `pressroom-preview` gains `seq: number`; `pressroom-preview-scroll` carries `top: number` (pixels) instead of a fraction when anchors exist.
  - shell to editor: `pressroom-preview-anchors { seq, anchors: [{offset: number, top: number}], height: number }` after each fill and on resize (one per `[class*="pr-src-"]` element, document order, `top` from `getBoundingClientRect` plus scroll); `pressroom-preview-click { seq, offset }` for a click, where the offset is that of the nearest ancestor-or-self carrying a mark.
- Produces:
  ```ts
  import type { ChangeDesc } from '@codemirror/state';
  /** The offset in today's text of an offset in the text that was rendered. */
  export function mapRendered(offset: number, since: ChangeDesc | null): number;
  /** Preview scrollTop for an editor position, interpolating between the anchors around it; null when there are fewer than two anchors. */
  export function previewTopFor(editorOffset: number, anchors: readonly {offset: number; top: number}[], previewHeight: number, docLength: number): number | null;
  ```
  `EditorHandle` gains `scrollToOffset(offset: number): void` (caret to the offset, scrolled into view, editor focused) and `topVisibleOffset(): number`.
- State kept by `PreviewPane`: the `seq` of the HTML on screen, and a `ChangeDesc` composed from every document change since the text of that `seq` was read. `EditorSurface` feeds changes in through a new `onDocChange(change: ChangeDesc)` callback from `CodeMirrorField` (an `updateListener`); `editor.js` gains an `onChanges` option beside `onChange`.

- [ ] **Step 1: Write the failing pure tests** in `previewSync.test.ts`:
  - `an offset with no later changes is itself`.
  - `text inserted before an offset shifts it`; `text inserted after does not`.
  - `an offset inside deleted text maps to the deletion point` (spec 1.6, "Marks age").
  - `previewTopFor interpolates between two anchors`, `clamps before the first and after the last`, and `returns null for fewer than two anchors`.
- [ ] **Step 2:** Run it. Expected: FAIL, module not found.
- [ ] **Step 3:** Implement `previewSync.ts` (`since.mapPos(offset, 1)` for the mapping).
- [ ] **Step 4:** Run it. Expected: PASS.
- [ ] **Step 5: Write the failing surface tests** in `editorSurface.test.tsx` (MSW answers the preview route; the frame is driven by dispatching `message` events from a stub `contentWindow`):
  - `the preview request asks for source marks`.
  - `a click message moves the caret to the mapped offset`: render, type three characters at the start, deliver `pressroom-preview-click {offset: 10}`; the caret is at 13 (Review Focus 2).
  - `a click message with an old seq is ignored`.
  - `a response that arrives after a newer one is not posted` (Review Focus 2).
  - `in Full, a click switches to Side first`.
  - `with no anchors the scroll message is the fraction, as before`.
- [ ] **Step 6:** Run it. Expected: FAIL.
- [ ] **Step 7:** Implement: the `seq` counter and composed changes in `PreviewPane`; `sourceMarks: true` on all four preview calls; the two inbound messages; `scrollToOffset` and `topVisibleOffset` on the handle; scroll sync that posts `top` from `previewTopFor(topVisibleOffset(), …)` and falls back to the fraction on null.
- [ ] **Step 8:** In the shell script macro: report anchors after each fill and on `resize`; post the click message from the click listener Task 4 added (before preventing the default); accept `top` in the scroll message.
- [ ] **Step 9:** Run the Vitest files. Expected: PASS.
- [ ] **Step 10:** Add to `PageIT`: `clickingAPreviewBlockPutsTheCaretOnItsOpeningLine`: a page of three blocks, Side; click inside the third block in the preview; the editor's caret line starts with that block's opening tag (spec criterion 7). And `scrollingTheEditorToTheLastBlockBringsItIntoTheFrame`.
- [ ] **Step 11:** Run `PageIT`. Expected: PASS.
- [ ] **Step 12:** Commit: `feat(editor): click the preview to find the source, and scroll by block instead of by fraction`.

---

### Task 7: A full-page preview for any saved page

**Files:**
- Modify: `WeblogPreviewRequest.java`, `PreviewServlet.java`, `PageEditor.tsx`
- Test: the servlet's test class, `app/frontend/test/admin/screens/` page editor test (find with `ls app/frontend/test/admin/screens | grep -i page`), `PageIT`

**Interfaces:**
- Produces: `GET /pressroom-ui/authoring/preview/{handle}/?previewPage=<id>` renders the saved `WeblogPage` (draft or published) in the theme's real page template (`_page` lookup as `PageServlet` does it), with `X-Robots-Tag: noindex` and `Cache-Control: no-store`. The page is resolved with `WeblogOwnership.page`; anything it does not return is a 404. Authentication and weblog membership are whatever the preview servlet requires today for `previewEntry`.
- `PageEditor`: for any saved page, a link `#pageFullPreview` (text key `weblogEdit.fullPreviewMode`) to that URL, `target="pressroom-preview"`; for a published page also `#pageViewLink` (new key `pageEdit.viewPage`) to `page.absoluteUrl`. The class `editor-preview-link` stays on the first.

- [ ] **Step 1: Write the failing servlet tests:**
  - `anAuthorSeesTheirDraftPage`: 200, the draft's rendered text, both headers.
  - `aPublishedPageRendersItsSavedText`.
  - `anotherWeblogsPageIdIsA404`, `aTrashedPageIsA404`, `anUnknownIdIsA404`.
  - `anAnonymousCallerIsSentToSignIn`.
  - `previewEntryStillWorks`.
- [ ] **Step 2:** Run them. Expected: FAIL (parameter ignored).
- [ ] **Step 3:** Parse `previewPage` in `WeblogPreviewRequest`; in `PreviewServlet` resolve the page, select the page template and populate the model the way `PageServlet` does for a `WeblogPage`; set the two headers.
- [ ] **Step 4:** Run them. Expected: PASS.
- [ ] **Step 5: Write the failing Vitest:** `a saved draft shows the full preview link and no view link`; `a published page shows both`; `a new page shows neither` (spec criterion 9). The href honours `contextPath`.
- [ ] **Step 6:** Implement in `PageEditor.tsx`.
- [ ] **Step 7:** Add to `PageIT`: `aDraftPageOpensInFullPreview`. Run it at `/` and with `-Dit.context.path=pressroom` (spec criterion 8).
- [ ] **Step 8:** Commit: `feat(pages): a saved page, draft or published, has a full-page preview`.

---

### Task 8: Navigation fields

**Files:**
- Modify: `PageEditor.tsx`, `PagesList.tsx`
- Test: the page editor and pages list Vitest files; `PageHierarchyIT` and any IT that reads the nav-order column or field (`grep -rn "navOrder\|page_bean_navOrder" it-selenium/src/test/java`)

**Interfaces:**
- Consumes: `useMenu(handle)` from `app/frontend/src/admin/api/menu.ts`.
- Behaviour: "has a menu" is `useMenu(handle).data` holding at least one item. The site space has no menu: treat it as none.

- [ ] **Step 1: Confirm the premise** and write it into `docs/dev/themes-and-templates.md` ("Blog root, post listing and the nav"): read each bundled theme's nav (`grep -rn "showInNav\|showPageMenu\|menu" app/src/main/webapp/themes app/src/main/webapp/WEB-INF/velocity/weblog.vm`) and state, per theme, whether a saved menu replaces the page-flag nav. If any theme still reads the flag with a menu set, the checkbox stays visible for weblogs on that theme: add the theme id to a constant `FLAG_NAV_THEMES` in `PageEditor.tsx` and say so in the doc.
- [ ] **Step 2: Write the failing Vitest:**
  - `the page editor has no nav order field`.
  - `a save sends no navOrder` (so the server keeps it; spec criterion 11), by asserting the PATCH body.
  - `with a menu, the checkbox is replaced by a line linking to the Menu screen`, and `the save sends showInNav as loaded`.
  - `with no menu, the checkbox is there and saves`.
  - `the Pages list has no nav order column`, and `with a menu, no Show in navigation column`.
- [ ] **Step 3:** Run them. Expected: FAIL.
- [ ] **Step 4:** Implement: remove `navOrder` from `FormState`, `formOf`, `writeOf`, `CONTROL_IDS` and the rail; add the menu line (key `pageEdit.nav.menuDecides`, with a link to `/weblogs/<handle>/menu`); drop the two columns as specified. The draft keeper's stored snapshots may still hold `navOrder`: `parseSnapshot` ignores unknown keys (add a test).
- [ ] **Step 5:** Update the ITs found by the grep. Run the Vitest files, then `PageIT` and `PageHierarchyIT`. Expected: PASS.
- [ ] **Step 6:** Commit: `feat(pages): the row order is the nav order, and a site's menu replaces the per-page flag`.

---

### Task 9: The timeline uses the page

**Files:**
- Modify: `app/src/main/webapp/WEB-INF/velocity/weblog.vm` (the block styles macro, timeline rules near the `.pb-timeline` selectors) and, if the narrow column comes from the site theme's prose measure, `app/src/main/webapp/themes/site/site-custom.css`
- Test: `BlockScreensIT`, `BlockStylesThemeContractTest`, `BlockClassContractTest`

Needs Task 0's approved drawing.

- [ ] **Step 1: Find the cause.** On the dev server (`./pressroom dev`), on a `site`-theme page with a timeline at 1280px, inspect which rule limits the events' width (a `max-width` on the timeline, or the `st-page-prose` measure applying to a block). Write the finding in the commit message.
- [ ] **Step 2: Write the failing IT** in `BlockScreensIT`: `theTimelineUsesTheSiteColumn`: on `site` at 1280px, the widest `.pb-event-body` is wider than half of `.st-wrap`'s content width and no wider than 46rem; at 390px there is no sideways scroll (spec criterion 13).
- [ ] **Step 3:** Run it. Expected: FAIL on the width.
- [ ] **Step 4:** Change the rule found in step 1 so the timeline fills its column and `.pb-event-body` has `max-width: 46rem`. No class is renamed and no `pb-` class is added or removed.
- [ ] **Step 5:** Run `BlockScreensIT` (it retakes the screenshots on all five themes), `BlockStylesThemeContractTest`, `BlockClassContractTest`, `BlockThemeRenderingTest`. Expected: PASS. Look at the five timeline screenshots.
- [ ] **Step 6:** Commit: `fix(blocks): the timeline fills the page column instead of half of it`.

---

### Task 10: Docs and the whole gate

**Files:**
- Modify: `docs/dev/entries.md` ("Entry editing"), `docs/dev/admin-ui.md`, `docs/dev/themes-and-templates.md` ("Templates": the `_previewPage` shell), `docs/dev/api.md` and `docs/api/README.md` (`sourceMarks`), `docs/dev/browser-its.md` if a selector convention changed

- [ ] **Step 1:** Document: the two preview settings and their storage key; device widths and scaling; the page shell and how a theme supplies `_previewPage`; `sourceMarks`, the `pr-src-` class, and that it is preview-only; the message protocol between the editor and the shell (every message type and field); `previewPage`; the navigation field changes.
- [ ] **Step 2:** Run `flock /tmp/claude-1000/pressroom-build.lock mvn clean install`. Expected: BUILD SUCCESS with every gate.
- [ ] **Step 3:** Run `flock /tmp/claude-1000/pressroom-build.lock mvn verify -Pit`, then again with `-Dit.context.path=pressroom`. Expected: both pass.
- [ ] **Step 4:** Run `bin/check-diff-coverage.sh` over the stage's commits. Expected: about 90% or better.
- [ ] **Step 5:** On the dev server, as a person would: open the Jake Fear home page fixture; Side at Desktop shows the hero side by side; Phone stacks it; Full fills the surface; click the timeline in the preview and land on `[timeline]`; open a draft's full preview. Report what you saw.
- [ ] **Step 6:** Commit: `docs(dev): the preview settings, page shell, source marks and shell protocol`.

---

## Order and parallel work

Task 0 gates Tasks 1, 3 and 9 on Jake's yes. Tasks 5 and 7 need nothing from it and start at once. The editor chain is 1, 3, 2, 4, 6 in that order: all five edit `EditorSurface.tsx` or `PreviewPane.tsx`, so they are never run in parallel with each other; Task 6 also needs Task 5. Tasks 7, 8 and 9 touch other files (7 and 8 both edit `PageEditor.tsx`: run 8 after 7) and can run alongside the chain in worktrees pinned to the commit they start from, subject to the one-build rule. Task 10 last.
