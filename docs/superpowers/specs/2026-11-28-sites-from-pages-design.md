# Sites from pages: small websites as a first-class Pressroom feature (design)

Status: roadmap design, 2026-11-28. Phases 1-4 are designed here closely
enough to plan. Phases 5 and 6 are fixed at the decision level and each gets
its own spec before it is built.

## Why

Jake wants to write and customise Markdown pages to build small websites,
in the same editor and with the same pipeline he uses for posts, and to use
images, video and documents in them as first-class content.

The first two sites are replacements for **www.jakefear.com** (résumé and
portfolio) and then **www.maiiavorobiova.com** (photography portfolio, same
scope). Both run on CrafterCMS today (`/static-assets/` paths). Recreating
them in Pressroom puts the personal sites on the platform that already
serves the blogs.

What the two sites hold today (surveyed 2026-11-28):

- **jakefear.com**: Home, Portfolio, Leadership, Books (flat). The home page
  has an intro with a headshot and a "Download Resume (PDF)" link, a four-up
  capabilities grid with icons, a text career timeline of about 12 roles,
  and "Latest Articles" (three thumbnails). Portfolio and Leadership are
  vertical card lists (icon or image, title, blurb, "More" link). Articles
  live at `/articles/YYYY/MM/slug`. There is one PDF, and no video or forms.
- **maiiavorobiova.com**: Home, Portfolio, Style, Entertainment, Technology
  (flat). The home page has a text hero with one large photo, a four-item
  services list, a stack of six featured projects with large thumbnails, and
  a recent-projects row. Portfolio is a stack of eight large captioned
  images. Much of the copy is still template placeholder text. It has no
  video, documents or forms.

## What exists today

- **Pages** are a real content type (`WeblogPage`, `docs/dev/entries.md`,
  "Pages"). They go through the same pipeline as posts (shortcodes, then
  commonmark, then `HTMLSanitizer`) and use the same React editor shape
  (`PageEditor.tsx`, with the media chooser and the Insert menu). They have
  drafts, revisions, trash, SEO fields, search indexing, and full REST and
  MCP coverage (`pages` tool).
- **Site basics:** a page can be a blog's home page (front door, V049).
  Pages have a nav order and a show-in-nav flag. Site-level pages live in
  `site-space`. A blog can have its own domain (`weblog.custom_domain`,
  `routing.md`, "Virtual hosts"), and the path form on the main address 301s
  to that domain.
- **Images** are complete: renditions, WebP, srcset, BlurHash, EXIF, crop,
  focal point, the alt-text chain, `[gallery]` with a lightbox, private
  folders, and localisation of external images.
- **Gaps** this design closes:
  - Platform chrome on every page: the site bar listing every blog, sign-in
    links, follow, and "Pressroom <version>".
  - One layout per theme: `page.vm` renders a title over a prose column.
  - No layout blocks.
  - The nav is fixed: published nav pages plus "Posts" plus categories.
  - Documents are inserted as bare links.
  - Uploaded video and audio cannot be shown: the sanitizer strips
    `<video>`/`<audio>`, there is no Range support, and the default upload
    limits are 2 MB per file and 20 MB per blog.
  - Pages are flat.

## Goals

1. A blog on its own domain renders as a self-contained website, with no
   trace of the platform's other blogs or its sign-in.
2. Each site's look is chosen from settings, so two sites can look quite
   different without anyone writing templates or CSS.
3. Each site controls its own menu.
4. Pages are built from blocks written in Markdown: hero, feature grid, card
   lists, timeline, latest posts and section bands, with prose between them.
5. Maiia can insert and edit blocks through forms, without typing shortcode
   syntax. Jake and agents can write the shortcodes directly.
6. Documents, then video and audio, are first-class media in pages and
   posts.
7. Everything is reachable through the API and MCP (standing ruling: parity
   for every capability).

## Non-goals

- A visual drag-and-drop page builder.
- Server-side video transcoding. Authors upload web-ready files (phase 5).
- Multiple blogs sharing one domain, or one blog answering on two addresses
  with different chrome.
- A built-in importer for CrafterCMS. Content moves by hand or by an agent
  through MCP.
- Dropdown menus, until phase 6.
- Reader sign-in, follow and comments on a site's own domain (see Decisions).
- A site inbox for `[contact]` on site-level pages. It is an existing
  follow-up (`site-pages-front-door` spec) and is not needed here: a
  standalone site is a blog, and `[contact]` already works on blogs.

## Anti-goals (failure even if it technically works)

- Any author input that reaches the page without passing the sanitizer, or
  free CSS or colour values typed by authors (see Approaches).
- Sites the cache can serve with the wrong chrome or another host's
  canonical address.
- A block that renders broken or unstyled on any theme, or a missing image,
  menu target or file that turns into an error page instead of falling back
  to less.
- Block forms that rewrite or drop attributes they do not understand when
  they round-trip an author's hand edit.
- Content structure kept in the database where it belongs in the text
  (standing ruling: "keep content elements in content").

## Constraints

- Markdown is the only stored format. Raw HTML passes into the sanitizer,
  which is the only boundary, with no bypass by author or role (standing
  rulings).
- Generated URLs derive from the weblog, never the request. Rendered pages
  are cached per handle (`routing.md`, "Virtual hosts"). Rendered pages
  expire only when `weblog.lastModified` moves.
- A published entry's expanded HTML is kept in `EntryHtmlCache` until
  `lastModified` moves. A shortcode that reads beyond its own weblog
  reports it through `ShortcodeReads` (`content-features.md`, "Shortcodes").
- Every new shortcode registers a `ShortcodeCard` (the Insert menu).
- Velocity is lenient, and a bare zero-argument macro in a comment is
  invoked (CLAUDE.md hazards).
- Each theme's CSP is in its templates and pinned by rendering tests.
- MCP/API parity: a new admin form field joins the API body in the same
  change (`FormBodyParityTest`).
- Cloudflare's tunnel caps request bodies at 100 MB on the current plan,
  which bounds uploads through the public address (relevant to phase 5).

## Approaches

**A. Block shortcodes plus a site theme with settings (chosen by Jake).**
Blocks are new shortcodes in the page's Markdown. Each site's look comes
from a new site theme whose settings are named choices: palette, typeface
pair, header style, logo, spacing density, footer contact. The editor's
Insert menu opens a form per block that writes the shortcode.

This fits the existing pipeline: shortcodes nest, the sanitizer allows
`class` globally, and Insert cards exist. Nothing new is stored beyond
settings and menu rows, and the API and MCP get blocks for free because
they are text.

**B. Block shortcodes plus a stylesheet each site writes.** This gives the
most freedom of look. But it is a second exception to "no user is trusted
more" (CSS can exfiltrate and redress the page), theme changes would break
sites, and Maiia cannot use it. It is not chosen. It may return later as a
ruling of its own if A's settings prove too narrow.

**Ruled out:**
- **Sections stored as structured database fields:** this conflicts with the
  Markdown-only and content-in-content rulings.
- **Hand-edited Velocity themes per site:** this is the custom-theme feature
  that is off by default, and it sits far from where pages are written.

## Decisions made with Jake

1. The first sites are jakefear.com, then maiiavorobiova.com: flat, small,
   built from a few block types.
2. The two sites may look significantly different, as long as each serves
   its purpose.
3. Basic menu control matters.
4. **Chrome is decided by the address a page is served on:**
   - The main address (blog.wikantik.com) gets the platform chrome.
   - A blog's own domain gets the site's layout.
   - A domain with no layout set gets a plain default that never breaks.
5. Writers are a mix of Jake, Maiia and agents, so blocks need forms.
6. Approach A.

### Decisions after the build (Jake, 2026-11-28)

7. **PDF previews are dropped.** In-process rendering of untrusted PDFs could
   not be bounded. Phase 4 ships without them: a `[file]` card always shows its
   type icon. Phase 4 acceptance criteria 1 (thumbnail part) and 2 are
   withdrawn, and the `_pv` preview code is removed.
8. **Wide is the right default page width** for sites. The cards' 1040px is not
   a target.
9. **`tel:` links are not supported** ("don't need them to be links"). The
   sanitizer stays as is.
10. **Per-site favicons, defaulting to the platform icon.** See "Site favicon"
    below.

### Site favicon (added 2026-11-28)

- A blog may name a favicon: a media id of an image of this blog, kept in a
  new weblog column (next free migration). Validated on save like the logo
  (`WeblogOwnership.publicImage`: foreign, private, missing or non-image ids
  are refused, 400 on the field without revealing existence) and re-checked at
  render.
- Every theme's head uses the blog's favicon when it is usable and the platform
  favicon (`$url.absoluteSite/favicon.svg`) otherwise, so an unset or unusable
  favicon renders exactly today's tag. A raster favicon declares its content
  type; SVG keeps today's type.
- Exposed with the blog's other settings: the settings screen (beside the
  logo, through the MediaChooser, images only), the API body
  (FormBodyParityTest) and MCP. Saving bumps `weblog.lastModified`.
- On a custom domain a usable blog favicon is served from the blog's own
  address, so the platform-piece sweep's favicon allow-list entry applies only
  to the fallback.

## The design

### Phase 1: standalone sites (the address decides the chrome)

**Chrome mode.** Every rendered blog page has a chrome mode:

- `PLATFORM` when the blog has no custom domain. This is today's rendering.
- `SITE` when it has one.

A blog with a custom domain is only ever served on that domain (the path
form 301s there). So the mode is a function of the weblog, and the
per-handle cache stays correct. The rule is documented as "one blog, one
address". A test pins that a custom-domain blog's page requested on the main
address answers the 301 and is never rendered there.

**What `SITE` removes:**
- the site bar (the showSiteBar macro)
- the follow control
- account and sign-in links
- the "more from this site" and other-blogs surfaces that point at other
  blogs on the install
- comment sign-in and the comment form
- the "Pressroom <version>" line of the colophon

**What `SITE` keeps:**
- the blog's name or logo
- its menu
- search within the blog, if the theme has it
- `[subscribe]` and `[contact]`
- analytics
- the copyright line
- a privacy link

**Privacy link (my call):** a blog setting names one of its own pages as its
privacy page. A standalone site runs analytics and may have EU readers
(jakefear.com lists Berlin), so it should show a privacy link. The link is
resolved at render time, in order:
1. the blog's chosen page, when it is published
2. otherwise the install's `site.privacy.page` (the existing
   `PageReference`), as an absolute URL on the main address
3. otherwise no link

The setting is kept when its page is unpublished or trashed (the fallback
covers that time), as the front-door rule does not do. That is deliberate:
a privacy link should come back when its page does.

**Mode follows the weblog everywhere, including previews.** The editor's
preview and the admin's "view" of a custom-domain blog render in `SITE`
mode, whatever host the admin is on. A blog without a custom domain renders
in `PLATFORM` mode, even when it uses the `site` theme. So before launch, a
site is built on the main address and looks like its launched self, apart
from the platform pieces. Setting the custom domain is the launch switch,
and is done after the hostname is routed (see Launch milestones). A dev or
staging host reaches `SITE` mode the same way: give a blog a custom domain
that resolves to it.

**Control-plane pages are unchanged.** `ControlPlaneHostFilter` already 301s
`/pressroom-ui/**` on a custom domain to the main address (login, account,
the remaining JSPs). `SITE` mode adds no links to them.

**The canonical list of platform pieces** is the list below. The builder
starts by inventorying every macro and theme template (all five shared
themes, frontpage included) for anything else that links to other blogs on
the install or to sign-in. Each such piece joins the list, and the phase-1
rendering test asserts its absence.

**Existing themes in `SITE` mode** (journal, portfolio, travel) keep their
own header, nav and footer, minus the platform pieces above. This changes
any blog that already has a custom domain: it loses the site bar. That is
intended, because it is Jake's rule (the address decides the chrome), so the
change is unconditional with no per-blog opt-out. The release notes say so.

**The plain default.** A `SITE` blog that has chosen no site settings
renders with the site theme's defaults (phase 2): a neutral palette, system
typefaces, the blog name as a text wordmark, and its menu.
- Every optional input falls back to nothing: a missing logo, an empty menu,
  a deleted menu target, an unset privacy page.
- It never errors.
- Before phase 2 lands, "default" means the blog's current theme in `SITE`
  mode.

**The menu.** Each blog has an ordered menu of items. Each item has:
- **a label**, with an optional override of the target's own title
- **a target**, which is one of:
  - a page of this blog
  - the posts list (`/posts` when the blog has a front page, else the root)
  - a category of this blog
  - an outside URL (`https:`, `http:` or `mailto:`, validated)

Rules:
- Menu items are stored as rows (`weblog_menu_item`, new migration) with a
  position. This is the one deliberate exception to content-in-content: a
  menu is site chrome, not page content, and the Pages screen already keeps
  nav order in the database.
- An item whose page is trashed, deleted or unpublished, or whose category
  is gone, is skipped at render.
- **Menu unset:** a blog with no menu rows renders today's nav (published
  nav pages in nav order, plus "Posts" and categories). Nothing changes for
  existing blogs until an owner builds a menu.
- **Admin:** a Menu screen in the blog's settings, with add, edit,
  up/down/drag order and remove, following `PagesList.tsx`'s ordering
  pattern. It applies in both chrome modes.
- **API:** `GET` and `PUT /v1/weblogs/{handle}/menu`. `PUT` replaces the
  whole list and reports each item's validation error by index.
- **MCP:** `menu` actions on the `weblogs` tool.
- Saving the menu bumps `weblog.lastModified`.
- One level only. Children come with phase 6.

### Phase 2: the site theme and its settings

**The theme.** A new shared theme, `site` (working name), designed for
standalone sites. It carries:
- a header, with the logo or wordmark plus the menu, in two or three styles:
  inline, centred, or minimal with a menu button
- `page.vm` and `weblog.vm`, the posts list, the entry page and `_page`
- a footer with the business card (the existing `Weblog.business`
  profile), contact links and the colophon

Its look is designed in the design project first, as with the other themes
(standing ruling). It must make both target sites look right: jakefear.com
as a calm professional résumé, and Maiia's as an image-led portfolio.

**Settings.** These are per blog and apply when the blog uses the `site`
theme. Every one is a **named choice from a closed list**: no free colour or
CSS values.
- **palette:** about 6-8 named palettes, light and dark
- **typeface pair:** about 4-6 pairs, bundled (self-hosted, CSP
  `font-src 'self'`)
- **header style**
- **logo:** a media id, an image from this blog
- **density:** comfortable or compact
- **image treatment:** square or rounded corners

Storage and behaviour:
- **Who edits:** the menu, the privacy page and the site settings sit with
  the blog's other settings, under the same weblog permission the settings
  screen and its API already require. Maiia edits hers by holding that
  permission on her blog. No new role is added.
- **Settings are kept when the theme changes.** They are validated on every
  save, and ignored at render by any theme other than `site`. Switching back
  to `site` restores the look.
- Settings are stored in one settings record per blog. Whether that is a
  `jsonb` column or a small table is left to the builder.
- They are exposed in the blog settings screen, the API body and MCP.
- Each value is validated against its list. An unknown value stored before
  a list changed renders as the default.
- Saving bumps `lastModified`.

**Block styling on every theme (my call).** Blocks must never render
unstyled.
- Base block styles ship once, through the content-assets macro (the
  showContentAssets macro), written against CSS custom properties.
- Each theme sets those properties. The `site` theme styles blocks most
  fully, and journal, portfolio, travel and frontpage give them a decent
  baseline.

### Phase 3: page blocks and block forms

New shortcodes, registered in `ShortcodeExpander.builtIn` with
`ShortcodeCard`s. The block set covers both target sites:

| Shortcode | Children | What it renders |
|---|---|---|
| `[hero image= side= action= href=]` body | none | Large intro: image (media id) left, right or behind, Markdown body, optional action button (page slug, URL, or `file=` media id) |
| `[features columns=]` | `[feature icon= image= title=]` body | Grid of 2-4 columns, each with an icon or image, a title and a body |
| `[cards style=]` | `[card image= title= href=]` body | `list` (Portfolio and Leadership), `grid`, or `large` (Maiia's stacked image cards) |
| `[timeline]` | `[event when= title= place=]` body | Vertical timeline (career history) |
| `[posts count= category= title=]` | none | The blog's latest published posts with thumbnails. This is the "live list" from the site-pages spec's project 2, without its blog card |
| `[section tone=]` body | any blocks | A full-width band with a background tone from the palette, giving the page rhythm |

Rules every block follows:

- **The body is Markdown and renders as Markdown.** Shortcodes expand
  before commonmark, and commonmark does not parse Markdown inside an HTML
  block. The builder must make sure a block's body renders the same as the
  same text outside the block: links, emphasis and lists.
- **Images take a media id** of this blog, like `[image id=]`, and go through
  the same responsive-picture and alt-text path. A private or foreign media
  id renders the block without its image, and the read is reported through
  `ShortcodeReads`.
- **Icons** come from a bundled set of about 40 line icons, served as theme
  assets. They are not inline author SVG, and an unknown icon name renders
  no icon. Authors can use `image=` instead.
- **Malformed input** (a missing required child or attribute) leaves the
  shortcode text as written, which is the expander's existing failure
  convention. A missing optional input drops that part only.
- **`[posts]` reads only its own weblog**, so it is cacheable and needs no
  `ShortcodeReads` declaration (the rule covers reads of the entry's own
  weblog). A post that is published, edited, trashed or published on
  schedule must move `lastModified`. Scheduled publishing goes through
  `saveWeblogEntry` (`ScheduledEntriesTask.promote`), the same path as a
  direct publish. The phase-3 test pins that path. If it turns out not to
  move the stamp, fixing it is its own task ahead of `[posts]`, because it
  affects every cached page.
- **Output** is semantic HTML that passes the sanitizer unchanged, with
  classes under one prefix. A sanitizer test round-trips each block's
  output.
- **Blocks work in posts too**, since the expander runs on both.

**Block forms (React editor).**
- `ShortcodeCard` gains an optional field schema: name, kind, required,
  choices, and whether it is a media pick. A block with children declares
  its child's schema as a repeatable list.
- **Insert:** choosing a block in the Insert menu opens a form. Media fields
  open the existing `MediaChooser`, and body fields are plain Markdown text
  areas. Submitting writes the shortcode text at the cursor.
- **Edit block:** with the cursor inside a block, an "Edit block" action
  parses that block (`ShortcodeSyntax`-equivalent rules in TypeScript) and
  reopens the form. Saving rewrites only that block's text.
- **Round trips preserve unknown attributes and child content** the form
  does not model, and leave the text untouched if the block does not parse.
- **The edit contract (my call):**
  - "Edit block" acts on the innermost registered block around the cursor.
    The cursor inside a `[card]` opens that card's form. A container's form
    (`[cards]`) lists its children as a reorderable list of their titles,
    each opening the child's form. `[section]` is a container whose body is
    free text, so its form edits only its attributes.
  - Boundaries come from the same grammar as the Java expander: nesting,
    balanced same-name tags, quoted attributes, and the `[[name]]` escape.
    The Java parser does not change. The TypeScript parser is checked
    against shared fixtures (one JSON file of input and expected parse,
    read by both test suites), so the two cannot drift.
  - Serialising: attributes in the schema's order, followed by unknown ones
    in their original order. Values are double-quoted. A body that spans
    several lines keeps its own lines, with the opening and closing tags on
    their own lines.
- **A field schema looks like this** (illustrative; the builder fixes the
  type):
  `{ name: "image", kind: "media", imagesOnly: true, required: false }`,
  `{ name: "style", kind: "choice", choices: ["list", "grid", "large"] }`,
  `{ name: "body", kind: "markdown" }`, plus a `child` schema of the same
  shape for containers.
- Agents and Jake write shortcodes directly. `McpInstructions` gets a
  pointer to the block reference, within its 3,000-character budget. Details
  go in the public `docs/api/README.md` block reference.

### Phase 4: documents

- **`[file id= title=]`** renders a download card: an icon by type (PDF,
  document, spreadsheet, slides, archive, other), the title (`title=`, else
  the media file's name as words), a type label and the size. It links to
  the media URL. Serving rules are unchanged: PDF opens inline, other types
  download as an attachment under the sandbox CSP (`MediaResponseHeaders`).
- **PDF preview:** a PDF gets a first-page thumbnail at upload, shown on the
  card. Rendering an untrusted PDF is bounded the way images are:
  - limits on file size and page dimensions
  - only the first page
  - a time limit
  - on any failure, the type icon and a WARN

  This adds a PDF library (Apache PDFBox is the expected choice). It must
  pass every gate as the rest of the code does (SpotBugs and find-sec-bugs
  findings get fixes, not exclusions). The backfill on the Maintenance page
  covers existing PDFs.

  **Limits (my call):**
  - Render in-process, but **after the upload commits**, on one bounded
    background worker, so an upload never waits on a render.
  - PDFBox uses temp-file-only memory.
  - Only page 1 is rendered, refused when its declared size would exceed
    the 64-megapixel bound `ImageDecoding` uses, at most 1600 px wide.
  - Files over 50 MB get no preview.
  - A render that has not finished within 20 seconds is abandoned and
    logged. The worker can be lost to a truly stuck render until restart,
    which is acceptable on this install's scale, and the WARN says so.
- **The editor:** the media chooser inserts `[file id=".."]` for any file
  that is not an image, instead of a bare `[name](url)` link.
  `[hero action=… file=]` also points a button at a file, which covers
  "Download Resume (PDF)".
- **Upload limits (my call):** the defaults in `runtimeConfigDefs.xml` rise
  to 25 MB per file and 1 GB per blog, and a test pins them. An install that
  never set its own values, production included, gets the new limits on
  upgrade. That is intended: 2 MB refuses an ordinary résumé PDF. An install
  that set values keeps them. The release notes say so.
- **MCP:** `media import` accepts any allowed type from a public URL, not
  only images. Uploads stay REST-only.

### Phase 5: video and audio (own spec before building)

Decided at this level:
- **Shortcodes:**
  - `[video id= poster= captions=]` for uploaded MP4 (H.264/AAC) and WebM.
  - `[audio id=]` for MP3, M4A and OGG.
  - `[video url=]` stays as it is for YouTube and Vimeo.
- **No transcoding:** the poster is an author-chosen image, and captions are
  an uploaded `.vtt` file served inline as `text/vtt`.
- **Sanitizer:** allows `video`, `audio`, `source` and `track`, with a narrow
  attribute set (`controls`, `preload="metadata"`, `playsinline`, `poster`,
  `src` and `type` on `source`, `kind`/`srclang`/`label` on `track`), so
  hand-written HTML is held to the same shape.
- **Serving:** `MediaResourceServlet` answers single HTTP Range requests
  (206, `Accept-Ranges`, `If-Range`), which seeking and Safari playback
  require.
- **CSP:** every theme template gains `media-src 'self'`, pinned by the
  rendering tests.
- **Limits:** large uploads must fit under the 100 MB tunnel cap or be made
  from the LAN. The spec decides the video file limit and whether to
  document the LAN path. Backup size growth is called out in the operator
  docs.

### Phase 6: page hierarchy (own spec before building)

Decided at this level:
- **A page may have a parent page**, which gives nested addresses
  (`/services/photography`), one level of menu children (dropdowns),
  breadcrumbs, and BreadcrumbList JSON-LD.
- **The spec must resolve the clash with the page-reference form**
  `handle/slug`. The site-pages spec uses `page="travel/start-here"` to mean
  blog `travel`, page `start-here`, and the same parse also reaches
  `ReservedSlugs`, locale-shaped segments and the namespace that site-page
  slugs share with blog handles.
- **Strands stay as they are:** a strand is ordered parts, while hierarchy is
  addresses and the menu.

## Launch milestones (not code)

- **maiiavorobiova.com** can launch after phases 1-3. The portfolio uses
  `[cards style=large]` or `[gallery]`.
- **jakefear.com** can launch after phases 1-4.
- **Per site:**
  - add the hostname in Cloudflare's dashboard-managed tunnel routes
  - set the blog's custom domain
  - move the content (an agent through MCP is fine)
  - add 301 rules from the old `/articles/YYYY/MM/slug` addresses
  - check the sitemap and analytics registration
  - retire the CrafterCMS site
- **Records:** update `WebPropertiesHub` (publishing paths), and add an
  `SA-<n>` entry when the personal sites move off CrafterCMS, since that
  changes the web-properties topology other repositories read.

## Acceptance criteria

### Phase 1

1. A blog with a custom domain renders, for every page type (front door,
   page, posts list, entry, category, search), with no site bar, no
   account or sign-in links, no follow control, no comment form, and no
   "Pressroom" version in the colophon. The same pages of a blog without a
   custom domain still render all of them.
2. A custom-domain blog's page requested on the main address answers 301 to
   the domain, and its bytes are never rendered or cached there.
3. A `SITE` page's privacy link is the blog's chosen page when it is
   published, otherwise the install's `site.privacy.page`, otherwise absent.
   Trashing the chosen page and restoring and republishing it brings its
   link back without touching the setting.
9. The editor's preview of a custom-domain blog's page renders in `SITE`
   mode on the main address. A blog without a custom domain previews and
   renders in `PLATFORM` mode, whatever its theme.
4. With no menu rows, a blog's nav is identical to today's (rendering test
   against the current output). With menu rows, the nav shows exactly those
   items in order, with their labels. An item whose page is trashed, a draft
   or deleted, or whose category was removed, is absent, and the page
   renders.
5. An outside-URL item that is not `http(s):` or `mailto:` is refused by the
   API (400 on that item's index) and by the screen.
6. Saving the menu changes the next render of a cached page (that is, it
   moves `lastModified`).
7. `GET`/`PUT /v1/weblogs/{handle}/menu` and the MCP actions round-trip a
   menu. Another blog's menu is a 404.
8. A blog with a custom domain and no site settings renders without error
   when it has no logo, no menu, no pages and no posts.

### Phase 2

1. Each setting accepts only its listed values (400 otherwise). A stored
   unknown value renders as that setting's default.
2. The `site` theme renders every page type in each header style and with
   every palette, with no Velocity literal leaking (a `$` or `#` reference
   left in the output fails the test).
3. A logo media id from another blog, a private one or a deleted one renders
   the text wordmark.
4. Every block renders with styles on every shared theme: a rendering test
   asserts each theme sets the block custom properties.
5. Settings appear in the API body (`FormBodyParityTest`) and MCP.

### Phase 3

1. Each block renders its documented HTML for a valid input, and that output
   passes the sanitizer unchanged.
2. A block body containing Markdown (a link, emphasis, a list) renders that
   Markdown, and the result equals the same text rendered outside a block.
3. A block with a malformed structure renders its source text unchanged. A
   block with a missing optional image renders without it.
4. `[posts count=3]` shows the three newest published posts. A post
   published (directly or by schedule), edited or trashed changes the next
   render.
5. Inserting each block through its form produces shortcode text that
   renders the same block. "Edit block" on that text reopens the form with
   every value.
6. Editing a hand-written block through its form keeps attributes and child
   content the form does not model, byte for byte.
7. Every block has an Insert card (existing test that every handler has a
   card).

### Phase 4

1. `[file id=]` for a PDF renders a card with a first-page thumbnail, the
   type label "PDF", the size and the title. For a non-PDF it renders the
   type icon. For a private or foreign id it renders nothing, as `[image]`
   does.
2. A PDF that is malformed, encrypted, oversized or slow to render stores
   and serves normally and shows the type icon, with a WARN naming the file.
3. The media chooser inserts `[file id=".."]` for a file that is not an
   image.
4. `[hero action="Download résumé" file=".."]` renders a button linking to
   the file.
5. MCP `media import` of a PDF by URL stores it, and its id works in
   `[file]`.

## Calls I made (Jake to check)

- The privacy-page setting, with fallback to the install's privacy page.
- Reader sign-in, follow and comments are off in `SITE` mode, and can become
  per-site settings later.
- Menu items are stored as rows, as a stated exception to content-in-content.
- With no menu set, the nav is today's nav.
- The menu has one level until phase 6.
- Settings are closed lists only (no free colours), and typefaces are
  bundled.
- Base block styles ship on every theme, not only on `site`.
- `[section]` bands, and the `large` card style for Maiia's portfolio.
- PDF first-page previews, with a PDF library added and bounded like image
  decoding.
- Upload default limits rise to 25 MB per file and 1 GB per blog.
- MCP `media import` widens to documents. Uploads stay REST-only.
- Content moves by agent through MCP, with no CrafterCMS importer.
- Existing custom-domain blogs lose the site bar (release note), with no
  opt-out, following Jake's rule.
- Previews follow the weblog's mode. A site is built on the main address,
  and setting the custom domain is the launch switch.
- The privacy setting is kept through an unpublish, with fallback to
  `site.privacy.page`, then no link.
- Menu and site settings use the existing weblog-settings permission.
  Settings are kept, but ignored, on other themes.
- The block edit contract: the innermost block, container forms listing
  children, shared parser fixtures.
- PDF render limits: after commit on one worker, page 1 only, 1600 px,
  64 MP, 50 MB, 20 s.
- Upload defaults rise for any install that never set them, production
  included.

## Left to the builder

- The settings storage shape (`jsonb` column or table) and the exact palette
  and typeface lists, after the design project settles the look.
- How a block body renders as Markdown inside the expander (for example,
  rendering the body through `MarkdownRenderer` in the handler, or
  protecting it from commonmark's HTML-block rule).
- The icon set's source and licence, provided it is permissive and
  self-hosted.
- The TypeScript shortcode parser's structure, as long as it matches
  `ShortcodeSyntax` on every case in the Java tests (share fixtures).
- How the Menu screen sits inside the blog settings.
- The split of each phase into tasks and worktrees.
