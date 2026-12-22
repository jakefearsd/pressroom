# Writing

Posts are written in Markdown in a browser editor. This page covers the
editor, publishing states, organising posts, search and sharing fields,
revisions, the trash, and the tools for ordering posts.

## The editor

**New entry** (or opening a post from **Entries**) shows a writing surface on
the left and a rail of controls on the right.

- **Title** sits above the text. Press Enter to move into the body.
- The permalink appears under the title once the entry has an address, with a
  **Copy** button.
- The **Formatting** toolbar offers bold, italic, heading, quote, bulleted and
  numbered lists, link, code and table, an **Insert** menu for shortcodes, and
  **Insert media file** to pick from your uploads.
- **Preview** shows your text beside a live preview, or alone as the whole
  page, in your blog's real theme. Open the **Preview** menu in the toolbar to
  choose where it appears and how wide.
- **Writing guide** (or `Ctrl+/`, `Cmd+/` on a Mac) opens a cheat sheet of
  Markdown, shortcodes and keyboard shortcuts. `Ctrl+B`, `Ctrl+I` and `Ctrl+K`
  make bold, italic and links; `Ctrl+S` saves; `Esc` then `Tab` leaves the
  editor if you need to Tab to another control.
- The status line shows a word count and reading time, and whether your work
  is **Unsaved changes**, **Draft saved locally** or **Saved**.
- Paste or drop an image into the text to upload it and insert an `[image]`
  shortcode.

### Rich and Source

On a wide screen with a mouse or trackpad the editor opens in **Rich**, where
page blocks such as a hero banner, a features list or a timeline appear as
**cards** instead of bracketed text. Next to the preview toggle there is a
**Rich | Source** switch (or press `Ctrl+E`, `Cmd+E` on a Mac); **Source** shows
the plain text. Both show the same text, and switching keeps your place. The
editor remembers your choice in this browser. On a phone, a tablet or a narrow
window you always get Source, and your choice is not changed by that. Opening
a page and saving it without changes leaves the text exactly as it was.

Each **card** shows what the block holds (for example its title and how many
items it has). Its buttons are **Edit** (opens the block's form), **Move up**,
**Move down**, **Duplicate** and **Delete**; **More** has **Add text above**
(for a card at the very top, where there is no line to click) and **Edit as
text**, which shows that block as plain text so you can change it by hand. To
use the keyboard, arrow onto a card; then Enter edits, Alt+Up and Alt+Down
move it, and Delete or Backspace deletes it. Typing a letter on a card starts a
new paragraph below it, and so does typing with the cursor just before or after
one: a card's hidden text is never changed by typing. Holding Backspace selects
a card and stops; press it again to delete the card. Drop or paste a picture on
a card and it is uploaded and placed after the card. The formatting buttons
work in text, not on a card; **Insert media file** and the table button always
work, and put what they add after the card. Click a block in the preview and
its card is selected.

A **section** appears as two slim bars, "Section" at the top and "End of
section" at the bottom, with your text and cards between them. You type in the
lines between the bars as usual, and cards stay inside their section.

Type `/` at the start of a line, or after a space, to open the **slash menu**: a
list of everything the Insert menu offers. Keep typing to narrow it (in any
language), use the arrow keys and Enter to choose, and Escape to close it.
Blocks that need a form open it first; until you save, the `/` and what you
typed stay as they were, and Cancel leaves the text unchanged.

After **Delete** a notice "Deleted · Undo" appears for a few seconds; choose
**Undo** or press `Ctrl+Z` to get the block back exactly where it was. Each
card action, and each saved form, is one step for Undo.

### If you lose your place

The editor keeps a copy of what you are typing in your own browser (not on the
server). If the tab closes or the session ends before you save, the next time
you open the same entry you are offered **Restore** or **Discard** for the
unsaved changes. The copy belongs to your account in that browser, and signing
out clears it.

## Markdown and extras

Standard Markdown works: headings, emphasis, lists, links, quotes, code,
tables. Pressroom adds:

- **Alerts.** A quote that starts with `> [!NOTE]` becomes a coloured callout.
  The kinds are `NOTE`, `TIP`, `IMPORTANT`, `WARNING` and `CAUTION`.
- **Fenced code blocks** with a language name, for example three backticks and
  `python`.
- **Heading links.** Every heading gets an address so readers can link to a
  section.
- **Safe HTML.** Content is cleaned before it is shown: scripts, forms and
  embedded frames are removed.

### Shortcodes

A shortcode is a bracketed tag that expands into richer content when the page
is shown. Use the editor's **Insert** menu to place one with the right
attributes.

| Shortcode | Produces |
|---|---|
| `[image]` | A responsive picture with optional caption and alt text. |
| `[gallery]` | A grid of the photos in a media folder, with a lightbox. Private folders are refused. |
| `[video]` | A video you uploaded (`[video id=".."]`, MP4 or WebM, with an optional poster and captions), or a YouTube or Vimeo video (`[video url=".."]`; nothing loads from the provider until the reader clicks). |
| `[audio]` | An audio file you uploaded (`[audio id=".."]`, MP3, M4A or Ogg) with the browser's own player. |
| `[map]` with `[pin]` | A map with pins; or `auto` to map a folder's geotagged photos. |
| `[cta]` | A call-to-action button. |
| `[faq]` with `[q]` and `[a]` | Questions and answers (also reported to search engines). |
| `[contact]` | A contact form. Messages arrive under **Inquiries**. Not available on site pages. |
| `[subscribe]` | A newsletter sign-up form. Shows only when the blog has a newsletter list. |
| `[file]` | **Document download**: a card to download any public media file of the weblog (a PDF, a spreadsheet), with a type icon and the file size. |
| `[subpages]` | **Child pages**: a list of this page's published subpages that are shown in navigation, with their titles. Shows nothing in a post or on a page without such subpages; see [Pages and media](pages-and-media.md#subpages). |

To show a shortcode literally, double the brackets: `[[image]]`.

### Page blocks

The **Page blocks** group of the **Insert** menu builds richer pages. They work
in posts as well as pages, and each opens a form in Rich mode. A block that is
malformed (a missing required field, or text between its items) is left on the
page as written text rather than breaking it.

| Insert menu name | Produces |
|---|---|
| **Hero banner** | A large banner with a picture (to the right, left, or behind the text), text and an optional button. A button links to a page of the blog, a web address, an email or a place on the page. Needs text. |
| **Feature columns** | Two, three or four columns, each with an icon or picture, a title and text. |
| **Cards** | Items as a list, a grid or large cards, each with a picture, title, link and text. |
| **Timeline** | Dated events, each with when, a title, a place and text. |
| **Latest posts** | The blog's newest published posts (1 to 12, three by default), optionally from one category and under a heading you choose. |
| **Section** | A band that holds other blocks and text, with a **soft**, **strong** or **accent** tone. |

## Publication states

| Status | Meaning |
|---|---|
| Draft | Saved, not visible to readers. |
| Pending | Submitted for review by a Limited member; waits for an Author or Admin to publish it. |
| Scheduled | Will publish by itself at the **Publish time**. |
| Published | Live. |
| Trashed | Removed to the Trash; see below. |

The buttons in the **Publish** group of the rail change with the entry's
state:

- A new entry shows **Save draft** and **Publish**. A Limited member sees
  **Save draft** and **Submit for review** instead.
- A published entry shows **Update** (saves and stays live) and **Unpublish**
  (back to draft). `Ctrl+S` on a live entry means **Update**.

To schedule a post, set **Publish time** to a future date and time (in the
blog's time zone), then choose **Publish**. The status becomes Scheduled and
the post goes live within about a minute of that time. Leaving **Publish
time** blank publishes now.

The **Duplicate** control in the **Entries** list makes a draft copy ("Copy of ...").
The copy is not pinned and not in a strand.

## Organising a post

The **Organize** group in the rail holds:

- **Category.** A post has one category. Manage the list under **Categories**
  (**Add category**). Deleting a category that has posts asks where to move
  them first.
- **Tags.** Separate tags with spaces or commas. As you type, the blog's
  existing tags are offered; use the arrow keys with Enter or Tab to take one,
  or Escape to ignore them. An entry holds at most 30 tags.
- **Strand**, and **Pin to the top of this blog** (Author and Admin only); see
  "Order, pins and strands" below.

Category names may not contain `& < > "` or the characters `+ % ; \`.

Under the writing surface, **Summary (optional)** is the line shown under the
title in lists and in feeds. Leave it empty and lists show the post's first
couple of sentences.

**Comments closed** stops new comments on this post only.

## SEO and sharing

The collapsed **SEO and sharing** drawer holds fields for search engines and
social networks. All are optional; the blog supplies sensible defaults.

| Field | What it does |
|---|---|
| Meta title | The title shown in search results and the browser tab. A counter warns when it is long. |
| Meta description | The description shown in search results. |
| Search preview | Shows roughly how the result will look. |
| Canonical URL | A full `http://` or `https://` address, if this post is a copy of one published elsewhere. |
| Hide from search engines (noindex) | Asks search engines not to list the post. Also keeps it off the site's front page. |
| Featured image | The post's lead image, chosen with **Choose image**; **Remove image** clears it. |
| Social share image | The picture shown when the post is shared. |
| Structured data type | What search engines are told the page is: **Weblog post (default)**, **Place to visit (TouristAttraction)**, **Trip or itinerary (TouristTrip)**, **Event**, **FAQ page** or **Technical article (TechArticle)**. |

Both images must be pictures from this weblog's media files, outside any
private folder. The place and event types add fields for latitude and
longitude, event start and end, and venue name. An event needs a start time;
without one the page keeps ordinary post markup.

### SEO checks

Once an entry is saved, the rail also has an **SEO checks** card. **Run checks**
(then **Run again**) tests the entry as last saved, with its text as it
publishes, and lists what to fix, each marked **Warning** or **Note**, or says
"No findings." The checks include a missing or very short or long search
description, a title that is too long, a missing featured image, a missing
image description, headings that skip a level, an `h1` inside the text, broken
links to another entry or to a place on the page, images that are not
responsive or are loaded from another site, and a title or description another
entry already uses. Saving clears the findings; run the checks again. To see
the same gaps for the whole blog at once, open **Audit** (below).

## Revisions

Every save that changes a post's title, summary or text keeps a copy of what it
replaced. The **Revisions** box in the rail lists them:

- **Compare** shows the differences against the current text.
- **Restore** puts that version back. The version you replaced becomes a
  revision itself, so a restore can be undone.
- **Keep** protects a revision from automatic clean-up; **Release** removes
  the protection. One item can have at most ten kept revisions.

Repeated saves by the same person within a few minutes share one revision.
How many revisions the site holds is set under **Configuration** (see
[Site administration](site-administration.md)).

## Entries list

**Entries** lists posts, 30 to a page, with status, category, publish and
update times and **Views (30d)** when traffic numbers are available. Each row
has **View**, **Duplicate** and **Delete** actions. Type in **Search text** and
choose **Filter**, or pick a status chip (**All entries**, **Drafts**,
**Published**, **Pending**, **Scheduled**). **More filters** adds **Category**,
**Tags**, **Start date**, **End date** and **Sort by** (**Publish time** or
**Update time**).

Tick rows to show the selection bar: **Publish selected**, **Submit selected
for review**, **Add tag**, **Delete selected**.

## Audit

**Audit** (under **Write**, Author level and up) lists what to fix across the
whole blog. The **SEO** tab shows every published entry with a search gap
(counted by kind of gap, each entry with a link **Open in the editor**); the
**Images** tab shows every media file with no alt text, with a link to edit
it. Both tabs say "Nothing to fix." or "Every image is described." when clean.

## Trash

Deleting an entry (**Delete entry** in the editor, **Delete** on a row or
**Delete selected** in the list) moves it to **Trash**. Nothing is lost yet.
Reach the Trash from the **Trash** link on the **Entries** screen (Author level
and up).

- **Restore** brings it back as a **draft**, never as published, so it cannot
  reappear on the site by surprise.
- **Delete forever** removes it for good, after a confirmation.
- **Empty trash** removes everything in it.
- The screen states how long trashed entries are kept before they are deleted
  automatically. The site administrator sets this (30 days unless changed).

Media files are not trashed: deleting a media file is permanent.

## Order, pins and strands

**Order.** In **Settings**, **Order posts** is **Newest first** or **Oldest
first**. It applies to the blog's home, category, tag and archive lists. Feeds
always list newest first.

**Pins.** Tick **Pin to the top of this blog** in the editor to hold a
published post above the others on the first page of the blog's home list. A
blog may pin at most three posts, counting drafts and scheduled ones;
unpin one first if you hit the limit. Pinned rows say "Pinned" in the
**Entries** list.

**Strands.** A strand is a page that introduces a topic and lists an ordered
series of posts beneath it. Each post in a strand shows "Part N of M" and links
to the parts before and after.

1. Under **Pages**, create a page and switch on **This page is a strand**.
2. In the **Parts** panel, choose **Add posts**, then order them with **Move
   up** and **Move down** (or drag), and **Remove from strand** to take one
   out.
3. Publish the page.

A post can also join a strand from its own **Strand** select in the editor.
A post is in at most one strand, and only posts from the same blog can join.
A strand with posts cannot be turned back into a plain page until its posts
are removed. Deleting the strand page leaves its posts published.
