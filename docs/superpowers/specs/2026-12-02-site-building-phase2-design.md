# Site building, phase 2: forms, business facts, pitch blocks, starters and the Site screen (design)

Status: design, 2026-12-02. Five stages, each shippable. Phase 1 (the Rich
editor) is `2026-12-02-rich-editor-phase1-design.md`; this spec says where it
depends on it.

## Why

Jake and Maiia will build every site themselves. Over the next year they
expect (Jake, 2026-12-02):

- **Rental landing pages**: "a beach house rental landing page pitching the
  home with links to VRBO or AirBnB".
- **Maiia's photography business**: "pitching and allowing for structured
  contact information to be served appropriate to a small business".
- **A general marketing landing page** capability.

Each rental and each business is its own site on its own domain (Jake: one
site each). So the content model stays as built: one weblog is one site and
describes one place or business.

The 2026-12-02 evaluation found what stands between today's engine and those
sites:

- Six blocks have no form (gallery, map, cta, faq, contact, subscribe); the
  forms that exist take an icon as typed text, show an image as a file name
  and a link as free text.
- The blocks a pitch needs are missing: testimonials, a compact amenities
  list, numbers, packages and prices, a logo row, text beside an image.
- Business facts are thin: no street address, no opening hours, one booking
  link. Nothing in a page can show them, so they get retyped.
- A new page starts empty, and nothing can be copied.
- Setting up a site is spread over four screens that speak of weblogs.

## What exists today

- **Blocks** are shortcodes with one schema file
  (`block-schemas.json`, mirrored in `blockSchemas.ts`), an Insert card, a
  form, shared fixtures and base styles on every theme through the
  fifteen `--pb-*` properties (`docs/dev/admin-ui.md`, "Block forms";
  `themes-and-templates.md`, "Block styling").
- **Business** (`pojos/Business.java`): name, type, website, booking URL,
  telephone, email, logo, `sameAs`, area served, description. Shared between
  weblogs and managed by site administrators. It feeds the footer card and
  the structured data.
- **Weblog place fields**: place type (Lodging), town, region, country,
  latitude, longitude, one `bookingUrl` (which a bare `[cta]` uses).
- **Site settings**: palette, typeface pair, header, density, image corners,
  logo, favicon, front page, privacy page, custom domain, menu rows.
- **Screens**: Pages, the page editor, Menu, Theme, Settings (one long form),
  Businesses (admin).

## What Wikantik offers here

Less than for the editor. Its new-page flow asks the server for a list of
templates, shows the chosen one before anything is created, and fills
`{{title}}` and `{{date}}`: stage 4 follows that shape. Its link completion
asks the server for pages as the author types: the page picker in stage 1 is
the same idea over this weblog's pages.

## Goals

1. Every block is inserted and edited through a form, and no form asks for
   an id, an icon name or a page address as typed text.
2. A business's contact facts and a rental's booking links are entered once
   and shown wherever a page asks for them, identical to what search engines
   are told.
3. A rental, a small business and a marketing page can each be pitched with
   blocks made for it.
4. The first site of a kind starts from a starter; the next one starts from
   a copy of the first.
5. One screen sets up and launches a site.
6. Everything an author can do, an agent can do through the API and MCP
   (standing ruling).

## Non-goals

- Several businesses or rentals on one site (Jake: one site each).
- A starter library edited in the admin ("save as starter").
- Availability calendars, booking, payments or prices pulled from a
  platform. A site links out.
- Reviews imported from Airbnb, VRBO or Google. Testimonials are typed.
- A reader-facing sign-up to create sites.
- Free colours, CSS or layout beyond closed lists (standing anti-goal of the
  sites work).
- The general setup wizard for the whole install (project 3 of
  `2026-10-25-site-pages-front-door-design.md`). The Site screen is per
  site.

## Anti-goals (failure even if it works)

- A fact shown on a page that differs from the structured data for the same
  site.
- Placeholder text from a starter reaching the public or a search index
  without someone choosing to publish it.
- A copied site that still points at the original's domain, inbox,
  newsletter list, analytics site, members or booking links.
- A copied page or site that shows a broken image because it names a file
  the new owner cannot use.
- A block or starter that renders as literal shortcode text, or unstyled, on
  any bundled theme.
- A form that drops what it does not model (the existing edit contract).

## Constraints

- Markdown is the only stored format; content elements stay in content
  (standing rulings). The business profile and the weblog's place fields are
  the existing exception, and stage 2 widens only that.
- A new block needs its schema (JSON and TypeScript mirror), card, labels in
  every bundle, a fixture in `block-forms.json`, a handler, and styles that
  use only the `--pb-*` contract; every `pb-` class emitted is styled and the
  reverse (`BlockClassContractTest`). Block looks go through the design
  project first (`docs/design/site/`).
- A new admin form field joins the API body in the same change
  (`FormBodyParityTest`); field details go in `@Schema` descriptions, not in
  `McpInstructions.TEXT` (3,000 characters).
- Every schema change is a new idempotent migration (next free is V066).
- Rendered pages expire only through `weblog.lastModified`.
- Booking URLs keep today's validation (localhost and intranet refused).
  A telephone number is shown as text, never as a `tel:` link (ruling).
- The API answers 404 for what a caller may not see; by-id lookups go
  through `WeblogOwnership`.
- Old admin URLs keep working: a moved screen leaves a redirect
  (`LegacyAdminRedirects`), and a route's CSS marker changes only with its
  pin.
- If any field added here is read by another repository (the publishing
  agent, jakemon), the same piece of work adds an `SA-<n>` entry to
  `SimpleAgilityDecisionLog`. Additive API fields that no other repository
  reads do not need one.

## Approaches

### Starting content

- **A. Starters bundled in the repo**: files, versioned with releases,
  offered on New page and New site and through the API.
- **B. Duplicate**: copy a page or a whole site you already built.
- **C. A starter library in the admin**: any page saved as a starter. A new
  stored thing with its own screen and API.

**Chosen by Jake: A and B together, not C.** Starters cover the first site
of each kind, Duplicate every one after. Two builders do not need a library.

### Where facts live

- **A. In settings, read by blocks**: entered once, shown by a block, fed to
  the footer card and the structured data from the same values.
- **B. Typed into each block**: simpler, but a phone number lives in several
  places and the structured data can trust none of them.

**Chosen by Jake: A for facts that are also structured data** (contact
details, address, hours, booking links), **and page content for the pitch**
(amenities, testimonials, prices, numbers, logos).

## Decisions made with Jake

1. Builders are Jake and Maiia; the sites are rentals, small businesses and
   marketing pages.
2. One site per rental or business.
3. Starters plus Duplicate; no library.
4. Facts in settings, pitch in content.
5. Forms for the six blocks without one, the form upgrades, and one Site
   screen with a New site step.
6. A weblog's `ADMIN` members edit the business their site uses.
7. Group blogging is on in production, so New site and Duplicate site are
   not blocked by the one-weblog limit. Editors and administrators are
   largely the same people.

## The design

### Order and dependencies

| Stage | What | Needs from phase 1 |
|---|---|---|
| 1 | Forms for every block, and better form fields | nothing |
| 2 | Business facts, booking links and the two blocks that show them | nothing |
| 3 | Pitch blocks | nothing; each block adds its card summary once phase 1 stage 2 exists |
| 4 | Starters, Duplicate page, Duplicate site | stage 3 (starters use its blocks) |
| 5 | The Site screen and New site | stage 4; the look preview reuses phase 1 stage 1's page shell |

Stages 1 to 3 can be built while phase 1 is under way.

### Stage 1: a form for every block, and better fields

**New forms.** Each gets a schema entry and `hasForm`, under the existing
edit contract (unknown attributes, text between children and unknown
children kept byte for byte).

| Block | Fields |
|---|---|
| gallery | `dir` (a picker over this weblog's media folders), `row` (row height), `max` |
| map | `zoom`, `route`, `auto`; children `pin`: label, latitude, longitude |
| cta | label, link, note |
| faq | children: question, answer (Markdown) |
| contact | no fields (the handler reads no attribute): the form says where messages go (Inquiries) |
| subscribe | no fields: the form says so when no newsletter list is set |

A card with no form carries a `noFormReason` (a new field on
`ShortcodeCard`): `image` because the media chooser is its form, `subpages`
because it has nothing to set.

The `faq` grammar is `[q]…[/q][a]…[/a]` pairs, not one child tag; the form
models a pair as one item and writes the pair. If the block model cannot
express that without special cases, the builder may add a paired-child kind
to the schema rather than change the stored syntax.

**Field kinds, for every form.**

- **Icon**: a grid of the icons with their names, filterable by typing;
  the stored value is still the name.
- **Image and file**: a thumbnail (or the type icon), the file name, Change
  and Remove.
- **Link** (`href` fields): one control with two ways in. "A page of this
  site" searches this weblog's pages by title as the author types and stores
  the page's path; "An address" takes what `BlockLinks` keeps today
  (http(s), `mailto:`, `#fragment`). A stored value that names a page shows
  that page's title.
- **Children**: drag to reorder as well as the Move buttons; Duplicate
  beside Remove.
- **Coordinates** (map pins): "Find on map" is out of scope; the fields
  validate range and accept a pasted "lat, lng" pair into either field.

### Stage 2: business facts and the blocks that show them

**Business gains** (migration; admin Businesses screen; API and MCP):

- a postal address: street, postal code, town, region, country code;
- opening hours: up to seven rows of days, opens, closes, plus a "by
  appointment" flag;
- nothing for `sameAs`: it is already one address per line with
  `getSameAsList()`, and stays so.

**Weblog gains an ordered list of booking links**, at most four, each a
platform from a closed list (Airbnb, Vrbo, Booking.com, Direct, Other), an
address, and an optional label. The existing `bookingUrl` column's value
becomes the first link (Direct). The API keeps `bookingUrl` as an alias of
the first link's address, read and write, so no caller breaks; the list is a
new field beside it. A bare `[cta]` uses the first link, then the business's
booking URL, as today. `Business.bookingUrl` is kept.

The alias exactly: reading `bookingUrl` gives the first link's address, or
nothing. Writing it with a list present replaces the first link's address
and keeps its platform and label; with an empty list it creates a Direct
link; writing it empty removes the first link. Saving the list goes through
the weblog settings save, which moves `lastModified`.

**Structured data** is built from the same values: `PostalAddress` and
`openingHoursSpecification` on the business; nothing else changes shape.

**Two blocks.**

- `[contact-details]`: shows the weblog's business facts. One attribute,
  `show`, a list from a closed set (`phone`, `email`, `address`, `hours`,
  `social`; default all that are set). Email is a `mailto:` link; the phone
  is text. With no business, or none of the asked facts set, it renders
  nothing; its form says which facts are missing and links to where they are
  entered.
- `[booking]`: one button per booking link, the first as the primary
  button. Optional `note` (as `[cta]` has). With no links it renders
  nothing, and the form says so.

Both read only their own weblog's data. A change to a business must move
`lastModified` on every weblog that uses it; the builder confirms the
footer card already does this and reuses that path.

**Who edits a business** (Jake, 2026-12-02: "Site admins edit their own
business"): a member with `ADMIN` on a weblog may edit the business that
weblog uses, from the Site screen and through the API with an `ADMIN`-role
token. Creating, deleting and listing all businesses, and choosing among
them for a weblog, stay as they are. A business shared by several weblogs is
editable by an `ADMIN` of any of them; the form says which other sites the
change reaches. The by-id lookup goes through the caller's weblog (404 for a
business none of their weblogs uses).

### Stage 3: pitch blocks

Design project first for each. Names are working names.

| Block | Shape | For |
|---|---|---|
| `[quotes style="grid\|single"]` with `[quote name role image]text[/quote]` | testimonials and guest reviews, typed |
| `[features style="compact"]` | a new choice on the existing block: icon and title in a dense list, no body | amenities |
| `[stats]` with `[stat value label]` | three or four big numbers | "Sleeps 8", "12 years" |
| `[pricing]` with `[plan name price note action href featured]Markdown[/plan]` | packages side by side | photography packages, rates |
| `[logos]` with `[logo image name href]` | a row of small images | clients, press, platforms |
| `[split image side="left\|right"]Markdown[/split]` | text beside an image, mid-page | "About the house" |

And on existing blocks:

- `[section]` gains `id`: a slug-shaped anchor so a menu item or button can
  point at `#rates`. The form refuses a second use of the same id on the
  page.
- `[hero]` gains a second action (`action2`, `href2`), drawn as a quiet
  button.
- The icon list grows with what a rental needs (wifi, parking, pool,
  kitchen, bed, bath, air conditioning, pets, washer, beach, view, and the
  like), through `bin/vendor-block-icons.sh`.

No block here emits structured data. Self-published reviews are not
marked up as `Review`.

### Stage 4: starters and Duplicate

**Starters** are files in the repo: a manifest per starter (id, name and
description keys, kind `page` or `site`) and Markdown bodies.

- Page starters: Rental, Photography business, Marketing landing page, Bio,
  Résumé, Contact.
- Site starters (kits): Rental, Small business, Marketing, Personal. A kit
  lists its pages (title, slug, parent, body), which page is home, the menu,
  and a default look.
- A body may use `{{title}}` and `{{siteName}}`. It names no media id: image
  fields are left empty and say "Choose an image" in their card and form.
- Placeholder text is written to be replaced and is obviously placeholder.

**New page** offers "Start from" with the starters and "Blank"; choosing
one shows its outline (the list of its blocks) before the page exists.
**API and MCP**: a list of starters, and `starter` on page create (in place
of `text`).

**Duplicate page**: a draft copy beside the original, same parent, slug
with a suffix, not in the navigation, never the home page. In the Pages
list and the page editor, and in the API and MCP.

**Duplicate site**: a new handle and name. The caller must pass today's
weblog creation rules (`WeblogCreationRules.mayCreate`, so with group
blogging off a user who already has a weblog is refused, as for any second
weblog) and hold `ADMIN` on the source weblog; over the API it needs an
`ADMIN`-role token. An agent that meets those may do it (parity ruling).
The weblog, its pages, menu and settings are created in one transaction;
media is copied after it, file by file, and a file that fails does not undo
the site. Ids are rewritten through the shortcode walker
(`ShortcodeVisitor`) and the named settings, never by pattern over the text.
A plain Markdown image address that points at the source site's media is
left as it is (it is public and still works) and listed in the result.
Then

- copied: pages with their hierarchy and order, as **drafts**; the menu; the
  look; the place type and place fields; which page is home and which is the
  privacy page (applied when those pages are published, see stage 5);
- copied and re-pointed: every media file a copied page or setting names
  (page text, share images, logo, favicon) is copied into the new weblog and
  the ids in the copied text and settings are rewritten. A file that cannot
  be copied (quota, missing) leaves the field empty and is listed in the
  result;
- not copied: the custom domain, posts, comments, inquiries, members other
  than the caller, the newsletter list, the analytics registration, the
  booking links, the business.

### Stage 5: the Site screen and New site

**One screen per weblog**, "Site", for members with `ADMIN` on the weblog
(what Menu, Theme and Settings need today), with sections:

1. **Launch**: a short checklist with each item's state and a link to fix
   it: pages published, home page chosen, menu set, business facts entered,
   booking links (for a lodging), privacy page, favicon, domain.
   "Publish all pages and set the home page" does the first two in one
   action when the site came from a starter or a copy.
2. **Look**: palette as swatches, typeface pairs as specimens, header styles
   as small diagrams, spacing and image corners as choices, logo and
   favicon; beside them a live preview of the home page that follows the
   unsaved choices. The preview asks the server for the page shell with the
   look named in the request; each value is checked against its closed list.
   It is built on phase 1's page shell and the page preview route, which
   already render a draft to its author outside the page cache, so a draft
   home page previews and nothing cached is touched.
3. **Menu**: the existing Menu editor.
4. **Home and privacy pages**: the two choosers that sit in Settings today.
5. **Business and booking**: the chooser for which business this site
   speaks for (moved from Settings, same permission), that business's facts
   with their form (see stage 2, "Who edits a business"), the place fields
   and the booking links.
6. **Address**: the custom domain.

Settings keeps everything else. The old Menu and Theme addresses redirect
to their sections. The fields move, they are not duplicated: one control per
setting.

**Site wording.** The rule is the theme id `site` and nothing else; a
weblog that changes theme changes wording, which is accepted. The rail needs
to know whether the weblog has posts: if no existing read carries that, the
weblog view gains an additive count field. When a weblog uses the `site` theme the admin says "site"
where it says "weblog" or "blog" for it, and "Pages" is the first group in
the rail. While such a weblog has no posts, the post screens (Entries,
Comments, Categories, the posts trash) collapse into one "Posts" entry that
explains posts and offers "Write the first post"; with one post or more the
rail is as today.

**New site** (callers who may create a weblog): name, handle, a kit.
It is weblog creation with a `kit` field, under the same rules, in the admin, the API and MCP.
It creates the weblog on the `site` theme with the kit's look, pages (all
drafts), menu, and the intended home page, then opens the Site screen on
Launch. Nothing is public until Launch publishes it. The existing Create
weblog screen stays for blogs and links to New site.

## Acceptance criteria

### Stage 1

1. Every card in `SHORTCODE_CARDS` except `image` and `subpages` has
   `hasForm`, and a test fails when a new card ships without one or without
   a reason.
2. For each new form a `block-forms.json` case round-trips: the form writes
   that text, Edit reopens it with every value, the server renders it.
3. An `faq` with text the form does not model between its pairs keeps that
   text byte for byte through an edit.
4. The icon field writes a name from the icon list and can be operated by
   keyboard alone (Vitest).
5. The link field: choosing a page writes that page's path; a stored path
   shows the page's title; an address `BlockLinks` drops is refused with the
   existing hint (Vitest).
6. Children reorder by drag and by button to the same text (Vitest; IT for
   the drag).
7. Inserting a gallery, a map with two pins and an FAQ through the forms,
   never typing a bracket, previews those three blocks (IT).

### Stage 2

0. A weblog `ADMIN` edits the business their weblog uses; the same caller
   gets a 404 for a business none of their weblogs uses; a non-`ADMIN`
   member is refused (`ApiAuthorizationMatrixTest` rows).
1. The migration is idempotent and carries an existing `bookingUrl` into the
   first booking link (test on a seeded row).
2. The API reads and writes the new business fields and the booking list;
   `bookingUrl` reads the first link and a write to it replaces the first
   link only (tests). `FormBodyParityTest` passes with no new exclusion.
3. A booking link to localhost or a private address is refused with a 400 on
   its field (test).
4. For a business with every fact set, the text `[contact-details]` renders
   and the page's JSON-LD carry the same telephone, email, address and hours
   (one test compares them).
5. `[contact-details]` with no business, and `[booking]` with no links,
   render nothing and the page is otherwise intact, on all five themes.
6. Changing a business's telephone changes a page of a weblog using it on
   the next request (render-cache test).
7. No rendered telephone is a link (test).

### Stage 3

1. For each new block and each new attribute: a `block-forms.json` case, a
   rendering on all five themes with no literal shortcode text, and the
   class contract tests pass.
2. `BlockScreensIT` takes each new block at 1280px and 390px on the five
   themes with no sideways scroll.
3. Text contrast for each new block on each palette is at least 4.5:1
   (measured as the existing blocks were, recorded in
   `themes-and-templates.md`).
4. A menu item or button to `#<id>` scrolls to a `[section id]` (IT). A
   second section with the same id is refused by the form (Vitest).
5. Every new icon has its file, its rule and its list entry
   (`BlockStylesThemeContractTest`).

### Stage 4

1. Every starter body passes `validateBlock` for each block in it and
   renders on all five themes with no literal shortcode text (test over the
   starter directory; a new starter is picked up without editing the test).
2. No starter body contains a media id (test).
3. Page create with `starter` gives that body with the placeholders filled;
   `starter` together with `text` is a 400 (tests). MCP offers both.
4. Duplicate page gives a draft, not in the navigation, with a free slug,
   whose text equals the original's (test); duplicating the home page does
   not move the home page.
5. Duplicate site: the copy's pages are all drafts; the tree, order, menu
   and look match; every media id in the copy's text and settings belongs to
   the copy; the copy has no domain, members beyond the caller, newsletter
   list, analytics registration, booking links or business (one test asserts
   each).
6. A copied page whose image could not be copied saves and renders without
   it, and the result names the file (test).
7. A caller who may not create a weblog gets the existing refusal for
   Duplicate site and New site (tests).

### Stage 5

1. Each setting on the Site screen has exactly one control in the admin
   (a test over the form field names of Site and Settings).
2. The old Menu and Theme addresses reach their sections
   (`LegacyAdminRedirects`), at `/` and under a context path.
3. The look preview follows an unsaved palette change without saving, and a
   look value outside its list is a 400 (IT; test).
4. New site with the Rental kit creates a weblog whose pages are all drafts
   and whose public address shows no page of it; after "Publish all pages
   and set the home page" the root serves the kit's home page (IT).
5. Each Launch item reports its state truthfully for a site with it done
   and with it not done (Vitest over each).
6. A `site`-theme weblog with no posts shows the single Posts entry; after
   one post the rail lists Entries, Comments and Categories (Vitest).
7. Maiia's acceptance, as a browser check written into the stage's plan: a
   signed-in non-administrator member of a site reaches Site, changes the
   look, edits the menu and publishes, without visiting Settings.

## Calls I made (Jake to check)

- Booking platforms are a closed list of five; at most four links per site.
- Amenities are a `compact` style of `[features]`, not a new block.
- `[split]` is its own block rather than a second kind of `[hero]`.
- Testimonials carry no structured data.
- The six new block shapes in stage 3 and their attribute names.
- Duplicate site copies pages as drafts and leaves the business and booking
  links behind.
- Kit pages are drafts until Launch publishes them, so a new site shows
  nothing in public first.
- Six page starters and four kits; the Personal kit is the bio and résumé
  pair.
- The Site screen moves the menu, look, home page, privacy page, place,
  booking and domain controls out of Settings and Theme; everything else
  stays.
- The post screens collapse to one entry on a site with no posts.
- No map search for coordinates; pins are typed or pasted.
- After the builder check: New site and Duplicate site follow today's
  creation rules, group-blogging limit included; Duplicate site also needs
  `ADMIN` on the source; the Site screen needs weblog `ADMIN`; the
  `bookingUrl` alias behaves as written in stage 2; media copy is best
  effort after the site is created; the Launch checklist and the look
  preview are admin compositions of existing reads and get no API route of
  their own, every other new capability does.

## Left to the builder

- The storage shape of opening hours and booking links (columns, a small
  table or `jsonb`), within the migration rules.
- Whether `faq` needs a paired-child kind in the schema.
- The starter manifest format and where the files live.
- How Duplicate site copies media within the quota and what it reports.
- How the look preview passes unsaved choices to the page shell.
- The Launch checklist's exact items per place type.
- The look of every new block, form field and the Site screen, through the
  design project.
- The split of each stage into tasks and worktrees, and updating
  `docs/dev/admin-ui.md`, `content-features.md`, `api.md` and
  `docs/api/README.md` as each stage ships.
