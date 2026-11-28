# Sites Phase 3: Page Blocks and Block Forms Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Six block shortcodes (`hero`, `features`, `cards`, `timeline`, `posts`, `section`) that render semantic, sanitizer-clean, styled HTML on every shared theme, plus React forms that insert and edit them without the author typing shortcode syntax.

**Architecture:** Blocks are ordinary `ShortcodeHandler`s. The pipeline is `expand -> MarkdownRenderer -> HTMLSanitizer` (`EntryRenderer.render`), and commonmark ends a type-6 HTML block (any line starting `<div`, `<ul`, `<ol`, `<figure`...) at the first blank line and does not parse Markdown inside it. **Decision: each handler renders its own body to HTML with `MarkdownRenderer.render` (so the body is exactly what the same text renders to outside a block), then returns HTML that commonmark will leave alone**: the outermost element is always a `<div`, every blank line of the rendered HTML (only fenced-code content can have one) is replaced by a line holding `<!---->` (the sanitizer drops comments; browsers ignore them; inside `<pre>` the line still reads blank), and the result is wrapped in `\n\n...\n\n` so it is its own HTML block whatever the author's spacing. Nested blocks work because the body is expanded depth-first before the container renders it: the inner HTML block passes through the container's Markdown pass verbatim. Children (`[feature]`, `[card]`, `[event]`) are NOT registered shortcodes, like `[pin]`/`[q]`: the container parses them out of its already-expanded body. Icons are CSS masks over vendored Lucide SVGs, so author input never becomes SVG. Block styles ship once, in a new macro called by `showContentAssets`, written against a fixed set of `--pb-*` custom properties with fallbacks that each shared theme overrides.

**Tech Stack:** Java 25, commonmark, OWASP sanitizer, Velocity, React 19 + TypeScript strict, CodeMirror 6 (editor.js), Vitest + Testing Library + MSW, Lucide icons (ISC).

**Spec:** `docs/superpowers/specs/2026-11-28-sites-from-pages-design.md` (Phase 3 in full; from Phase 2 only the bullet "Block styling on every theme" and its criterion 4). The `site` theme is not in this plan; it will set the same `--pb-*` properties later.

## Global Constraints

Every task inherits these. Read `CLAUDE.md` (repo root) first.

- **TDD.** Write the failing test, run it, see it fail for the expected reason, then the minimum code. A characterisation test (refactor) passes at once and says so in its javadoc.
- **Never push.** An implementer may commit locally on `master` (or its worktree branch) at the end of its task; the top-level session merges and pushes only when told.
- **Worktrees.** Parallel tasks run in `.claude/worktrees/` with the base pinned and verified (`docs/dev/build-and-ci.md`, "Parallel agents in worktrees": base check plus `comm -12` overlap check) before dispatch. Tasks marked "after Tn" start from a base that contains Tn.
- **Builds.** Heavy builds: `flock /tmp/claude-1000/pressroom-build.lock timeout 2400 mvn -pl app test` (also `mvn verify`, anything that runs the whole suite or the frontend bundle). Single-class `mvn -pl app test -Dtest=X` and single-file vitest (`cd app/frontend && PATH=$PWD/node:$PATH node/node node_modules/vitest/vitest.mjs run <file>`) need no lock. Never run npm by hand.
- **Gates that fail the build:** JaCoCo floors LINE 0.9720 / BRANCH 0.9260 (every new branch needs a test); CPD at 110 tokens (the six handlers share helpers; do not copy-paste render skeletons); PMD 7.29.0 and SpotBugs with find-sec-bugs at zero (suppress at the site with a reason, never widen an exclusion); `javac -Xlint:all` with `failOnWarning`; SLF4J Throwable last argument; i18n ratchets assert against `Set.of()`; vitest floors lines 90 / branches 80 on `src/admin`; eslint `--max-warnings=0`.
- **Hazards.** Velocity is lenient (a deleted Java member a `.vm` reaches prints as literal text); a bare zero-argument macro in a comment is invoked (write "the showBlockStyles macro", never the `#` form); `light-dark()` declarations follow a fallback declaration of the same property (`ContentAssetsRenderingTest.everyLightDarkValueHasAFallbackDeclarationBeforeIt` scans the whole style block); name every `@RequestParam`; React: `Markup` for any bundle markup, `PressroomIT.replaceText` in ITs, do not touch the `pressroomGetEntryText`/`pressroomSetEntryText`/`pressroomUploadImages` seams; vitest times out under heavy load, re-run alone before calling it a bug.
- **Escaping.** Entry titles are stored escaped (emit bare); page titles and every attribute value an author types are raw: emit through `BlockMarkup.esc`. No inline `style=` from a block, no free CSS, no colours from authors.
- **Sanitizer allow-list (read `HTMLSanitizer.POLICY`).** Blocks use only `div span p h2 h3 ul ol li a img picture source figure figcaption` plus `class`. No `section`, `header`, `time`, `svg`, `button`. Do NOT widen the sanitizer.
- **Class and property contract.** Classes use the prefix `pb-`; custom properties use `--pb-`. Block markup (the "documented HTML") is in Task 5-7 and is the contract Task 2's CSS styles; a change to a class name edits both in one commit.
- **Failure convention.** Malformed structure returns `null` (the expander then leaves the shortcode text as written). A missing optional input drops only that part. A handler never throws.
- **Required inputs:** `hero` body non-blank; `section` body non-blank; each child needs `title`; `features`/`cards`/`timeline` need at least one well-formed child. Everything else is optional.
- **Media.** A block image takes a media id of this weblog's public (non-private) images; a private, foreign or unknown id renders the block without the image and reports through `ShortcodeReads` exactly as `ImageShortcode` does.
- **Docs are Task 10 only** (`content-features.md`, `themes-and-templates.md`, `admin-ui.md`, `docs/api/README.md`, `McpInstructions`). Other tasks do not touch those files, so parallel branches never collide on them; put facts for Task 10 in the commit message.
- **Shared files, one owner each:** `ShortcodeExpander.java` and `ShortcodeCard.java` (Task 3), `ApplicationResources.properties` (Task 3 for card labels, Task 9 for form keys), `weblog.vm` (Task 2), `ImageShortcode.java` (Task 4), `shortcodeCards.ts` (Task 8), `EditorSurface.tsx` (Task 9).

## Review Focus

Inputs the spec implies and no acceptance criterion names; each has a pinning test in the owning task.

1. **CRLF and blank-line-heavy bodies** (Windows paste, a fenced block with blank lines inside a block body) must not break the HTML block: the body after the blank line stays inside the block. Task 4: `BlockMarkupTest.crlfBodyAndBlankLinesInsideACodeFenceStayInsideTheBlock`.
2. **Attribute values the grammar cannot carry** (a value holding both `"` and `'`) and **a body that mentions its own closer** (`[/hero]` typed in prose): the form refuses the first with a field error and writes `[[/hero]]` for the second, never a truncated block. Task 8: `blockSerialize.test.ts` `refuses a value with both quote kinds`, `escapes a closer typed in a body`.
3. **Empty site**: `[posts]` on a blog with no posts, or with an unknown category, renders the empty string (no heading, no error). Task 7: `rendersNothingWithoutPostsOrWithAnUnknownCategory`.
4. **Nesting past the expander's depth limit and 100-child containers**: no exception, no stack overflow; beyond depth 10 the inner text stays as written. Task 6: `aHundredCardsRender`; Task 5: `sectionsNestedPastTheDepthLimitLeaveTheInnerTextAsWritten`.
5. **"Edit block" with the cursor outside any block, or inside a block that does not parse (unclosed)**: no dialog crash, text untouched, a visible notice. Task 9: `editBlockOutsideABlockDoesNothingVisibleToTheText`, `anUnclosedBlockIsLeftAloneWithANotice`.

## File Structure

New Java (package `com.wikantik.pressroom.business.shortcodes`, `app/src/main/java/...`): `BlockShortcodes` (the registration seam), `BlockSchemas`, `BlockMarkup`, `BlockChildren`, `BlockLinks`, `BlockIcons`, `PublicMedia`, `ImageMarkup`, `ChildListShortcode`, and six handlers `HeroShortcode`, `FeaturesShortcode`, `CardsShortcode`, `TimelineShortcode`, `PostsShortcode`, `SectionShortcode`.
New resources: `.../shortcodes/block-schemas.json` (single source of truth for field schemas), `.../shortcodes/block-icons.txt` (the icon names), `app/src/main/webapp/images/blocks/icons/*.svg` + `LICENSE` + `app/src/main/webapp/images/blocks/icons.css`, `bin/vendor-block-icons.sh`.
New test resources: `app/src/test/resources/shortcodes/parser-fixtures.json`, `.../block-forms.json`.
New TypeScript (`app/frontend/src/admin/editor/`): `shortcodeParser.ts`, `blockSchemas.ts`, `blockIcons.ts`, `blockModel.ts` (parse a tag into a form model and serialise it), `blockLocate.ts`, `BlockFormDialog.tsx`.
Modified: `ShortcodeExpander.java`, `ShortcodeCard.java`, `ImageShortcode.java`, `weblog.vm`, the four theme stylesheets, `shortcodeCards.ts`, `EditorSurface.tsx`, `ApplicationResources.properties`, `ShortcodeCardTest.java`, `NOTICE.txt`, docs in Task 10.

## Task Map and Parallel Groups

| Wave | Tasks (run in parallel inside a wave) | Must follow |
|---|---|---|
| 1 | T1 TS parser + shared fixtures; T2 block styles, theme contract, icons; T3 Java registry seam, schemas, cards | nothing |
| 2 | T4 Java markup helpers; T8 TS block model + schemas | T4 after T2+T3; T8 after T1+T3 |
| 3 | T5 hero+section; T6 features+cards+timeline; T7 posts; T9 block form dialog + editor integration | T5-T7 after T4; T9 after T8 |
| 4 | T10 docs, MCP pointer, cross-suite and per-theme end-to-end tests | after T5, T6, T7, T9 |

Disjointness: T1 touches only new TS files and `parser-fixtures.json` plus one new Java test; T2 touches `weblog.vm`, theme CSS, `webapp/images/blocks`, `block-icons.txt`, `NOTICE.txt`; T3 touches `ShortcodeExpander`, `ShortcodeCard`, the stubs, schemas JSON, `ApplicationResources.properties`, `ShortcodeCardTest`; T4 touches `ImageShortcode` and new files; T5/T6/T7 each replace only their own stub files and add their own tests; T8 touches new TS files and `shortcodeCards.ts`; T9 touches `EditorSurface.tsx`, new dialog, properties.

---

### Task 1: TypeScript shortcode parser and the shared parser fixtures

**Parallel with:** T2, T3. **Follows:** nothing.

**Files:**
- Create: `app/frontend/src/admin/editor/shortcodeParser.ts`
- Create: `app/src/test/resources/shortcodes/parser-fixtures.json`
- Create: `app/src/test/java/com/wikantik/pressroom/business/shortcodes/ShortcodeParserFixturesTest.java`
- Create: `app/frontend/test/admin/editor/shortcodeParser.test.ts`

**Interfaces:**
- Produces (TS):
  ```ts
  export interface Attr { key: string; value: string; quote: '"' | "'" | ''; }   // key lower-cased, source order
  export interface Tag {
    name: string;              // lower-cased
    from: number; to: number;  // whole tag incl. closer
    openEnd: number;           // end of the opening tag
    bodyFrom: number; bodyTo: number;  // -1 when self-closing / no closer
    selfClosing: boolean;
    attrs: Attr[];
    body: string | null;       // as written
    children: Tag[];           // registered tags nested in the body
  }
  export function parseShortcodes(text: string, names: readonly string[]): Tag[];
  /** Tags in the Java walk order: a nested tag before its container, siblings in text order. */
  export function walkOrder(tags: readonly Tag[]): Tag[];
  /** The chain of tags containing offset, outermost first (empty when none). */
  export function tagsAt(tags: readonly Tag[], offset: number): Tag[];
  ```
- Produces (fixture file): `{ "cases": [ { "name": str, "names": [str], "text": str, "expect": [ { "name": str, "attributes": [[key, value]], "body": str | null } ] } ] }`, `expect` in walk order.
- Consumes: `ShortcodeExpander.walk(ShortcodeContext, String, ShortcodeVisitor)` (exists).

- [ ] **Step 1: Write the fixtures.** One case per behaviour pinned in `ShortcodeExpanderTest`, `ShortcodeExpanderEdgeTest` and `ShortcodeSyntaxTest` (read them): nesting; same-name balanced pairing; the greedy "last closer before the next same-name open" rule; unbalanced opens falling back to self-closing; a `[/name]` look-alike inside a quoted attribute value; `]` and `[` inside quoted values; double-quoted, single-quoted and bare values; keys lower-cased; case-insensitive names; `[[name]]` and `[[/name]]` escapes; `[[name]` with no closing pair; unknown names ignored; self-closing as `[x/]`, `[x a="1" /]`, and no closer at all; a bare value followed by `/]`; nesting deeper than 10 (the depth-11 tag is not visited); an unterminated `[word ...` run of 2,000 characters.
- [ ] **Step 2: Write `ShortcodeParserFixturesTest`** (JUnit `@TestFactory` over the cases): build `new ShortcodeExpander(List.of(<stub handler per name returning null>))`, `walk` the text collecting `(name, attributes entries, body)`, assert equals `expect`. Run it; it must PASS against the unchanged Java parser (characterisation: it freezes the grammar the TS port must match; say so in the javadoc). If a case fails, the fixture is wrong, not the Java.
- [ ] **Step 3: Write `shortcodeParser.test.ts`** with: `matches every shared fixture in walk order` (reads `../src/test/resources/shortcodes/parser-fixtures.json` with `readFileSync`, as `entryExtras.test.tsx` reads Java sources), `reports offsets: from/to/bodyFrom/bodyTo slice back to the source`, `tagsAt returns the outermost-first chain`, `parses 100000 characters of unclosed prose in under 1 second`, `20000 quoted values in under 1 second`. Run: fails (module missing).
- [ ] **Step 4: Implement `shortcodeParser.ts`** as a port of `ShortcodeExpander.expand/render/findMatchingCloser/CloserScan` and `ShortcodeSyntax.OPEN_TAG/parseAttributes`. JavaScript has no possessive quantifiers: scan the attribute section by hand (plain run, then quoted values) rather than translating the regex, so there is no backtracking and no recursion proportional to input length. Keep `MAX_NESTING_DEPTH = 10` identical.
- [ ] **Step 5:** run the vitest file and `ShortcodeParserFixturesTest`: both PASS; run eslint through `npm test`'s lint step via the locked full frontend run once at the end of the task.
- [ ] **Step 6: Commit locally** (`feat(editor): TypeScript shortcode parser, checked against shared fixtures with the Java grammar`).

---

### Task 2: Base block styles, the theme contract and the icon assets (Phase 2 criterion 4)

**Parallel with:** T1, T3. **Follows:** nothing. (Markup class names below are the contract with T5-T7.)

**Files:**
- Modify: `app/src/main/webapp/WEB-INF/velocity/weblog.vm` (new macro `showBlockStyles`; one call from `showContentAssets`, beside `showSiteBarStyles`)
- Modify: `app/src/main/webapp/themes/{journal/journal-custom.css,portfolio/portfolio-custom.css,travel/travel-custom.css,frontpage/frontpage-custom.css}`
- Create: `app/src/main/webapp/images/blocks/icons/*.svg` (about 40), `.../icons/LICENSE`, `app/src/main/webapp/images/blocks/icons.css`
- Create: `app/src/main/resources/com/wikantik/pressroom/business/shortcodes/block-icons.txt`
- Create: `bin/vendor-block-icons.sh`
- Modify: `NOTICE.txt`
- Test: `app/src/test/java/com/wikantik/pressroom/ui/rendering/servlets/BlockStylesThemeContractTest.java`

**The custom-property contract** (stable; the `site` theme sets the same names later). Every property is read as `var(--pb-x, <fallback>)` by the base styles, so a surface that sets none (the preview shell, the shared page fallback, a custom theme) still renders legibly:

| Property | Meaning |
|---|---|
| `--pb-ink`, `--pb-ink-soft` | block text, muted text (dates, places, captions) |
| `--pb-surface`, `--pb-line` | card/feature background, borders and rules |
| `--pb-accent`, `--pb-accent-ink` | button and timeline-dot colour, and the text on it |
| `--pb-radius` | corner radius of cards, images, buttons |
| `--pb-gap` | the spacing unit between and inside blocks |
| `--pb-font-heading` | font stack of block titles |
| `--pb-tone-soft-bg`, `--pb-tone-soft-ink` | `[section tone="soft"]` band |
| `--pb-tone-strong-bg`, `--pb-tone-strong-ink` | `tone="strong"` band |
| `--pb-tone-accent-bg`, `--pb-tone-accent-ink` | `tone="accent"` band |

**Icons.** Chosen set: **Lucide** (ISC; the upstream LICENSE also carries Feather's MIT notice, keep both). Vendoring is by `bin/vendor-block-icons.sh <lucide-static version>`: it fetches `https://registry.npmjs.org/lucide-static/-/lucide-static-<version>.tgz` with curl into a fresh temp directory, extracts, and copies only the `icons/<name>.svg` for each name in `block-icons.txt`, plus the package's `LICENSE` to `images/blocks/icons/LICENSE`, failing if a listed name is missing. The implementer runs it (this plan downloads nothing) and records the pinned version in the script's header and in `NOTICE.txt` (name, ISC and MIT notices, the upstream URL). Served from `/images/blocks/icons/<name>.svg`, a path both `pressroomProtectedUrls` and `appProtectedUrls` reserve, so it is the same-origin static path on the main address and on a custom domain, and CSP `img-src`/`style-src 'self'` already allow it. `icons.css` holds one rule per icon: `.pb-icon-<name> { --pb-icon: url("icons/<name>.svg"); }` plus one shared `.pb-icon` rule (`display:inline-block; width:1.75em; height:1.75em; background-color: currentColor; mask: var(--pb-icon) center/contain no-repeat; -webkit-mask: ...`). The macro emits one `<link rel="stylesheet" href="$url.site/images/blocks/icons.css">`. Target names (replace any absent from the pinned release with the nearest, and keep the list the single truth): `mail phone map-pin globe calendar clock user users briefcase building-2 graduation-cap award trophy star heart lightbulb rocket target compass camera image film music book-open pen-tool code terminal laptop smartphone settings wrench shield-check lock cloud database chart-bar megaphone handshake message-circle link download file-text palette leaf sun plane house`.

- [ ] **Step 1: Write the failing tests** in `BlockStylesThemeContractTest`:
  - `everySharedThemeSetsEveryBlockProperty`: for each theme directory under `webapp/themes`, read its stylesheet, render it through Velocity as the existing stylesheet tests do (see `ThemeColophonRenderingTest`/`JournalThemeRenderingTest` for how a theme CSS is fetched at `/page/<theme>.css`), and assert each of the 15 properties above is declared at least once (frontpage included). Fails now (none declared).
  - `baseStylesReadEveryPropertyWithAFallback`: render a journal page head, extract the block style block, assert every `var(--pb-` has a comma fallback, and every `--pb-` property in the contract table appears.
  - `blockStylesAreScopedToContentAndKeepThemeRulesInCharge`: every block selector sits inside `:where($pressroomContentScope)` (zero added specificity), mirroring `ContentAssetsRenderingTest.theStylesAreScopedToContentAndKeepThemeRulesInCharge`.
  - `noLightDarkWithoutAFallbackInTheBlockStyles`.
  - `iconListMatchesFilesAndStylesheet`: names in `block-icons.txt` == `*.svg` basenames == `.pb-icon-<name>` rules in `icons.css`; each svg is non-empty and contains no `<script`; `LICENSE` exists and mentions "ISC".
  - `everyHeadThatCallsTheContentAssetsLinksTheIconStylesheetOnce`: render each shared theme head (re-use `ContentAssetsRenderingTest`'s call-site helper pattern) and assert exactly one `images/blocks/icons.css` link.
- [ ] **Step 2:** run `mvn -pl app test -Dtest=BlockStylesThemeContractTest`; expect FAIL on each for the reason above.
- [ ] **Step 3: Implement** `showBlockStyles` and call it from `showContentAssets`. Styles for: `.pb-hero` (flex row; `-left`/`-right` order the media; `-behind` positions the media absolutely behind with a legibility tint), `.pb-features` with `.pb-cols-2/3/4` grid (one column under 40rem), `.pb-cards-list` (media left, body right), `.pb-cards-grid`, `.pb-cards-large` (stacked full-width images), `.pb-timeline` (rule plus dot, `pb-event-when` as the margin label), `.pb-posts-list` (thumbnail grid), `.pb-section` and `.pb-tone-soft|strong|accent` (full-bleed band: negative inline margin to the viewport and matching padding, with `overflow-x: clip` on the band's wrapper noted in a comment), `.pb-button`, `.pb-icon` rules in the stylesheet. Responsive images use `max-width:100%; height:auto`. In the Velocity comment above the macro write "the showBlockStyles macro".
- [ ] **Step 4: Set the 15 properties in each theme** from that theme's own tokens (journal `--qj-*`, portfolio `--pf-*`, travel `--tg-*`, frontpage `--fd-*`), on the theme's body class (`body.qj`, `body.pf`, `body.tg`, `body.fd`) so the dark scheme follows the theme's own palette switch. Check text on `--pb-accent` and on each tone meets 4.5:1 in light and dark (record the ratios in the commit message for Task 10's docs).
- [ ] **Step 5: Run `bin/vendor-block-icons.sh`, write `icons.css`, `block-icons.txt`, `NOTICE.txt`.**
- [ ] **Step 6:** run the test class: PASS. Then run `ContentAssetsRenderingTest` and `ThemeCspCoverageTest` (single classes): PASS unchanged.
- [ ] **Step 7: Commit locally** (`feat(themes): base page-block styles on every shared theme, the --pb-* contract, vendored Lucide icons`).

---

### Task 3: Registry seam, field schemas, cards and stubs (Java)

**Parallel with:** T1, T2. **Follows:** nothing. This task lands everything the later block tasks would otherwise collide on.

**Files:**
- Modify: `ShortcodeExpander.java` (`builtIn` only, plus `findMatchingCloser` becomes package-private `static`; no behaviour change)
- Modify: `ShortcodeCard.java`
- Create: `BlockShortcodes.java`, `BlockSchemas.java`, the six stub handlers, `block-schemas.json`
- Modify: `app/src/main/resources/ApplicationResources.properties` (`shortcode.hero.label`, `.features.`, `.cards.`, `.timeline.`, `.posts.`, `.section.`)
- Modify: `ShortcodeCardTest.java` (expected list and order), `BuiltInExpanders.java` if needed
- Test: `BlockSchemasTest.java`

**Interfaces:**
- Produces:
  ```java
  public record BlockSchema(List<Field> fields, Child child) {          // child null unless a container
      public record Field(String name, String kind,                       // "text"|"choice"|"media"|"markdown"|"number"|"icon"|"opaque"
                          boolean required, List<String> choices, String defaultValue,
                          Boolean imagesOnly, Integer min, Integer max) {}
      public record Child(String name, List<Field> fields) {}
  }
  public record ShortcodeCard(String name, String labelKey, String snippet, boolean usesMediaChooser, BlockSchema schema) {
      public ShortcodeCard(String name, String labelKey, String snippet, boolean usesMediaChooser)  // schema null
      public ShortcodeCard withSchema()   // loads BlockSchemas.of(name())
  }
  final class BlockSchemas { static BlockSchema of(String name); static Set<String> names(); }   // reads block-schemas.json
  final class BlockShortcodes { static List<ShortcodeHandler> all(Weblogger weblogger); }
  // stub handlers (replaced by T5-T7; constructors are fixed here):
  new HeroShortcode(Weblogger) new FeaturesShortcode(Weblogger) new CardsShortcode(Weblogger)
  new TimelineShortcode() new PostsShortcode(Weblogger) new SectionShortcode()
  ```
- The six schemas (field order is the serialisation order; `body` is the Markdown body field; `opaque` body is preserved verbatim and not shown in the form). `block-schemas.json` holds exactly:
  - `hero`: `image` media imagesOnly; `side` choice `right|left|behind` default `right`; `action` text; `href` text; `file` media (not imagesOnly); `body` markdown required.
  - `features`: `columns` choice `2|3|4` default `3`; child `feature`: `icon` icon; `image` media imagesOnly; `title` text required; `body` markdown.
  - `cards`: `style` choice `list|grid|large` default `list`; child `card`: `image` media imagesOnly; `title` text required; `href` text; `body` markdown.
  - `timeline`: no attributes; child `event`: `when` text; `title` text required; `place` text; `body` markdown.
  - `posts`: `count` number min 1 max 12 default `3`; `category` text; `title` text.
  - `section`: `tone` choice `soft|strong|accent` default none; `body` opaque.
- Card snippets (free of `<` and `&`), each built with `ShortcodeCard.snippet(name, "shortcode.<name>.label", snippet).withSchema()` so the existing TS drift test still reads them (`snippet(` regex):
  `[hero side="right"]\nA short, friendly introduction.\n[/hero]` | `[features columns="3"]\n[feature icon="star" title="First"]Describe it.[/feature]\n[feature icon="heart" title="Second"]Describe it.[/feature]\n[/features]` | `[cards style="list"]\n[card title="First" href="/about"]Describe it.[/card]\n[card title="Second"]Describe it.[/card]\n[/cards]` | `[timeline]\n[event when="2020 to 2024" title="Role" place="Company"]What you did.[/event]\n[/timeline]` | `[posts count="3" title="Latest articles"]` | `[section tone="soft"]\nBlocks and text go here.\n[/section]`.
- Registration order after the existing eight: `hero, features, cards, timeline, posts, section`.

- [ ] **Step 1: Write failing tests.** `ShortcodeCardTest.everyShippedShortcodeIsOfferedExactlyOnce` expects the fourteen names in that order. `BlockSchemasTest`: `loadsAllSixSchemas`, `containerBlocksDeclareAChildAndTheOthersDoNot`, `everyCardOfASchemaBlockCarriesItsSchema` (cards named in `BlockSchemas.names()` have a non-null schema, the others null), `snippetsParseAgainstTheirSchema` (every attribute a snippet writes is a schema field, and every required field is present), `unknownBlockNameHasNoSchema`. Run: FAIL.
- [ ] **Step 2: Implement** the records, `BlockSchemas` (Jackson, loaded once, immutable), `block-schemas.json`, the six stubs (each `getName()`, `getCard()`, and `render` returning `null` so the text stays as written), `BlockShortcodes.all`, and in `builtIn`: `List<ShortcodeHandler> all = new ArrayList<>(<existing eight>); all.addAll(BlockShortcodes.all(weblogger));`. Add the six label keys. Make `findMatchingCloser` package-private.
- [ ] **Step 3:** run `ShortcodeCardTest`, `BlockSchemasTest`, `ShortcodeExpanderTest`, `ShortcodeExpanderEdgeTest`, `MessageKeyTest`: PASS. The TS drift test (`entryExtras.test.tsx`, "lists the shortcodes the registry registers") now FAILS until Task 8 adds the cards: expected, noted in the commit message. Confirm by running it alone.
- [ ] **Step 4: Commit locally** (`feat(shortcodes): block registration seam, field schemas and Insert cards, stub handlers`).

---

### Task 4: Block markup helpers (Java)

**Parallel with:** T8. **Follows:** T2 (icon list) and T3 (seam, stubs).

**Files:**
- Create: `BlockMarkup.java`, `BlockChildren.java`, `BlockLinks.java`, `BlockIcons.java`, `PublicMedia.java`, `ImageMarkup.java`, `ChildListShortcode.java`
- Modify: `ImageShortcode.java` (delegate to `PublicMedia` and `ImageMarkup`; no output change)
- Test: `BlockMarkupTest`, `BlockChildrenTest`, `BlockLinksTest`, `BlockIconsTest`, `PublicMediaTest`, `ImageMarkupTest`, `ChildListShortcodeTest` (test-only subclass), existing `ImageShortcodeTest` unchanged.
- Create (test support): `BlockAssertions.java` (`assertSurvivesSanitizer(String html)`: `HTMLSanitizer.sanitize(html)` compared with the input after normalising attribute quoting, self-closing slashes and whitespace, and with `<!---->` removed from the input; also asserts no element or attribute was dropped by comparing tag-and-attribute inventories).

**Interfaces:**
- Produces:
  ```java
  final class BlockMarkup {
      static String esc(String value);                         // HTMLSanitizer.htmlEncodeApexesAndTags; null -> ""
      static String body(String body);                         // MarkdownRenderer.render of body with leading blank lines and trailing whitespace removed; null/blank -> ""
      static String tag(String name, String cssClass, String innerHtml);   // <name class="..">inner</name>; the one reviewed injection site
      static String finish(String html);                       // "\n\n" + blank lines -> "<!---->" lines (CR-safe) + "\n\n"
  }
  final class BlockChildren {
      record Child(Map<String, String> attributes, String body) {}      // body null when self-closing; [[card]] / [[/card]] unescaped
      static Optional<List<Child>> parse(String body, String childName); // empty Optional when anything but whitespace sits between children or a child tag never closes
  }
  final class BlockLinks {
      static String resolve(Weblogger weblogger, Weblog weblog, String href); // http(s) via BookingLink.isHttpUrl, mailto:x, or the slug of a PUBLISHED page of weblog -> its static URL; else null
  }
  final class BlockIcons {
      static boolean known(String name); static String span(String name);    // <span class="pb-icon pb-icon-x" aria-hidden="true"></span>; "" when unknown
      static List<String> names();                                           // block-icons.txt
  }
  final class PublicMedia {
      static MediaFileWrapper resolve(Weblogger w, Weblog weblog, String id, boolean imagesOnly, ShortcodeReads reads); // same checks and reporting as ImageShortcode.publicImageOf; null when refused
  }
  final class ImageMarkup {
      static String picture(MediaFileWrapper media, String sizes, String altOrNull);  // <picture>.. the markup ImageShortcode emits inside <figure>; alt chain: given alt, media alt text, filename as words
  }
  abstract class ChildListShortcode implements ShortcodeHandler {
      ChildListShortcode(String name, String childName);
      String wrapperTag() { return "div"; }
      abstract String wrapperClass(Map<String, String> attributes);
      abstract String renderChild(BlockChildren.Child child, Map<String, String> parentAttributes,
                                  ShortcodeContext content, ShortcodeReads reads);   // null when the child is malformed
      // final render(attrs, body, content, reads): children via BlockChildren.parse, null if none or any child null,
      // else BlockMarkup.finish(BlockMarkup.tag(wrapperTag(), wrapperClass(attrs), joinedChildren))
  }
  ```

- [ ] **Step 1: Failing tests** (names and assertions):
  - `BlockMarkupTest.bodyRendersExactlyLikeTheSameTextOutsideTheBlock`: for bodies `[a link](https://example.com), *emphasis*`, `- one\n- two`, `1. a\n2. b`, a table, a `> [!NOTE]` alert: `BlockMarkup.body(x)` equals `MarkdownRenderer.render(x)` trimmed.
  - `...finishMakesTheResultItsOwnHtmlBlock`: run `MarkdownRenderer.render("intro\n[X]\nafter")` where the expander replaces `[X]` with `finish("<div class=\"pb-t\"><p>a</p></div>")`; assert output contains `<div class="pb-t"><p>a</p></div>` untouched and `after` in its own `<p>`.
  - `...crlfBodyAndBlankLinesInsideACodeFenceStayInsideTheBlock` (Review Focus 1): body with `\r\n` and a fenced block with two blank lines, through `expand -> MarkdownRenderer.render -> sanitize`: the paragraph after the blank line is inside the `div`, the `<pre>` keeps its blank lines (count of `\n` in the `<pre>` text unchanged after sanitising), no `<!--` survives the sanitizer.
  - `...nestedBlocksPassThroughTheOuterMarkdownPassVerbatim`: a `finish`ed inner block inside a body that `body()` renders is byte-identical afterwards.
  - `BlockChildrenTest`: `parsesChildrenInOrderWithAttributesAndBodies`, `selfClosingChildHasNullBody`, `proseBetweenChildrenMakesTheListInvalid`, `unclosedChildMakesTheListInvalid`, `aChildBodyKeepsNestedSameNameChildren`, `escapedChildTagsInABodyAreUnescapedNotParsed`, `noChildrenIsAnEmptyListNotAnInvalidOne`.
  - `BlockLinksTest`: `httpsAndMailtoPass`, `javascriptAndDataSchemesAreRefused`, `aPublishedPageSlugBecomesItsUrl`, `aDraftTrashedOrUnknownSlugIsNull`, `blankIsNull`.
  - `BlockIconsTest`: `knownNamesRenderASpan`, `unknownOrBlankRendersNothing`, `aNameWithMarkupCharactersRendersNothing`, `namesMatchBlockIconsTxt`.
  - `PublicMediaTest`: `publicImageOfThisWeblogResolves`, `privateDirectoryIsRefused`, `anotherWeblogsFileIsRefusedAndReportedToReads`, `unknownIdIsNullAndNotAnError`, `aLookupThatThrowsReportsNullToReads`, `nonImageResolvesOnlyWhenImagesOnlyIsFalse`.
  - `ImageMarkupTest.pictureMatchesWhatImageShortcodeEmbeds`; `ImageShortcodeTest` stays green (characterisation).
  - `ChildListShortcodeTest`: `nullWhenThereAreNoChildren`, `nullWhenAnyChildIsMalformed`, `aHundredChildrenRender`, `outputBeginsWithADivAndIsWrappedInBlankLines`.
- [ ] **Step 2:** run them; all FAIL for the missing classes (the `ImageShortcodeTest` run is the baseline and passes).
- [ ] **Step 3: Implement.** `PublicMedia.resolve` is `ImageShortcode.publicImageOf` moved and parameterised; `ImageMarkup.picture` is the `<picture>` construction moved out of `ImageShortcode.render`; `ImageShortcode` calls both. `BlockChildren.parse` scans with `ShortcodeSyntax.OPEN_TAG` and `ShortcodeExpander.findMatchingCloser` (made package-private in T3). One `@SuppressFBWarnings(POTENTIAL_XML_INJECTION)` with its reason on `BlockMarkup.tag` only; handlers build HTML only through `tag`, `esc`, `picture`, `span`, `body`.
- [ ] **Step 4:** run the new test classes plus `ImageShortcodeTest`, `GalleryShortcodeTest`, `ShortcodeExpanderTest`: PASS.
- [ ] **Step 5: Commit locally** (`feat(shortcodes): block markup helpers, shared media resolution, child-list base class`).

---

### Task 5: `[hero]` and `[section]`

**Parallel with:** T6, T7, T9. **Follows:** T4.

**Files:** Replace the stubs `HeroShortcode.java`, `SectionShortcode.java`; Test: `HeroShortcodeTest.java`, `SectionShortcodeTest.java`.

**Documented markup (the contract with T2's CSS):**
- Hero: `<div class="pb-hero pb-hero-{right|left|behind}">` then, only when the image resolved, `<div class="pb-hero-media">{ImageMarkup.picture(media, "(min-width: 48rem) 50vw, 100vw", null)}</div>` (`behind` uses sizes `100vw`), then `<div class="pb-hero-body">{BlockMarkup.body(body)}` and, when the action resolves, `<p class="pb-hero-action"><a class="pb-button" href="{url}">{esc(action)}</a></p>` then `</div></div>`, passed through `BlockMarkup.finish`. `side` outside the list means `right`. Action needs `action` text and a target: `href` resolved by `BlockLinks.resolve`, else `file` resolved by `PublicMedia.resolve(..., imagesOnly=false)` and its permalink; neither resolves, no button. Missing/blank body returns `null`.
- Section: `<div class="pb-section[ pb-tone-{soft|strong|accent}]"><div class="pb-section-inner">{BlockMarkup.body(body)}</div></div>` through `finish`. An unknown tone is plain. Blank body returns `null`.

- [ ] **Step 1: Failing tests** (assertions on exact markup for each):
  - `HeroShortcodeTest`: `rendersDocumentedMarkupWithImageBodyAndAction`, `leftAndBehindSidesChangeTheClassAndSizes`, `anUnknownSideIsRight`, `aMissingOrForeignOrPrivateImageRendersWithoutTheMediaDivAndReportsTheRead`, `actionWithHrefToAPublishedPageSlug`, `actionWithFileLinksTheMediaPermalink` (Phase 4 criterion 4's markup, `[hero action="Download résumé" file=".."]`), `actionWithoutATargetDropsOnlyTheButton`, `aJavascriptHrefDropsTheButton`, `aBlankBodyIsLeftAsWritten` (returns null), `bodyMarkdownRendersLikeOutsideTheBlock` (link, emphasis, list: equals `MarkdownRenderer.render(body)` inside `pb-hero-body`; run through `EntryRenderer.render` end to end), `outputSurvivesTheSanitizer` (via `BlockAssertions`), `anActionLabelWithMarkupIsEscaped`.
  - `SectionShortcodeTest`: `rendersABandWithTone`, `unknownToneIsPlain`, `holdsNestedBlocksAndProse` (a `[hero]` and a paragraph inside a `[section]` both render; the inner block is a single intact HTML block), `sectionsNestedPastTheDepthLimitLeaveTheInnerTextAsWritten` (Review Focus 4), `blankBodyIsLeftAsWritten`, `outputSurvivesTheSanitizer`, `snippetRendersABlock` (the card snippet from T3 expands, with the registry from `BuiltInExpanders.withMocks()`, to markup containing `pb-hero`/`pb-section` and no leftover `[hero`/`[section`).
- [ ] **Step 2:** run both classes: FAIL (stubs return null).
- [ ] **Step 3: Implement** both handlers on the T4 helpers; reads go through the 4-argument `render`.
- [ ] **Step 4:** run both classes plus `ShortcodeExpanderTest`: PASS.
- [ ] **Step 5: Commit locally** (`feat(shortcodes): hero and section blocks`).

---

### Task 6: `[features]`, `[cards]`, `[timeline]`

**Parallel with:** T5, T7, T9. **Follows:** T4.

**Files:** Replace `FeaturesShortcode.java`, `CardsShortcode.java`, `TimelineShortcode.java` (each extends `ChildListShortcode`); Test: `FeaturesShortcodeTest`, `CardsShortcodeTest`, `TimelineShortcodeTest`.

**Documented markup:**
- Features: wrapper `div.pb-features.pb-cols-{2|3|4}` (`columns` outside 2-4 or absent: 3). Child: `<div class="pb-feature">` + `<div class="pb-feature-media">{picture, sizes "(min-width: 48rem) 25vw, 100vw"}</div>` when `image` resolves, else `BlockIcons.span(icon)` when the icon is known (image wins over icon; neither: no media part) + `<h3 class="pb-feature-title">{esc(title)}</h3>` + `<div class="pb-feature-body">{body(child.body)}</div>` + `</div>`.
- Cards: wrapper `div.pb-cards.pb-cards-{list|grid|large}` (unknown or absent: list). Child: `<div class="pb-card">`, media `<div class="pb-card-media">` (the `picture`, wrapped in `<a href>` when `href` resolves; sizes `100vw` for large, `(min-width: 48rem) 33vw, 100vw` for grid, `(min-width: 48rem) 20vw, 40vw` for list), `<div class="pb-card-body"><h3 class="pb-card-title">` (title wrapped in `<a href>` when `href` resolves) `</h3>{body}</div></div>`. A `href` that does not resolve (`BlockLinks.resolve` null) just drops the link.
- Timeline: wrapper `ol.pb-timeline` (`wrapperTag()` is `ol`); child `<li class="pb-event"><div class="pb-event-when">{esc(when)}</div><div class="pb-event-main"><h3 class="pb-event-title">{title}</h3>` + `<p class="pb-event-place">{place}</p>` when present + body + `</div></li>`; `when` absent drops its div.

- [ ] **Step 1: Failing tests**, for each class: `rendersDocumentedMarkup` (exact string for a two-child input), `snippetRendersABlock`, `outputSurvivesTheSanitizer`, `aChildWithoutATitleLeavesTheWholeBlockAsWritten`, `noChildrenLeavesTheBlockAsWritten`, `childBodyMarkdownRendersLikeOutsideTheBlock`, `titlesAndWhenAreEscaped`, `aMissingForeignOrPrivateImageDropsOnlyTheImageAndReportsTheRead` (features, cards), plus: `FeaturesShortcodeTest.columnsClampToTheListedValues`, `...anUnknownIconRendersNoIconAndAnImageWinsOverAnIcon`; `CardsShortcodeTest.eachStyleUsesItsOwnSizes`, `...hrefWrapsImageAndTitle`, `...aHundredCardsRender` (Review Focus 4), `...aCardsBlockInsideASectionRendersOneIntactBlock`; `TimelineShortcodeTest.usesAnOrderedList`, `...eventWithoutWhenDropsOnlyTheDate`.
- [ ] **Step 2:** run the three classes: FAIL.
- [ ] **Step 3: Implement** the three on `ChildListShortcode`; no per-class copy of the render skeleton (CPD).
- [ ] **Step 4:** run them plus `BlockSchemasTest` (snippets still parse): PASS.
- [ ] **Step 5: Commit locally** (`feat(shortcodes): features, cards and timeline blocks`).

---

### Task 7: `[posts]` and the freshness guarantee

**Parallel with:** T5, T6, T9. **Follows:** T4.

**Files:** Replace `PostsShortcode.java`; Test: `PostsShortcodeTest.java` (unit, mocked tier), `PostsShortcodeFreshnessTest.java` (database-backed; model it on `EntryRendererCacheTest` and `ScheduledEntriesTaskTest`).

**Behaviour.** `PostsShortcode(Weblogger)`: the weblog's own PUBLISHED entries, newest first by publication time (always newest first, whatever `entryOrder` says), `count` default 3 clamped to 1..12, optional `category` (category name, via `WeblogEntrySearchCriteria.setCatName`), optional `title` heading. It reads only its own weblog, so no `ShortcodeReads` call except `readFrom(null)` when the query throws (degraded output must not be cached). Zero posts returns `""` (not null). Markup: `<div class="pb-posts">`, `<h2 class="pb-posts-title">{esc(title)}</h2>` when titled, `<ul class="pb-posts-list">`, per entry `<li class="pb-post"><a class="pb-post-link" href="{permalink}">{picture of the featured image when it resolves, sizes "(min-width: 48rem) 25vw, 50vw"}<span class="pb-post-title">{entry title, emitted bare: stored escaped}</span></a><span class="pb-post-date">{date, MEDIUM, weblog locale and time zone}</span></li>`, then `</ul></div>` through `finish`. Permalink and featured image from `WeblogEntryWrapper.wrap(entry, weblogger.getUrlStrategy(), weblogger)`. No post text is read, so a post listing itself cannot recurse.

- [ ] **Step 1: Failing unit tests** in `PostsShortcodeTest`: `rendersDocumentedMarkupForThreePosts`, `countDefaultsToThreeAndClampsToTwelve`, `categoryFiltersByName`, `rendersNothingWithoutPostsOrWithAnUnknownCategory` (Review Focus 3), `aPostWithoutAFeaturedImageDropsOnlyTheThumbnail`, `titleIsEmittedBareBecauseEntryTitlesAreStoredEscaped` (`Tom &amp; Jerry` appears once, never `&amp;amp;`), `aFailedQueryLeavesTheTextAndReportsNullToReads`, `outputSurvivesTheSanitizer`, `snippetRendersABlock`.
- [ ] **Step 2: Failing freshness tests** in `PostsShortcodeFreshnessTest`, each rendering a host page's text through the cached path (`EntryRenderer.cachedTransformedText` for an entry host, with the entry cache enabled as `EntryRendererCacheTest` does) before and after the change, asserting the HTML differs (and, for the unchanged control, is identical): `aPostPublishedDirectlyAppearsInTheNextRender`, `aPostPublishedByTheScheduledTaskAppearsInTheNextRender` (create the post SCHEDULED in the past, run `ScheduledEntriesTask.runTask()`, assert both the weblog's `lastModified` moved and the render changed), `aPostEditedShowsItsNewTitle`, `aPostTrashedLeavesTheList`, `aPostUnpublishedToDraftLeavesTheList`, `aDraftSaveChangesNothing` (control), `renamingOrDeletingTheFilteredCategoryChangesTheList`.
- [ ] **Step 3: Run the freshness tests first.** Code reading says `ScheduledEntriesTask.promote` goes through `saveWeblogEntry`, which calls `saveWeblog` when `entry.isPublished() || wasPublished`, and `trashWeblogEntry` bumps for a published entry, so these should already pass. If `aPostPublishedByTheScheduledTaskAppearsInTheNextRender` or the category test FAILS, stop: the fix (move `lastModified` on that path) is its own commit in this task, before the handler, with its own regression test, because it affects every cached page (spec requirement). Report it.
- [ ] **Step 4: Implement `PostsShortcode`.**
- [ ] **Step 5:** run both classes: PASS.
- [ ] **Step 6: Commit locally** (`feat(shortcodes): posts block`).

---

### Task 8: Block model, serialiser, locator and schema mirror (TypeScript)

**Parallel with:** T4. **Follows:** T1 (parser) and T3 (schemas JSON).

**Files:**
- Create: `blockSchemas.ts`, `blockIcons.ts`, `blockModel.ts`, `blockLocate.ts` (all `app/frontend/src/admin/editor/`)
- Modify: `shortcodeCards.ts` (six block cards with `schema`, a `hasForm` flag)
- Create: `app/src/test/resources/shortcodes/block-forms.json`
- Test: `blockModel.test.ts`, `blockLocate.test.ts`, `blockSchemas.test.ts` in `app/frontend/test/admin/editor/`

**Interfaces:**
- Produces:
  ```ts
  export type FieldKind = 'text' | 'choice' | 'media' | 'markdown' | 'number' | 'icon' | 'opaque';
  export interface FieldSchema { name: string; kind: FieldKind; required?: boolean; choices?: string[]; defaultValue?: string;
                                 imagesOnly?: boolean; min?: number; max?: number; }
  export interface BlockSchema { fields: FieldSchema[]; child?: { name: string; fields: FieldSchema[] }; }
  export const BLOCK_SCHEMAS: Record<string, BlockSchema>;        // mirrors block-schemas.json
  export const BLOCK_ICON_NAMES: readonly string[];               // mirrors block-icons.txt
  export interface BlockModel {
    name: string;
    values: Record<string, string>;                // modelled attributes + 'body' (markdown/opaque), absent = ''
    extras: Array<[key: string, value: string]>;   // unmodelled attributes, original order and values
    items: Array<{ lead: string; model: BlockModel }>;  // container children; lead = text before the child, verbatim
    tail: string;                                  // text after the last child, verbatim
  }
  export function modelFromTag(text: string, tag: Tag, schemaName: string): BlockModel;   // throws BlockParseError when the tag has no closer a container needs
  export function emptyModel(name: string): BlockModel;                                   // defaults filled
  export function serializeBlock(model: BlockModel): string;                              // throws UnserializableValueError(field) for a value holding both quote kinds
  export function validateBlock(model: BlockModel): Record<string, string>;               // field path -> message key; required, number range, choice membership
  export function locateBlock(text: string, offset: number): { tag: Tag; schemaName: string; parent: Tag | null } | null;  // innermost block-or-child with a schema around offset
  ```
- Serialiser contract (spec "Serialising"): attributes in schema order, then `extras` in original order; values double-quoted (single-quoted only when the value contains `"` and no `'`); a modelled value equal to its `defaultValue` and absent in the source stays absent; a body that contains a newline is written `\n{body}\n` between tags on their own lines, a one-line body inline; a container writes its open tag, then each item as `lead + child text`, then `tail`, then the closer on its own line; a `[/name]` typed inside a body is written `[[/name]]`; an `opaque` body is re-emitted exactly as parsed.

- [ ] **Step 1: Write the shared form fixtures** `block-forms.json`: `[ { "block": "hero", "values": {...}, "extras": [], "text": "[hero image=\"m1\" side=\"left\" action=\"Read more\" href=\"/about\"]\nIntro **bold**\n[/hero]" }, ... ]` with at least one entry per block, including a container with two children, a section holding a nested block, an unknown extra attribute, and a one-line child body. Task 10 reads the same file from Java.
- [ ] **Step 2: Failing tests.**
  - `blockSchemas.test.ts`: `mirrors block-schemas.json` (deep-equals the Java resource read with `readFileSync('../src/main/resources/com/wikantik/pressroom/business/shortcodes/block-schemas.json')`), `mirrors block-icons.txt`, `every shortcodeCards entry with a schema names a schema that exists`.
  - `blockModel.test.ts`: `serialises every shared form fixture to its text` and `parses every fixture text back to its values` (AC 5, TS half); `a form-written block parses to the values it was written from` (property: for each fixture, `modelFromTag(serializeBlock(m)) ` deep-equals `m`); `keeps unknown attributes and child content byte for byte` (AC 6: hand-written `[cards style="grid" data-x="a]b" ]` with an unknown `[note]x[/note]` child between cards and prose between children, change one title, assert every other byte of the text is identical, the unknown attribute value is unchanged and sits after the modelled ones); `rewrites only the edited block` (text before and after the tag is untouched); `omits defaults that were absent` ; `single-quoted source values are written double-quoted` ; `refuses a value with both quote kinds` (Review Focus 2); `escapes a closer typed in a body`; `reordering items moves each item with its lead`; `a section body is preserved verbatim, nested block included`; `validateBlock flags a missing title, a count of 0 or 13, a choice outside its list`; `an unclosed container throws BlockParseError`.
  - `blockLocate.test.ts`: `returns the innermost block around the cursor` (cursor in a `[card]` inside `[cards]` inside `[section]` returns the card, `parent` the cards tag), `a cursor in a container's own attributes returns the container`, `a cursor in prose between blocks returns null`, `[image]` inside a `[section]` is skipped (no schema) and the section is returned, `an escaped [[hero]] is not a block`, `a child name outside its container is not a block`.
- [ ] **Step 3:** run the three files: FAIL.
- [ ] **Step 4: Implement.** `blockSchemas.ts`/`blockIcons.ts` are hand mirrors (a build-time JSON import would reach outside `src`; the drift tests above are the guard, as for `SHORTCODE_CARDS`). Add to `SHORTCODE_CARDS` the six cards (`name`, `labelKey: 'shortcode.<name>.label'`, `snippet` identical to Task 3's, `usesMediaChooser: false`, `schema`).
- [ ] **Step 5:** run the three files plus `entryExtras.test.tsx` (the registry drift test, red since Task 3, is green now): PASS.
- [ ] **Step 6: Commit locally** (`feat(editor): block model, serialiser and locator, mirrored schemas`).

---

### Task 9: Block form dialog and editor integration

**Parallel with:** T5, T6, T7. **Follows:** T8.

**Files:**
- Create: `app/frontend/src/admin/editor/BlockFormDialog.tsx`
- Modify: `app/frontend/src/admin/editor/EditorSurface.tsx` (Insert menu routes a schema card to the dialog; an "Edit block" toolbar button; both editors use this surface, so `PageEditor.tsx` and `EntryEditor.tsx` need no change)
- Modify: `ApplicationResources.properties` (form keys, below)
- Test: `app/frontend/test/admin/editor/blockForms.test.tsx`

**Interfaces:**
- Consumes: `BlockModel`, `emptyModel`, `modelFromTag`, `serializeBlock`, `validateBlock`, `locateBlock`, `BLOCK_SCHEMAS`, `MediaChooser` (`imagesOnly`, `onSelect`), the editor's `view` (CodeMirror) for replacing a range.
- Produces: `<BlockFormDialog handle={string} model={BlockModel} onSubmit={(text: string) => void} onCancel={() => void} />`: a modal (portal, like `MediaChooser`) rendering by field kind: text input; select for `choice` (a blank option when there is no default); number input; `icon` as a text input with a datalist of `BLOCK_ICON_NAMES`; `media` as a Choose/Change/Remove control that opens `MediaChooser` (above the dialog) and shows the chosen file's name or id; `markdown` as a plain textarea; `opaque` not shown. A container lists its children by title as a reorderable list (up, down, remove, add, and an Edit button that opens the child's form in a second dialog and writes the result back to the item); the list shows "Untitled" for an empty title. Field errors from `validateBlock` render beside the field and block Save.
- i18n keys (composed at runtime, so listed in a comment in `BlockFormDialog.tsx` for `MessageKeyTest`, as `EditorSurface` does for `editor.mode.*`): `blockForm.title.insert`, `blockForm.title.edit`, `blockForm.save`, `blockForm.cancel` (use `generic.cancel` if present), `blockForm.addChild`, `blockForm.remove`, `blockForm.up`, `blockForm.down`, `blockForm.edit`, `blockForm.untitled`, `blockForm.media.choose`, `blockForm.media.change`, `blockForm.media.remove`, `blockForm.error.required`, `blockForm.error.range`, `blockForm.error.choice`, `blockForm.error.bothQuotes`, `blockForm.notBlock`, `blockForm.unparsable`, `editor.editBlock`, and for every field `block.<block>.<field>` and `block.<block>.<child>.<field>` (labels), `block.<block>.label` is the existing card label key. Add them to `ApplicationResources.properties` only if `MessageKeyTest` accepts a default-bundle-only key (it does for recent keys; check before adding other locales).

- [ ] **Step 1: Failing tests** in `blockForms.test.tsx` (MSW harness: `open`, `cm`, `setDoc`, `click`; the media list handler already exists for the entry editor tests):
  - `choosing a block in the Insert menu opens its form, and saving writes the shortcode at the cursor` (hero: type the body, pick an image through the chooser, Save; the document holds `[hero image="<id>"]\n...\n[/hero]` where the caret was, and the text around it is unchanged).
  - `every block's Insert form produces text the shared fixtures say it should` (drive each of the six forms from its fixture `values`; compare to fixture `text`).
  - `Edit block on a block reopens the form with every value` (AC 5, editor half; one test per block via the fixtures).
  - `Edit block on a card inside cards opens the card's form; Save rewrites only that card's text` and `the cards form lists children by title and reorders them`.
  - `unknown attributes and unmodelled child text survive an edit through the form` (AC 6, editor half).
  - `a required field blocks Save with a message`.
  - `editBlockOutsideABlockDoesNothingVisibleToTheText` (Review Focus 5: button click with the caret in prose shows the `blockForm.notBlock` notice, document identical) and `anUnclosedBlockIsLeftAloneWithANotice` (`blockForm.unparsable`, document identical).
  - `a value holding both quote kinds shows blockForm.error.bothQuotes and does not write`.
  - `Cancel leaves the document untouched and returns focus to the editor`.
  - `the image field offers images only, a file field offers every file` (the chooser's `imagesOnly` prop per schema).
  - `the Insert menu still inserts the non-block snippets and opens the chooser for image`.
- [ ] **Step 2:** run the file: FAIL.
- [ ] **Step 3: Implement.** In `EditorSurface`: a card with a `schema` opens the dialog with `emptyModel(card.name)`; the "Edit block" toolbar button calls `locateBlock(doc, view.state.selection.main.head)`; on a hit it builds `modelFromTag` for that innermost tag (a card opens the card's form, per the spec's edit contract; the container's form is reached with the caret in the container's own attributes), and submit does one `view.dispatch({ changes: { from: tag.from, to: tag.to, insert: text } })`. Insert uses the caret (`editor.current.insert`).
- [ ] **Step 4:** run the file plus `editorSurface.test.tsx`, `entryEditor.test.tsx`, `pageEditor` tests, `entryExtras.test.tsx`, `MessageKeyTest` (Java, single class): PASS. Then run the whole frontend suite once under the lock (`flock /tmp/claude-1000/pressroom-build.lock timeout 2400 mvn -pl app test`) to confirm eslint and the coverage floors: PASS.
- [ ] **Step 5: Commit locally** (`feat(editor): block forms for Insert and Edit block`).

---

### Task 10: Docs, MCP pointer, cross-suite and per-theme tests

**Parallel with:** nothing. **Follows:** T5, T6, T7, T9.

**Files:**
- Modify: `docs/dev/content-features.md` ("Shortcodes": the six blocks, the markup contract, the Markdown decision, children are unregistered), `docs/dev/themes-and-templates.md` ("Content assets": `showBlockStyles`, the `--pb-*` table, per-theme contrast ratios from T2, the icon path and licence, `ThemeCspCoverageTest` note), `docs/dev/admin-ui.md` (block forms, the edit contract, shared fixtures), `docs/api/README.md` (a "Page blocks" reference: every block, attribute, child, default and a worked example), `McpInstructions.java` (shortcode bullet gains a pointer: `[hero]`, `[features]`/`[feature]`, `[cards]`/`[card]`, `[timeline]`/`[event]`, `[posts]`, `[section]`, see the block reference), `docs/dev/entries.md` ("Pages": blocks work in pages and posts).
- Create: `BlockFormFixturesTest.java`, `BlockThemeRenderingTest.java` (package `...ui.rendering.servlets`)
- Test: `McpInstructionsTest` (existing, `length < 3000`).

- [ ] **Step 1: Failing tests.**
  - `BlockFormFixturesTest` (AC 5, Java half; reads `shortcodes/block-forms.json`): `everyFormWrittenTextRendersItsBlock` expands each fixture `text` with the real registry (`ShortcodeExpander.builtIn` over the test tier, a weblog with one public image whose id the fixture's `m1` is substituted for) and asserts the block's root class (`pb-hero`, `pb-features`, `pb-cards`, `pb-timeline`, `pb-posts`, `pb-section`) appears, no `[name` text is left, and each modelled attribute's value shows up where the documented markup puts it.
  - `BlockThemeRenderingTest` (Phase 2 criterion 4 end to end, Phase 3 criterion 1 on every theme): for each of journal, portfolio, travel, frontpage render a page whose text holds all six blocks (nested: a `[section]` holding a `[cards]`); assert the block markup is present and unchanged, the head carries the base block styles once and the icon stylesheet link once, the theme stylesheet declares all 15 properties (reuse T2's helper), no Velocity literal (`$` or `#` reference) leaks, and the page's CSP header/meta is byte-identical to the one the theme emitted before this phase (pinned strings already in `*ThemeRenderingTest`).
  - `McpInstructionsTest` still passes after the edit (`text.length() < 3000`): shorten neighbouring wording if needed rather than raising the limit.
- [ ] **Step 2:** run them: `BlockFormFixturesTest`/`BlockThemeRenderingTest` should PASS if T1-T9 are right (they are acceptance checks across tasks, written first to see them fail only if a task was wrong); the docs/MCP edits have no failing test of their own except `McpInstructionsTest` after the text change. If either new class fails, fix the owning task's code, not the test.
- [ ] **Step 3: Write the docs and the MCP pointer.** The SA rule: nothing here binds another repository (no API shape, port, schema or log name another product reads); say so in the commit message. The controlling session files the field report (`agent-field-report`, workspace `pressroom`).
- [ ] **Step 4: Full verification under the lock:** `flock /tmp/claude-1000/pressroom-build.lock timeout 3000 mvn -pl app verify` (unit suite, JaCoCo floors, PMD, CPD, SpotBugs, frontend suite). Also run once at both context paths where it applies: the blocks add no routes, so `mvn verify -Pit` is run by the controlling session before release (`BrowserHealth`/theme matrix ITs), not here. Expected: BUILD SUCCESS, no floor moved down.
- [ ] **Step 5: Commit locally** (`docs(sites): page blocks reference, block forms, theme contract`).

---

## Acceptance-criteria Map

| Criterion | Named test(s) |
|---|---|
| P3-1 each block renders its documented HTML, sanitizer-clean | `HeroShortcodeTest.rendersDocumentedMarkupWithImageBodyAndAction` + `outputSurvivesTheSanitizer`; the same names in `SectionShortcodeTest`, `FeaturesShortcodeTest`, `CardsShortcodeTest`, `TimelineShortcodeTest`, `PostsShortcodeTest`; `BlockThemeRenderingTest` |
| P3-2 block Markdown equals Markdown outside | `BlockMarkupTest.bodyRendersExactlyLikeTheSameTextOutsideTheBlock`, `HeroShortcodeTest.bodyMarkdownRendersLikeOutsideTheBlock`, `*.childBodyMarkdownRendersLikeOutsideTheBlock` |
| P3-3 malformed leaves text; missing optional image drops only it | `*.aBlankBodyIsLeftAsWritten`, `*.noChildrenLeavesTheBlockAsWritten`, `*.aChildWithoutATitleLeavesTheWholeBlockAsWritten`, `*.aMissingForeignOrPrivateImageDropsOnlyTheImage...` |
| P3-4 `[posts count=3]` and freshness | `PostsShortcodeTest.rendersDocumentedMarkupForThreePosts`, `PostsShortcodeFreshnessTest` (direct, scheduled, edited, trashed, unpublished) |
| P3-5 forms produce text that renders, Edit reopens with every value | `blockModel.test.ts` fixture tests, `blockForms.test.tsx` (insert and edit per block), `BlockFormFixturesTest.everyFormWrittenTextRendersItsBlock` |
| P3-6 unknown attributes and child content preserved byte for byte | `blockModel.test.ts` `keeps unknown attributes and child content byte for byte`, `blockForms.test.tsx` `unknown attributes ... survive an edit through the form` |
| P3-7 every block has an Insert card | `ShortcodeCardTest.everyShippedShortcodeIsOfferedExactlyOnce`, `BlockSchemasTest.everyCardOfASchemaBlockCarriesItsSchema`, `blockSchemas.test.ts`, `entryExtras.test.tsx` registry drift test |
| Shared parser fixtures (spec requirement) | `ShortcodeParserFixturesTest`, `shortcodeParser.test.ts` `matches every shared fixture` |
| P2-4 every block styled on every shared theme | `BlockStylesThemeContractTest.everySharedThemeSetsEveryBlockProperty`, `BlockThemeRenderingTest` |

## Self-Review Notes

- Spec coverage: every Phase 3 rule is owned: Markdown bodies (T4/T5-T7), media id and reads (T4, `PublicMedia`), icons (T2/T4), malformed convention (Global Constraints, T5-T7), `[posts]` freshness and the schedule path (T7, with the conditional fix), sanitizer round-trip (`BlockAssertions` in T4, used by T5-T7), blocks in posts (the expander is shared; `BlockThemeRenderingTest` renders entry and page), forms and the edit contract (T8, T9), shared fixtures (T1, T8, T10), `McpInstructions` pointer and block reference (T10).
- Types match across tasks: `BlockSchema`/`FieldSchema` are the same shape in Java (T3) and TS (T8); the six schemas live in one JSON (T3) and are drift-tested against the TS mirror (T8); class names are fixed once, in T5-T7, and styled in T2.
- Spec questions left open by the spec and settled here: Markdown-in-block approach (Architecture); icon set and vendoring (T2); the `hero` `file=` attribute ships in Phase 3 (the criterion that checks it is Phase 4's, its markup test is in T5); `[section]` nested blocks via depth-first expansion; `tone` values `soft|strong|accent`; children unregistered.
