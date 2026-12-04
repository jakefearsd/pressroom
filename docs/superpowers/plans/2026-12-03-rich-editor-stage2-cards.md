# Rich editor, stage 2: Rich and Source, and block cards. Implementation plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** The editor gets a second mode, Rich, in which every whole-line shortcode block is a card (label, summary, thumbnail, edit, move, duplicate, delete), a section is a band around editable lines, one command registry feeds the toolbar, the Insert menu and a slash menu, and Source stays exactly today's editor.

**Architecture:** One CodeMirror view and one text. Rich is a set of extensions inside a `Compartment` that a mode `StateField` switches on and off; in Source the compartment is empty. A pure spec layer under `app/frontend/src/admin/editor/rich/` (no `EditorView` import) decides which ranges are cards, what a card says and what each action changes; a thin decoration and widget layer draws it. Every card, command and form writes through `EditorHandle.applyChanges` as one isolated history step.

**Tech Stack:** React 19 + TypeScript strict (Vitest, Testing Library, jsdom, MSW), CodeMirror 6 (`@codemirror/view` 6.43.15 unless Task 1 pins 6.43.13), Lezer Markdown, Selenide browser ITs in headless Chrome, Java 25 for the shared fixtures.

**Spec:** `docs/superpowers/specs/2026-12-02-rich-editor-phase1-design.md`, "Stage 2: Rich and Source, and block cards" (2.1 to 2.10), "### Stage 2" acceptance criteria, Constraints, Anti-goals, "Calls I made", "Left to the builder". Stage 1 has shipped; stages 3 and 4 are out of scope. Read the spec with this plan.

## Acceptance criteria to tests

| # | Task | Test |
|---|---|---|
| 1 | 6 (corpus grows in 10 and 12) | `richInvariants.test.ts` › `no corpus document changes when Rich is toggled, the caret visits every line start and end, and every card body is clicked` |
| 2 | 3 | `writeModeField.test.ts` › `Source installs none of Rich's extensions` |
| 3 | 6 | `cardField.test.ts` › `after random edits the card field equals a rebuild, under a partial parse` |
| 4 | 4 | `cardScan.test.ts` › `card ranges are exactly the top-level whole-line tags of every parser fixture` (plus the fixtures' explicit `cards`) |
| 5 | 5 (pure), 8 (in the view) | `cardActions.test.ts` › `move past a paragraph`, `move past another card`, `no move at the first or last place`, `duplicate puts a copy below`, `delete in the middle, at the start and at the end leaves no stray blank line`; `cardActionsView.test.tsx` › `each action is one undo step and delete then undo restores the text exactly` |
| 6 | 8 | `richCardForms.test.tsx` › `a form save from a card writes what Edit block writes` (each `block-forms.json` case) |
| 7 | 10 | `sectionBands.test.ts` › `a section's inner lines are editable and its inner blocks are cards` |
| 8 | 9 | `RichEditorIT.keyboardOnlyReachOpenMoveDeleteUndo` |
| 9 | 11 | `BlockFormsIT.aPageOfHeroFeaturesAndTimelineBuiltInRichNeverTypingABracket` |
| 10 | 12 | `SiteFixtureIT.openingAndSavingEachPageLeavesItsContentHash` |
| 11 | 6 | `cardCost.test.ts` › `decoration cost grows no worse than linearly up to 200 KB` |
| 12 | 7 | `writeMode.test.tsx` › `at 700px or with a coarse pointer the editor is Source and the stored choice is untouched` |

## Decisions this plan makes

Each is restated in the task that builds it; this list is for the reviewer.

- `editor.js` stays JavaScript with `editor.d.ts` (spec "Left to the builder"); Rich code is TypeScript under `rich/`. (Task 3)
- A card's opener is at column 0; its range is whole lines. An indented opener stays text. (Task 4)
- Code follows the expander, which expands tags in fences, indented blocks and code spans before commonmark runs (`SourceMarkedRenderingTest.aTagInsideACodeFenceGetsNoMark` already asserts it). So a column-0 whole-line tag in a fence is a card; a code span or indented tag is text by the rule above. Fixtures pin it; the server is unchanged. (Task 4)
- A focused card holds DOM focus on its own element; the CodeMirror selection is then a cursor at its `from`. No IME composition can start on a card, and no `replaceSelection` can overwrite one. (Tasks 8, 9)
- In Rich, `EditorHandle.insert` puts text at the caret's block boundary (2.8); in Source it is unchanged. (Task 11)
- The mode is stored under `pressroom.editor.writeMode.v1:<contextPath>`. Rich is offered on a fine pointer at 760px or wider, read once at mount; jsdom has no `matchMedia`, so every existing Vitest stays in Source. The default is `'source'` until Task 12 makes it `'rich'`, so master stays shippable meanwhile. (Tasks 7, 12)
- A partial syntax tree is read as plain text past its end; the card field never reads the tree. (Tasks 5, 6)

## Global Constraints

- Test first: write the failing test, run it, see it fail for the stated reason, then the code (CLAUDE.md). A characterisation test that passes at once says so in its javadoc or doc comment.
- One working tree, on `master`, one implementer at a time; no worktrees. Never push. Each task commits its own work in its last step.
- Every Maven run is wrapped: `flock /tmp/claude-1000/pressroom-build.lock mvn ...`. One Java class: `flock /tmp/claude-1000/pressroom-build.lock mvn -pl app test -Dtest=<Class>`. One browser IT: `flock /tmp/claude-1000/pressroom-build.lock mvn verify -Pit -DskipUnitTests=true -Dit.test=<Class>`; add `-Dit.context.path=pressroom` for the second context path.
- Frontend commands run in `app/frontend` with the Maven-installed Node: one Vitest file `PATH=$PWD/node:$PATH npx vitest run <file>`; one node test `PATH=$PWD/node:$PATH node --test test/<file>.test.mjs`; all frontend gates `PATH=$PWD/node:$PATH npm test`; types and bundle `PATH=$PWD/node:$PATH npm run build`. Under a parallel build a Vitest timeout is re-run alone before it is treated as a bug.
- New code is TypeScript under `app/frontend/src/admin/editor/rich/`, tests under `app/frontend/test/admin/editor/rich/`. Spec-layer files (`cardScan.ts`, `cardSummary.ts`, `units.ts`, `cardActions.ts`) import nothing from `@codemirror/view`, directly or through another module, so their tests need no DOM.
- Every write goes through `applyChanges` (Task 3): sorted, clamped, refused when read-only, refused while `view.composing`, one isolated history step. No Rich code calls `view.dispatch` with document changes during IME composition.
- Card text reaches the admin document only through `textContent` or attribute setters; never `innerHTML`. Rendered HTML never enters the admin document.
- Markdown is the only stored format. Opening and saving changes nothing; text outside the thing an action acts on never changes; an action may normalise the blank lines between the units it touches to exactly one blank line (`\n\n`; the editor's document is always LF).
- The shortcode grammar is `shortcodeParser.ts` (`parseShortcodes`, `parseShortcodesIn`), checked against `app/src/test/resources/shortcodes/parser-fixtures.json`; Rich reads blocks through it and no third grammar.
- `window.pressroomGetEntryText`, `pressroomSetEntryText`, `pressroomUploadImages` keep working in both modes.
- A selector an IT or `Routes` pins is renamed only together with its pin, in one commit. Kept: `#editorToolbar`, `button[data-cmd=…]`, `#shortcodeInsertButton`, `#shortcodeInsertMenu .shortcode-card[data-shortcode=…]` (with `data-snippet`, `data-chooser`), `#editorPreviewPlace`, `#editorSurface`, `.pressroom-editor .cm-content`.
- Every new message key goes in all 8 `ApplicationResources*.properties` bundles, translated (not the English text), and is listed in `EditorRichMessagesTranslatedTest` (created in Task 6, modelled on `EditorPreviewMessagesTranslatedTest`). A composed key is listed in a comment where it is composed (`MessageKeyTest` cannot see it). `MessageFormat` rules hold: an apostrophe in a value with a `{0}` is doubled (`MessageFormatRegressionTest`), placeholders match across bundles (`MessagePlaceholderContractTest`).
- Vitest floors in `app/frontend/vitest.config.ts` (lines 98.2, branches 91.3, functions 95.8, statements 98.0) hold; JaCoCo, PMD, CPD, SpotBugs, javac `-Xlint:all` hold; diff coverage about 90%.
- The look follows the approved mock (Task 0) and the admin's tokens (`pressroom-tokens.css`: `--ink`, `--ink-soft`, `--line`, `--surface`, `--paper`, `--accent`, `--accent-quiet`, `--focus`, `--bad`); emphasis is weight, never size. No hex in code.
- No API, MCP or schema change; no decision-log entry (spec Constraints).
- Every commit message ends with exactly these two lines:

      Co-Authored-By: Claude Fable 5.2 <noreply@anthropic.com>
      Claude-Session: https://claude.ai/code/session_01F1Gxe4FhgdaujLHEULA9AM

## Review Focus

1. **Undo across a mode toggle.** An author types in Rich, or deletes a card, switches to Source and presses Ctrl+Z: the edit is undone exactly and the mode stays Source; the reverse holds too. Tests in Task 7 (typing) and Task 8 (a card delete).
2. **Pasting text that holds a block.** Pasted on its own lines it becomes a card; pasted mid-paragraph it stays text; pasted while a card is focused it lands as new lines after the card. The document is exactly the paste in every case. Tests in Task 6 (text) and Task 9 (focused card).
3. **A card at the very start or end of the document, and two cards with nothing between them.** Arrows step on and past without trapping or skipping; Move is disabled at the ends; typing on a card never joins text onto its opener or closer line; a delete leaves no stray blank line. Tests in Task 5 (edits) and Task 9 (keys).
4. **IME composition next to a card.** Composing on the line after or before a card leaves the card's range and text untouched, and Rich dispatches nothing while composing. Tests in Task 3 (`applyChanges` refuses) and Task 9 (composition beside a card).
5. **An unsaved draft restored into Rich, and the production seams in Rich.** A restored draft shows its cards and saves byte for byte; `pressroomSetEntryText` and `pressroomGetEntryText` round-trip; `pressroomUploadImages` puts the image on its own lines and a refused upload leaves the text as it was. Tests in Task 11 (upload) and Task 12 (draft, get and set).

---

## File structure

| File | Responsibility |
|---|---|
| `docs/design/editor/editor-rich-cards.html` (new) | Task 0 mock: Rich pane, cards, band, gutter marker, notice, slash menu, one-row toolbar |
| `app/frontend/src/editor.js`, `editor.d.ts` | `extensions` option; `[` completion moves to language data; `onToggleMode` |
| `app/frontend/src/keys.js` | `Mod-e` host binding |
| `app/frontend/src/admin/editor/usePreviewWiring.ts` (new) | Preview wiring moved out of `EditorSurface.tsx` |
| `app/frontend/src/admin/editor/CodeMirrorField.tsx` | `applyChanges`, `focusCardAt`, mode-aware `insert`, `writeMode` and `rich` props |
| `app/frontend/src/admin/editor/EditorSurface.tsx` | Rich / Source control, the registry-fed toolbar, the card host, the undo notice |
| `app/frontend/src/admin/editor/InsertMenu.tsx` | Fed by registry commands |
| `rich/applyChanges.ts` | The one writer |
| `rich/writeModeField.ts` | Mode `StateField`, effect, `richCompartment`, `switchWriteMode` |
| `rich/writeModeSetting.ts` | Stored choice, default, `richAvailable` |
| `rich/cardScan.ts` | Pure: which ranges are cards, sections and unparsed openers |
| `rich/cardSummary.ts` | Pure: what a card says |
| `rich/units.ts`, `rich/cardActions.ts` | Pure: neighbouring units; move, duplicate, delete, insert, new paragraph |
| `rich/richHost.ts`, `rich/mediaLookup.ts` | What Rich asks of React; media names by id |
| `rich/cardField.ts`, `rich/cardWidget.ts`, `rich/unparsedGutter.ts`, `rich/shownAsText.ts`, `rich/richTheme.ts`, `rich/richExtensions.ts` | Decorations, widgets, gutter, shown-as-text, find, theme, the Rich bundle |
| `rich/runCardAction.ts`, `rich/cardFocus.ts`, `rich/cardKeys.ts` | Actions in the view, card focus, keys |
| `rich/sectionBands.ts` | Section bars and side rule |
| `rich/commandRegistry.ts`, `rich/slashMenu.ts` | One registry; the slash completion |
| `app/src/test/resources/shortcodes/parser-fixtures.json` | Code cases and `cards` expectations |
| `it-selenium/src/test/resources/site-fixture/` (new) | The site fixture (criterion 10), read by the IT and by Vitest |
| `it-selenium/.../support/Editor.java`, `PressroomIT.java` | Mode and card helpers; forget the stored mode after each test |
| `it-selenium/.../RichEditorIT.java`, `EditorWrappedLinesIT.java`, `SiteFixtureIT.java` (new) | Browser checks |

---

### Task 0: Design the Rich write pane (no code)

**Files:**
- Create: `docs/design/editor/editor-rich-cards.html`

It extends `docs/design/editor/editor-writing-surface.html`: same `@dsCard` header form (`group="Editor"`), the same `.ed-light` / `.ed-dark` token blocks, and its `.ed-toolbar`, `.ed-tool`, `.ed-seg` and `.ed-ctllabel` controls, so the drawing is in the admin's quiet-instrument look (weight not size, caps-label headers).

- [ ] **Step 1:** Draw, in light and dark, a Rich write pane holding: a hero card (caps label "HERO BANNER", summary "Jake Fear · Left of the text · Download Resume", one thumbnail, Edit, Move up, Move down, Duplicate, Delete, and an overflow whose menu shows "Edit as text"); a feature-columns card ("Items: 4 · Design, Build, Ship"); one card selected (a text selection spanning it) and one focused (keyboard focus ring with `--focus`); a section as two slim bars ("SECTION · Soft" with Edit, Move up, Move down, Duplicate, Delete on the top bar) with a rule down the side of its editable lines and a card inside it; an unparsable opener with its gutter marker and the `blockForm.unparsable` wording as its tooltip; the "Deleted · Undo" notice; and the slash menu open under a line reading `/tim`, grouped "Page blocks" and "Content", filtered to Timeline.
- [ ] **Step 2:** Draw the toolbar at the width it really has at a 1400px window in the entry editor beside the rail (the row is about 688px; today's 16 controls need about 780px and wrap), with the Rich | Source control added and the preview in Side with its width control showing. Show how it fits on one row. Draw at least two options side by side for Jake to choose: (a) the width control collapses into one button showing the current width ("Fit ▾") that opens a three-item menu; (b) the quote, lists, code and table tools group behind one "More" button. Say under each which controls move and which stay.
- [ ] **Step 3:** Show the mock to Jake and wait for his yes, with the toolbar option chosen. Record his changes in the file. **Tasks 6 to 12 are not dispatched before this yes.** Tasks 1 to 5 do not draw anything and start at once.
- [ ] **Step 4:** Commit.

```bash
git add docs/design/editor/editor-rich-cards.html
git commit -m "docs(design): the Rich write pane, block cards, section band and a one-row toolbar" -m "Co-Authored-By: Claude Fable 5.2 <noreply@anthropic.com>
Claude-Session: https://claude.ai/code/session_01F1Gxe4FhgdaujLHEULA9AM"
```

---

### Task 1: The CodeMirror version check (spec 2.10)

**Files:**
- Create: `it-selenium/src/test/java/com/wikantik/pressroom/it/EditorWrappedLinesIT.java`
- Modify: `docs/dev/entries.md` ("Entry editing", a new bullet after "Editor"); if the fault reproduces, `app/frontend/package.json` and `app/frontend/package-lock.json`; if the probe in Step 1 fails, `it-selenium/src/test/java/com/wikantik/pressroom/it/support/PressroomIT.java` and `docs/dev/browser-its.md`

**Interfaces:**
- Produces: the IT browser offers Rich (fine pointer, viewport at least 760px wide), which Tasks 7 to 12 rely on.

- [ ] **Step 1: Write the probe and the check** in `EditorWrappedLinesIT` (log in, open a new entry, preview Off):
  - `theItBrowserOffersRich`: `matchMedia('(pointer: fine)').matches` is true and `innerWidth >= 760`.
  - `arrowDownFromEachVisualLineLandsOnTheNext`: set the text to one paragraph of 120 words, then a blank line, then `After.`; at a 1366x768 window it wraps to at least three visual lines (assert it: the paragraph's `.cm-line` height is at least three times the line height). Click at the paragraph's start, press `Home`. For each visual line but the last, press `ArrowDown` and read `.cm-cursor-primary`'s `getBoundingClientRect().top`: each step moves down by between 0.5 and 1.5 line heights, and the caret's `left` stays within one character width of where it started. From the last visual line, `ArrowDown` lands on the blank line.
- [ ] **Step 2:** Run `flock /tmp/claude-1000/pressroom-build.lock mvn verify -Pit -DskipUnitTests=true -Dit.test=EditorWrappedLinesIT`.
- [ ] **Step 3:** If `theItBrowserOffersRich` fails, find the Chrome switch or DevTools emulation that makes headless Chrome report a fine pointer, add it to `PressroomIT`'s Chrome options, record it in `docs/dev/browser-its.md` (a short section "The browser reports a fine pointer"), and run again. Never weaken `richAvailable` (Task 7) to suit the harness.
- [ ] **Step 4:** If `arrowDownFromEachVisualLineLandsOnTheNext` fails at 6.43.15: pin `@codemirror/view` to `6.43.13` (`cd app/frontend && node/node node/node_modules/npm/bin/npm-cli.js install @codemirror/view@6.43.13 --save-exact`); move another `@codemirror/*` package only as far as its peer range forces; run the IT again until it passes. Line wrapping stays on either way.
- [ ] **Step 5:** Record in `docs/dev/entries.md`: the check, the version tested, whether it reproduced, the version now held and why, and that `EditorWrappedLinesIT` is the check to re-run before any `@codemirror/view` bump.
- [ ] **Step 6:** Commit (add the package files only if they changed).

```bash
git add it-selenium/src/test/java/com/wikantik/pressroom/it/EditorWrappedLinesIT.java docs/dev/entries.md
git commit -m "test(editor): ArrowDown on wrapped lines at the held CodeMirror version, and the IT browser offers Rich" -m "Co-Authored-By: Claude Fable 5.2 <noreply@anthropic.com>
Claude-Session: https://claude.ai/code/session_01F1Gxe4FhgdaujLHEULA9AM"
```

---

### Task 2: Move the preview wiring out of `EditorSurface.tsx` (characterisation refactor)

**Files:**
- Create: `app/frontend/src/admin/editor/usePreviewWiring.ts`
- Modify: `app/frontend/src/admin/editor/EditorSurface.tsx`
- Test: the existing `test/admin/editor/editorSurface.test.tsx`, `blockForms.test.tsx`, `entryEditor.test.tsx`, unchanged

**Interfaces:**
- Produces:
  ```ts
  export interface PreviewWiring {
    preview: RefObject<PreviewHandle | null>;
    /** Null in Full, and while the text fits the editor (today's editorPlace). */
    editorTop: (() => EditorPlace | null) | undefined;
    findSource: (offset: number) => void;
    onDocChange: (change: ChangeDesc) => void;
  }
  export function usePreviewWiring(args: {
    editor: RefObject<EditorHandle | null>;
    settings: PreviewSettings;
    choose: (next: PreviewSettings) => void;
  }): PreviewWiring;
  ```
  It holds what `EditorSurface` does today for the preview: the `preview` ref, the editor-scroll effect (one message per animation frame), `editorPlace` (passed only in Side), `findSource` (Full switches to Side with `flushSync` first), and the `onDocChange` lambda. Task 8 extends `findSource`.

This is a characterisation refactor: no test is written or changed; the existing suites are the proof that behaviour did not move.

- [ ] **Step 1:** Run `PATH=$PWD/node:$PATH npx vitest run test/admin/editor/editorSurface.test.tsx test/admin/editor/blockForms.test.tsx test/admin/editor/entryEditor.test.tsx` and note the pass count.
- [ ] **Step 2:** Create `usePreviewWiring.ts` and move the code; `EditorSurface.tsx` calls the hook and passes its results to `PreviewPane` and `CodeMirrorField`. Keep the `react-hooks/refs` lint comment where it is still needed, with its reason.
- [ ] **Step 3:** Run the same three files. Expected: the same pass count; `git diff --stat app/frontend/test` is empty.
- [ ] **Step 4:** Run `PATH=$PWD/node:$PATH npm test` and `PATH=$PWD/node:$PATH npm run build`. Expected: PASS, no new lint warning.
- [ ] **Step 5:** Commit.

```bash
git add app/frontend/src/admin/editor/usePreviewWiring.ts app/frontend/src/admin/editor/EditorSurface.tsx
git commit -m "refactor(editor): the preview wiring leaves EditorSurface for its own hook" -m "Co-Authored-By: Claude Fable 5.2 <noreply@anthropic.com>
Claude-Session: https://claude.ai/code/session_01F1Gxe4FhgdaujLHEULA9AM"
```

---

### Task 3: The editor core: `extensions`, `applyChanges`, the mode field (spec 2.1, 2.2)

**Files:**
- Create: `app/frontend/src/admin/editor/rich/applyChanges.ts`, `app/frontend/src/admin/editor/rich/writeModeField.ts`
- Modify: `app/frontend/src/editor.js`, `app/frontend/src/editor.d.ts`, `app/frontend/src/admin/editor/CodeMirrorField.tsx`, `app/frontend/src/admin/editor/EditorSurface.tsx` (`submitBlock`'s edit path)
- Test: `app/frontend/test/admin/editor/rich/applyChanges.test.ts`, `app/frontend/test/admin/editor/rich/writeModeField.test.ts`, `test/admin/editor/codeMirrorField.test.tsx`, `test/admin/editor/blockForms.test.tsx`

**Interfaces:**
- Produces:
  ```ts
  // rich/applyChanges.ts
  export interface TextChange { from: number; to: number; insert: string; }
  export interface ApplyOptions {
    /** In the document after the changes. */
    selection?: { anchor: number; head?: number };
    /** Default 'input.rich'. */
    userEvent?: string;
    scrollIntoView?: boolean;
  }
  /** False, and nothing dispatched, when read-only, while composing, when empty, or when two changes overlap. */
  export function applyChanges(view: EditorView, changes: readonly TextChange[], options?: ApplyOptions): boolean;

  // rich/writeModeField.ts
  export type WriteMode = 'rich' | 'source';
  export const setWriteModeEffect: StateEffectType<WriteMode>;
  export const writeModeField: StateField<WriteMode>;
  export const richCompartment: Compartment;
  /** The mode field at `initial`, and the compartment holding rich() in Rich and [] in Source. */
  export function writeModeSetup(initial: WriteMode, rich: () => Extension): Extension;
  export function writeModeOf(state: EditorState): WriteMode; // 'source' when the field is absent
  /** Switches mode in one transaction (the effect plus the reconfigure) and keeps the top visible line at the top. False when already in `mode` or composing. */
  export function switchWriteMode(view: EditorView, mode: WriteMode): boolean;
  ```
  `editor.js` `create(options)` takes `extensions?: readonly Extension[]`, appended after its own. `EditorHandle` gains `applyChanges(changes: readonly TextChange[], options?: ApplyOptions): boolean`. `CodeMirrorFieldProps` gains `writeMode?: WriteMode` (default `'source'`) and `rich?: () => Extension` (default `() => []`); a changed `writeMode` prop calls `switchWriteMode`.
- Rules: changes are sorted by `from`, each clamped to `[0, doc.length]`; touching changes are allowed, overlapping ones refuse the call. The transaction carries `isolateHistory.of('full')` so it is exactly one undo step. Clamping happens before the overlap check.

- [ ] **Step 1: Write the failing tests** in `applyChanges.test.ts` (a real `EditorView` over `history()`, mounted in jsdom):
  - `applies sorted changes in one transaction`: changes given out of order produce the same text as in order; one `updateListener` call with `docChanged`.
  - `clamps to the document`: `{from: -5, to: 999, insert: 'x'}` on `abc` gives `x`.
  - `is one undo step, never merged with typing before or after`: type `a`, apply, type `b`; `undo` once removes `b`, once more removes the applied change only.
  - `refuses read-only`: with `EditorState.readOnly.of(true)` it returns false and the text is unchanged.
  - `refuses while composing` (Review Focus 4): with `view.composing` stubbed true (`Object.defineProperty`), false, no dispatch.
  - `refuses overlapping changes`; `refuses an empty list`.
  - `sets the selection it is given, in the new document`.
- [ ] **Step 2:** Run `PATH=$PWD/node:$PATH npx vitest run test/admin/editor/rich/applyChanges.test.ts`. Expected: FAIL, module not found.
- [ ] **Step 3:** Implement `applyChanges`.
- [ ] **Step 4:** Run it. Expected: PASS.
- [ ] **Step 5: Write the failing mode tests** in `writeModeField.test.ts` (bare `EditorState`, plus one mounted view):
  - `Source installs none of Rich's extensions` (criterion 2): build `baseline = EditorState.create({doc, extensions: base})` and `source = EditorState.create({doc, extensions: [base, writeModeSetup('source', () => richExtensions(fakeHost()))]})`. For each of `EditorView.decorations`, `EditorView.atomicRanges`, `keymap`, `EditorState.transactionFilter`, `EditorState.transactionExtender`, `EditorView.inputHandler`, `EditorView.updateListener`, `EditorState.languageData`, `gutterLineClass`, the facet's value has the same length in both; `richCompartment.get(source)` is `[]`; and `source.field(f, false)` is `undefined` for every `f` in `RICH_FIELDS`. Until Task 6 creates `rich/richExtensions.ts`, the test defines `richExtensions` as a local stub returning a `ViewPlugin` and a `StateField`, and `RICH_FIELDS` as `[thatField]`; Task 6 replaces the stub with the real import.
  - `Rich installs them, and switching back removes them all`: after `switchWriteMode(view, 'rich')` the compartment is non-empty and the field present; after `'source'` the state matches the baseline as above.
  - `a switch changes no text and keeps the selection`: doc and `selection.main` equal before and after a round trip.
  - `a switch keeps the top visible line at the top`: `EditorView.scrollIntoView` is called with the offset `CodeMirrorField`'s `topVisibleOffset` computes, `{ y: 'start' }` (spy, as `codeMirrorField.test.tsx` does).
  - `switching while composing does nothing`.
- [ ] **Step 6:** Run it. Expected: FAIL, module not found.
- [ ] **Step 7:** Implement `writeModeField.ts`; add `extensions` to `editor.js` and `editor.d.ts`; in `CodeMirrorField`, pass `writeModeSetup(props.writeMode ?? 'source', () => latest.current.rich?.() ?? [])` as `extensions`, add `applyChanges` to the handle (no view: false), and switch on a changed `writeMode` prop. Move `topVisibleOffset`'s computation into an exported function `topVisibleOffset(view: EditorView): number` in `writeModeField.ts` and have the handle call it.
- [ ] **Step 8:** Add to `codeMirrorField.test.tsx`: `applyChanges on a gone editor is false`. Add to `blockForms.test.tsx`: `a form save is one undo step`: Edit block on the hero fixture, change Button text, Save; one `undo` restores the original text. Change `submitBlock`'s edit path in `EditorSurface.tsx` from `view.dispatch` to `editor.current.applyChanges([{from, to, insert}])`.
- [ ] **Step 9:** Run `writeModeField.test.ts`, `codeMirrorField.test.tsx`, `blockForms.test.tsx`, `editorSurface.test.tsx`. Expected: PASS.
- [ ] **Step 10:** Commit.

```bash
git add app/frontend/src/admin/editor/rich/applyChanges.ts app/frontend/src/admin/editor/rich/writeModeField.ts app/frontend/src/editor.js app/frontend/src/editor.d.ts app/frontend/src/admin/editor/CodeMirrorField.tsx app/frontend/src/admin/editor/EditorSurface.tsx app/frontend/test/admin/editor/rich/applyChanges.test.ts app/frontend/test/admin/editor/rich/writeModeField.test.ts app/frontend/test/admin/editor/codeMirrorField.test.tsx app/frontend/test/admin/editor/blockForms.test.tsx
git commit -m "feat(editor): one writer (applyChanges), an extensions seam, and a mode field that leaves Source untouched" -m "Co-Authored-By: Claude Fable 5.2 <noreply@anthropic.com>
Claude-Session: https://claude.ai/code/session_01F1Gxe4FhgdaujLHEULA9AM"
```

---

### Task 4: Which text is a card, and what it says (spec 2.3, 2.4; pure)

**Files:**
- Create: `app/frontend/src/admin/editor/rich/cardScan.ts`, `app/frontend/src/admin/editor/rich/cardSummary.ts`, `app/src/test/java/com/wikantik/pressroom/business/ShortcodeInCodeRenderingTest.java`
- Modify: `app/src/test/resources/shortcodes/parser-fixtures.json`, `docs/dev/content-features.md` ("Shortcodes")
- Test: `app/frontend/test/admin/editor/rich/cardScan.test.ts`, `app/frontend/test/admin/editor/rich/cardSummary.test.ts`, `ShortcodeParserFixturesTest` (unchanged; it reads the new cases), `ShortcodeInCodeRenderingTest`

**Interfaces:**
- Consumes: `parseShortcodes`, `parseShortcodesIn`, `Tag` (`shortcodeParser.ts`); `SHORTCODE_CARDS` (`shortcodeCards.ts`); `schemaOf` (`blockSchemas.ts`); `modelFromTag`, `BlockParseError` (`blockModel.ts`).
- Produces:
  ```ts
  // rich/cardScan.ts
  export interface CardSpec {
    name: string;                 // lower-case
    kind: 'card' | 'section';
    from: number;                 // start of the opener's line; the opener is at column 0
    to: number;                   // end of the closer's (or bare tag's) line, before its line break
    tag: Tag;
    children: readonly CardSpec[]; // a section's whole-line blocks, in order; [] otherwise
    sectionFrom: number | null;    // `from` of the enclosing section, null at the top level
  }
  export interface UnparsedOpener { name: string; from: number; } // the opener line's start
  export interface CardScan { cards: readonly CardSpec[]; unparsed: readonly UnparsedOpener[]; }
  export const CARD_NAMES: readonly string[];     // SHORTCODE_CARDS names
  export function scanCards(text: string, names?: readonly string[]): CardScan; // names default CARD_NAMES
  export function flattenCards(scan: CardScan): CardSpec[]; // document order, a section before its children
  /** The innermost card with from <= pos <= to, or null. */
  export function cardAt(scan: CardScan, pos: number): CardSpec | null;

  // rich/cardSummary.ts
  export type SummaryPart =
    | { kind: 'text'; text: string }
    | { kind: 'media'; id: string }                         // a file name to look up
    | { kind: 'message'; key: string; args: readonly string[] };
  export interface CardSummary { labelKey: string; parts: readonly SummaryPart[]; thumbnailId: string | null; }
  export function summarizeCard(text: string, card: CardSpec): CardSummary;
  ```
- Card rules (in this order): a tag is considered when it is top level, or a direct child tag of a section's body (recursively, so a section in a section is a section with children); its name is in `names`; it is not an `[[escape]]` (the parser already skips those); its opener is at column 0; its closer's end (or the bare tag's end) is followed only by spaces or tabs to the line end or the document end. A considered tag that "does not parse" is not a card but an `UnparsedOpener`: a name with a schema for which `modelFromTag` throws `BlockParseError`, or `map` or `faq` with no closer. `kind` is `'section'` for `section`, else `'card'`. A whole-line tag whose name is not in `names` is ignored.
- Summary rules (`labelKey` is `shortcode.<name>.label`):
  - hero: the body's first non-blank line, leading `#`, list or quote marker and spaces removed, cut to 80 characters with `…`; `message block.hero.side.<side>` (default `right`); the `action` text when set. `thumbnailId` = `image`.
  - features, cards, timeline: `message editor.card.items [count]` (children read with `parseShortcodesIn` and the schema's child name), then one text part of the first three child titles joined `, `.
  - posts: `message editor.card.posts [count or 3]`; `category` and `title` as text parts when set.
  - file, audio: `media id`. video: `media id`, or the `url` as text when there is no id; `thumbnailId` = `poster`. image: `media id`; `thumbnailId` = `id`.
  - gallery: `dir`; map: `auto` when set, else `message editor.card.pins [count of [pin]]`; cta: `label`; faq: `message editor.card.questions [count of [q]]`; contact, subscribe, subpages: no parts.
  - section: `message block.section.tone.<tone>` when `tone` is set.
  - Values are taken from the parsed attributes as written; nothing is unescaped or rendered.

- [ ] **Step 1: Write the Java characterisation tests** (they pass at once; say so in each javadoc):
  - Append to `parser-fixtures.json`, each with `names` and `expect` as the file's header describes, and a new optional field `cards`: a list of `[firstLine, lastLine]` (1-based) for each card the TypeScript scan must find (the Java test ignores the field):
    - `a tag inside a backtick fence is still a tag`: names `["cta"]`, text ``"Intro\n\n```\n[cta label=\"Go\"]\n```\n"``, cards `[[4, 4]]`.
    - `a block inside a tilde fence is still a tag`: names `["hero"]`, text `"~~~\n[hero]\nHi\n[/hero]\n~~~\n"`, cards `[[2, 4]]`.
    - `a tag in an indented code block is still a tag, but not at column 0`: names `["cta"]`, text `"Code:\n\n    [cta label=\"Go\"]\n"`, cards `[]`.
    - `a tag inside a code span is still a tag, mid-line`: names `["cta"]`, text ``"Use `[cta label=\"Go\"]` here.\n"``, cards `[]`.
    - `a whole-line tag with trailing spaces`: names `["cta"]`, text `"[cta label=\"Go\"]  \nNext\n"`, cards `[[1, 1]]`.
    - Add `cards` to the existing `a bare tag with no attributes and no body (the subpages block)` case: `[[3, 3]]`.
  - `ShortcodeInCodeRenderingTest` (set up as `SourceMarkedRenderingTest` builds its renderer): `aFencedTagIsExpandedAndItsHtmlShowsAsCode`: rendering ``"```\n[cta href=\"https://example.com\" label=\"Go\"]\n```\n"`` gives a `<pre><code>` whose text holds `&lt;` (the expander's HTML, escaped by commonmark); `anIndentedTagIsExpandedAndShowsAsCode` likewise; `aTagInACodeSpanIsExpandedInsideTheSpan`: the `<code>` holds the escaped HTML.
- [ ] **Step 2:** Run `flock /tmp/claude-1000/pressroom-build.lock mvn -pl app test -Dtest='ShortcodeParserFixturesTest,ShortcodeInCodeRenderingTest'`. Expected: PASS (characterisation). If a rendering assertion fails, the test records what the server actually does: correct the assertion to the observed output, never the server, and note it for Step 10.
- [ ] **Step 3: Write the failing scan tests** in `cardScan.test.ts`:
  - `card ranges are exactly the top-level whole-line tags of every parser fixture` (criterion 4): for each fixture, `scanCards(f.text, f.names)` card `[from, to]` pairs equal an oracle computed in the test from `parseShortcodes(f.text, f.names)`: top-level tags whose `from` is 0 or follows `\n`, and whose `to` is followed by `/^[ \t]*(\n|$)/`, widened to whole lines. Where a fixture has `cards`, the line numbers of the scan's cards equal it.
  - `an inline tag, an escaped tag and an indented opener stay text`.
  - `an unclosed container is an unparsed opener, not a card`: `"[timeline]\n[event title=\"a\"]x[/event]\n"` gives no card and `unparsed` `[{name: 'timeline', from: 0}]`; likewise `[section tone="soft"]` with no closer and `[map]` with no closer.
  - `a section's whole-line blocks are its children`: `"[section]\nText\n\n[hero]\nHi\n[/hero]\n[/section]\n"` gives one section whose `children` is the hero, `sectionFrom` 0; a mid-line tag in the body is not a child.
  - `two cards with nothing between them are two cards`; `a card at the very start and one at the very end`; `CRLF text is not a concern` (the editor's document is LF; test LF only, and say so in a comment).
  - `cardAt finds the innermost card, bounds included`.
- [ ] **Step 4:** Run `PATH=$PWD/node:$PATH npx vitest run test/admin/editor/rich/cardScan.test.ts`. Expected: FAIL, module not found.
- [ ] **Step 5:** Implement `cardScan.ts`.
- [ ] **Step 6:** Run it, and `test/admin/editor/shortcodeParser.test.ts` (it reads the new fixture cases). Expected: PASS.
- [ ] **Step 7: Write the failing summary tests** in `cardSummary.test.ts`, one per row of the rules above, with literal texts, e.g.:
  - `hero`: `"[hero image=\"m1\" side=\"left\" action=\"Download Resume\"]\n## Jake Fear\nMore\n[/hero]"` gives parts `[text 'Jake Fear', message block.hero.side.left, text 'Download Resume']`, `thumbnailId 'm1'`.
  - `timeline with five events`: `message editor.card.items ['5']`, text of the first three titles.
  - `a video by address shows the address; by id names the file and its poster is the thumbnail`.
  - `a value holding markup is a text part as written`: `[cta label="<img src=x onerror=alert(1)>"]` gives that exact string as a text part.
  - `a long first line is cut to 80 characters with an ellipsis`.
- [ ] **Step 8:** Run it. Expected: FAIL.
- [ ] **Step 9:** Implement `cardSummary.ts`. Run it. Expected: PASS.
- [ ] **Step 10:** In `docs/dev/content-features.md` ("Shortcodes"), record what Step 2 established: the expander runs before commonmark and ignores Markdown code, so a registered tag in a fence, an indented block or a code span is expanded and its HTML shows as code; `[[name]]` is the way to show a tag's text; Rich follows the expander (a column-0 whole-line tag in a fence is a card).
- [ ] **Step 11:** Commit.

```bash
git add app/frontend/src/admin/editor/rich/cardScan.ts app/frontend/src/admin/editor/rich/cardSummary.ts app/frontend/test/admin/editor/rich/cardScan.test.ts app/frontend/test/admin/editor/rich/cardSummary.test.ts app/src/test/resources/shortcodes/parser-fixtures.json app/src/test/java/com/wikantik/pressroom/business/ShortcodeInCodeRenderingTest.java docs/dev/content-features.md
git commit -m "feat(editor): which text is a block card and what the card says; fixtures pin shortcodes inside code" -m "Co-Authored-By: Claude Fable 5.2 <noreply@anthropic.com>
Claude-Session: https://claude.ai/code/session_01F1Gxe4FhgdaujLHEULA9AM"
```

---

### Task 5: What each card action changes (spec 2.5, 2.8 insertion point; pure)

**Files:**
- Create: `app/frontend/src/admin/editor/rich/units.ts`, `app/frontend/src/admin/editor/rich/cardActions.ts`
- Test: `app/frontend/test/admin/editor/rich/units.test.ts`, `app/frontend/test/admin/editor/rich/cardActions.test.ts`

**Interfaces:**
- Consumes: `CardSpec`, `CardScan`, `cardAt` (Task 4); `TextChange` (Task 3).
- Produces:
  ```ts
  // rich/units.ts
  /** A top-level unit: a card (or section), or one top-level Markdown block, as whole lines. */
  export interface Unit { from: number; to: number; card: CardSpec | null; }
  /** The tree to read units from: complete up to `upto` if that is quick, else what there is. */
  export function unitTree(state: EditorState, upto: number): Tree; // ensureSyntaxTree(state, upto, 100) ?? syntaxTree(state)
  /** The unit holding `pos`, or null on a blank line. */
  export function unitAt(state: EditorState, scan: CardScan, pos: number, tree: Tree): Unit | null;
  /** The unit next to `of` on the side `direction`, within the same section body (or the document); null at the edge. */
  export function neighbourUnit(state: EditorState, scan: CardScan, of: Unit, direction: -1 | 1, tree: Tree): Unit | null;

  // rich/cardActions.ts
  export interface CardEdit {
    changes: TextChange[];
    /** The span the action may change, in the old document. */
    range: { from: number; to: number };
    /** In the new document: where the acted-on card (or the neighbour after a delete, or the caret) is. */
    focusAt: number;
  }
  export function moveCard(state: EditorState, scan: CardScan, card: CardSpec, direction: -1 | 1, tree: Tree): CardEdit | null;
  export function duplicateCard(state: EditorState, card: CardSpec): CardEdit;
  export function deleteCard(state: EditorState, scan: CardScan, card: CardSpec, tree: Tree): CardEdit;
  /** Where a block goes in Rich: its own lines at the caret's block boundary (2.8). */
  export function blockInsertion(state: EditorState, scan: CardScan, pos: number, text: string, tree: Tree): CardEdit;
  /** Typing (or pasting) on a focused card: a new paragraph after it holding `typed`; focusAt is the caret after it. */
  export function newParagraphAfter(state: EditorState, card: CardSpec, typed: string): CardEdit;
  ```
- Unit rules: going down from `of`, skip blank lines; if a card from `scan` (at the same level) starts at the first non-blank line, that card is the unit; else the unit is the top-level child of the Lezer `Document` node that holds that line's start, or, past `tree.length`, the run of non-blank lines there; either way clipped to end before the next card's line and inside the enclosing section body (the lines between its opener and closer). Going up is the mirror image. A section's opener and closer lines are bounds, never units.
- Edit rules (`\n\n` is one blank line):
  - **Move** A past neighbour B (X is A's other neighbour, Y is B's other neighbour, each a unit or absent): the result reads X, B, A, Y in place of X, A, B, Y. One change replaces `[X ? X.to : A.from or B.from, Y ? Y.from : B.to or A.to]` (whichever side the region spans); every gap between two of X, A, B, Y inside it becomes exactly `\n\n`; a gap to a section bound or the document edge keeps its text. No neighbour: `null`.
  - **Duplicate**: insert `"\n\n" + text(A)` at `A.to`; `focusAt` is the copy's start.
  - **Delete**: with a unit Y after A, remove `[A.from, Y.from)`; else with a unit X before, remove `[X.to, A.to]`; else remove `[A.from, min(A.to + 1, length)]`. `focusAt` is Y's new start, else X's start, else 0.
  - **Block insertion**: `text` loses one trailing `\n`. On a blank line L: insert at `L.from`, prefixed with `\n` when the line above is non-blank and suffixed with `\n` when the line below is non-blank. Inside a unit U (a card when `cardAt` finds one, which is the case for a focused card's cursor at its `from`): insert `"\n\n" + text` at `U.to`, plus a trailing `\n` when the line after U is non-blank. In an empty document: `text`. `focusAt` is the block's start.
  - **New paragraph after**: insert `"\n\n" + typed` at `card.to`, plus `\n` when the line after the card is non-blank; `focusAt` is just after `typed`.

- [ ] **Step 1: Write the failing tests.** `units.test.ts`:
  - `the unit after a card is the next card when one starts there`; `else the Markdown block there` (a heading, a list, a fenced code block containing blank lines stays one unit); `a paragraph running straight into a card line stops before the card`; `inside a section the neighbours stop at its bars`; `past a partial tree the unit is the blank-line-separated run` (build a state whose `syntaxTree(state).length` is less than the doc length, assert that precondition, then the unit beyond it).
  `cardActions.test.ts` (each asserts the exact new text, that `text.slice(0, range.from)` and `text.slice(range.to)` are unchanged, and `focusAt`):
  - `move past a paragraph`: `"Intro\n\n[cta label=\"Go\"]\n\nPara\n\nEnd"` down gives `"Intro\n\nPara\n\n[cta label=\"Go\"]\n\nEnd"`.
  - `move past another card`; `move normalises the gaps it touches to one blank line` (a card adjacent to a paragraph with no blank line moves and both new gaps are `\n\n`); `no move at the first or last place` (`null`, criterion 5's disabled case); `a card in a section moves within it and not past its bars`.
  - `duplicate puts a copy below`.
  - `delete in the middle, at the start and at the end leaves no stray blank line`: `"P1\n\n[A]\n\nP2"` gives `"P1\n\nP2"`; `"[A]\n\nP2"` gives `"P2"`; `"P1\n\n[A]"` gives `"P1"`; `"[A]\n[B]"` deleting A gives `"[B]"` (A and B are real `cta` tags in the test).
  - `block insertion on a blank line, inside a paragraph, on a focused card, in an empty document, at the document end`, each with its exact text.
  - `new paragraph after a card followed directly by another card` (Review Focus 3): `"[A]\n[B]"` typing `x` gives `"[A]\n\nx\n\n[B]"` and both are still cards when rescanned.
- [ ] **Step 2:** Run `PATH=$PWD/node:$PATH npx vitest run test/admin/editor/rich/units.test.ts test/admin/editor/rich/cardActions.test.ts`. Expected: FAIL, modules not found.
- [ ] **Step 3:** Implement `units.ts` and `cardActions.ts`.
- [ ] **Step 4:** Run both. Expected: PASS.
- [ ] **Step 5:** Commit.

```bash
git add app/frontend/src/admin/editor/rich/units.ts app/frontend/src/admin/editor/rich/cardActions.ts app/frontend/test/admin/editor/rich/units.test.ts app/frontend/test/admin/editor/rich/cardActions.test.ts
git commit -m "feat(editor): what moving, duplicating, deleting and inserting a block changes, and nothing else" -m "Co-Authored-By: Claude Fable 5.2 <noreply@anthropic.com>
Claude-Session: https://claude.ai/code/session_01F1Gxe4FhgdaujLHEULA9AM"
```

---

### Task 6: Cards drawn over the text (spec 2.3 to 2.5, the text model) [gated on Task 0]

**Files:**
- Create: `app/frontend/src/admin/editor/rich/richHost.ts`, `rich/mediaLookup.ts`, `rich/cardField.ts`, `rich/cardWidget.ts`, `rich/unparsedGutter.ts`, `rich/shownAsText.ts`, `rich/richTheme.ts`, `rich/richExtensions.ts` (all under `app/frontend/src/admin/editor/`), `app/src/test/java/com/wikantik/pressroom/ui/EditorRichMessagesTranslatedTest.java`, `app/frontend/test/admin/editor/rich/corpus/` (four post-shaped `.md` files written for the repo: prose with headings, lists, a fence and an image; a travel post with `[gallery]` and `[map]`; a post with `[video]` and `[cta]` between paragraphs; a post that is one long paragraph)
- Modify: `app/src/main/resources/ApplicationResources*.properties` (8 files)
- Test: `app/frontend/test/admin/editor/rich/cardField.test.ts`, `cardWidget.test.ts`, `shownAsText.test.ts`, `richInvariants.test.ts`, `cardCost.test.ts`; `writeModeField.test.ts` (stub replaced by the real import)

**Interfaces:**
- Consumes: Tasks 3 and 4.
- Produces:
  ```ts
  // rich/mediaLookup.ts
  export interface MediaInfo { name: string; thumbnailUrl: string | null; }
  export interface MediaLookup {
    /** undefined: not loaded yet; null: no such file. */
    peek(id: string): MediaInfo | null | undefined;
    load(id: string): Promise<MediaInfo | null>;
  }
  /** Reads through the query cache under useMediaFile's key; thumbnailUrl from screens/media/shared for images. */
  export function useMediaLookup(handle: string): MediaLookup;

  // rich/richHost.ts  (Task 8 adds editCard and deleted)
  export interface RichHost { t: Translate; media: MediaLookup; }
  export const richHostFacet: Facet<RichHost, RichHost>;

  // rich/cardField.ts
  export interface CardState { scan: CardScan; decorations: DecorationSet; atomic: DecorationSet; }
  export const cardField: StateField<CardState>;
  /** A pure function of the state's text, its shown-as-text ranges and its selection; `previous` only lends widget instances back. */
  export function buildCardState(state: EditorState, previous?: CardState): CardState;

  // rich/shownAsText.ts
  export interface TextRange { from: number; to: number; }
  export const showAsText: StateEffectType<TextRange>;
  export const shownAsTextField: StateField<readonly TextRange[]>;

  // rich/richExtensions.ts
  export function richExtensions(host: RichHost): Extension;
  export const RICH_FIELDS: readonly StateField<unknown>[]; // cardField, shownAsTextField
  ```
- Widget DOM contract (ITs and later tasks pin it): the root is `div.rich-card` with `data-block="<name>"`, `role="group"`, `aria-label="<label>"`; inside it `.rich-card-label`, `.rich-card-summary` (parts joined ` · `), an optional `img.rich-card-thumb` (`alt=""`), and an empty `.rich-card-actions` that Task 8 fills; a selected card (the main selection is non-empty and covers it) carries `.is-selected`. `CardWidget.ignoreEvent` returns true. Equality is name, source text and selected flag, so an unchanged card is not redrawn.
- Rules: the field draws every card from `flattenCards(scan)` with `kind === 'card'` and not inside a shown-as-text range as one block replace decoration over its lines, also listed in `atomic` (provided to `EditorView.atomicRanges`); sections stay text until Task 10. `shownAsTextField` maps its ranges through changes, drops a range when the main selection head leaves it, drops all on `setWriteModeEffect`, and is never part of history. Find: a `transactionExtender` adds `showAsText` for the card holding the selection of a `select.search` transaction (the current match), so the block shows as text while it is the match and returns when the match moves on. The gutter shows a marker (`span.rich-unparsed`, `title` and `aria-label` = `t('blockForm.unparsable', label)`) on each unparsed opener's line; `richTheme.ts` shows the gutter in Rich only. A media part shows `peek(id)?.name`, else the id while loading or unknown, and replaces the id with the name when `load` resolves and the node is still connected; a thumbnail shows only once its URL is known.
- New keys (English; translate in all 8): `editor.card.items=Items: {0}`, `editor.card.posts=Posts: {0}`, `editor.card.pins=Pins: {0}`, `editor.card.questions=Questions: {0}`. Composed in `cardSummary.ts` and `cardWidget.ts`: list them, and `block.hero.side.*`, `block.section.tone.*`, `shortcode.*.label`, in a comment there.

- [ ] **Step 1: Write the failing tests.**
  - `cardField.test.ts` › `after random edits the card field equals a rebuild, under a partial parse` (criterion 3): with a seeded generator written in the test (mulberry32, seed printed on failure), for each corpus document (the `block-forms.json` texts, the post corpus, and one 400 KB document repeating them), apply 300 random edits drawn from inserting `[`, `]`, `\n`, `[/hero]`, `[hero]\n`, `x`, and deleting a random span; after each, `tr.state.field(cardField).scan` deep-equals `scanCards(doc)` and its decoration ranges and widget names equal `buildCardState(tr.state)`'s. For the 400 KB document assert first that `syntaxTree(state).length < state.doc.length`.
  - `cardField.test.ts` › `a pasted block on its own lines becomes a card; mid-paragraph it stays text` (Review Focus 2): dispatch each paste with `userEvent: 'input.paste'`; the doc is exactly the paste; the card count is as stated.
  - `cardWidget.test.ts` (mounted view with Rich): `a card shows its label, summary and thumbnail`; `markup in a value is shown as text` (`[cta label="<img src=x onerror=alert(1)>"]`: no `img[src="x"]` anywhere, `textContent` holds the literal); `a media id is never shown once the name is known` (lookup answers `{name: 'cv.pdf'}`: the summary says `cv.pdf`, not the id, and says the id before `load` resolves); `an unknown id stays the id`; `an unparsed opener has the gutter marker with the unparsable wording`.
  - `shownAsText.test.ts`: `a range maps through edits before it`; `leaves when the selection leaves`; `clears on a mode switch`; `is not undone`; `find shows the matched card as text and gives it back when the match moves on` (open the search panel, `setSearchQuery`, `findNext` twice across a match inside a hero body and one in prose: after the first no `.rich-card[data-block=hero]`, after the second it is back).
  - `richInvariants.test.ts` › `no corpus document changes when Rich is toggled, the caret visits every line start and end, and every card body is clicked` (criterion 1): mount editor.js `create` with `writeModeSetup('rich', …)` in jsdom; count doc-changing transactions with an `updateListener`; for each corpus document: switch to Source and back; dispatch `{selection: {anchor: line.from}, userEvent: 'select'}` and the same for `line.to` for every line; `mousedown` and `click` on every `.rich-card-summary`; the count stays 0 and the doc is unchanged. Export the corpus loader as `loadCorpus(): Array<{name: string; text: string}>` from `test/admin/editor/rich/corpusLoader.ts` for Tasks 10 and 12 to extend.
  - `cardCost.test.ts` › `decoration cost grows no worse than linearly up to 200 KB` (criterion 11): build documents of 50 KB and 200 KB from the corpus, and a 200 KB document that is one `[timeline]` of events (the one enormous block); after a warm-up, take the median of seven timings of `buildCardState(state)` and of one keystroke's field update in the middle of each; each 200 KB median is at most 8 times the 50 KB median (4 times the length, twice the slack). No millisecond bound.
  - In `writeModeField.test.ts`, replace the stub with `import { richExtensions, RICH_FIELDS } from '…/rich/richExtensions'` and a fake host; it must still pass.
  - `EditorRichMessagesTranslatedTest.everyRichEditorLabelIsTranslatedInEveryLocale` with this task's four keys.
- [ ] **Step 2:** Run each new Vitest file and `flock /tmp/claude-1000/pressroom-build.lock mvn -pl app test -Dtest=EditorRichMessagesTranslatedTest`. Expected: FAIL (modules and keys missing).
- [ ] **Step 3:** Implement the eight `rich/` files and the keys. `buildCardState` rescans the whole text (linear), and reuses `previous`'s widget instances by equality; any incremental scheme must keep the criterion 3 test green.
- [ ] **Step 4:** Run the files above, then `PATH=$PWD/node:$PATH npm test`. Expected: PASS.
- [ ] **Step 5:** Commit.

```bash
git add app/frontend/src/admin/editor/rich/richHost.ts app/frontend/src/admin/editor/rich/mediaLookup.ts app/frontend/src/admin/editor/rich/cardField.ts app/frontend/src/admin/editor/rich/cardWidget.ts app/frontend/src/admin/editor/rich/unparsedGutter.ts app/frontend/src/admin/editor/rich/shownAsText.ts app/frontend/src/admin/editor/rich/richTheme.ts app/frontend/src/admin/editor/rich/richExtensions.ts app/frontend/test/admin/editor/rich/ app/src/main/resources/ApplicationResources.properties app/src/main/resources/ApplicationResources_de.properties app/src/main/resources/ApplicationResources_es.properties app/src/main/resources/ApplicationResources_fr.properties app/src/main/resources/ApplicationResources_ja.properties app/src/main/resources/ApplicationResources_ko.properties app/src/main/resources/ApplicationResources_ru.properties app/src/main/resources/ApplicationResources_zh_CN.properties app/src/test/java/com/wikantik/pressroom/ui/EditorRichMessagesTranslatedTest.java
git commit -m "feat(editor): Rich draws each whole-line block as a card over its own text" -m "Co-Authored-By: Claude Fable 5.2 <noreply@anthropic.com>
Claude-Session: https://claude.ai/code/session_01F1Gxe4FhgdaujLHEULA9AM"
```

---

### Task 7: Rich | Source on the surface, and a one-row toolbar (spec 2.2) [gated on Task 0]

**Files:**
- Create: `app/frontend/src/admin/editor/rich/writeModeSetting.ts`, `it-selenium/src/test/java/com/wikantik/pressroom/it/RichEditorIT.java`
- Modify: `app/frontend/src/keys.js`, `app/frontend/src/editor.d.ts`, `app/frontend/src/admin/editor/CodeMirrorField.tsx`, `app/frontend/src/admin/editor/EditorSurface.tsx` (control, `Mod-E`, toolbar shape, guide row), `app/src/main/webapp/pressroom-ui/styles/pressroom-editor.css`, the 8 bundles, `EditorRichMessagesTranslatedTest.java`, `it-selenium/.../support/Editor.java`, `it-selenium/.../support/PressroomIT.java`; if the chosen toolbar option moves the width control into a menu, every IT using `Editor.WIDTH_*` (`grep -rn "WIDTH_FIT\|WIDTH_PHONE\|WIDTH_DESKTOP" it-selenium/src/test/java`)
- Test: `app/frontend/test/admin/editor/rich/writeMode.test.tsx`, `app/frontend/test/keys.test.mjs`, `test/admin/editor/editorSurface.test.tsx`, `RichEditorIT`

**Interfaces:**
- Consumes: `switchWriteMode`, `WriteMode` (Task 3); `richExtensions`, `useMediaLookup` (Task 6).
- Produces:
  ```ts
  // rich/writeModeSetting.ts
  export const WRITE_MODE_KEY_PREFIX = 'pressroom.editor.writeMode.v1:';
  export const DEFAULT_WRITE_MODE: WriteMode; // 'source' until Task 12
  export const RICH_MIN_WIDTH = 760;
  export function readWriteMode(storage: Storage, contextPath: string): WriteMode; // unreadable: the default
  export function writeWriteMode(storage: Storage, contextPath: string, mode: WriteMode): void; // a throwing storage is tolerated
  /** Fine pointer and innerWidth >= RICH_MIN_WIDTH; false without matchMedia. */
  export function richAvailable(win: { matchMedia?: (q: string) => { matches: boolean }; innerWidth: number }): boolean;
  ```
  `hostBindings` gains `{ key: 'Mod-e', run: bind(options.onToggleMode) }`; `EditorOptions` gains `onToggleMode?: () => void`. The surface decides `richOffered` once at mount; `mode = richOffered ? stored : 'source'`; only a click or `Mod-E` writes the setting. The control is `#editorWriteMode`, `role="radiogroup"`, buttons `[data-value=rich|source]` with `aria-checked`, rendered only when Rich is offered; `#editorSurface` carries `data-write-mode="rich|source"`. `Mod-E` is passed to the editor and handled on the document (as Ctrl+S is) only when Rich is offered.
- `Editor.java` gains: `WRITE_RICH = "#editorWriteMode button[data-value='rich']"`, `WRITE_SOURCE = "…[data-value='source']"`, `CARD = ".pressroom-editor .rich-card"`, `static SelenideElement card(String block)`, `static void useRich()`, `static void useSource()`, `static void forgetWriteMode()` (removes every `localStorage` key starting `pressroom.editor.writeMode.v1:`, ignoring a page with no storage). `PressroomIT` calls `Editor.forgetWriteMode()` after each test, because classes share a browser.
- New keys: `editor.writeMode=Editing`, `editor.writeMode.rich=Rich`, `editor.writeMode.source=Source` (composed: list them in `EditorSurface.tsx`), plus any label the approved toolbar option needs (for option (a), none beyond `editor.preview.width`; for option (b), `editor.toolbar.more=More tools`). Add them to `EditorRichMessagesTranslatedTest`.

- [ ] **Step 1: Write the failing tests.**
  - `keys.test.mjs`: `Mod-e runs the mode toggle when given one and is left alone when not`.
  - `writeMode.test.tsx` (the entry editor through `open()`; a helper `offerRich()` stubs `window.matchMedia` to match `(pointer: fine)` and sets `innerWidth` 1024, restored after each test):
    - `at 700px or with a coarse pointer the editor is Source and the stored choice is untouched` (criterion 12): with storage holding `rich`, at `innerWidth` 700, then with a coarse pointer: no `#editorWriteMode`, `data-write-mode="source"`, `localStorage` still `rich`, `setItem` never called for the key; `Mod-E` does nothing.
    - `the stored choice is read and a click stores the new one`; `the default is DEFAULT_WRITE_MODE`; `a corrupt value or a throwing storage gives the default`.
    - `Mod-E toggles inside the editor and with focus in the title`.
    - `a toggle changes no text and keeps the caret`.
    - `undo after a toggle undoes the last edit and leaves the mode` (Review Focus 1): in Rich type `abc`, click Source, `undo(cm())`: the text is as before typing and `data-write-mode` is `source`; the same in the other direction.
    - `a resize while editing never flips the mode`: change `innerWidth` to 500 and fire `resize`: still Rich.
  - `editorSurface.test.tsx`: `the guide lists Mod+E` when Rich is offered.
  - `RichEditorIT` (each test opens a new entry editor, `Editor.useRich()`, and leaves the preview Off at the end):
    - `theToolbarIsOneRowAt1400`: `Editor.withViewport(1400, 840, …)`, preview Side, in the entry editor and then the page editor: every visible child of `#editorToolbar` has the same `getBoundingClientRect().top` within 2px.
    - `aToggleKeepsTheCaretAndTheTopLine`: a 60-paragraph text, scrolled so paragraph 30 is at the top with the caret in it; Source then Rich: the first visible `.cm-line` is paragraph 30's and `pressroomGetEntryText` is unchanged.
- [ ] **Step 2:** Run `PATH=$PWD/node:$PATH node --test test/keys.test.mjs`, `PATH=$PWD/node:$PATH npx vitest run test/admin/editor/rich/writeMode.test.tsx`. Expected: FAIL.
- [ ] **Step 3:** Implement `writeModeSetting.ts`, the key binding, the control, the `richHost` (`{t, media: useMediaLookup(handle)}`, built once and read through a ref) and `rich={() => richExtensions(host)}` on `CodeMirrorField`, the guide row (`editor.writeMode` beside `Mod`+`E`), and the toolbar shape the approved mock chose, in `EditorSurface.tsx` and `pressroom-editor.css`. Update `Editor.java` and its users in the same commit if the width control's selectors change.
- [ ] **Step 4:** Run the Vitest files above and `editorSurface.test.tsx`, then `flock /tmp/claude-1000/pressroom-build.lock mvn verify -Pit -DskipUnitTests=true -Dit.test='RichEditorIT,MarkdownPreviewIT'`. Expected: PASS.
- [ ] **Step 5:** Commit (list every IT file you changed).

```bash
git add app/frontend/src/admin/editor/rich/writeModeSetting.ts app/frontend/src/keys.js app/frontend/src/editor.d.ts app/frontend/src/admin/editor/CodeMirrorField.tsx app/frontend/src/admin/editor/EditorSurface.tsx app/src/main/webapp/pressroom-ui/styles/pressroom-editor.css app/frontend/test/admin/editor/rich/writeMode.test.tsx app/frontend/test/keys.test.mjs app/frontend/test/admin/editor/editorSurface.test.tsx app/src/main/resources/ApplicationResources*.properties app/src/test/java/com/wikantik/pressroom/ui/EditorRichMessagesTranslatedTest.java it-selenium/src/test/java/com/wikantik/pressroom/it/RichEditorIT.java it-selenium/src/test/java/com/wikantik/pressroom/it/support/Editor.java it-selenium/src/test/java/com/wikantik/pressroom/it/support/PressroomIT.java
git commit -m "feat(editor): a Rich | Source switch (Ctrl+E), offered on a desktop, and a toolbar on one row" -m "Co-Authored-By: Claude Fable 5.2 <noreply@anthropic.com>
Claude-Session: https://claude.ai/code/session_01F1Gxe4FhgdaujLHEULA9AM"
```

---

### Task 8: Cards act: buttons, the form, "Deleted · Undo", focus, the preview click (spec 2.5, 2.9) [gated on Task 0]

**Files:**
- Create: `app/frontend/src/admin/editor/rich/runCardAction.ts`, `app/frontend/src/admin/editor/rich/cardFocus.ts`
- Modify: `rich/cardWidget.ts` (the actions row), `rich/richHost.ts`, `app/frontend/src/admin/editor/CodeMirrorField.tsx` (`focusCardAt`), `app/frontend/src/admin/editor/EditorSurface.tsx` (host `editCard`, `deleted`, the notice), `app/frontend/src/admin/editor/usePreviewWiring.ts` (`findSource`), `pressroom-editor.css`, the 8 bundles, `EditorRichMessagesTranslatedTest.java`
- Test: `app/frontend/test/admin/editor/rich/cardActionsView.test.tsx`, `app/frontend/test/admin/editor/rich/richCardForms.test.tsx`, `RichEditorIT`

**Interfaces:**
- Consumes: Task 5's edits; Task 6's widget and field; `applyChanges` (Task 3).
- Produces:
  ```ts
  // rich/runCardAction.ts
  export type CardAction = 'edit' | 'up' | 'down' | 'duplicate' | 'delete' | 'text';
  /** Whether the action applies (up at the first place and down at the last are not). */
  export function cardActionEnabled(state: EditorState, card: CardSpec, action: CardAction): boolean;
  /** Looks the card up in the field at click time by its `from`; writes through applyChanges; moves focus. */
  export function runCardAction(view: EditorView, cardFrom: number, action: CardAction): boolean;

  // rich/cardFocus.ts
  /** Focuses the card (or section bar) starting at `from`: DOM focus on its root, the editor's cursor at `from`, scrolled into view. */
  export function focusCard(view: EditorView, from: number): boolean;
  /** Where focus goes after an edit: the card at `at` if there is one, else the caret at `at`. */
  export function focusAfter(view: EditorView, at: number): void;
  ```
  `RichHost` gains `editCard(view: EditorView, card: CardSpec): void` and `deleted(view: EditorView): void`. `EditorHandle` gains `focusCardAt(offset: number): boolean` (Rich: the innermost card holding `offset`; false in Source or when none). `findSource` tries `focusCardAt` first and falls back to `scrollToOffset`.
- Behaviour: the actions row holds buttons `button[data-action=edit|up|down|duplicate|more]` and Delete `[data-action=delete]` as the mock shows; `more` opens a one-item menu with `[data-action=text]`. Edit opens the block form (`BlockFormDialog`, `mode: 'edit'`, `from`/`to` = `card.tag.from`/`card.tag.to`) for a card whose `SHORTCODE_CARDS` entry has `hasForm`, else it is Edit as text. A form save writes through `applyChanges` (the `original` check stays) and focus returns to the card. Edit as text adds `showAsText` for the card, puts the caret at `card.from` and focuses the editor. Delete calls `host.deleted`, which shows `#editorUndoNotice` (`role="status"`, "Deleted" and an "Undo" button) for `UNDO_NOTICE_MS = 5000`, closing earlier on the next document change; its Undo runs `undo(view)` and focuses the restored card. Focus after Move or Duplicate is the moved card or the copy; after Delete, `focusAfter(view, edit.focusAt)`.
- New keys: `editor.card.edit=Edit {0}`, `editor.card.editShort=Edit`, `editor.card.moveUp=Move {0} up`, `editor.card.moveDown=Move {0} down`, `editor.card.duplicate=Duplicate {0}`, `editor.card.delete=Delete {0}`, `editor.card.more=More actions for {0}`, `editor.card.editAsText=Edit as text: {0}`, `editor.card.deleted=Deleted`, `editor.card.undo=Undo`. A visible label is contained in its accessible name.

- [ ] **Step 1: Write the failing tests.**
  - `cardActionsView.test.tsx` (surface through `open()`, Rich offered and stored):
    - `every button names the block`: on a hero card the buttons are named `Edit Hero banner`, `Move Hero banner up`, `Move Hero banner down`, `Duplicate Hero banner`, `Delete Hero banner`, `More actions for Hero banner`, and the menu item `Edit as text: Hero banner`.
    - `move up is disabled on the first card and move down on the last`.
    - `each action is one undo step and delete then undo restores the text exactly` (criterion 5): for move, duplicate and delete, the doc after the click equals `moveCard`/`duplicateCard`/`deleteCard`'s result for the same state; one `undo(cm())` restores the original byte for byte.
    - `delete says Deleted and Undo puts it back and focuses it`; `the notice goes after five seconds and on the next edit` (fake timers).
    - `after a delete the neighbouring card has focus` (`document.activeElement` is its `.rich-card`).
    - `delete, switch to Source, undo restores the card's text` (Review Focus 1).
    - `a card without a form edits as text`: `[cta …]`'s Edit shows its tag text (no `.rich-card[data-block=cta]`); moving the caret off it brings the card back; the doc never changed.
    - `clicking a card body changes nothing`.
    - `a preview click in Rich focuses the card holding the offset, and in Source moves the caret as before` (deliver `pressroom-preview-click` as `editorSurface.test.tsx` does).
  - `richCardForms.test.tsx` › `a form save from a card writes what Edit block writes` (criterion 6): `it.each` over `block-forms.json` (reuse the fixture helpers by moving them from `blockForms.test.tsx` into `test/admin/editor/blockFormFixtures.ts`, with `blockForms.test.tsx` importing them, unchanged otherwise): open `"Intro paragraph.\n\n" + f.text + "\n\nClosing words."` in Rich, click `Edit <label>` on the card, check the form's values as `blockForms.test.tsx` does, Save: the doc equals the input; focus is on the card.
  - `RichEditorIT.aPreviewClickFocusesTheCard`: a site page of hero, cta and section (as `PageIT.clickingAPreviewBlockPutsTheCaretOnItsOpeningLine` builds it) in Rich, Side; clicking the hero in the preview focuses `Editor.card("hero")`.
- [ ] **Step 2:** Run the two Vitest files. Expected: FAIL.
- [ ] **Step 3:** Implement `runCardAction.ts`, `cardFocus.ts`, the actions row, the host members, the notice, `focusCardAt`, the `findSource` change and the keys.
- [ ] **Step 4:** Run both files, `blockForms.test.tsx`, `editorSurface.test.tsx`, `EditorRichMessagesTranslatedTest`, and `RichEditorIT`. Expected: PASS.
- [ ] **Step 5:** Commit.

```bash
git add app/frontend/src/admin/editor/rich/runCardAction.ts app/frontend/src/admin/editor/rich/cardFocus.ts app/frontend/src/admin/editor/rich/cardWidget.ts app/frontend/src/admin/editor/rich/richHost.ts app/frontend/src/admin/editor/CodeMirrorField.tsx app/frontend/src/admin/editor/EditorSurface.tsx app/frontend/src/admin/editor/usePreviewWiring.ts app/src/main/webapp/pressroom-ui/styles/pressroom-editor.css app/frontend/test/admin/editor/rich/cardActionsView.test.tsx app/frontend/test/admin/editor/rich/richCardForms.test.tsx app/frontend/test/admin/editor/blockFormFixtures.ts app/frontend/test/admin/editor/blockForms.test.tsx app/src/main/resources/ApplicationResources*.properties app/src/test/java/com/wikantik/pressroom/ui/EditorRichMessagesTranslatedTest.java it-selenium/src/test/java/com/wikantik/pressroom/it/RichEditorIT.java
git commit -m "feat(editor): a card edits, moves, duplicates and deletes itself, one undo step each" -m "Co-Authored-By: Claude Fable 5.2 <noreply@anthropic.com>
Claude-Session: https://claude.ai/code/session_01F1Gxe4FhgdaujLHEULA9AM"
```

---

### Task 9: Keys (spec 2.6) [gated on Task 0]

**Files:**
- Create: `app/frontend/src/admin/editor/rich/cardKeys.ts`
- Modify: `rich/cardWidget.ts` (its keydown, paste and mousedown), `rich/richExtensions.ts`, `rich/writeModeField.ts` (a caret inside a card on switching to Rich focuses it)
- Test: `app/frontend/test/admin/editor/rich/cardKeys.test.tsx`, `richInvariants.test.ts`, `RichEditorIT`

**Interfaces:**
- Consumes: `focusCard`, `focusAfter`, `runCardAction` (Task 8); `newParagraphAfter`, `neighbourUnit` (Task 5).
- Produces: `export function cardKeymap(): Extension` (a `Prec.high` keymap installed by `richExtensions`) and the card root's own key handling.
- Rules, from text (the editor's keymap): `ArrowDown`/`ArrowRight` whose target (`view.moveVertically` / `view.moveByChar`) falls within a card's `[from, to]` focuses that card instead; `ArrowUp`/`ArrowLeft` likewise; `Backspace` at the start of the line after a card and `Delete` at the end of the line before one focus the card (the first press). A user selection (`select` or `select.pointer`) that ends as a cursor within a card's `[from, to]` focuses the card (in an update listener, deferred with `queueMicrotask`, never a dispatch inside the update). A mousedown on a card body focuses it.
- Rules, on a focused card (its root's keydown; `preventDefault` only for these): `ArrowDown`/`ArrowRight` go past it: to the next card if one is adjacent, else the caret at the next line's start; nothing after it leaves it focused. `ArrowUp`/`ArrowLeft` mirror that. `Enter` runs `edit`. `Alt-ArrowUp`/`Alt-ArrowDown` run `up`/`down`. `Backspace`/`Delete` run `delete`. `Mod-z` runs `undo`, `Mod-Shift-z` and `Mod-y` run `redo`. A printable key (one character, no Ctrl, Meta or Alt; never `Process` or `Dead`) applies `newParagraphAfter` with that character and puts the caret after it. A paste applies `newParagraphAfter` with the clipboard text. `Mod-s`, `Mod-Enter`, `Mod-/` and `Mod-e` are not handled here, so the document handlers still see them. `Tab` moves through the card's buttons.

- [ ] **Step 1: Write the failing tests** in `cardKeys.test.tsx` (Rich offered and stored; keys fired on `cm().contentDOM` or `document.activeElement`):
  - `arrows step onto a card and past it` both ways; `two adjacent cards are two steps`; `at the document start and end the card stays focused` (Review Focus 3).
  - `on a card Enter opens its form; Alt+Up and Alt+Down move it and it keeps focus; Delete removes it and focus goes to the neighbour; Ctrl+Z restores it`.
  - `Backspace after a card first focuses it, the second press deletes it`; `Delete before a card` likewise.
  - `typing on a focused card starts a paragraph after it`, including a card directly followed by another card and the last card of the document; the opener and closer lines are unchanged (Review Focus 3).
  - `pasting on a focused card puts the text after it` (Review Focus 2).
  - `a composition on the line after a card leaves the card alone` (Review Focus 4): dispatch the transactions CodeMirror makes for a composition (`userEvent: 'input.type.compose'`) at the next line's start with `view.composing` stubbed true: the card's range and text are unchanged and no Rich transaction was dispatched meanwhile (spy on `view.dispatch`).
  - `a click near a card's edge focuses the card and leaves no caret on its line`.
  - `switching to Rich with the caret inside a card's text focuses that card`.
  - `Ctrl+S on a focused card still saves`.
  - In `richInvariants.test.ts`, extend the walk: pressing each arrow key from every line start and end, and clicking every card body (which now focuses it), still make zero document changes.
- [ ] **Step 2:** Run `PATH=$PWD/node:$PATH npx vitest run test/admin/editor/rich/cardKeys.test.tsx`. Expected: FAIL.
- [ ] **Step 3:** Implement `cardKeys.ts` and the card root's handlers.
- [ ] **Step 4:** Run it and `richInvariants.test.ts`. Expected: PASS.
- [ ] **Step 5: Write the browser check** `RichEditorIT.keyboardOnlyReachOpenMoveDeleteUndo` (criterion 8): text `"Intro.\n\n[cta href=\"https://example.com\" label=\"Go\"]\n\n[hero side=\"right\"]\nHello.\n[/hero]\n\nOutro."`, Rich, preview Off. Focus the editor from the title field with `Tab` (no click in the editor); `ArrowDown` until the active element is the hero card (`document.activeElement.matches('.rich-card[data-block=hero]')`, at most six presses); `Enter` opens the dialog "Edit Hero banner"; `Escape` closes it and focus is back on the card; `Alt+ArrowUp`: the text has the hero before the cta; `Delete`: the hero's text is gone and the cta card is focused; `Ctrl+Z`: the text equals the moved version exactly.
- [ ] **Step 6:** Run `flock /tmp/claude-1000/pressroom-build.lock mvn verify -Pit -DskipUnitTests=true -Dit.test=RichEditorIT`. Expected: PASS.
- [ ] **Step 7:** Commit.

```bash
git add app/frontend/src/admin/editor/rich/cardKeys.ts app/frontend/src/admin/editor/rich/cardWidget.ts app/frontend/src/admin/editor/rich/richExtensions.ts app/frontend/src/admin/editor/rich/writeModeField.ts app/frontend/test/admin/editor/rich/cardKeys.test.tsx app/frontend/test/admin/editor/rich/richInvariants.test.ts it-selenium/src/test/java/com/wikantik/pressroom/it/RichEditorIT.java
git commit -m "feat(editor): a card is one position for the keyboard: step on, past, edit, move, delete, undo" -m "Co-Authored-By: Claude Fable 5.2 <noreply@anthropic.com>
Claude-Session: https://claude.ai/code/session_01F1Gxe4FhgdaujLHEULA9AM"
```

---

### Task 10: Sections are bands (spec 2.7) [gated on Task 0]

**Files:**
- Create: `app/frontend/src/admin/editor/rich/sectionBands.ts`
- Modify: `rich/cardField.ts` (draw sections), `rich/runCardAction.ts`, `rich/cardKeys.ts` and `rich/cardFocus.ts` (a bar is focusable like a card), `rich/richTheme.ts`, `test/admin/editor/rich/corpus/` (one sectioned post)
- Test: `app/frontend/test/admin/editor/rich/sectionBands.test.ts`, `richInvariants.test.ts`

**Interfaces:**
- Consumes: `CardSpec` with `kind: 'section'` and `children` (Task 4); the action and focus functions (Tasks 8, 9).
- Produces: `export class SectionBarWidget extends WidgetType` and `export function sectionDecorations(state: EditorState, section: CardSpec, shown: readonly TextRange[]): Range<Decoration>[]`, called by `buildCardState`.
- Rules: a section not shown as text gets a block replace decoration over its opener line (`div.rich-band[data-block=section]`, `role="group"`, `aria-label` "Section", text "Section · <tone word>", the actions Edit, Move up, Move down, Duplicate, Delete, More with Edit as text, acting on the whole section range) and one over its closer line (`div.rich-band-end`, no actions); both lines are atomic. Each line between them gets `Decoration.line({class: 'rich-section-line'})` (the side rule) and stays editable. Its child cards are cards and move within it (Task 5's bounds). Edit opens the section's form (tone; the body is opaque and written back verbatim). Nested sections nest bands.

- [ ] **Step 1: Write the failing tests** in `sectionBands.test.ts` (a mounted view in Rich):
  - `a section's inner lines are editable and its inner blocks are cards` (criterion 7): for `"[section tone=\"soft\"]\nInside text.\n\n[cta label=\"Go\"]\n[/section]\n"`, two bars, `.rich-section-line` on the body lines, a `.rich-card[data-block=cta]` inside; typing `x` at the end of "Inside text." changes only that line; the bar lines are atomic (`ArrowDown` from the line above lands on the bar's focus, not inside its text).
  - `the bar says Section and the tone, as text`.
  - `move, duplicate and delete act on the whole section, one undo step each`.
  - `a card inside moves within the section and not past its bars` (its Move up is disabled at the body's first place).
  - `Edit changes the tone and keeps the body byte for byte`.
  - `find inside a bar's attributes shows the section as text`.
  - Add the sectioned post to the corpus; `richInvariants.test.ts` must still pass.
- [ ] **Step 2:** Run `PATH=$PWD/node:$PATH npx vitest run test/admin/editor/rich/sectionBands.test.ts`. Expected: FAIL.
- [ ] **Step 3:** Implement `sectionBands.ts` and the changes above.
- [ ] **Step 4:** Run it, `richInvariants.test.ts`, `cardField.test.ts`, `cardActionsView.test.tsx`, `cardKeys.test.tsx`. Expected: PASS.
- [ ] **Step 5:** Commit.

```bash
git add app/frontend/src/admin/editor/rich/sectionBands.ts app/frontend/src/admin/editor/rich/cardField.ts app/frontend/src/admin/editor/rich/runCardAction.ts app/frontend/src/admin/editor/rich/cardKeys.ts app/frontend/src/admin/editor/rich/cardFocus.ts app/frontend/src/admin/editor/rich/richTheme.ts app/frontend/test/admin/editor/rich/
git commit -m "feat(editor): a section is a band with editable lines and cards inside" -m "Co-Authored-By: Claude Fable 5.2 <noreply@anthropic.com>
Claude-Session: https://claude.ai/code/session_01F1Gxe4FhgdaujLHEULA9AM"
```

---

### Task 11: One command registry: toolbar, Insert menu, slash menu; Insert in Rich (spec 2.8) [gated on Task 0]

**Files:**
- Create: `app/frontend/src/admin/editor/rich/commandRegistry.ts`, `app/frontend/src/admin/editor/rich/slashMenu.ts`
- Modify: `app/frontend/src/editor.js` (completion through language data), `app/frontend/src/admin/editor/InsertMenu.tsx`, `app/frontend/src/admin/editor/EditorSurface.tsx`, `app/frontend/src/admin/editor/CodeMirrorField.tsx` (mode-aware `insert`), `rich/richExtensions.ts`, `it-selenium/.../BlockFormsIT.java`
- Test: `app/frontend/test/admin/editor/rich/commandRegistry.test.tsx`, `app/frontend/test/admin/editor/rich/slashMenu.test.tsx`, `test/admin/editor/insertMenu.test.tsx`, `test/admin/editor/editorSurface.test.tsx`, `BlockFormsIT`

**Interfaces:**
- Consumes: `SHORTCODE_CARDS`, `INSERT_ORDER`; `blockInsertion` (Task 5); `writeModeOf` (Task 3); `cardAt` (Task 4).
- Produces:
  ```ts
  // rich/commandRegistry.ts
  export type CommandGroup = 'format' | 'blocks' | 'content';
  export interface CommandContext {
    editor: EditorHandle;
    t: Translate;
    /** Opens the block form to insert `name`. */
    openForm(name: string): void;
    chooseMedia(): void;
    openGuide(): void;
  }
  export interface EditorCommand {
    id: string;            // toolbar: the data-cmd value; blocks and content: the shortcode name
    titleKey: string;      // the spec's "title", as a message key
    group: CommandGroup;
    keywords: readonly string[];
    icon?: string;
    shortcut?: string;
    run(ctx: CommandContext): void;
  }
  export function editorCommands(): readonly EditorCommand[];
  export function commandsIn(group: CommandGroup): readonly EditorCommand[]; // blocks and content in INSERT_ORDER

  // rich/slashMenu.ts
  /** A completion source: "/" at a line start or after whitespace, filtered by what follows; options are the blocks and content commands, grouped (CompletionSection) as the Insert menu groups them. */
  export function slashCompletion(run: (command: EditorCommand) => void): CompletionSource;
  ```
  `format` holds today's `TOOLS` (`bold`, `italic`, `heading`, `quote`, `ul`, `ol`, `link`, `code`, `table`, `image`) with their icons and shortcuts; `blocks` and `content` hold one command per `SHORTCODE_CARDS` entry, keywords from its name and label. `<InsertMenu commands={…} onPick={(command) => …}>` replaces `cards`; items keep `data-shortcode` (the command id), `data-snippet` and `data-chooser`. The toolbar renders from `commandsIn('format')` (keeping `data-cmd`), plus `editBlock`, `help` and the controls. `richHost` gains nothing; `richExtensions` installs `EditorState.languageData.of(() => [{ autocomplete: slashCompletion(…) }])`, so Source has no slash menu.
- `editor.js`: the `[` completion moves from `autocompletion({override})` to `markdownLanguage.data.of({autocomplete: …})`, and `markdown()` gets `completeHTMLTags: false`, so Source offers exactly what it offers today.
- `EditorHandle.insert(text)`: in Rich, `applyChanges(blockInsertion(state, scan, caret, text, unitTree(…)))` then `focusAfter` the block; in Source, unchanged. So in Rich the Insert menu, the media chooser's pick, the table command and the upload placeholder go on their own lines. In Rich the `format` commands do nothing while the selection touches a card (a cursor within a card's `[from, to]` or a range overlapping one).
- Picking a command from the slash menu removes the typed `/query` (one change) and runs the command.

- [ ] **Step 1: Write the failing tests.**
  - `commandRegistry.test.tsx`: `the toolbar, the Insert menu and the slash menu list the same commands from one registry` (toolbar `data-cmd`s equal `commandsIn('format')` ids in order; Insert menu `data-shortcode`s equal blocks then content; the slash options equal the same list with the same group headings); `every command has a title in every bundle` (keys exist in the English bundle via the test i18n); `in Rich, Insert puts a block on its own lines after the paragraph holding the caret`; `in Rich, a media pick mid-paragraph lands after the paragraph`; `in Source, Insert is today's insert at the caret`; `format commands do nothing on a focused card`.
  - `slashMenu.test.tsx`: `/ at a line start opens the grouped list`; `after a space too`; `not after a letter or in an address` (`a/b`, `https://x`); `typing filters it` (`/tim` leaves Timeline); `choosing removes the slash text and opens the form, which inserts on its own lines`; `Source has no slash menu`; `Source still completes [ and offers no HTML tags` (`[he` offers hero; `<di` offers nothing).
  - `insertMenu.test.tsx` and `editorSurface.test.tsx`: update the props to `commands`; their assertions stay.
  - Review Focus 5 (upload): `pressroomUploadImages in Rich puts the image on its own lines, and a refused upload leaves the text as it was` in `commandRegistry.test.tsx`, with MSW answering the upload once with an id and once with a refusal.
- [ ] **Step 2:** Run the two new files. Expected: FAIL.
- [ ] **Step 3:** Implement the registry, the slash source, the `editor.js` change, the `InsertMenu` props, the toolbar, and the mode-aware `insert`.
- [ ] **Step 4:** Run the new files, `insertMenu.test.tsx`, `editorSurface.test.tsx`, `blockForms.test.tsx`, `entryEditor.test.tsx`, then `PATH=$PWD/node:$PATH npm test`. Expected: PASS.
- [ ] **Step 5: Write the browser check** `BlockFormsIT.aPageOfHeroFeaturesAndTimelineBuiltInRichNeverTypingABracket` (criterion 9): a `site` weblog and an empty page through `AdminToken` (as `PageIT.openSitePageEditor` does), Rich; insert a hero through the Insert menu and fill its form (text "Hello."), Save; type `/feat` and `Enter` in the empty line after it, fill the features form with one feature "Design", Save; insert a timeline through the Insert menu with one event "Role", Save. No `sendKeys` in the test contains `[` or `]` (assert the strings it types). Save the page; the saved text (`Editor.getText()`) has `[hero`, `[features`, `[timeline` in that order, each on its own lines; the page's full preview (`?previewPage=<id>`) has `.pb-hero`, `.pb-features` and `.pb-timeline` and no `[hero`, `[features` or `[timeline` text.
- [ ] **Step 6:** Run `flock /tmp/claude-1000/pressroom-build.lock mvn verify -Pit -DskipUnitTests=true -Dit.test='BlockFormsIT,ShortcodeCardIT,FileBlockIT,VideoAudioIT'`. Expected: PASS.
- [ ] **Step 7:** Commit.

```bash
git add app/frontend/src/admin/editor/rich/commandRegistry.ts app/frontend/src/admin/editor/rich/slashMenu.ts app/frontend/src/editor.js app/frontend/src/admin/editor/InsertMenu.tsx app/frontend/src/admin/editor/EditorSurface.tsx app/frontend/src/admin/editor/CodeMirrorField.tsx app/frontend/src/admin/editor/rich/richExtensions.ts app/frontend/test/admin/editor/rich/commandRegistry.test.tsx app/frontend/test/admin/editor/rich/slashMenu.test.tsx app/frontend/test/admin/editor/insertMenu.test.tsx app/frontend/test/admin/editor/editorSurface.test.tsx it-selenium/src/test/java/com/wikantik/pressroom/it/BlockFormsIT.java
git commit -m "feat(editor): one command registry feeds the toolbar, the Insert menu and a slash menu; Rich inserts on its own lines" -m "Co-Authored-By: Claude Fable 5.2 <noreply@anthropic.com>
Claude-Session: https://claude.ai/code/session_01F1Gxe4FhgdaujLHEULA9AM"
```

---

### Task 12: Rich by default, and the site fixture (criterion 10) [gated on Task 0]

**Files:**
- Create: `it-selenium/src/test/resources/site-fixture/pages.json` and its `.md` pages, `it-selenium/src/test/java/com/wikantik/pressroom/it/SiteFixtureIT.java`, `app/frontend/test/admin/editor/rich/richSeams.test.tsx`
- Modify: `rich/writeModeSetting.ts` (`DEFAULT_WRITE_MODE = 'rich'`), `test/admin/editor/rich/writeMode.test.tsx`, `test/admin/editor/rich/corpusLoader.ts` (reads the site fixture), and every IT that tests Source behaviour (found in Step 4)

**Interfaces:**
- Consumes: everything above; `Editor.useSource()`, `Editor.forgetWriteMode()` (Task 7).
- The fixture is written for the repo, not copied from production, in the shapes of the two migrated sites: `pages.json` lists `{title, slug, parent, file}`; `home.md` is a résumé home (a hero with `image="{IMG}"`, side left, action and file; a features block of four; a timeline of at least twelve events with multi-line bodies; prose headings between); `portfolio.md` is a cards block `style="large"` of six cards with images, inside a `[section tone="soft"]`; `about.md` and `notes.md` are child pages of prose (headings, lists, a quote, a fence, a link, an inline `[[hero]]` escape). Vitest reads the files at `../../it-selenium/src/test/resources/site-fixture/` (relative to `app/frontend`).

- [ ] **Step 1: Write the failing tests.**
  - `writeMode.test.tsx`: `the default is Rich` (empty storage, Rich offered: `data-write-mode="rich"`).
  - `richSeams.test.tsx` (Review Focus 5): `pressroomSetEntryText replaces the text and its blocks become cards`; `pressroomGetEntryText returns the shortcode text`; `an unsaved draft restored into Rich shows its cards and saves byte for byte` (plant a draft under `APP_DRAFT_PREFIX` as `entryEditor.test.tsx` does, restore it, save: the PATCH body's `text` equals the draft).
  - `corpusLoader.ts`: add the site fixture pages (with `{IMG}` replaced by `m1`), so `richInvariants.test.ts`, `cardField.test.ts` and `cardCost.test.ts` cover them.
  - `SiteFixtureIT.openingAndSavingEachPageLeavesItsContentHash` (criterion 10): with uploads on (as `PageIT.enableUploads`), create a `site` weblog and every fixture page through the API (parents first, `{IMG}` replaced by an uploaded image id); for each page read `contentHash` and `text` from `GET /api/v1/weblogs/<handle>/pages/<id>`, open it in the page editor (Rich, the default), assert `Editor.getText()` equals the API text and at least one `.rich-card` shows on the pages that hold blocks, save with `Ctrl+S`, and read again: `contentHash` and `text` are unchanged. Run it at both context paths.
- [ ] **Step 2:** Run the Vitest files. Expected: FAIL on the default.
- [ ] **Step 3:** Set `DEFAULT_WRITE_MODE = 'rich'`; write the fixture files and extend `corpusLoader.ts`.
- [ ] **Step 4:** Run `flock /tmp/claude-1000/pressroom-build.lock mvn verify -Pit`. For each failing IT, decide from what it tests: a test of Source behaviour (a caret placed in a tag's text, `.cm-line` reads, exact snippet insertion at the caret, `PageIT.clickingAPreviewBlockPutsTheCaretOnItsOpeningLine`) calls `Editor.useSource()` at its start; a test of what the author gets (a saved text, a rendered page) keeps Rich and is corrected only where Rich's documented behaviour differs (an Insert now lands on its own lines). Never weaken an assertion to pass; list each change in the commit message.
- [ ] **Step 5:** Run `SiteFixtureIT` with `-Dit.context.path=pressroom`, and the Vitest files. Expected: PASS.
- [ ] **Step 6:** Commit (list each IT you changed).

```bash
git add app/frontend/src/admin/editor/rich/writeModeSetting.ts app/frontend/test/admin/editor/rich/ it-selenium/src/test/resources/site-fixture/ it-selenium/src/test/java/com/wikantik/pressroom/it/SiteFixtureIT.java
git commit -m "feat(editor): Rich is the default for pages and posts; opening and saving a site changes nothing" -m "Co-Authored-By: Claude Fable 5.2 <noreply@anthropic.com>
Claude-Session: https://claude.ai/code/session_01F1Gxe4FhgdaujLHEULA9AM"
```

---

### Task 13: Docs and the whole gate

**Files:**
- Modify: `docs/dev/entries.md` ("Entry editing"), `docs/dev/admin-ui.md` ("Block forms (page blocks in the editor)" and "Shared pieces"), `docs/dev/browser-its.md` (the `Editor` helpers, forgetting the stored mode), `docs/guide/writing.md`

- [ ] **Step 1:** Document in `entries.md`: the two modes, the storage key and default, when Rich is offered and that the forced fallback is not stored, `Mod-E`; the `rich/` layout and the spec layer's purity rule; `applyChanges` as the one writer; the card rules (column 0, whole lines, sections' children, unparsed openers, code follows the expander); the card's text model (block replace plus atomic range, shown as text, find); the focus model and the keys; what each action changes and the blank-line rule; Insert at the block boundary in Rich; the command registry and the slash menu; that Source installs nothing of Rich's and how `writeModeField.test.ts` proves it. In `admin-ui.md`: the card's form path and the new shared pieces (`commandRegistry`, `InsertMenu`'s `commands`). In `writing.md`: Rich and Source for authors, cards, the slash menu, Ctrl+E, and "Edit as text".
- [ ] **Step 2:** Run `flock /tmp/claude-1000/pressroom-build.lock mvn clean install`. Expected: BUILD SUCCESS with every gate.
- [ ] **Step 3:** Run `flock /tmp/claude-1000/pressroom-build.lock mvn verify -Pit`, then `flock /tmp/claude-1000/pressroom-build.lock mvn verify -Pit -Dit.context.path=pressroom`. Expected: both pass.
- [ ] **Step 4:** Run `bin/check-diff-coverage.sh <base>`, where `<base>` is the commit before Task 1 (`git log --format=%H -1 <Task 1 commit>^`). Expected: about 90% or better; a shortfall gets real tests, not assertion-free ones.
- [ ] **Step 5:** On the dev server (`./pressroom dev`), as an author would: open the site fixture's home page in Rich; move the timeline above the features with Alt+Up; duplicate and delete a card and Undo from the notice; build a new page from `/hero`, `/feat` and Insert; switch to Source and back with Ctrl+E and see the caret where it was; click a block in the preview and see its card focused. Report what you saw.
- [ ] **Step 6:** Commit.

```bash
git add docs/dev/entries.md docs/dev/admin-ui.md docs/dev/browser-its.md docs/guide/writing.md
git commit -m "docs: Rich and Source, block cards, the command registry and the slash menu" -m "Co-Authored-By: Claude Fable 5.2 <noreply@anthropic.com>
Claude-Session: https://claude.ai/code/session_01F1Gxe4FhgdaujLHEULA9AM"
```

---

## Order and overlap

All tasks run serially in one working tree, in number order. Task 0 is shown to Jake at once; Tasks 1 to 5 (the version check, the refactor, the editor core, the two pure spec-layer tasks) need nothing from it and run while he looks. **Tasks 6 to 12 are not dispatched until Jake has said yes to the mock**; if the yes has not come when Task 5 is done, the work waits. Task 13 is last.

A task's read-only review may run while the next task is implemented when the next task does not modify the files under review: 1 with 2, 2 with 3, 3 with 4, 4 with 5, 5 with 6, 6 with 7, 10 with 11, 11 with 12. Not 7 with 8, 8 with 9 or 9 with 10, which share `EditorSurface.tsx` or the `rich/` widget and key files; there the next implementer waits for the review's verdict and fixes. The reviewer reads the task's commit by hash and runs no build; only one Maven run happens at a time (the flock).
