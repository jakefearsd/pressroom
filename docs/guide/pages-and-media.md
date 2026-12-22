# Pages and media

Pages are for writing that is not part of the dated stream of posts: About,
Contact, a landing page. Media files are the images and other uploads you use
in posts and pages.

## Pages

Open **Pages** to see the weblog's pages, each with its address, title, status
and, when the weblog has no saved [menu](#the-blogs-menu), whether it shows in
the navigation. Subpages are listed indented under their parent.

### Add or edit a page

1. Choose **New page**, or click an existing page.
2. Write the **Title** and the text. The page editor is the same as the post
   editor, including preview, shortcodes and the **SEO and sharing** drawer.
3. Set the **Slug**, the address segment the page is served at:
   `https://your-site/handle/slug`. Leave it blank on a new page and it is made
   from the title.
4. Set **Status** to Draft or Published, and save.

The slug may not contain a slash, `+`, `%`, `;` or `\`, and may not be one the
application itself uses. A slug already used by another page is refused, even
for a subpage. A page in the trash still holds its slug until you restore or
delete it. An emptied slug on an existing page is refused rather than
re-made.

If you rename a slug on a published page, Pressroom adds a permanent redirect
from the old address to the new one, so existing links keep working.

Under **Navigation** in the editor rail:

- **Parent page** makes this page a subpage of another; see
  [Subpages](#subpages). The line under it shows the address the page will
  have.
- **Show in navigation** adds the page to the blog's navigation. When the blog
  has a saved [menu](#the-blogs-menu), this box is replaced by "The menu
  decides what appears in navigation." with a link **Edit the menu**.

### Page order

On the **Pages** list, drag a row by its grip, or use **Move up** and **Move
down**, to reorder pages. A top-level page takes its subpages with it, and a
subpage moves only among its own siblings. Choose **Save order** (it appears
once you have moved something) to keep the new order ("Page order saved."). The
order decides where pages appear in the navigation when the blog has no saved
menu. Each row also has **Edit** and **Move to the trash**.

### Subpages

Choose a **Parent page** in the editor to put a page one level below another.
Only one level is allowed: a page that already has a parent cannot be chosen as
a parent, and a page with subpages stays at the top level. The subpage is
served under its parent, at `https://your-site/handle/parent/slug`, and keeps
its own slug (slugs stay unique across the whole blog).

- Unpublishing, trashing or restoring a parent changes nothing for its
  subpages: they stay published at their addresses. The list marks a subpage
  whose parent is a draft (**Parent is not published**) or in the trash
  (**Parent in trash**, and it is then listed at the top level).
- Deleting a parent for good moves its subpages up to the top level.
- Renaming a published page's slug keeps the old address working through a
  redirect.
- The **Child pages** block (`[subpages]`, from the **Insert** menu) lists a
  page's published subpages on the page itself.
- In a blog with a menu, a page's subpages can show as a dropdown (below).
  More than 10 subpages make a long dropdown, and the Pages list and the Menu
  say so.

### The blog's menu

**Menu** (under **Appearance**, weblog Admin level) is the list of links in the
blog's navigation. With no items, the blog shows its categories and the pages
marked **Show in navigation**. Once you save a menu, the menu alone decides
what the navigation shows, in the theme as it is.

1. Choose **Add an item**.
2. Pick the **Kind**: **Page** (a page of this blog), **Posts** (the posts
   list), **Category** or **Outside link** (an outside address).
3. Choose what it **Points at**, and optionally a **Label**. A label is needed
   for an outside link; the other kinds use their own name when it is blank.
   An outside address must start with `http://`, `https://` or `mailto:`.
4. For a page that has published subpages, tick **Show its subpages as a
   dropdown**.
5. Reorder with **Move up** and **Move down**, take an item away with **Remove
   from the menu**, and choose **Save menu** ("Menu saved.").

A menu holds up to 50 items and a label up to 80 characters. A page in the trash
is left out until restored; a draft page is offered marked "(not published)".
If someone else changed the menu since you opened it, you are offered **Load
theirs**, **Compare** and **Save mine anyway**.

### Redirects

**Redirects** (under **Site**, weblog Admin level) lists the old addresses of
the blog that answer with a permanent redirect to live content: the old path,
the new path, **Made by** ("A rename" for one made when you renamed a slug, or
"Added by hand"), **Hits** and **Last hit**. **Add redirect** takes an **Old
path** on this blog (such as `/old-path`, with no address or query string) and
a **New path** (not off-site, and not itself redirected). A rule answers only
an address that would otherwise be not found, so it can never hide a page that
is being served. There is no edit: remove the rule (**Remove redirect**, after a
confirmation) and add it again.

### A page as the blog's home page

By default a blog's address shows the list of posts. To show a page there
instead, open **Settings** and choose a published page in **Home page** (the
default is **Post list**). The
posts then list at `/posts` under the blog. The Pages list marks the chosen
page **Home page**.

Unpublishing or deleting that page returns the blog's root to the post list.
Publishing it again does not set it as home page again; choose it in
**Settings**. If the page is set to noindex or names another canonical address,
that then applies to the blog's root.

### A privacy page for the blog

**Settings → Privacy page** picks a published page to link as the privacy
policy in the blog's footer. With none chosen, or while the chosen page is a
draft or in the trash, the footer links the site's own privacy page, if the
site has one (see [Site administration](site-administration.md)).

### Page revisions and trash

- The page editor has a **Revisions** box that works like the one for posts:
  every save that changes the title or text keeps the version it replaced,
  with **Compare** and **Restore**. A restore never changes the page's status
  or address.
- Deleting a page (**Move to the trash**) sends it to the page trash, reached by
  the **Trash (n)** link on the Pages screen. **Restore** brings it back as a
  draft; **Delete forever** removes it. The trash screen states how many days
  trashed pages are kept (7 unless the administrator changed it).
- A page used as a strand keeps its posts attached when trashed; see
  [Writing](writing.md#order-pins-and-strands).

### Site pages

Site admins also have a **Site** entry on the Main menu with **Pages**,
**Media** and **Theme** for pages that belong to the whole site, such as a
front door or the privacy policy. They are served directly under the site
address (`https://your-site/privacy`). A published site page's slug cannot be
used as a weblog handle. See [Site administration](site-administration.md).

## Media files

**Media files** is your library. You can arrange files in folders, rename and
move them freely: moving or renaming a file never breaks a URL already pointing
at it.

### Upload

1. Choose **Add media files**.
2. Drag files onto the drop area, or click it to choose them.
3. Optionally set **Tags (space separated)**, a **Copyright statement** and a
   **Folder**. These apply to every file in the upload.
4. Choose **Upload**.

The success page shows each file's name, size, type and link, and offers **New
entry with these** and **Upload more**.

You can also paste or drop an image into the editor; it uploads and inserts an
`[image]` shortcode for you.

The page states the limits: "Images and documents can be up to ..." and "Video
and audio can be up to ...". Uploads can be switched off by the
administrator, and the site sets which file types are allowed, the maximum
file size, a separate and larger maximum for video and audio, and the maximum
folder size. If an upload is refused, one of those is usually why. Larger files
can be uploaded over the local network; see "Large uploads" in
[`docker_deployment.md`](../../docker_deployment.md).

### Import from a URL

Below the upload form, **Import from a URL** fetches one public file (an image,
a document, or a video, audio or captions file) from a **Web address of the
file** and stores it as an upload would. Optionally give it a **Name** and a
**Save to folder**, then choose **Import**. The imported file is listed like an
upload, with a link to edit it. If the address is refused, the message appears
beside the field.

### Video and audio

Upload MP4 or WebM video and MP3, M4A or Ogg audio like any other file, then
insert them with the `[video]` and `[audio]` shortcodes (see
[Writing](writing.md#shortcodes)). A video can have a poster image and a
captions file (`.vtt`); captions help viewers who cannot hear it. Filter the
library by **Type**: **Video** or **Audio**.

### Folders

- **New folder** creates one; **Folder name**, then **Create**.
- Pick a folder in **Folder** to browse it.
- **Delete folder** removes a folder and everything in it, after a
  confirmation.
- In a folder, the **Privacy** box has a checkbox: **Private directory:
  hidden from public pages, feeds and galleries**. Use it for files that
  should not be public. Private folders cannot be used for a featured image
  or social share image, and `[gallery]` refuses them.

### Find files

**Search** filters by name, **Type** (**Image**, **Video**, **Audio**,
**Others**), size (**Larger than**, in KB or MB), and **Tags**. **Reset**
clears the filters. Files with no description show "no alt text" in the list.

### Edit a file

Click a file to open **Edit media file**:

- **Alt text**: the description read aloud by screen readers and shown when
  an image cannot load. Fill it in for every image.
- **Tags**, **Copyright statement**, **Folder**.
- **Replace file**: choose a new file and save. It keeps the same name, URL
  and shortcode, so every post that shows it updates, and an image's smaller
  versions are rebuilt from the new one. The old content is not kept.
- **Focal point**: click the part of the image that matters most. Themes keep
  it in view when they crop the image to fit. From the keyboard, focus the
  image and use the arrow keys. **Clear focal point** removes it.
- **Crop image**: **Apply crop** permanently replaces the original and rebuilds
  every smaller version. It cannot be undone.
- **URL**, **Shortcode** and **Thumbnail**: copy the shortcode into a post to
  place the image.

### Bulk actions

Tick files to show the selection bar: **Delete selected**, **Move selected
to**, **New entry with selected**. Deleting media is permanent; there is no
media trash.

### Renditions and photos

For JPEG and PNG files Pressroom makes smaller copies at 480, 960, 1600 and
2400 pixels wide (never enlarging a small image) and serves the best fit to each
visitor's screen. It also makes WebP copies when the server supports it. The
original file is never altered, except by **Crop image**.

Pressroom always records the GPS location of uploaded photos, so `[map]` with
`auto` can place them. Photos in a private folder stay off a public map. The
original file is stored unchanged, including any location it holds; remove the
location from a photo before uploading it if it must not be readable from the
file.
**Regenerate image renditions** fills in the location of photos uploaded
before this was always on. A photo cropped in Pressroom no longer holds its
location; upload it again to place it on a map.

If images look wrong after an upgrade, a site admin can rebuild the copies with
**Regenerate image renditions** on the **Maintenance** screen.
