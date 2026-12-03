# The Rich editor, phase 1: preview, block cards, prose and tables (design)

Status: design, 2026-12-02. Four stages, each shippable on its own. Phase 2
(starters, better block forms, new blocks, one Site screen) has its own spec:
`2026-12-02-site-building-phase2-design.md`.

## Why

The engine can build small sites: pages, nine blocks with forms, a site theme,
menus, hierarchy. The editor is what holds it back. An evaluation on
2026-12-02 (dev server at 0.19.3, and the two live sites) found:

- The write pane of a résumé page is a wall of shortcode text with raw media
  ids. A block has no visible boundary; editing one means placing the caret
  in it and clicking an unlabelled icon; moving one means cutting text.
- The preview cannot show a page as visitors see it. Split mode gives it
  about 400px, so every page shows its phone layout. Preview-only mode shows
  a pane about 260px tall. The preview shell is a reading column, not the
  page layout. A draft page has no full-page preview.
- The Insert menu is a flat list of 16 labels and closes only on an item
  click or its own button.

Jake's direction: the editing experience and the content model are the
foundation for the sites' future, and the blog editor should gain whatever it
shares. Posts and pages already write on one surface (`EditorSurface.tsx`),
so everything here reaches both.

## What exists today

- `app/frontend/src/editor.js` (154 lines): one CodeMirror 6 view, stock
  `markdownLanguage`, a mark decoration over shortcode tags, `[` completion,
  image paste and drop. No JSP mounts it any more; `CodeMirrorField.tsx` is
  its only host.
- `EditorSurface.tsx`: toolbar, the Insert menu (`SHORTCODE_CARDS`), Edit
  block, a three-way mode (write, split, preview) kept in `localStorage`, the
  status line.
- `PreviewPane.tsx`: the server renders the text
  (`POST .../pages/preview`, `.../entries/preview`); the HTML is posted into
  a sandboxed same-origin iframe whose document is the theme's `_preview`
  shell (`PreviewServlet ?shell=true`). Scroll is synced by fraction.
- `shortcodeParser.ts`, `blockLocate.ts`, `blockModel.ts`,
  `BlockFormDialog.tsx`: the expander's grammar in TypeScript (shared
  fixtures with Java), the block around a caret, and forms that rewrite only
  one block's text and keep what they do not model.
- Entries have a full-page draft preview
  (`/pressroom-ui/authoring/preview/{handle}/?previewEntry=<anchor>`). Pages
  have none.

## What Wikantik's editor taught us

The sibling project (`~/source/jspwiki/wikantik-frontend`) has a mature
Markdown editor. We borrow its design and its lessons, and write our own code:
its files are JavaScript on a wrapper library Pressroom does not use, and they
carry wiki constructs. Reading them while building is encouraged.

Design we adopt:

- **One editor, one text.** Rich is decorations over the Markdown in a single
  CodeMirror view. There is no second document model, so Source and Rich can
  never disagree.
- **Two modes, not three.** Rich and Source. The preview is a pane beside
  either, not a mode.
- **A pure spec layer.** A function from editor state to a list of plain
  objects (`{kind: line|mark|hide|widget|block, from, to, ...}`), tested
  without a browser, and a thin mapper to CodeMirror decorations.
- **Inline decorations from a `ViewPlugin` over the visible ranges; block
  decorations from a `StateField`** (CodeMirror does not allow a plugin to
  supply block decorations).
- **The mode flag is a `StateField`** toggled by an effect.
- **Every write goes through the view** as exact `{from, to, insert}` changes
  computed from the current state, in one isolated history step. Nothing
  pushes the whole text back through a React prop while the author types.
- **Invariant tests**: toggling modes, moving the caret to every line start
  and end, and clicking every widget change nothing in the text; an
  incremental block field equals a rebuild from scratch under random edits.
- **Tests against a real CodeMirror view**, not a textarea stub, for anything
  that touches decorations, carets or keys.

Lessons we take as rules:

- Hiding inline marks (`**`, `_`, `` ` ``) under the caret was tried and
  abandoned there: the right arrow stuck, Delete removed the mark, and the
  repairs fought IME input. Marks therefore show while the caret is near
  them (see stage 3).
- No `view.dispatch` during IME composition: it discards input the editor
  has not read yet.
- `view.dispatch` ignores `readOnly`; every writer checks it.
- A partial syntax tree must be read as plain text past its end; tests force
  a full parse so they do not pass or fail on machine speed.
- Table column widths only grow while measuring (a shrinking measure moved a
  column 87px during a scroll).
- Wikantik holds `@codemirror/view` at 6.43.13 because 6.43.15 "misplaces
  ArrowDown on wrapped lines". Pressroom is on 6.43.15 with line wrapping on.
  Stage 2 starts by trying to reproduce that; if it reproduces, pin 6.43.13.

What Wikantik does not have, and we build new: a card for a shortcode block
with edit, move, duplicate and delete; a server-rendered preview at device
widths.

## Goals

1. An author who has never seen a shortcode can build and rearrange a page of
   blocks, and write a post, without reading or typing markup.
2. An author who prefers Markdown loses nothing: Source is the editor of
   today, and what Rich writes is the Markdown they would have typed.
3. The preview shows the page as a visitor's desktop or phone would, before
   it is published.
4. Posts get the same editor.

## Non-goals

- Editing on a phone or tablet (Jake, 2026-12-02: not required now or soon).
  Rich is offered on a fine pointer at 760px or wider; elsewhere the editor
  is Source and the forced fallback is not remembered as the author's choice.
- A drag-and-drop canvas, or free placement of anything.
- Drawing blocks inside the editor in the site's theme. The rule that
  rendered HTML never enters the admin document stays; the true look is the
  preview's.
- Real-time collaboration.
- New blocks, forms for the blocks that have none, starters, the Site screen
  (phase 2).
- A different stored format, or front matter.

## Anti-goals (failure even if it works)

- Opening a page or post and saving it changes its text.
- Switching modes, moving the caret, or clicking a card (not a button on it)
  changes the text.
- An action rewrites text outside the thing it acts on.
- Anything Rich writes that the server reads differently from what the author
  saw (a card for text the expander does not expand, or the reverse).
- Source loses a capability it has today.
- Author text entering the admin document as HTML.

## Constraints

- Markdown is the only stored format; the sanitizer is the only content
  boundary (standing rulings).
- **The text rule** (Jake relaxed strict byte-identity on 2026-12-02,
  "provided it doesn't break any direct plaintext markdown editing"):
  open-then-save is a no-op, and text the author did not touch never changes.
  An action may tidy the one thing it acts on: a saved block form rewrites
  that block (today's contract), a table action may re-pad that table, a
  moved block may normalise the blank lines around its old and new places.
- The shortcode grammar has one definition (Java) and one mirror
  (`shortcodeParser.ts`), held together by shared fixtures. Rich reads blocks
  through that mirror, never through a third grammar.
- The look is settled in the design project first
  (`docs/design/editor/`), then built (standing ruling, quiet-instrument
  direction). This spec fixes behaviour.
- `window.pressroomGetEntryText`, `pressroomSetEntryText` and
  `pressroomUploadImages` stay (production test seams).
- A selector an IT or `Routes` pins is renamed only together with its pin.
- Every new message key goes in every bundle (`MessageKeyTest`).
- The admin Vitest floors (lines 90, branches 80) and the diff-coverage gate
  apply.
- No content capability is added, so there is nothing to add to the API or
  MCP. Stage 1's page preview route is an authoring-UI route, like the entry
  one.
- No other repository is bound by this work; no decision-log entry.

## Approaches

**A. Decorations over the Markdown text, written fresh in TypeScript
(chosen by Jake, 2026-12-02).** One CodeMirror view; Rich draws over the
text. Mode switches change nothing, so plain Markdown editing, agents'
hash-guarded edits and revision diffs keep working. Costs: inline marks
cannot be hidden under the caret, and each rendered construct is its own
piece of work.

**B. A WYSIWYG engine (ProseMirror or Tiptap) that saves Markdown.** The
most word-processor-like feel. It re-serialises the whole page on save, so
hand-written Markdown comes back reflowed; revisions churn, agents' edits
break, every shortcode needs a custom node, and Source becomes a second
editor with a conversion between the two. That breaks the one condition on
the relaxed text rule.

**C. Copy Wikantik's live-preview files and strip the wiki parts.** Fastest
start, but it imports that code's entanglements. Jake: "we don't need to
port problems in from JSPWiki, we're merely informed by it."

Also considered and dropped: a sections list outside the text editor (each
block and prose run in its own form). Simple, but a dead end for posts and
at odds with one text.

## Decisions made with Jake

1. Full Rich, not block cards alone: prose and tables render in place too.
2. Approach A, in four stages: (1) fixes and the real-width preview,
   (2) Rich and Source with block cards, (3) prose in place, (4) tables.
3. The text rule above.
4. Desktop only.
5. The screen and behaviour sketched below ("LGTM", 2026-12-02).

## The design

### The surface, once all four stages have shipped

```
[B] [I] [H2] [list] [link] [image] [+ Insert]     Rich | Source    Preview: Off | Side | Full    Fit | Phone | Desktop
┌─────────────────────────────────────────────┬──────────────────────────────┐
│ ┌ HERO ─────────────── Edit  ↑ ↓ ⧉ 🗑  ⋯ ┐  │                              │
│ │ [thumb] Jake Fear · image left         │  │  the page in its theme, laid │
│ │         button: Download Resume        │  │  out at the pane's width,    │
│ └────────────────────────────────────────┘  │  1:1 (Fit)                   │
│ Core Capabilities          (a real heading) │                              │
│ ┌ FEATURE COLUMNS · 4 items ─ Edit ↑ ↓ ⧉ 🗑 ┐│                              │
│ └────────────────────────────────────────┘  │                              │
└─────────────────────────────────────────────┴──────────────────────────────┘
927 words · 5 min read · Saved
```

Two independent settings, both remembered per browser
(`localStorage`, a new key; the old three-way value maps write to
preview Off, split to Side, preview to Full):

- **Mode**: Rich or Source. Rich is the default for pages and posts from
  stage 2. `Mod-E` toggles. The caret and scroll position survive a toggle.
- **Preview**: Off, Side or Full, and a width, Fit, Phone or Desktop.

### Stage 1: fixes and the real-width preview

No Rich yet; the editor is Source throughout this stage.

**1.1 The surface has a height.** The editor surface fills the viewport
below the title (a minimum of 420px), and the write pane and the preview
pane each scroll inside it. The preview pane is never shorter than the
surface in any preview setting.

**1.2 The preview switch.** The three-way mode control becomes the Preview
control (Off, Side, Full) and the width control (Fit, Phone, Desktop), shown when
the preview is on. In Full the write pane is hidden and the toolbar's
editing tools are disabled.

**1.3 Real widths.** Fit lays the page out at the pane's own width and draws
it at 1:1 (no scaling, no margin, following the pane when it resizes); it is
the default for pages and for posts. Phone and Desktop lay the iframe out at
a fixed width, 390px and 1280px, and scale it with a CSS transform to fit
the pane (never above 1:1; Phone is centred at 1:1 when the pane is wider).
The iframe's own viewport is therefore the pane's (Fit) or the device's, so
the theme's media queries answer as they would there. Fit exists because
Desktop in a half-window pane is drawn at about half size, too small to read.

**1.4 A page-shaped shell.** Today's shell is the theme's reading column,
right for a post and wrong for a page. A page preview asks for a page shell
(`?shell=true&kind=page`): the theme's page layout around an empty article
(on `site`: header and menu, `st-page st-wrap`, the page's `h1`, footer), so
full-width blocks, bands and a hero behind its text lay out as published.
The lookup has the same two rungs as today: a theme's own template
(`_previewPage`), else a shared fallback built on the shared shell with a
wide column. All five bundled themes are checked; `site` ships its own.
The editor posts the title field's current value to the shell in the same
message as the HTML, so the `h1` follows the title as it is typed; the
preview request itself does not change for this. No other page field
(slug, parent, strand, navigation) affects the live preview. Only `site`
must match its published page layout; a plausible wide shell from the shared
fallback is enough for journal, travel, portfolio and frontpage (frontpage
declares no `_preview` today and already takes the shared one). The CSP is the page template's with `frame-ancestors 'self'`, as the
existing shell does it.

**1.5 Nothing in the preview navigates or submits.** A click on a link or
button inside the preview never moves the frame, and forms stay inert
(the shell already leaves out the audience assets).

**1.6 Source positions, in the preview only.** The preview response marks
where rendered pieces came from, so the two panes can find each other:

- each top-level block the expander emits carries the offset of its opening
  tag in the submitted text;
- each top-level Markdown block (heading, paragraph, list, quote, table,
  fence) carries the offset of its start in the submitted text.

The marks are a class, `pr-src-<offset>`, that the server adds as it renders
(the sanitizer keeps `class`), only on the preview routes and only when the
request asks with `sourceMarks`. The published HTML of the same text is byte for byte what it
is today. The test renders the same text through the same body pipeline
twice, with and without the marking, and compares the two fragments with the
marks stripped; it does not compare against a whole published page. How the offsets
survive the expander running before commonmark is the builder's to solve;
the criterion is block-level accuracy, not character-level.

Nested blocks (a card in a section) carry their own marks. Output with no
source of its own (the entries a `[posts]` lists) carries none; a click there
resolves to the nearest marked ancestor.

**Marks age.** Offsets are into the text that was submitted, and the author
keeps typing. Each preview request carries a sequence number and the editor
remembers the document changes made since the text it submitted
(a composed CodeMirror `ChangeSet`); an offset from the preview is mapped
through those changes before it is used. A piece whose source was deleted
maps to the nearest surviving position. A response older than the one shown
is dropped, as today.

**1.7 Click to find, and anchored scroll.** A click in the preview puts the
editor's caret at the start of the nearest marked piece and scrolls it into
view. Scroll sync interpolates between the marked pieces both panes can see
(Wikantik's `scrollSync.js` is the model) and falls back to today's fraction
when a response carries no marks. In Full, a click switches to Side first.

**1.8 A full-page preview for a saved page.** The authoring preview route
learns `?previewPage=<id>`: the saved text of this weblog's page, draft or
published, in the theme's real page template, to a signed-in author of the
weblog. The page is found through `WeblogOwnership.page` (so a foreign or
trashed id is a 404), the response is `noindex` and never cached. The rail's
"Full preview" link shows for every saved page and opens it; a published
page also keeps its public link ("View page"). No token, no share link
(standing ruling: tokened share links never return).

**1.9 The Insert menu.** It closes on Escape, on a click outside it, and
when focus leaves it; arrow keys move within it; Escape returns focus to its
button. Items are grouped under two labels, "Page blocks" (hero, features,
cards, timeline, posts, subpages, section) and "Content" (image, gallery,
video, audio, file, map, cta, faq, contact, subscribe). The grouping is a
field on `ShortcodeCard`.

**1.10 Navigation fields on the page editor and the Pages list.**

- The Pages list drops its "Nav order" column: the row order is the order,
  and the arrows and drag already change it.
- The page editor drops the numeric "Nav order" field for the same reason.
  The API field `navOrder` is unchanged.
- When the weblog has a menu, the page editor replaces "Show in navigation"
  with one line saying the site's menu decides, linking to the Menu screen.
  The builder first confirms in the theme code that a saved menu does
  replace the page-flag nav on every bundled theme; if a theme still reads
  the flag, the checkbox stays for that weblog. "Has a menu" is the existing
  menu query (`useMenu`) returning at least one item; no API field is added.
  The Pages list hides its "Show in navigation" column on the same test.
  While the checkbox is hidden a save sends `showInNav` as it was loaded.

**1.11 The timeline uses the page.** On a wide page the `[timeline]` block's
events fill the site column (the event text keeps a readable measure of
about 46rem) instead of a narrow column with half the page empty. This is a
public rendering change: design project first, then `BlockScreensIT`
retakes.

### Stage 2: Rich and Source, and block cards

**2.1 Where the code lives.** New code is TypeScript under
`app/frontend/src/admin/editor/rich/`. `editor.js` gains an `extensions`
option and exposes what Rich needs; whether it is itself moved to TypeScript
is the builder's call. `EditorHandle` gains `applyChanges(changes)`:
sorted, clamped, refused when read-only, one isolated history step. Every
card, command and form writes through it.

**2.2 The mode.** A `StateField` holds Rich or Source; Source installs no
Rich decoration, filter or key binding, so it is today's editor exactly.
Whether Rich may be offered (fine pointer, 760px or wider) is decided once,
when the editor mounts. A resize while editing never flips the mode.

**2.3 Which text is a card.** The block field reads the document with
`parseShortcodes` and takes each **top-level** tag whose opener starts a
line and whose closer (or the bare tag) ends one, for every name in
`SHORTCODE_CARDS`. That range, whole lines, is replaced by one block widget.
Anything else stays text: a tag in the middle of a paragraph, an escaped
`[[tag]]`, a tag inside a code fence or code span if the expander leaves it
alone (the parser fixtures decide; add cases), and a block that does not
parse. An unparsed opener of a known block gets a warning marker in the
gutter with the existing `blockForm.unparsable` wording.

**2.4 What a card shows.** The block's label, a one-line summary and at
most one thumbnail, built from the parsed tag with `textContent` only:

| Block | Summary |
|---|---|
| hero | first line of the body; image side; the action label |
| features, cards, timeline | the item count and the first few item titles |
| posts | count, category, title |
| file, video, audio, image | the file's name (looked up by id; the id while loading or when unknown), thumbnail for an image or a poster |
| gallery, map, cta, faq, contact, subscribe, subpages | the label and its main attribute |

A media id is never shown when the file's name is known.

**2.5 What a card does.**

- **Edit** opens the block form for a block that has one. For a block with
  none (until phase 2 gives it one) Edit is "Edit as text".
- **Move up, Move down** move the block past the neighbouring top-level
  unit (another card, or one top-level Markdown block such as a paragraph,
  heading or list), keeping one blank line between units.
- **Duplicate** inserts a copy below. **Delete** removes the block.
  Neither asks first: each is one undo step, and a "Deleted · Undo" notice
  shows for a few seconds.
- **Edit as text** (in the card's overflow for every card) shows that
  block's text in place until the caret leaves it.
- Focus returns to the card, or to its neighbour after a delete.

**The card in the text model.** A card is a block replace decoration over
its lines plus an atomic range; the text under it is still the document.

- A selection that spans a card copies and cuts the shortcode text, and
  select-all then Delete removes it, as in Source.
- Find (`Mod-F`): when the current match lies inside a card, that block is
  shown as text while it is the current match.
- "Shown as text" is a set of ranges in a `StateField`, mapped through
  changes. A range leaves the set when the selection leaves it, when the
  match moves on, and on a mode toggle. It is not part of the undo history.
  The invariants of criteria 1 and 3 hold for any such set.

**2.6 Keys.** A card is one atomic position. Arrow keys step onto it and
past it; on it, Enter opens Edit, Alt-Up and Alt-Down move it, Backspace or
Delete removes it (the first press selects it when the caret arrives from
text), and typing a character starts a new paragraph after it. Every button
has an accessible name with the block's label.

**2.7 Sections are bands, not cards.** `[section]` wraps prose and other
blocks, so hiding its body would hide the page. Its opening and closing
lines each become a slim bar ("Section · soft", with Edit for the tone,
Move, Duplicate, Delete acting on the whole section), and the lines between
stay editable, marked with a rule down the side. Blocks inside a section
are cards and move within it.

**2.8 Insert.** One command registry
(`{id, title, group, keywords, run}`) feeds the toolbar, the Insert menu and
a slash menu: typing `/` at the start of a line or after a space opens the
same grouped list as a CodeMirror completion, filtered as the author types.
Insert in Rich puts a block on its own lines at the caret's block boundary,
never inside a paragraph or another block's tag.

**2.9 Preview meets cards.** In Rich, a click on a block in the preview
focuses its card.

**2.10 The CodeMirror version.** First task: try to reproduce Wikantik's
ArrowDown fault on wrapped lines at 6.43.15; pin 6.43.13 if it reproduces,
and record the result either way in `docs/dev/entries.md`. The check is a
browser test in Chrome: in a paragraph that wraps to at least three visual
lines, ArrowDown from each visual line lands on the next one. A pin moves
only `@codemirror/view` (and another `@codemirror/*` package only as far as
its peer range forces). Line wrapping stays on whatever the result.

### Stage 3: prose in place

Rendered when Rich is on, read from the Lezer Markdown tree (stock
commonmark plus GFM; no new dialect):

- **Headings** at their size, the `#` marker hidden.
- **Lists**: a drawn bullet for `-`/`*`, the number kept for ordered lists,
  a real checkbox for task items (toggling it changes one character).
- **Quotes**: a rule down the side, the `>` hidden. **Rules**: a line.
- **Links**: the text, styled; the address hidden. A click on the link text
  (or `Mod-K` on it) opens a small link card with the text, the address and
  "Open"; it writes once, on Save.
- **Images** (`![alt](url)` and `[image id=…]`): a thumbnail with the alt
  text beneath; Edit opens the media chooser or the alt text.
- **Fenced code**: a monospace block with its language as a label; the text
  inside is edited as it is.
- **Raw HTML** and anything not listed stays as its text, tinted.

**Markers.** Line markers (heading, list, quote, task) stay hidden with the
caret on the line; the caret cannot enter them, and Backspace at the start
of the line removes the whole marker. This is Wikantik's "sticky" set and
its key handling is the model.

**Inline marks.** Bold, italic, strikethrough and code are styled. Their
marks are hidden away from the caret and shown while the caret is in or at
the edge of that run. Wikantik recorded this as an untried cheaper idea, so
stage 3 **begins with a spike** on it, judged by: arrow keys cross a run
one visible position at a time; Delete and Backspace at a run's edge never
remove a mark the author cannot see; typing at the end of a run does not
make the text jump; IME input works. If the spike fails any of these, the
fallback is Wikantik's shipped behaviour: marks show on the caret's line.

**Paste.** Rich HTML on the clipboard (a web page, Google Docs, Word) is
converted to Markdown (Turndown, as Wikantik does: normalise, refuse when
the HTML carries no structure, convert). A single address pasted over a
selection makes a link. `Mod-Shift-V` pastes plain text. A paste inside
code is verbatim. Image files keep today's upload path.

The toolbar's commands act the same in both modes.

### Stage 4: tables

A GitHub-style table whose shape is regular becomes a grid in Rich. Its rows
stay real editor lines (so undo and input need nothing new): the pipes and
padding are hidden, each cell is a marked range, and column widths come from
measurement (grow only). Wikantik's `tableGrid.js` and `tableModel.js` are
the model.

- Tab and Shift-Tab move by cell; Enter moves down a row; a `|` typed in a
  cell is escaped; a delete is clipped to the cell.
- Controls beside the table: add and remove a row or column, move a column,
  set a column's alignment. Each is one undo step.
- Typing in a cell changes only that cell's text; it does not re-pad. A
  table action may re-pad that table.
- A table that is not regular (ragged rows, no outer pipes) stays as text.
- The toolbar's Table button inserts a grid.

## Acceptance criteria

Each is a test, or a named browser check where a test cannot see it.

### Stage 1

1. In Preview Full on a 1400x840 window, the preview pane is at least 420px
   tall and at least as tall as the surface (IT).
2. With nothing chosen the width is Fit: the iframe's own `window.innerWidth`
   is the pane's width and its box is as wide as the pane (scale 1). With
   Desktop chosen it is 1280 whatever the pane's width; with Phone it is 390
   (IT).
3. A page whose text is a `[hero side="left"]` with an image previews with
   image and text side by side in Side at Desktop, and stacked at Phone, on
   the `site` theme (IT, computed layout).
4. The page shell on `site` contains the header, the page `h1` and the
   `st-page st-wrap` article; the `h1` follows the title field without a
   reload (IT). Each of the five themes returns a page shell (test).
5. A click on a link in the preview leaves the iframe's location unchanged
   (IT).
6. For every fixture in `block-forms.json` and a prose corpus, the preview
   HTML with the source marks stripped equals the published rendering
   (test).
7. Clicking the third block in a preview of a three-block page puts the
   caret on that block's opening line (IT).
8. `?previewPage=<id>` returns the draft's rendering to an author of the
   weblog, 404 for another weblog's page id, a trashed page and an unknown
   id, and the sign-in redirect to an anonymous caller; the response carries
   `noindex` and `no-store` (tests). It works at `/` and under
   `-Dit.context.path=pressroom`.
9. A saved draft page shows the "Full preview" link (Vitest).
10. The Insert menu closes on Escape and on an outside click, and shows both
    group labels (Vitest).
11. The Pages list has no nav-order column and the page editor no nav-order
    field; a save from the editor leaves `navOrder` unchanged (Vitest).
12. The old stored mode maps to the new settings (Vitest).
13. On `site` at 1280px the timeline's events are wider than half the site
    column (`BlockScreensIT`).

### Stage 2

1. No-op invariant: for every corpus document, turning Rich on and off,
   putting the caret at every line start and end, and clicking every card
   body produce zero document changes (test, real CodeMirror).
2. Source installs none of Rich's extensions (test).
3. The block field after a random sequence of edits equals a rebuild from
   scratch, including under a partial parse (property test).
4. Card ranges are exactly the top-level, whole-line tags of the shared
   parser fixtures; inline, escaped and unparsed cases stay text (test).
5. Each card action changes only its documented range, in one undo step:
   move past a paragraph, past another card, at the first and last position
   (disabled); duplicate; delete then undo restores the text exactly (test).
6. A form save from a card writes what the same save writes today from the
   toolbar (the existing `block-forms.json` cases, through the card).
7. A section's inner lines are editable and its inner blocks are cards
   (test).
8. Keyboard only: reach a card, open its form, move it, delete it, undo
   (IT).
9. Building a page of hero, features and timeline from an empty Rich editor
   through Insert and the forms, never typing a bracket, saves text the
   server renders as those three blocks (IT; extends `BlockFormsIT`).
10. Opening and saving each page of a site fixture leaves `contentHash`
    unchanged (IT). The fixture is written for the repo, in the shapes of
    the two migrated sites (a résumé home with hero, features and a long
    timeline; a portfolio of large cards; child pages of prose); it is not a
    copy of production content.
11. Decoration cost grows no worse than linearly with document length up to
    200 KB (ratio test, not milliseconds).
12. At 700px wide or with a coarse pointer the editor is Source and the
    stored choice is untouched (Vitest).

### Stage 3

1. The no-op invariant holds with every stage 3 construct in the corpus.
2. Each construct's spec list is pinned by a fixture (headings, each list
   kind, task, quote, rule, link, both image forms, fence, raw HTML).
3. The inline-mark spike's four criteria, as tests, for whichever behaviour
   ships.
4. Toggling a task checkbox changes one character.
5. The link card writes only the link's range, once.
6. Pasting a fixture of Google Docs HTML, Word HTML and a web article gives
   the pinned Markdown; pasting inside a fence is verbatim; `Mod-Shift-V`
   is plain.
7. A post written start to finish in Rich with a heading, a list, a link,
   bold text and an image, never typing a mark, saves the expected Markdown
   (IT).

### Stage 4

1. The no-op invariant holds for the table corpus.
2. Typing in a cell changes only that cell's range; a `|` is escaped (test).
3. Each table action yields the pinned text and is one undo step (test).
4. An irregular table stays text (test).
5. Tab order across cells and into the controls, keyboard only (IT).

## Calls I made (Jake to check)

- Rich is the default for posts as well as pages, for everyone, from stage 2.
- Fit width is the preview default for posts too.
- Delete and Duplicate on a card do not ask; Undo is the safety.
- `[section]` is a band with an editable body, not a collapsed card.
- Blocks without a form get a card whose Edit is "Edit as text" until phase
  2 gives them forms.
- "Edit as text" exists on every card, so Rich can still show one block's
  shortcode on request.
- The numeric nav-order field and column go; the checkbox goes when a menu
  exists.
- The page preview shell shows the real header and menu, inert.
- The draft full preview shows the saved text, not unsaved edits (the entry
  preview behaves the same way).
- Turndown is added to the admin bundle for paste (the bundle-size ruling
  covers it: admins only).
- No Lezer extension for shortcodes: the existing TypeScript parser is the
  one mirror of the grammar. Cost is checked by stage 2 criterion 11.
- Drag to reorder cards is left out; the arrows and Alt-Up/Down do it.
- The slash menu ships in stage 2, paste conversion in stage 3.
- After the builder check: the live preview follows the unsaved title and
  nothing else; preview offsets are mapped through later edits; only `site`
  gets a true page-layout shell; Rich availability is decided at mount;
  a find match inside a card shows that block as text; the test corpus is
  written for the repo, not copied from production.

## Left to the builder

- How source offsets survive expansion into the preview HTML (1.6).
- The exact page-shell markup per theme, and whether the shared fallback
  can serve journal, travel, portfolio and frontpage as it stands.
- Whether `editor.js` and its siblings move to TypeScript.
- The decoration internals, as long as the spec layer stays pure and the
  invariants hold.
- The corpus: at least the parser fixtures, `block-forms.json`, the site
  fixture of stage 2 criterion 10 and a handful of post-shaped documents,
  all written for the repo.
- The look of cards, bands, the link card and the table controls, through
  the design project.
- The split of each stage into tasks and worktrees.
- Updating `docs/dev/entries.md` ("Entry editing"), `docs/dev/admin-ui.md`
  and the writing guide as each stage ships.
