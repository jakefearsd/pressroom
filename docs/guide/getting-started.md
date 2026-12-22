# Getting started

This page takes you from sign-in to a published first post, and shows where
everything lives.

## The Main menu

After you sign in, the **Main menu** (the link in the top bar) opens **Your
weblogs**. Each weblog shows its name, handle and address, and your level on it
unless you are an Admin. Under it are quiet counts of what needs you: comments
**awaiting approval**, **new inquiries**, **drafts** and **scheduled** entries,
each a link to the list that clears it, and when the weblog was last
published. The links are **New entry**, **Entries**
(not at the Limited level), **View blog** and, for weblog Admins,
**Theme** and **Settings**. When comments are waiting on any of your blogs, a
line at the top says how many and offers **Review all**.

The side panel holds the other cards:

- **Your profile**: change your name, email, password and time zone, choose
  whether to **Count my visits in this browser** (signed-in browsers are left
  out of traffic numbers unless you tick it), and manage your own API tokens
  (**Your API tokens**).
- **Comments**: approve comments waiting on any of your blogs in one list.
- **Create a weblog**, if the site lets you (see below).
- **Server administration**, for site admins only.

Site admins also see a **Site** entry among the weblogs, with **Pages**,
**Media** and **Theme** for the pages that belong to the site itself rather
than to one weblog.

Each weblog also has an overview page at
`/pressroom-ui/app/weblogs/<handle>` (its address, what is waiting, and the
screens your level allows), and site admins have one at
`/pressroom-ui/app/admin` (whether mail, search, uploads, analytics and reader
sign-in are on, and the state of front page discovery, revisions and
analytics).

Once you belong to two or more weblogs, a weblog switcher appears in the top
bar so you can jump between them without going back to the Main menu.

## Create a weblog

You can create a weblog if you are a site admin, or if the administrator has
turned on **Allow users to create new weblogs**. Without group blogging, each
account may own only one weblog; with it, an account may own several.

1. On the Main menu, choose **Create a weblog**.
2. Fill in the form:

   | Field | Notes |
   |---|---|
   | Name | The weblog's title. Required. |
   | Handle | The short name used in the address. See the rules below. |
   | Email address | The owner's contact address. Required. |
   | Locale | Language and regional formats. |
   | Time zone | Used for publish times and dates on the blog. |
   | Theme | One of the shared themes (**Quiet Journal**, **Portfolio**, **Site** or **Travel Guide**); see [Themes and appearance](themes-and-appearance.md). |

3. Choose **Create a weblog**. You are taken to the new weblog's screens.

The form shows the weblog's address (**URL**) as you type the handle.

### Handle rules

The handle becomes part of every address on the blog (`https://your-site/handle/`),
and it cannot be changed later, so choose it with care.

- Letters and digits only, no spaces, hyphens or punctuation. (Operators can
  widen the allowed characters, but the default is letters and digits.)
- At most 48 characters. (The **Name** may be up to 255.)
- Not already used by another weblog, including a disabled one.
- Not a reserved word: names the application itself uses, such as `api` or
  `pressroom-ui`, are refused. The form says "That handle is reserved for
  pages of the site itself."
- Not the address of a site page. If a site page (even a draft) already uses
  `about` as its slug, no weblog can be called `about`.

A weblog can later be served from its own domain; see
[Site administration](site-administration.md).

## The admin screens

The left rail groups screens by task. What you see depends on your level on
the current weblog. A number beside **Comments** or **Inquiries** counts what
is waiting.

| Group | Screen | What it does | Needs |
|---|---|---|---|
| Write | **New entry** | Opens the editor | Limited and up |
| | **Entries** | List, filter and bulk-edit entries; a **Trash** link restores or deletes removed ones | Author and up |
| | **Pages** | Static pages, subpages, their order, strands | Author and up |
| | **Media files** | Uploads and folders | Author and up (a Limited member can look) |
| | **Comments** | Approve, hide, reply to and delete comments | Author and up |
| | **Inquiries** | Messages sent through the contact form | Author and up |
| | **Categories** | Add, rename and delete categories | Author and up |
| | **Audit** | Entries with search gaps and images with no alt text | Author and up |
| Appearance | **Theme** | Pick the look of the blog | Admin |
| | **Stylesheet** | Edit your copy of the theme's CSS | Admin, if the site allows custom themes |
| | **Templates** | Edit the page templates (advanced) | Admin, if the site allows custom themes |
| | **Menu** | The links in the blog's navigation | Admin |
| Site | **Settings** | Title, comments, newsletter, custom domain and more | Admin |
| | **Members** | Who can work on this weblog | Admin, if group blogging is on |
| | **Redirects** | Old addresses that forward to live content | Admin |
| | **Traffic** | Visitor numbers | Admin |
| Server admin | **Configuration**, **Users**, **Businesses**, **API tokens**, **Traffic**, **Maintenance** | Site-wide screens | Site admin |

On a narrow screen the rail folds behind a **Menu** button. With two or more
weblogs, a **Switch weblog** control in the top bar jumps between them and
stays on the same screen where your level allows it.

## Publish your first post

1. Choose **New entry**.
2. Type a **Title** and write the post in the large text area. Writing is in
   Markdown; the toolbar covers the common formatting, the **Insert** menu or a
   `/` at the start of a line adds richer blocks, and **Writing guide** (or
   `Ctrl+/`) lists everything.
3. In the right-hand rail, pick a **Category** and add **Tags** if you want.
4. Choose **Publish**.

A confirmation says "Entry published" with a **View it** link. The full
editor is described in [Writing](writing.md).

## Weblog settings worth checking first

Open **Settings** and review these before you announce the blog.

- **Title**, **Tagline** and **About this weblog**.
- **Email address of weblog owner**.
- **Allow comments**: comments are accepted only from readers who signed in;
  see [Readers](readers.md).
- **Weblog is active (and should be included in community listings)**:
  untick it to keep the blog out of the site's front page, directory, search
  and sitemap. The blog itself stays readable.
- **Language and time zone**.
- **Page width**: **Standard** or **Wide**; see
  [Themes and appearance](themes-and-appearance.md).

Choose **Save**. The page confirms with "Settings saved."

## Removing a weblog

At the bottom of **Settings**, **Remove weblog** deletes the weblog with all
its entries, media files and settings. It asks for confirmation and cannot be
undone.
