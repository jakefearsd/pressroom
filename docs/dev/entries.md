# Entries, trash and pages

> The entries list, entry editor, pages and trash are React screens over `/api/v1` (docs/dev/admin-ui.md, "Per-wave notes"). Some editor passages below (`bean.*` field names, the CodeMirror seams, `PreviewServlet`) predate the React cutover; the rules, API and hazards apply, and a name that no longer resolves in `app/` is a stale name, not a rule to restore.

Read before changing this area. Section names resolve the old "see CLAUDE.md, <section>" pointers.

## Comments
Comments for signed-in readers are documented in `docs/dev/comments.md`
(data model, `CommentService`, rendering and cache expiry, the page script,
moderation, API, hazards). The removed subsystem (V022) is not restored.

A sweep for "comment" must leave alone:
- **`pressroom_audit_log.comment_text`** — the audit log's own change note; a
  name collision only.
- **`util/GenericThrottle`** — through `FormThrottle` it throttles
  `ContactController` (`contact.throttle.*`), `NewsletterController`
  (`newsletter.subscribe.throttle.*`) and `PasswordResetController`
  (`passwordreset.throttle.*`).

Search index: `IndexOperation` no longer writes comment text, so it is
unsearchable without a rebuild; comment name/email fields (stored) may linger in an
index built before the removal until the entry's document is replaced
(Maintenance rebuild or incidental re-save) — minor PII residue worth clearing.

## Entry editing
- **Who may change an entry**: saving over it, restoring a revision onto it
  and trashing it need an entry of the action weblog that is not trashed; a
  contributor (EDIT_DRAFT, no POST) additionally may change only their own
  entries that are still DRAFT or PENDING. Anything else answers like an
  unknown id (else a contributor could trash any post by id, restore old
  revisions onto live posts, demote others' posts, and a stale tab could
  republish a trashed entry). The rule lives in `ContributorRules`
  (`mayChange`, and `ceiling` for the status a contributor's Publish becomes),
  which `EntriesWriteApi` applies: a contributor's token writes drafts there,
  with a 403 `entry.notChangeable` where a by-id lookup answers like an unknown id
  (`docs/dev/api.md`, "Contributors write drafts over the API").
- **Editor layout rules**: a writing surface plus a publish rail (approved
  card: `docs/design/editor/editor-writing-surface.html`); **emphasis elsewhere
  is weight, never size**. **The submit buttons follow the entry's state**: on
  an already-published entry an author sees **Update** (primary, re-publishes)
  and **Unpublish** (back to draft), not Publish / Save draft; a scheduled entry
  counts as live, with **Update** and **Unschedule**. **Ctrl+S (Cmd+S) never
  takes an entry out of its state** (`shortcutIntent` in `editor/entryForm.ts`;
  the button it stands for carries `data-save-shortcut`): it once unpublished a
  live entry, and took a scheduled or waiting one back to a draft. A
  contributor's resubmits a post that waits for review; a publisher's leaves
  the state out of the PATCH, so correcting that post does not publish it. A
  scheduled entry whose time was emptied is refused in the form, because an
  empty time means now. A new,
  never-saved entry's status line reads "Not saved" (`editorNotYetSaved`). The
  newsletter/revisions boxes carry their own `<form>`s (own CSRF token and POST
  target), so the entry form must not wrap them.
- **A picked featured/social image is validated at save**:
  `featuredImageId`/`ogImageId` (and the page editor's `ogImageId`) must name
  an image of the action weblog outside every private directory —
  `WeblogOwnership.publicImage`, the same rule `EntriesWriteApi`
  and `PagesApi` apply, through `BaseApiController.checkImageId` (field error
  `IMAGE_NOT_PUBLIC`). The renderers
  (`WeblogEntryWrapper.resolveMediaFile`, `PageModel.getPageOgImage`) resolve
  the id globally, so a crafted POST would make one blog's page print another
  blog's (or a private directory's) media metadata. A blank id (cleared) and
  the value already stored are accepted, so a deleted image never blocks an
  unrelated save; a lookup that throws refuses.
- **The Summary** is the line under the title in entry lists and the Atom
  `<summary>`: its tip (`weblogEdit.summary.tip`) says so and that, left
  empty, lists show the post's first couple of sentences (`$entry.excerpt`, see
  `themes-and-templates.md`). The API documents the field the same way
  (`EntryWrite.summary`), which reaches the MCP entries tool.
- **The publication time means the WEBLOG's clock.** The wall-clock string is
  parsed against the weblog's `TimeZone` (`EntryFieldRules.parsePubTime`); a
  non-blank value that fails to parse **throws**, and the API answers 400
  `PUBTIME_INVALID` (`EntryDtos.pubTime`) — the old parser silently published
  "now". Blank still means publish now. **Event
  start/end share those semantics**: wall-clock times in the weblog's zone,
  read and written through `EntryFieldRules.parseEventTime`/`formatWallClock`,
  the same pair `EntryDtos` uses for the API's `eventStart`/`eventEnd`, so the
  editor and the API cannot disagree about an event's instant. The editor
  works to the minute (`formatWallClock` drops seconds, so an unchanged editor
  save truncates an API-set event time's seconds; ruled acceptable).
- **Entry plugins are gone; the shortcode render seam stays.**
  The line-break plugin and `weblogentry.plugins`/`weblog.defaultplugins`
  (dropped V021) are deleted (see Plugin System). `PluginManagerImpl`/
  `WeblogEntryPlugin` stay; `EntryRenderer` is the single render pipeline and
  applies every site-registered plugin unconditionally.
- **Editor**: CodeMirror 6, built by Maven from `app/frontend/` (see "Frontend
  build"); one global, `PressroomEditor.create(options)`. `options` carries
  `onSave`/`onPublish`/`onHelp` and `onBold`/`onItalic`/`onLink`, bound to
  `Mod-s`/`Mod-Enter`/`Mod-/` and `Mod-b`/`Mod-i`/`Mod-k`
  (`app/frontend/src/keys.js`, `hostBindings`; Mod is Ctrl, Cmd on macOS) at
  `Prec.highest`, ahead of CM6's keymap — so Mod-i is italic, not
  `selectParentSyntax`, and Ctrl+B/K never reach the browser's bookmarks or
  search bar. The title is a one-row wrapping `textarea[name='bean.title']`
  (Enter moves to the body, a pasted line break becomes a space), so ITs select
  it as `[name='bean.title']`, never `input[...]`. Exactly three seam
  functions — `insertMediaFile`, `pressroomSetEntryText`,
  `pressroomGetEntryText` — so replacing the editor is one file; Browser ITs
  use those and the `Editor` test helper, never CM6's API.
  `pressroomEditorChangeListeners` is the fourth seam: every change-driven
  feature (autosave, live preview, word count) pushes a listener onto it.
  The live preview has its own bullet below. Paste/drop of an image posts to
  the media upload endpoint (the REST API's `MediaUploads` helper) and inserts
  an `[image]` shortcode.
- **Wrapped-line ArrowDown check** (spec 2.10): CodeMirror 6.43.15 was suspected
  of skipping a visual line, or throwing the caret sideways, when ArrowDown
  crosses a wrapped line. `EditorWrappedLinesIT` types a 120-word paragraph
  (at least three visual lines at 1366x768), then a blank line and `After.`,
  and steps ArrowDown through it, asserting each step is 0.5 to 1.5 line heights
  down with the caret within a character width of its start. **Tested at
  `@codemirror/view` 6.43.15: it did not reproduce**, so the version stays at
  6.43.15 (exact pin, no change) and the IT stays as a guard. Re-run it before
  any `@codemirror/view` bump. The caret layer is measured a frame late, so the
  test waits (bounded) for the caret to reach the paragraph start after Home,
  to move after each ArrowDown, and for the selection to reach `After.`. The same class probes that
  the IT browser reports a fine pointer (see `browser-its.md`).
- **Autosave is LOCAL ONLY; there is no server endpoint** (`localStorage`;
  React `useDraftKeeper`/`drafts.ts`, for entries and pages alike). A server endpoint would multiply `weblogentry_revision` rows
  against `entry.revisions.retention`'s default **-1, keep everything** (see
  Revisions) and need a real entry row per draft; the work that actually gets
  lost is lost in the browser. Load-bearing:
  - **Recovery compares content, never timestamps** (a check against
    `entry.updateTime` must reconcile browser, server and weblog clocks). A
    snapshot matching what the server just rendered is a completed save and
    is dropped silently.
  - **A snapshot is the editor text only** (`StoredDraft` is `{text, at}`);
    status, pub time and image ids are never stored, so a restore cannot
    overwrite a field the author chose after the draft (the old JSP drafts
    kept a field denylist and `staleKeys` for this; both went with them).
  - **Submit saves the snapshot rather than clearing it**, so an expired
    session's login redirect does not take the text; the next load drops it
    by content comparison.
  - **Restore re-saves rather than dropping**, so recovered text keeps a
    backup; it never auto-restores (an unreviewed snapshot must not overwrite
    the server's copy).
  - **A key names the user**:
    `pressroom.appdraft.v1:<user name>:<handle>:<entry id or new>` (entries) or
    `…:<handle>:pageEdit:<page id or new>` (pages), built in `useDraftKeeper`
    from `APP_DRAFT_PREFIX`. `localStorage` belongs to the browser, so a
    key without the user offered the next member on a shared machine the last
    one's draft. The Logout link also clears every draft key, current and legacy
    `pressroom.draft.v1:` (`clearAllDrafts` in `drafts.ts`, wired in `Banner.tsx`); a session that just expires keeps them, for its owner only.
  Known limits (in the spec): two tabs on the same *new* entry share the one
  `…:new` slot (later debounce wins); a draft outlives a session that expires
  without a logout, up to 30 days in that browser profile (offered only to the
  same user); drafts under the older user-less keys age out through the 30-day
  sweep. The leave-warning is bound **once** against a dirty flag under the
  `beforeunload.pressroomLeaveWarning` namespace (not a handler per CodeMirror
  `change`), and stays despite drafts.
- **Preview** is server-side (the preview endpoints in `EntriesWriteApi` and
  `PagesApi`): only the server can expand shortcodes.
- **Live preview** (approved controls: `docs/design/editor/editor-writing-surface.html`;
  `app/frontend/src/admin/editor/`: `PreviewPane.tsx`, `previewSettings.ts`, `previewScale.ts`,
  `previewSync.ts`, `useSurfaceTop.ts`; the frame's half is the showPreviewShellScript macro in
  `WEB-INF/velocity/weblog.vm`). The pane is a sandboxed iframe (`allow-scripts allow-same-origin`) onto
  `/pressroom-ui/authoring/preview/<handle>/?shell=true` (`&kind=page` from the page editor), the theme's own
  shell (themes-and-templates.md, Templates, "The editors' preview shells"), so the text is set in the
  weblog's real stylesheet. Rendered HTML never enters the admin document. At most one render is in flight,
  `PREVIEW_DEBOUNCE_MS` (400) after the last change; edits meanwhile collapse into one follow-up. Nothing
  renders while the preview is off.
  - **Two settings, not a mode.** Place (`off`, `side`, `full`; the toolbar's `#editorPreviewPlace`) and
    width (`fit`, `phone`, `desktop`; `#editorPreviewWidth`, shown only while the preview is on), each a group of
    `role="radio"` buttons with `data-value`. They are stored together, as JSON `{place, width}`, in
    `localStorage` under `pressroom.editor.preview.v2:<context path>`: per browser and install, not per
    entry. A value under the old `pressroom.editor.mode.v1:<context path>` key (`write`, `split`,
    `preview`) is read as `off`, `side`, `full` at Fit; anything unreadable is `off` at Fit. The
    surface carries `data-preview="<place>"`, which the CSS keys on (Side is two columns, stacked under
    760px). In Full the formatting tools, the Insert menu and Edit block are disabled, and an open Insert
    menu closes.
  - **Toolbar shape (option C of `docs/design/editor/editor-rich-cards.html`).** One row at 1400px with the preview
    Side. Bold, Italic, Heading, Link, Image, **More** (quote, lists, code, table: `ToolbarMenu`, items keep their
    `data-cmd`), Insert, Edit block; at the right Rich | Source (`#editorWriteMode`, only where Rich is offered), the
    Preview label and one **Preview menu** button reading "Side · Fit" (or "Off") whose panel holds both groups. The
    panel stays in the document while closed, so `#editorPreviewPlace`/`#editorPreviewWidth` and their
    `data-value` buttons keep existing; an IT clicks them through `Editor.choosePreview`, which opens the menu first.
  - **Real widths.** The default, `fit`, lays the frame out at the pane's own width, 1:1 (`fitBox`: scale 1, no
    margin, frame height = pane height; a pane not yet measured gives width 0, never NaN); it follows the pane
    through the `ResizeObserver`. Desktop at half a window is drawn at about half size, which is why Fit is the
    default. Phone and Desktop: the frame is laid out at `DEVICE_WIDTH` (Desktop 1280, Phone 390 CSS pixels), so the
    theme's media queries answer as on that device, and scaled to fit the pane (`frameBox`: scale
    `min(1, pane width / device width)`, the frame's unscaled height `pane height / scale`, centred by a
    left margin; `transform-origin: 0 0`). The pane's size is watched with a `ResizeObserver`.
    `.editor-preview-stage` clips the unscaled box so the pane never scrolls; the frame scrolls itself.
  - **The surface fills the window.** `.editor-surface` is
    `height: max(420px, calc(100vh - var(--editor-above-surface, 310px)))`. `useSurfaceTop` sets
    `--editor-above-surface` to the surface's document top plus `SURFACE_BOTTOM_MARGIN` (24px), measured on
    mount, on a window resize and through a `ResizeObserver` on `document.body` (a header that wraps, a
    banner). The 310px is only the first paint. ITs: `Editor.assertSurfaceReachesViewportFoot`.
  - **CodeMirror's own scroller must be what scrolls.** `editor.js` wraps CodeMirror in
    `.pressroom-editor`. That wrapper had no height, so `.cm-editor { height: 100% }` resolved to nothing:
    the editor grew to its text and `.editor-write` (overflow auto) scrolled in its place. `view.scrollDOM`
    then never fired `scroll`, and editor-to-preview scroll sync never ran in the real app, while every
    jsdom test passed (they fire `scroll` on the scroller directly). `.editor-write .pressroom-editor
    { height: 100% }` (`pressroom-editor.css`) is load-bearing. A change to the editor's wrapper or the
    panes' layout must keep a bounded `.cm-editor` with `.cm-scroller` overflowing, and be checked in a
    browser (`PageIT.scrollingTheEditorToTheLastBlockBringsItIntoTheFrame`), never in jsdom alone.
  - **Source marks.** The editor asks every preview route for `sourceMarks: true` (api.md, "Preview
    `sourceMarks`"): each top-level block of the HTML then carries a class `pr-src-<offset>`, the offset
    (UTF-16 code units) of its source in the text sent. Preview-only; published HTML never carries one.
    Prose inside a `[section]` body and an author's raw HTML block have no mark of their own: they belong
    to the nearest marked block around them.
  - **The sequence number.** `RenderSequence` (`previewSync.ts`) numbers each render when its text is read
    (`begin`, from the editor's document, not the React prop, so the changes composed below are against
    the same text). The editor shows an answer only when it is newer than the one on screen (`show`), and
    the shell reports every measure and click with the `seq` of the fill it describes; anything about
    another fill is dropped.
  - **Offsets through later edits.** Every CodeMirror change reaches the pane (`CodeMirrorField`'s
    `onDocChange`, `PreviewHandle.docChanged`) and is composed into the changes since each render in
    flight or on screen (`RenderSequence.change`). An offset the shell reports is carried into today's text
    by `mapRendered` (`ChangeDesc.mapPos`, associating forward): a position in text deleted since maps to
    where the deletion was, one past the end holds at the end. A change that does not fit the length that
    render's changes reached leaves it unmappable (null), and its offsets are refused, never guessed, until
    the next render.
  - **Messages, editor to shell** (`postMessage` to the page's own origin):
    `pressroom-preview` (`seq`, `html`; then `top`, the frame's scrollTop in its own unscaled pixels, when
    the render on screen has anchors to place the editor's top line by, else `scroll`, the editor's scroll
    fraction 0 to 1, and neither while nothing places the preview (below); and `title`, a page's title, only
    from the page editor). A failed render sends `seq` and an error paragraph as `html`, with no scroll. A fill
    with neither `top` nor `scroll` leaves the frame's scroll where it was. `pressroom-preview-scroll` (`top`,
    or `scroll` without it) when the editor scrolls, at most once per animation frame. The shell fills `#previewArticle`
    (`innerHTML`), sets `#previewTitle`'s `textContent` (a title is never markup), keeps the `seq`, runs
    `window.pressroomPreviewInit(article)` (galleries, maps, embeds, highlighting), scrolls, and measures.
  - **Messages, shell to editor**: `pressroom-preview-ready` on `DOMContentLoaded` (the editor posts nothing
    before it, and turning the preview off forgets it: the frame shown next is a new document); `pressroom-preview-anchors` (`seq`, `anchors`: `{offset, top}` for each
    `[class*="pr-src-"]` element of `#previewArticle` in document order, `top` in the frame's unscaled
    pixels; `height`, the document's `scrollHeight`) after every fill that carried a `seq`, and again, at
    most once per animation frame, on a window resize or a `ResizeObserver` change of the article (a picture
    loading); `pressroom-preview-click` (`seq`, `offset`, the mark of the nearest element at or around the
    click target that has one; no message when none has, when the click is inside something it operates
    rather than points at, or when it ends a text selection: see Click to find). Each side checks the origin
    is its own and the sender is its own frame (the editor: `event.source` is its iframe's window; the shell:
    `window.parent`).
  - **Following by block happens only in Side, and only while the editor can scroll.** The editor passes
    `editorTop` (its top line's offset, `CodeMirrorField.topVisibleOffset`, its length, and whether it is
    scrolled to its end) only while the place is `side`: in Full the editor is hidden and would read as its
    top, so every fresh measure would scroll the preview back up. `editorTop` answers null while the text fits
    the editor (its scroller's max scroll is 0): its top is then always 0, and following it pinned a short
    page's preview to the top on every render, wherever the author had scrolled the frame. **Nothing places
    the preview** in Full or while the editor cannot scroll: a fill carries no place, and a fresh anchors
    message or an editor scroll posts nothing, so the frame keeps its own scroll (typing a page's title in
    Full does not jump it either). With anchors, `previewTopFor` interpolates between them, the map running
    from (0, 0) through the anchors to (text length, document height), keeping an anchor only where both
    offset and top move on (columns side by side cannot fold it back); an editor at its end takes the frame
    to its end (`previewScrollFor`). **The fraction fallback**: with fewer than two anchors, or with the
    render on screen unmappable, the editor's scroll fraction is sent. A fill opens at the block
    the render it replaces put the editor's top line at, so typing does not jump; a fresh anchors message
    re-syncs by block only and never sends a fraction.
  - **Click to find.** A click on a block is a request to find its source; a click that operates something
    is not. The shell sends nothing for a click while the frame's selection is not collapsed (the author is
    selecting text to copy) or inside `summary`, `audio`, `video`, `button`, `input`, `select`, `textarea`,
    `label` or a `.leaflet-container` (`pressroomPreviewOperated`). A link still finds its source: links are
    inert, so a click on one can only be pointing. A click that does find sends its mark's offset; the editor
    maps it to today's text and puts the caret there, scrolled to the editor's top (`CodeMirrorField.scrollToOffset`, `y: 'start'`,
    nothing during IME composition). In Full the place first becomes Side (synchronously, so the editor is
    laid out before it scrolls).
  - **The preview is inert.** The shell script cancels, in the capture phase, a click on any `a[href]` and on
    a control that submits a form, and every `submit`, after sending the click's offset (a link's; a submit
    control is operated, so it finds nothing), so a click never
    replaces the shell with a live page that no longer follows the editor. The shells also leave out the
    audience assets, so a `[contact]` or `[subscribe]` form there is not a live, posting form.
- **Rich write mode** (spec `docs/superpowers/specs/2026-12-02-rich-editor-phase1-design.md`, stage 2;
  `app/frontend/src/admin/editor/rich/`, mock `docs/design/editor/editor-rich-cards.html`). The text is still the
  only thing stored: Markdown with shortcodes. Rich draws each whole-line block shortcode as a card over its own text;
  Source is the plain text editor. **Opening a page or post and saving it changes nothing** (criterion 10, below).
  - **Two modes, one switch.** `#editorWriteMode` (Rich | Source) and Ctrl/Cmd+E (`Mod-e`, `keys.js`; the guide row
    appears only where Rich is offered). The document-level handler in `EditorSurface` ignores E inside an open dialog
    (a block form) and **on a Mac takes only Cmd+E** (Ctrl+E is line end in a text field there). **Hazard:** the same
    handler's Ctrl/Cmd+S and Ctrl/Cmd+Enter still fire under an open block form (they save or publish the text as it
    stands, without the form's unsaved values). `writeModeSetting.ts`: the stored choice is
    `pressroom.editor.writeMode.v1:<context path>`, **the default is Rich** (`DEFAULT_WRITE_MODE`), and a stored
    explicit Source still wins. **Rich is offered only with a fine pointer at `innerWidth` >= 760**
    (`richAvailable`), decided **once, at mount** (`richOffered` in `EditorSurface`; a window resized later does not
    change it). Where it is not offered the editor is Source, **nothing is stored** (the forced fallback never
    overwrites the author's choice, so the same account on a desktop still gets Rich) and the control and the Ctrl+E
    row are absent. Only a click or Ctrl/Cmd+E writes the key, and both are refused while an IME composes, so the
    control never shows a mode the editor is not in. A switch keeps the caret and the top visible line
    (`switchWriteMode`, `topVisibleOffset`); it scrolls with `yMargin: 0`, because CodeMirror's default 5px drifted the
    top line a little on each switch and the next switch then read the blank line above it as the top. Switching to
    Rich with the caret strictly inside a block (or a section bar) moves it to the block's start so the card is
    drawn, and focuses the card only when the editor had focus (the Rich radio keeps its own focus).
  - **Source installs nothing of Rich's.** `writeModeSetup` puts `richExtensions(host)` in a compartment that is empty in
    Source. `writeModeField.test.ts` proves it: the size of each of 30 facets (decorations, atomic ranges, keymaps,
    transaction filters and extenders, language data, gutters, theme) must equal a state with no write-mode setup at
    all, none of `RICH_FIELDS` may exist, the host facet is unset, a mounted Source view has no gutter, band, rule or
    card, and all of it holds again after Rich and back. A new Rich extension that adds to a facet not in that list must add the facet to it.
  - **Layout of `rich/`.** The **spec layer is pure**: `cardScan.ts`, `cardSummary.ts`, `units.ts` and
    `cardActions.ts` import nothing from `@codemirror/view`, directly or through another module (their tests need no
    DOM). They answer which text is a card, what it says, what a unit is, and what each action changes. The rest is
    CodeMirror: `cardScanField.ts` (the one scan, read by the others), `cardField.ts` (the decorations),
    `cardWidget.ts` and `sectionBands.ts` (the DOM), `shownAsText.ts`, `cardKeys.ts`, `cardFocus.ts`,
    `runCardAction.ts`, `unparsedGutter.ts`, `richTheme.ts`, `commandRegistry.ts`, `slashMenu.ts`,
    `writeModeField.ts`, `richExtensions.ts` and `applyChanges.ts`. Card text reaches the admin document only through
    `textContent` or attribute setters, never `innerHTML`; rendered HTML never enters it.
  - **`applyChanges` is the one writer of `rich/`.** Every document change Rich's own code makes goes through it:
    changes sorted and clamped, **refused while the editor is read-only or `view.composing`** (a dispatch would cut an
    IME's text short) or when two changes overlap, one transaction, one isolated undo step (`isolateHistory`), marked
    with the `richWrite` annotation (which the edge guard lets through). It returns false and dispatches nothing when
    refused, and callers say so (a form stays open, also for a new block's form: `EditorHandle.insert` returns the
    boolean in Rich). The upload's placeholder replace (`replaceInEditor`) goes through it in Rich; one refused while
    an IME composes waits for `compositionend` and tries once more. **Not through it, in Rich too:** the toolbar's
    format tools (`wrapSelection`, `toggleLinePrefix` in `editor.js`), `setValue` (a restored draft, the
    `pressroomSetEntryText` seam) and the `[` shortcode completion; none of them can glue text onto a drawn card (the
    format tools do nothing while the selection touches one; `setValue` replaces everything; the completion runs in
    text).
  - **Which text is a card (`cardScan.ts`).** The grammar is `shortcodeParser.ts` (checked against the Java expander by
    `parser-fixtures.json`); `scanCards` only decides which tags it finds are cards. A card is a tag of a known
    block that **starts at column 0, has only spaces or tabs after it on its line, and parses as its block** (a block
    tight under a paragraph, or last in the text with no newline, still is one; an indented one is text). A tag that
    stands on its own line but cannot be drawn (an unclosed container, `map`/`faq` with no closer, a malformed block)
    is an **unparsed opener**: it stays text and gets a warning mark in the gutter (`unparsedGutter.ts`, announced
    once on arrival). **A column-0, whole-line tag inside a code fence IS a card**, because the server's expander runs
    before Markdown and expands it (its HTML then shows as code): `parser-fixtures.json` and
    `ShortcodeInCodeRenderingTest` pin it, so Rich must agree with the page, never with how the Markdown looks. (A tag
    in a code span is mid-line, so it is never a card.) Code follows the expander; do not "fix" this in the editor.
  - **A card's text model.** The card is a block replace decoration over the card's lines plus the same range in
    `atomicRanges`, so the caret steps over it and the text underneath is untouched. A section's children are scanned
    only inside the section. **The standing caret rule**: after every transaction, a card whose range holds the main
    selection's head **or anchor strictly inside it** (`from < pos < to`) is added to `shownAsTextField` and drawn as
    plain text; a caret **at** the edges does not (that is where "a card is focused" and select-all live). The rule is
    one place for everything that puts a caret inside a card without asking: find and replace (a match inside a card),
    undo (the restored caret), a preview click, a drag that started inside. Edit as text adds the range on purpose. Shown
    ranges map through edits, are dropped when the caret leaves, are cleared on a mode switch and are not in the undo
    history. **A find match that is exactly a whole card or bar** (ends on its edges, a `select.search` selection) shows
    it as text too, so the match is never under a drawn card; a drag or Shift+arrows over a whole card selects it
    (drawn, highlighted) instead. The property test in `cardField.test.ts` asserts as an invariant that neither end of
    the selection is strictly inside a drawn card.
  - **Sections are bands (`sectionBands.ts`).** A `[section]` whose opener and closer each stand alone on their own
    line (`sectionBars`) is **two bars and editable body lines**: the top bar `div.rich-band[data-block=section]`
    (label, tone word from the composed `block.section.tone.*` or the raw value, the card's action row acting on the
    whole section) and the closing bar `div.rich-band-end` (`editor.card.sectionEnd`, no actions), each an atomic
    block replace. The body lines stay text with `Decoration.line({class: 'rich-section-line'})` and `--rich-depth`
    (padding and a background only, so line heights and wrapped-line ArrowDown are untouched); cards and bands inside
    are indented by the same depth. **The caret rule applies per bar**: a caret strictly inside a bar line shows that
    line as text, and a section with either bar line shown is drawn as text as a **whole frame** (both bars; its body
    and the cards inside stay as they were; showing the whole section range would turn every card inside into text for
    as long as the caret stays in it). **A card cannot leave its section**: move, duplicate and Insert stay inside its
    body. One whose opener or closer shares its line with other text stays text (a bar hides its whole line), its cards
    still cards. Keys on the top bar act on the whole section; a character typed there starts a paragraph at the top of
    the body; on the closing bar a character starts one after the section and Enter, Backspace, Delete and Alt+arrows
    do nothing.
  - **The keys (`cardKeys.ts`).** A focused card is the caret at its first position plus DOM focus on its root.
    **CodeMirror ignores every event that starts inside a widget** (`ignoreEvent` is true): keys, and also `paste`,
    `copy`, `cut`, `dragover` and `drop`. So the root carries its own keydown, paste, copy, cut, dragover, drop and
    mousedown (`attachCardKeys`, acting only on events aimed at the root; a key on a button is the button's). On a
    card: arrows step past (onto the next card when one starts on the next line, else the caret on the adjacent line;
    at the document's edge the card stays focused), Enter edits, Alt+Up/Down move, Backspace/Delete delete (all
    through `runCardAction`, the buttons' path), Mod+Z, Mod+Shift+Z and Mod+Y undo and redo and refocus, Mod+A selects
    the whole text and puts focus in the editor, one printable character (not with Ctrl/Meta/Alt unless AltGr; never
    Dead/Process; not while composing) starts a paragraph after the card with the caret in it, and a paste puts its
    text there. **A key's auto-repeat does nothing on a card or bar** (`event.repeat` for Enter, Backspace and Delete):
    a held Backspace focuses a block and stops, never deleting it, and two deliberate presses still delete. Space
    writes nothing (it would scroll the page); Mod+S, Mod+Enter, Mod+E and Tab are not prevented. **Copy and cut** on
    a focused card put its text on the clipboard (cut is then Delete, with the notice); `RichEditorIT.copyAndCutOnAFocusedCard`
    holds it in Chrome. **Hazard:** the clipboard events reach the card only because the browser aims them at the
    focused element when the DOM selection is elsewhere; anything that moves the DOM selection into the editor while
    a card has focus sends them to CodeMirror's line-wise copy and cut instead. **Files**: a file dragged over a card
    may be dropped there (else the browser opens it in the tab), and images dropped on a card or pasted on a focused
    one go to the editor's upload (`RichHost.upload`) after the card; other files are taken and ignored. **From text**
    (`cardKeymap`, Prec.high, Rich only): **an arrow focuses a card when the move reaches or passes a drawn card**
    (`cardReached`: forward, the nearest card starting in [start, target]; backward, the nearest ending in [target,
    start]). The simpler rule, "the target falls inside the card", **failed in real Chrome**: `moveVertically` from
    the blank line above a block widget lands past it (a widget has no line to land on), so the caret hopped over both
    cards while every jsdom test passed. jsdom has no layout (`moveVertically` jumps to the document's ends), so unit
    tests stub it by document line and `RichEditorIT` holds the real movement (down and up). Backspace at the end of a
    drawn card or bar, or at the start of the line below one, and Delete at its start or at the end of the line above
    one, **with any modifier** (Shift, Ctrl/Cmd, Alt), focus it first: CodeMirror's delete commands skip an atomic range
    whole, so a section's opener alone would go and orphan its closer.
  - **The caret on a drawn block's edge with the editor focused (review I-1).** A card's or bar's first and last
    positions are ordinary caret positions, and the caret reaches them with the text focused by many roads (Tab into
    a page that starts with a card, undo, an upload finishing, a mode switch, a restored draft, the seam). From there
    CodeMirror's own keys would glue a typed letter onto the hidden tag (`x[hero]` is no longer a block), delete a bar
    line, or join the line above onto it. **One mechanism makes that state harmless: the edge guard** (`edgeGuard.ts`,
    an `EditorState.transactionFilter`, Rich only). Every author edit (CodeMirror's `input`, `delete` and `move` user
    events: typing, IME, paste, drop, completion, every delete with any modifier, cut, a drag-move; not find's
    Replace and Replace all, below) must leave each
    drawn card or bar it touches **whole, on lines of its own**, or remove its whole block (the card, or the whole
    section for a bar) from inside a non-empty selection that covered it, as select-all then Delete does. Otherwise
    text typed, pasted or dropped at an empty caret on the edge is rewritten into **a paragraph after the block** (after
    a top bar: at the top of the body), as typing on a focused card does; anything else (a delete from a caret, a
    composition, a selection that would orphan a closer or glue text onto a tag) is dropped, silently. `richWrite`
    (applyChanges), **find's Replace and Replace all** (`input.replace`, `input.replace.all`: the author's explicit
    instruction about text they searched for, which the text under a card still is, so a match inside a drawn card
    changes with the rest and the card redraws), undo and redo, whole-text replacements and blocks shown as text pass
    untouched. Beside it, for the author's eye
    (not for safety): when the caret comes to rest on a drawn edge with the editor's text focused by anything other
    than typing or deleting, **the block takes focus** (`cardSelectionFocus`, a microtask; `cardFocusArrival` does the
    same at the DOM `focus` event, before Chrome moves a Tab-in selection below a leading card). Only a transaction that
    really changed the selection or the text (or switched the mode) arms the rule: `focusCard`'s own dispatch puts the
    caret where it already is, so the rule can never chase itself (a root that would not take focus once looped in
    microtasks and froze the tab). The property test in
    `cardField.test.ts` walks a mounted editor through random typing, paste, drop, composition, every delete command,
    cut, undo and redo with the caret often on an edge, and asserts after every author transaction that each drawn
    block of the state before survived whole or went whole with a covering selection, and that the field still equals
    a rebuild. When `focusCard` finds no root in the DOM (a block outside the rendered range, after a move past a long
    paragraph), it asks for up to three measures and focuses the root once one has drawn it, never once the caret or
    focus has moved (`cardFocus.ts`); the retry is bounded and re-arms nothing.
  - **What each action changes (`cardActions.ts`; spec 2.4).** Text the author did not touch never changes; the blank
    lines between the units an action touches become exactly one blank line (`\n\n`; the document is always LF). A
    unit is a card, a section, or a Markdown block next to one (paragraph, heading, list, fence). Move swaps with the
    neighbour unit (disabled at the first or last one in its level); Duplicate inserts `\n\n` and a copy after the
    card; **Delete leaves exactly one blank line between its neighbours** (two glued paragraphs are never produced,
    even from tight text; the inverse restores the text exactly); a delete with no neighbour removes the line. Each is
    one `applyChanges`, so **one undo step**; the caret lands on the moved card, the copy, or the card that took the
    deleted one's place. **A form save is its own undo step** (the old dispatch merged with the load and one undo
    emptied the document). **Delete shows `#editorUndoNotice` ("Deleted · Undo")**, always rendered (role=status;
    empty, it is hidden by size and clipping, never `display` or `visibility`, so the live region stays in the
    accessibility tree), filled for `UNDO_NOTICE_MS` (5 s; the expiry waits while focus is inside it) until the
    next document change; its Undo is `undo(view)` plus focus on the restored card or bar. **Add text above** (the
    card's More menu, `newParagraphBefore`) is for a card with no line above to click into; it keeps a section's first
    card inside its section. Edit opens the block form through `RichHost.editCard` for a card whose
    `SHORTCODE_CARDS` entry has a form, else it is Edit as text; **a refused save (IME, read-only) keeps the form open
    with `editor.card.saveRefused`**, never closing it on a lost edit.
  - **Card buttons.** `.rich-card-actions` holds `button[data-action=edit|up|down|duplicate|delete|more]`; the More
    menu holds `[data-action=above]` and `[data-action=text]` (Edit as text). Every name carries the block's label
    (`cardLabel` falls back to the block name, never a key). Disabled state is not in the widget (widgets are reused
    across edits): `cardActionState` and a microtask after each `toDOM` set it. A click finds its card at click time
    by `from` (`view.posAtDOM`). **The buttons are out of the page's Tab order** (`tabIndex` -1) until the card or one
    of its buttons has focus, so leaving the editor with Esc then Tab does not walk six buttons per drawn card; Tab from
    a focused card still reaches them. The More menu's items move with the arrows (wrapping), Home and End. A card's
    root is `aria-describedby` its summary, so a screen reader says the summary after the name.
  - **Insert at the block boundary.** In Rich `EditorHandle.insert` places a block on its own lines at the caret's
    block boundary (`blockInsertion`: after the unit holding the caret, or at the line when the caret is between units;
    a blank line inside a fenced block with a gap is inside it), focuses the new card, and normalises only the blank
    lines it touches; Source inserts at the caret as always. **A block that is not a card** (a table, an upload's
    placeholder, then its image once the placeholder is replaced) **leaves the caret on an empty paragraph line of its
    own**: the block, a blank line, the caret's line, a blank line, then the text that followed (at the end of the
    text, nothing after the caret's line); line breaks already there count. The author's next words are then a
    paragraph: not glued onto the tag, not a table row, not inside the image's HTML block (which runs to the next blank
    line on the page), not joined to the next paragraph. Untouched, the empty line is one more blank line, which
    Markdown ignores. A refused upload
    placeholder removes exactly what the insert added.
  - **The command registry and the slash menu (spec 2.8).** `commandRegistry.ts` is the one list the toolbar, the
    Insert menu and the slash menu draw from: format commands (the toolbar's tools) and one command per shortcode
    card, each with `id`, `titleKey`, `group`, `keywords` and `run(ctx)`. A formatting command (Bold, Heading, a list
    ...) does nothing while the selection touches a card (a section is its two bars; its body is text the tools may
    change); the two that insert, **Image and Table, always run**, since Rich puts what they insert on its own lines
    after the block (on a freshly opened page that starts with a card the caret is on that card). A new block appears
    in all three by being a `SHORTCODE_CARDS` entry. **The slash menu is Rich only** (a completion source in
    `EditorState.languageData`, so Source has none; `editor.js`'s `[` completion moved to `markdownLanguage.data`).
    It **opens** on `/` at a line start or after whitespace, grouped as Insert is. It **does not open** after a letter
    or digit (a/b, https://x, 1/2), in Markdown code, in a card, a section bar or a shown-as-text range, or inside a
    tag still being written (`[name ...` with no `]`). **Queries are Unicode** (`/[\p{L}\p{N}\p{M}_-]*$/u`, matching
    folds case and accents), and nothing matching leaves the `/` an ordinary character. **Choosing does not delete the
    `/query`**: it hands the command the range (`SlashRange`), and the command's write replaces it with the block in
    one change (one undo gives the typed text back). **A form or a chooser leaves the `/query` in the text until it
    saves**; a form cancel leaves the document byte-identical. `EditorHandle.replaceOnInsert(range)` arms the next Rich
    `insert`; it is **one-shot** (any insert, Source's too, forgets it) and **checked at use** (the range must still
    hold the same text and the caret be at its end, else it is an ordinary insert and the stray text stays). Both
    screens disarm it when the media chooser is cancelled or a pick inserts nothing (a captions file), or a later paste
    would take the `/query` with its placeholder. **Escape memory**: after a close that leaves the caret where it was
    (Escape) with no text change, the menu stays closed for that word, a bare `/` included (letters typed after it keep
    it closed), cleared when that `/` itself is deleted or replaced (a new `/` typed over the selected word)
    (`slashDismissal`). A close because the caret moved away notes
    nothing.
    On a focused card `/` starts the new paragraph like any character, then opens the menu in it.
  - **Cost** is tested by counting work, never by timing it (`cardCost.test.ts`): the characters the document hands
    out through `sliceString`, the opening tags the shortcode parser tries (`parserWork.matchOpen`; the whole-text scan
    runs on every keystroke in Rich) and the card and bar widgets built, per unit of text growth, bound 1.75;
    wall-clock ratios failed about three runs in seven under a parallel build. A deliberate quadratic step in
    `cardField.decorate` fails it (many cards x62). The parser's `findMatchingCloser` returns -1 at once when no closer
    text follows the tag (the last closer found once per level text and name, by the scan's own test), which is the
    only answer its scan could give; before that a page of closerless tags (`[image]`, `[contact]`) was quadratic.
    The parser count is not asserted for the repeated corpus, whose heroes stop balancing once repeated and pair with
    the last closer of the whole text, as in the Java parser. One scan per state (`sharedTree`: one `ensureSyntaxTree`
    per update however many cards). **Block widgets carry no vertical margin** (`richTheme.ts`): CodeMirror's height
    map does not see one, so clicks and scroll estimates drift by it per card. The gap between stacked cards is a
    transparent border inside the measured box, the visible line an inset shadow.
  - **Card media reads and the API throttle (review I-7).** Every drawn card naming a file (`[image]`, `[file]`,
    `[video]`, `[audio]`, a hero image) reads `GET /media/{id}` (`mediaLookup.ts`), and the API throttles each user at
    120 requests a minute, which Save and autosave share. So reads go through a budget: **at most 40 in any 60 s**, one
    at a time per id, the rest waiting (a waiting card shows the id, as while loading). A 429 stops every read for its
    `Retry-After` (or a minute) and the load that met it tries again then. **Only 404 and 410 are remembered as "no
    such file"**; a 401, 403, 429 or 5xx is asked again on a later draw. A new per-card read must go through the
    lookup, never straight to the API.
  - **Open and save change nothing (criterion 10).** `it-selenium/src/test/resources/site-fixture/` holds invented
    pages in the shapes of two real sites (home with hero, features and a long timeline; a portfolio of cards in a
    section; prose pages; and awkward cases: non-ASCII, no final newline, tight and adjacent blocks, an indented
    block, a fence); `pages.json` lists them (title, slug, parent, file; `{IMG}` becomes the uploaded image's id).
    `SiteFixtureIT` creates each through the API, opens it in the page editor (Rich is the default, so no `useRich`),
    asserts the `.rich-card` count pinned in its `CARDS` map (derived from `scanCards`' rules, explained per file in
    the javadoc), saves with Ctrl+S, waits for the "Page saved" banner (so the save landed), and then compares the
    `contentHash`, the API text and `Editor.getText()` with the original byte for byte. The Vitest corpus loader reads
    the same `pages.json`, so `richInvariants`, `cardField` and `cardCost` run over the same pages. **To add a case:**
    add the `.md` file and a `pages.json` row, add its expected card count to `CARDS` (the IT fails until it does),
    and the Vitest suites pick it up.
  - **Hazard for browser tests: the editor opens in Rich.** A test about Source text calls `Editor.useSource()`;
    text is read through `Editor.getText()` (the global seam), never the `.cm-line` DOM of `.cm-editor`, because Rich
    draws a block as a card and its tag is not in the DOM. `PressroomIT` forgets the stored mode after each test
    (`Editor.forgetWriteMode`), and the IT browser is told it has a fine pointer by a Chrome flag in
    `PressroomIT.chromeOptions` (`browser-its.md`, "The browser reports a fine pointer").
  - **Preview click** calls `focusCardAt` first (a card as a unit, its first position takes the caret so it stays drawn)
    and falls back to the caret in Source or on a section's body or a paragraph.
- **List actions**: bulk actions loop per id through the ownership lookup;
  delete goes through `EntryDeletion.trashEntry` so the Lucene index cannot be orphaned.
  **Delete moves an entry to the trash** (see Trash), and the flash copy says so.
- **Revisions**: `weblogentry_revision` (V010) keeps the pre-save title/text/
  summary of every content-changing save, snapshotted by a JPA `post-load`
  callback (`WeblogEntry.snapshotLoadedContent`) because `saveWeblogEntry`
  only sees the caller's NEW values. Runtime property
  `entry.revisions.retention`: **-1 (default) keeps everything**, 0 records
  none, n>0 prunes to the n newest. The revision (and its prune) is written
  AFTER the save commits, in its own transaction on its own EntityManager
  (`RevisionLog.record`): in the save's transaction a
  refused revision row failed the commit and lost the save. A failure costs
  only the revision (WARN); a save that rolls back records none. `created`
  is stamped when the save runs (`contentBeingReplaced`), not at load: the
  pruner orders by it. A revision names the user whose save replaced it:
  callers pass the acting user to `saveWeblogEntry(entry, editor)` (the
  editor save/restore, the API's revision restore); the one-argument form is
  for system callers and falls back to the entry's creator. The rail shows
  them in a box below the publish rail, own form/CSRF per restore button.
- **Revision notes** (V037, spec `docs/superpowers/specs/2026-10-24-agent-editing-and-seo-design.md`
  section 5): `weblogentry_revision.note` (nullable, 255) says why the save that left the
  revision was made. Only an API update sends one (`EntryWrite.revisionNote`, trimmed, blank is
  none, over 255 a 400, on create a 400), carried explicitly by
  `saveWeblogEntry(entry, editor, revisionNote)`, which `/api/v1` PATCH (and so MCP update) always
  calls; `recordRevision` sets it on the snapshot, null included, so a note never outlives its
  save. A save that changes no title/text/summary leaves no revision and its note is dropped. The
  rail shows a note on its own row under its revision (`fn:escapeXml`; `revision.note` is in
  `EditorJspEscapingTest`'s list). The editor has no note input. **Mockito trap:** an API
  update saves through the three-argument form, a revision restore through the two-argument one;
  a test's "nothing saved" must `never()` all three forms, or it passes vacuously.
- **Revisions in the API** (`EntriesApi.revisions`/`revision`, `EntriesWriteApi.restoreRevision`;
  MCP `entries` `revisions`, `revision`, `restore_revision`): the list is newest first with no
  text, a bare array like the other unpaged lists; one revision carries its content and `diff`,
  `TextDiff.unified` (3 lines of context) from its text to the current text or to `against`. The
  restore is the editor's (title/text/summary back through the two-argument save), refuses a
  trashed entry (409) and a stale `expectedContentHash` (409 `entry-changed`, the update's own
  `requireUnchanged`), and honours `fields`. Every revision id, `against` included, goes through
  `WeblogOwnership.revision` (`EntryContent.revision` and `PageContent.revision` call it): another
  entry's revision is the unknown id's 404.

**Controllers: always name `@RequestParam`/`@PathVariable` explicitly.** The
build does not pass `-parameters`, so a bare `@RequestParam String id` throws
at runtime while unit tests (which call the method directly) pass;
`ControllerMetadataTest` fails on any unnamed one.

## The entry list

`GET /v1/weblogs/{handle}/entries` (the React list's source) builds its query
through `EntryListQuery` (`ui.view`): filters in, `WeblogEntrySearchCriteria`
and the trash rule (trash only when `TRASHED` is asked for by name) inside, one
extra row fetched to answer "more?", an `EntryListPage` out.
A query is built fluently, `WeblogEntrySearchCriteria.forWeblog(w).status(..)
.category(..).newestFirst().max(n)`; each fluent method sets what the
same-named-field setter sets (the void setters stay for the JPA code and the
tests), and the trash rule is unchanged. The API parses
its own parameters strictly: an unknown `status` is 400
(`EntryDtos.parseFilterStatus`), and `Paging.requireRange` rejects a negative
`offset` or a `limit` below 1 (it was a 500 from `setFirstResult`; `limit=-2`
once meant an unbounded read). `EntryListView` (`ui.view`) is what a list
shows, as plain values.

## Tag characters

A tag holds only letters, digits, `_` and `-` (`Utilities.normalizeTag`: by code point
via `Character.isLetterOrDigit`, then lower-cased with the weblog's locale); anything else is
stripped silently, no error, and a tag that becomes empty is dropped. Every writer ends there:
`WeblogEntry.addTag`/`setTagsAsString` (editor, `/api/v1`, MCP) and `MediaFile.addTag`/
`JPAMediaFileManagerImpl`. Why: `+` is tag-AND in a tag URL and `%` is its escape, so a tag
holding either could not be addressed. A lookup for a name that cannot exist (`/tags/st.`)
just finds nothing. `V066__tag_characters.sql` rewrote the names stored before the rule
(ASCII-explicit, so it does not depend on the server's locale classification of non-ASCII
letters; combining marks, which `isLetterOrDigit` rejects, were not in production data).
The search index holds tag names: reindex after applying it.

## Tag counts

A tag's count (`pressroom_weblogentrytagagg`, see `database.md`) is the number
of PUBLISHED entries carrying it. **`saveWeblogEntry` and
`removeWeblogEntry` only name the tags they touched** (the entry's tags,
removed ones included, plus at commit whatever tags the entry has in the
database); `TagAggregateStore` recounts those from the database at commit
(see `database.md`). Nothing is derived from the entry as loaded, which a
concurrent save of the same entry can have made stale. Callers only set
the status; there is no `refreshAggregates` flag (callers that forgot it
never counted an API-published draft, never uncounted an unpublished one,
counted a future-dated publish twice, and counted a second save's added tags
twice because `addedTags`/`removedTags` were never reset — `snapshotLoadedContent`
resets them now). `TagAggregateBookkeepingTest` walks each transition.

## Trash (soft delete, W5)

Deleting an entry moves it to a restorable trash; every design choice keeps
the new dimension from spreading.

- **A fifth `PubStatus` value (`TRASHED`), not a `deleted_at` column**: every
  query that names a status excludes trash by construction, whereas
  `deleted_at IS NULL` would have to be remembered in seven named queries, a
  dynamic query builder and 23 call sites, and fails **open**. `status` is
  stored by name (`<enumerated>STRING</enumerated>`), so no ordinal hazard.
  `weblogentry.trashed_at` (V025) exists only so the trash list can sort and
  the purge can expire.
- **The exclusion lives in exactly one place**: `WeblogEntrySearchCriteria`'s
  `includeTrashed`, default **false**, applied in
  `EntrySearchQuery.addStatus` when no explicit status is
  set. The default IS the safety property; never add a status condition to a
  second query.
- **Four status-less queries deliberately still see trash**, each commented
  in `WeblogEntry.orm.xml`: `getByCategory` (a trashed entry must still block
  deleting its category, or there is nothing to restore into), the two anchor
  queries (a trashed entry still occupies its anchor; the permalink lookup is
  safe only because `PageServlet` filters `isPublished()`), and
  `getByWebsite` (the weblog-deletion cascade must take the trash with it).
- **Restore always goes to `DRAFT`, never `PUBLISHED`** — silent republishing
  to feeds, sitemap and subscribers is worse than one extra click; hence no
  column remembers the pre-trash status.
- **`EntryDeletion.trashEntry`** (`ui/controllers`) is the single authoring-side deletion seam,
  with `deleteEntryForever` beside it. `WeblogEntryManager.removeWeblogEntry`
  remains the one permanent-deletion path — `purgeTrash` calls it per entry,
  never a bulk DELETE.
- **The index steps are MORE necessary now the entry survives** — a `TRASHED`
  entry left in Lucene is findable and links to a 404:
  - `ReIndexEntryOperation` is **asynchronous** and **re-fetches the entry by
    id**, so flip-status-and-re-index only worked while the row was gone
    before the job ran; it now refuses to add a document for a
    non-`PUBLISHED` entry.
  - **`weblog.lastModified` must move whenever an entry enters or leaves
    `PUBLISHED`.** `CacheManager.invalidate` never reaches `WeblogPageCache`
    or the sitemap cache; only `lastModified` expires them (see Templates).
    `saveWeblogEntry` bumps when the entry is published now **or was loaded
    as published** (else unpublishing left the entry on cached pages and in
    the sitemap). `trashWeblogEntry` keeps its own explicit bump from the
    in-memory status, for an entry that was never loaded.
  Trashing a published entry takes its tags out of the tag cloud and
  restoring (to `DRAFT`) puts nothing back, both without help from the
  caller: see Tag counts above.
- **`entry.trash.retention.days`** — runtime property, default **30**, `-1`
  keeps forever. Swept by `TrashPurgeTask` beside `ScheduledEntriesTask`;
  re-read per sweep, not latched in `init()` (the third Configuration-scope
  trap); per-weblog try/catch and one transaction per weblog (one end commit
  let a commit-time failure in one weblog undo every other's purge).
  `ScheduledEntriesTask` likewise promotes each due entry in its own
  transaction; a failing entry stays SCHEDULED and is retried next minute.
  Both sweeps skip weblogs with `visible = false` (nothing in the UI sets it
  today) and the trash sweep skips the site space (which has no entries
  screens); whether a hidden weblog's schedule and trash should keep running
  is an open product question.
- **Media files are deliberately NOT in the trash**: a soft-deleted
  media file still occupies disk, counts against `uploads.dir.maxsize`, keeps
  its renditions and stays reachable at its media URL unless every such path
  learns about trash — the spreading this design avoids. Pages have their own
  trash: see "Page trash" below.
- **A bare `--` inside an XML comment in `runtimeConfigDefs.xml` makes the
  parse fail SILENTLY**: `getRuntimeConfigDefs()` returns null and surfaces
  as unrelated NPEs elsewhere (it bit the `pom.xml` coverage comments too).

## Order and pins
- **Blog order** (`weblog.entry_order`, V047, `EntryOrder` NEWEST default |
  OLDEST). It sets the order of the blog's OWN listings: home, category, tag
  and archive pages. It does not touch feeds, the site front page, site-wide
  lists, search or sitemaps (all newest first), nor the Older/Newer links on a
  post, which stay chronological in both orders.
- **One validation, two surfaces**: `WeblogSettingsRules` refuses anything
  `EntryOrder.parse` rejects (field `entryOrder`, message
  `weblogSettings.error.entryOrder`), for the settings form and for
  `PATCH /api/v1/weblogs/{handle}` (400 with a field error; the API has no 422).
  The bean stores `name()`; a stored unknown value reads as newest first
  (`Weblog.entryOrder()`), and a form that omits the field resets the blog to
  NEWEST (the form binds a fresh bean whose default is NEWEST).
- **Cache**: saving the settings goes through `saveWeblog`, which stamps
  `lastModified`, so rendered pages expire at once.
- **Pins** (`weblogentry.pinned`, V047; not `pinnedtomain`, the legacy
  site-wide flag, left untouched). `WeblogEntriesLatestPager` puts a blog's
  pinned PUBLISHED posts (pubTime not after now) above page 1 of the home
  listing only, in the blog's order, capped at `EntryPins.MAX_PER_WEBLOG`;
  regular rows leave them out, so page 2+ neither skips nor repeats.
- **The limit is one rule**: `EntryPins.wouldExceed(stored, requested,
  getPinnedEntryCount(weblog))` -- only a NEW pin can exceed 3, and the count
  is every pinned entry not TRASHED (drafts and scheduled count). Checked
  before anything is applied: the editor as a field error on
  `entry_bean_pinned` (`weblogEdit.error.pinLimit`), the API in `EntryWriteRules.check`
  (400, field `pinned`). A count that cannot be read refuses the pin.
  That check is unlocked, so the save repeats it: `saveWeblogEntry` takes the
  weblog's `weblogentry.pins:` advisory lock (until commit) for an entry that
  counts as a pin now but did not as loaded (`WeblogEntry.wasLoadedAsPin`),
  counts the others, and throws `PinLimitException`, which the API answers
  as the same 400. Restore from the trash counts under the same lock.
- **Who may pin**: `WeblogPermission.POST`. The editor renders the checkbox
  only when `canPublish` (a POST user) and applies the pin only for a POST user, so
  an EDIT_DRAFT author's save (no field) keeps a publisher's pin; never move
  the pin into the shared field copy. The API needs nothing extra: every entry
  write declares POST, so a draft-only member is refused (403).
- **Paths that could make a fourth**: `restoreWeblogEntry` clears the pin when
  3 others are pinned (counted while the entry is still TRASHED);
  `copyAsDraft` (Duplicate) never copies the pin.
- **Cache**: no bump of its own. `saveWeblogEntry` bumps `lastModified` for an
  entry loaded PUBLISHED, which is the only kind whose pin a reader sees.
- **Entries list**: a pinned row says "Pinned" (`weblogEntryQuery.pinned`,
  `.entry-pinned`) in its meta line.

## Strands
Spec `docs/superpowers/specs/2026-11-15-ordering-strands-pages-design.md`.
A strand is a page with `is_strand` (V048) carrying an ordered list
of its blog's posts: its text frames the topic, its parts are listed beneath,
and each part shows "Part N of M" with steps to the parts either side.
- **Membership lives on the post** (`weblogentry.strand_page_id`,
  `strand_position`; FK `ON DELETE SET NULL` as a backstop only), so "zero or
  one strand per post" holds by construction. Parts are posts of the **same
  blog**. One rule decides who may be named: `StrandRules.refusals` (unknown,
  other blog, in another strand, listed twice), a reason key per refused id,
  shared by the page editor, the entry editor and the API.
- **Positions**: `appendToStrand` puts a post at max + 1 over ALL members of
  any status, the trash included (first part = 1), and from another strand it
  moves without renumbering the old one. `setStrandParts` rewrites 1..n in list
  order and detaches members not listed; it trusts its input, so run
  `StrandRules` first. Positions need not be contiguous: numbering is computed.
  Trashing keeps strand and position, so a restore returns the post to its
  place; `copyAsDraft` never copies the strand (as it never copies the pin).
- **Reader-visible part** = PUBLISHED and `pubTime <= now`
  (`getStrandParts(page, true)`). N is the rank among those by position, M
  their count (`StrandPlace`). A strand page not PUBLISHED, or not a strand:
  its posts get no strand bar and keep the blog's Older/Newer
  (`WeblogEntriesPermalinkPager.getStrandNav` is null). Never a link to a 404.
- **Editor surfaces** (all need `WeblogPermission.POST`): the page editor's
  strand switch and Parts panel (every member any status, trashed shown;
  reorder, remove, "Add posts" of this blog's live posts in no strand; the
  server trusts only the posted order of the `entries` ids of `PUT ./pages/{id}/parts`); the entry editor's
  Strand select (this blog's strand pages, drafts included; a plain page,
  another blog's page or an unknown id is one field error,
  `weblogEdit.error.notAStrand`; re-sending the current strand changes
  nothing). Site pages have no strand.
- **API surfaces** (`docs/api/README.md`, "Strands"; `api.md`): page `strand`
  and read-only `parts`; `PUT .../pages/{id}/parts` replaces the membership
  (each refused id a 400 on `entries`); entry `strand` appends or moves,
  `clear: ["strand"]` leaves. MCP: `pages set_parts`, `strand` on `pages
  update` and `entries update`.
- **Untick and delete**: unticking `is_strand` while the page has parts (any
  status, trashed included) is refused, in the editor (`pageEdit.error.strandHasParts`)
  and the API (400 on `strand`). Deleting a strand page detaches its parts
  (`removePage` clears them through `WeblogEntry.clearStrandByPage`; posts stay
  published), after a `data-confirm` naming the count; removing a weblog
  clears its posts' strands first, so no FK fails.
- **Cache**: every change a reader sees bumps `weblog.lastModified`:
  `setStrandParts` saves the weblog, an entry save bumps it as usual, and a
  page save goes through `savePage`.

## Pages
Static pages (`WeblogPage`, V014) are a separate entity from `WeblogEntry` on
purpose: merging would touch all 25 of `WeblogEntryManager`'s query paths.
- **Blocks work in pages and posts** (`[hero]`, `[features]`, `[cards]`, `[timeline]`, `[posts]`,
  `[section]`): they are shortcodes, expanded by the one `ShortcodeExpander` both
  render through, and pages are where they are meant to be used (a front page or
  a site's landing). Reference: `docs/api/README.md`, "Page blocks"; developer notes
  in content-features.md, "Shortcodes".
- **Page slug, strand and pin rules have one home** (spec `2026-11-20-jsp-rules-and-view-models-design.md`,
  Task 4): `PageRules` (slug shape, holder, strand switch), `StrandChoice` (the strand an entry joins) and
  `EntryPinRules` (the pin limit; in `ui.controllers`, not `business.EntryPins`, which must not import a
  controller type). The editors and `PagesApi`/`EntriesWriteApi` call them; the page editor judges the slug
  before the save and does not read `WebloggerException` text. Rules needing the store throw on a failed
  lookup (the API's opaque 500); the screens catch it and refuse.
- **A slug may not hold `+`, `%`, `;` or `\`** (`ReservedSlugs.UNREACHABLE_CHARACTERS`; 0.22.3): a page's
  address is decoded by the container and again by `WeblogPageRequest`, and Spring's firewall refuses an encoded
  `%`, `;` or `\`, so such a page could be saved but never served. `PageRules` answers `slug.invalidCharacter`;
  `JPAWeblogPageManagerImpl.slugRefusal` is the backstop. Categories have the same rule (`CategoryRules.REFUSED`).
- **Full preview of a saved page**: `PreviewServlet` `?previewPage=<id>` (the editor rail's `#pageFullPreview`,
  any saved page; `#pageViewLink` is the published address). The saved text, never the editor's, in the
  theme's `_page` (else `templates/weblog/page.vm`), with the request given the page's slug, path and content
  so the model is the published page's; `X-Robots-Tag: noindex`, `Cache-Control: no-store`, and nothing
  enters a render cache. Beyond the preview's editor check it needs `POST` on the weblog (what `PagesApi`
  asks for), and the id resolves through `WeblogOwnership.page` against the path's weblog: anything else is
  a 404. An id (or a `previewEntry` anchor) longer than its column or holding a control character is refused
  when `WeblogPreviewRequest` reads it, the same 404, never handed to the store (a NUL there is a database
  error, a 500). The site space's own pages preview the same way, for whoever may edit the site space.
- **Page trash** (V050; spec `2026-11-15-page-revisions-and-trash-design.md`,
  Part 1). Deleting a page sets `PubStatus.TRASHED` and `trashed_at`; nothing
  but the trash's own "delete forever" and the purge calls `removePage`.
  - `trashPage`/`restorePage` go through `persist`, the tail of `savePage`,
    so the front door is cleared, `weblog.lastModified` moves and the page
    leaves search by the same code a save uses. They run **no slug check**:
    a slug saved before a rule existed must still trash and restore.
  - A trashed page **keeps** its slug (the unique index is unchanged; the
    editor says `pageEdit.error.slugInTrash`, the API a 409 on `slug`), its
    `nav_order` and a strand's parts. Parts are detached only by
    `removePage`. No redirect is minted.
  - Restore is always `DRAFT` and never re-establishes the front door.
  - **`getPages` excludes trash; `getTrashedPages` is only trash.**
    `getPage(id)` and `getPageBySlug` still see it, so every serving caller
    names `PUBLISHED` (`WeblogPageRequest`, `PageReference`, the strand bar,
    search results, `IndexDocuments.isIndexable`). `WeblogCreationRules`
    reads both lists, so a trashed site page still blocks a blog handle.
  - **Two ownership lookups.** `WeblogOwnership.page` answers
    null for a trashed page, which closes the editor, preview, strand parts
    and the API's read and writes at once. `WeblogOwnership.trashedPage`
    answers only trash and serves three callers in `PagesApi`: the trash
    list/read, restore and delete forever. A new by-id page route uses the first unless it is one
    of those three.
  - **Purge**: `TrashPurgeTask` runs a page pass after the entry pass, one
    transaction per weblog, the site space included, reading
    `page.trash.retention.days` (default 7; any negative keeps forever)
    every sweep. `WeblogPageManager.purgeTrash` calls `removePage` per page
    and skips a trashed row with no stamp.
  - The entry editor's Strand select adds the post's own strand when that is
    trashed (one by-id read), so the membership still shows; no other post
    can choose it.
  - Browser tests that reuse a slug must clear the trash too (delete the
    page forever from the Pages trash screen, or through the API).
- **Page revisions** (V051, `pressroom_weblogpage_revision`,
  `WeblogPageRevision`; spec Part 2). The entry mechanism, repeated:
  - A revision holds the **title and content** a save replaced, never a
    setting, so a restore cannot republish a page or move its URL.
  - `WeblogPage.snapshotLoaded` (JPA post-load) takes the baseline;
    `savePage(page, editor, note)` records `contentBeingReplaced` **after
    the commit, in its own transaction** (`RevisionLog.record`), where a failure
    is a WARN and costs only the revision. `savePage(page)` is the system
    form (null creator). Only `savePage` records: `trashPage`,
    `restorePage` and `setNavOrder` go through `persist` and leave none.
    After recording, the baseline is re-taken, so two saves in one session
    chain.
  - Retention is `page.revisions.retention` (default **50**, 0 none,
    negative all), pruned inline at the write; "Revision retention" below
    supersedes this prune and the entries' with one `RevisionRetention`.
  - `removePage` removes the page's revisions before the row and
    `removePages(weblog)` by weblog; the FK cascade is the backstop.
  - Revision ids resolve through `WeblogOwnership.pageRevision(id, page)`,
    with the page already found by `WeblogOwnership.page` (which refuses trash).
  - Editor: the rail's Revisions panel (`RevisionsPanel.tsx`), fed by
    `PagesApi`'s revision list, read (with the server's `TextDiff.unified`
    diff) and restore.
  - A mock-based test of a page save must verify the three-argument
    `savePage`: `never().savePage(any())` on the old form passes vacuously.
- **Revision retention, posts and pages** (V052; spec Part 3). Neither
  manager decides which revisions exist.
  - **At a write** (`RevisionRetention`, static, called from each manager's
    `RevisionLog.record` inside the revision's own after-commit transaction):
    `shouldStore` is coalescing (`revisions.coalesce.minutes`, default 10: no
    revision when the item's newest one is inside the window and by the same
    acting user; never for a null user, a note, or a restore), then
    `pruneAtWrite` is the per-item count over **unkept** rows, removed
    through the entity manager so the shared cache stays right. A coalesced
    save prunes nothing.
  - **Restores** go through `restoreRevision` on the manager, which saves
    with the restore flag. A caller that sets the fields and calls the plain
    save would be coalesced and lose the content it replaced.
  - **The sweep** (`RevisionSweeper`, own EntityManagers, native SQL with
    `row_number()`): pass 1 per weblog, one transaction each, the count then
    `revisions.maxAgeDays`; pass 2 once, `revisions.total.max`, oldest first
    across both tables in batches of 1,000. It runs as the last step of
    `TrashPurgeTask` and from "Sweep now" on the maintenance screen, and is
    reached through `WeblogEntryManager.sweepRevisions(dryRun)` /
    `revisionStats()`. After removing, it evicts both revision classes from
    the shared cache.
  - **Protection**: a `kept` revision is exempt from everything and is
    extra to the count (at most `RevisionRetention.MAX_KEPT` = 10 an item,
    `RevisionKeepLimitException`); an item's newest `FLOOR` = 5 unkept are
    never removed by age or the ceiling. A ceiling below what is protected
    is reported (`ceilingUnmeetable`), never forced.
  - **Fail closed**: a limit that cannot be read is off; a weblog whose pass
    throws rolls back whole and is counted in `weblogsFailed`; a ceiling
    pass that throws removes nothing (`ceilingFailed`).
  - **Saving a setting deletes nothing.** `AdminApi.patchConfig` runs a
    dry run after a save that changed a removing limit and adds
    `configForm.revisionsNextSweep` when it is above zero.
  - The settings sit in the `revisionSettings` display group ("Revisions
    and trash") with the two trash retention properties.
  - A real-database test that saves one item several times as one user sets
    `revisions.coalesce.minutes` to 0 (`TestUtils.setRuntimeProperty`) unless
    coalescing is what it tests.
- **Nav order**: `navOrder` is one 0-based sequence per blog (drafts and
  non-nav pages included). The Pages screen reorders it (up/down and drag,
  `PagesList.tsx`; the strand Parts panel is `StrandParts.tsx`) by sending
  `PATCH /v1/weblogs/{handle}/pages/{id}` with `navOrder` for each page whose
  position changed. Every row has the controls whatever its status or nav
  flag. Slug and sibling fields are untouched by a reorder. The API refuses a
  negative `navOrder` (400 on the field). `WeblogPageManager.setNavOrder`
  (numbers only this blog's own named pages, skips stale, foreign and repeated
  ids, lets unnamed pages follow in their prior order, bumps `lastModified`)
  has no production caller now; only tests exercise it.
  **The admin shows no nav-order number**: the Pages list's row order is the
  nav order, and the page editor has no nav-order field (it sends no
  `navOrder`; `parseSnapshot` drops the key from an older local draft).
  **With a menu, the flag gives way to the Menu screen**: while the weblog's
  saved menu has an item (`useHasMenu`, false while the menu loads or fails,
  and for the site space), the page editor shows `#pageNavMenuLine`, a line
  ending in a link to the Menu screen ("Edit the menu"), in place of the "Show in navigation" checkbox,
  and the Pages list drops its "Show in navigation" column. Every bundled
  theme draws a menu in place of the flagged pages
  (themes-and-templates.md, "A saved menu replaces the page-flag nav"). The
  API keeps both `navOrder` and `showInNav`, read and written.
- **Front door**: a blog may make one published page its root
  (`weblog.front_page_id`, V049; chosen in the blog settings under "Order
  posts", offering only this blog's published pages, never for the site
  space). Active exactly when set. The page manager keeps it truthful at the
  write: `savePage` with any status but PUBLISHED, `removePage` and
  `removePages` clear it in the same save (in the managed weblog too) and bump
  `lastModified`; **republishing does not restore it**, the author sets it
  again. Routing, `/posts`, canonical and sitemap rules: `routing.md`, "A
  blog's front door"; the nav's leading "All" reads "Posts" and the front page
  is not a nav item (`themes-and-templates.md`); the API field is `frontPage`
  (`api.md`). The Pages screen marks the front page ("Home page" beside its
  title) and its delete prompt says the post list returns to the root. **Every
  link to the front page is the blog root**, not its slug: the nav, a strand's
  bar and "All parts" step (a strand page may be the front door: one address
  for a tutorial's "start here"), the Pages screen's view link and the privacy
  link (`themes-and-templates.md`, "Every link to a front page is the blog
  root"). A `noindex` page, or one whose canonical points elsewhere, may be
  chosen (the author's call); the setting's help says that its SEO settings
  then apply to the blog root. (The privacy page is the contrasting rule: a
  blog's `privacyPageId` is kept through a draft or the trash and only
  removing the page clears it; `themes-and-templates.md`, "The privacy link".)
  Removing the whole weblog clears the id with its
  pages (`FrontPageInvariantTest`). Saved pages also enter the search index
  (`architecture.md`, "Document kinds"): PUBLISHED and not `noindex`.
- **Page hierarchy** (V065; spec `2026-11-28-sites-phase6-page-hierarchy-design.md`).
  `WeblogPage.parent` (ManyToOne, eager, column `parent_id`) names one page of the same weblog;
  null is top level. `getPath()` is the ancestors' slugs then the page's own, `/`-joined
  (`services/photography`; `about` at the top), raw, computed per call; `getAncestors()` is the
  chain, top first, and stops at a page already seen, so corrupt data never loops.
  - **Slugs stay unique per weblog** at any depth, so every slug lookup (`getPageBySlug`,
    `PageReference`, `BlockLinks`, `site.frontpage.page`, the API's `slug`) keeps its meaning
    and the last segment alone names the page.
  - **Rules**: `PageRules.parentProblem(weblogger, weblog, stored, parentId)` (the parent
    through `WeblogOwnership.page`) over `business.PageTree.placementFault`, the one generic
    walk: `parent.invalid` (unknown, foreign, trashed, itself, a cycle, a parent whose own
    slug breaks today's rules, a chain longer than `MAX_DEPTH + 1`) and `parent.tooDeep`
    (the parent has a parent, or the page has children of any status, trash included),
    both 400s on `parent` with no argument. `MAX_DEPTH` is 2. Keeping the parent a page
    already has passes (a child of a trashed parent still saves). `savePage` re-checks a
    changed parent as a `WebloggerException` backstop. Every slug rule applies at every
    depth; `WeblogPageManager.slugBreaksRules` asks the save's own slug checks.
  - **Lifecycle**: unpublishing, trashing or restoring a parent changes nothing about its
    children (they stay served at their addresses). `removePage` (and so the purge) moves
    the children to the deleted page's own parent by one bulk update and refreshes the
    managed ones; `removePages` needs nothing (the self-FK's `SET NULL`).
  - **Addresses and rules**: `getWeblogStaticPageURL(Weblog, WeblogPage, boolean)` is the one
    builder for a page that exists (front-door rules first, then each segment encoded on its
    own); the slug overload is for a slug naming no page (`PageReference`'s "not yet").
    `StaticPageCallerSweepTest` fails on a `staticPage(` with a `.slug` argument in a template.
    A rename mints `SLUG_HISTORY` in path form, from `loadedParentId` + `loadedSlug` (post-load
    snapshots) to the saved path; a move alone mints nothing and calls
    `WeblogRedirectManager.recordMove` (re-points rules targeting the old path, removes rules
    sitting on the new one). A renamed parent mints only its own rule.
  - **Children lookups**: `getChildren` (any status, nav order), `getPublishedChildren` (from
    the remembered published list, no query of its own), `hasChildren`.
  - Block `href`s may name a child by its full path, accepted only when it equals `getPath()`.
- **A new page with no slug takes it from its title**
  (`WeblogPage.slugFromTitle`: runs of letters and digits, lower-cased, joined
  by hyphens), in the editor and on an API create alike; the derived slug
  meets the rules a typed one does. An existing page's emptied slug is still
  an error, never a silent rename.
- **Routing**: a published page is served at `/<handle>/<path>` (`/<handle>/<slug>` at the top
  level; see "Page hierarchy"). **Not
  `/<handle>/page/<slug>`**, the CUSTOM-template route (see Templates); the
  admin screens once emitted it. `ReservedSlugs` (shared by
  `WeblogPageManager` at save and `WeblogPageRequest` at parse) is the one
  list of reserved slugs (`entry`/`category`/`tags`/`feed`/…). `savePage`
  (and the API's `PageDtos.requireUsableSlug`) also refuses a locale-shaped
  slug (`LocaleSegment.isLocale`: `xx` or `xx_YY`): the request parser reads a
  leading such segment as a locale before it can be a slug, so the page could
  never be served. Pages saved before this rule are not migrated; `FrontDoor`
  shows the directory if the front door's slug is locale-shaped.
  `WeblogRequestMapper` forwards any unknown single-segment path to the page
  servlet.
- **Site pages**: the hidden `site-space` weblog (`Weblog.SITE_SPACE_HANDLE`,
  V039 `site_space`, one row at most; the hyphen is outside
  `username.allowedChars` so `WeblogCreationRules` can never create the handle)
  holds the site's own pages. They use this same entity, editor and
  Markdown/shortcode pipeline; the page URL strategy puts them at `/<slug>` on
  the site host (the chosen front door at `/`), not `/site-space/<slug>`.
  `getOrCreateSiteSpace` creates it lazily with no permission row; it is left
  out of every weblog listing, the directory and the API. Slugs and blog
  handles share one namespace, compared lower-cased both ways: `savePage`
  refuses a slug equal to a blog handle (`pageEdit.error.slugIsWeblog`) or a
  protected path (`slugIsReservedPath`; a site slug starting `sitemap-` counts, as
  `sitemap-<handle>.xml` and `sitemap-site-pages.xml` are root routes outside
  the protected set), and creating a blog refuses a handle
  held by a site page of any status (`createWeblog.error.handleIsSitePage`).
  Only PUBLISHED pages are served; a draft slug is a 404. Routing:
  `routing.md`, "The site root". Rendering: `themes-and-templates.md`.
  Access: `admin-ui.md`, "Rules that outlived the JSPs".
- **Lazy resolution**: parsing sets only `pageSlug` (no DB access; the
  cache key); `getWeblogPageContent()` resolves it memoized, so a cache hit
  never resolves the page. An unknown or draft slug is a 404, never a
  fall-through to the permalink/default-page branches. `WeblogPageCache` and
  `SiteWideCache` keys carry a `/pageslug/<slug>` segment, so a page and a
  same-named context never collide.
- **Rendering**: a theme may override the page template with one named
  `_page`, via the `StaticThemeTemplate`/`VelocityRendererFactory` fallback.
  `savePage`/`removePage` bump `weblog.lastModified`; no explicit eviction
  (see Templates). The bump also expires the remembered published-page list
  behind `PageModel.getNavPages` (see "Remembered lookups ride the same stamp"
  in `themes-and-templates.md`), so a page change that skipped `savePage`
  would leave the nav stale too.
- **Editor**: `PageEditor.tsx` reuses the entry editor's shape over
  `PagesApi`. `WeblogOwnership.page` is a by-id ownership member beside
  `entry`/`template`/`category` (see Categories), over the global `getPage`.
