# Defect repairs from the 2026-12-15 hunt

Status: implemented, unreleased (rulings by Jake 2026-12-15). Commits
`0faca1392..9d84c0cc0` on `master`; release notes in `docs/releases/0.22.7.md`.

Decided during the work, beyond the text below:

- DR-4: a question is one line of inline Markdown. A question Markdown would
  turn into a list or a heading (`1. How do I get there?`, `# Tip`) is shown
  as written, so existing numbered questions keep their look. Answers render
  as full Markdown.
- DR-8: regenerating renditions now leaves a photo's stored details alone
  when the stored file yields no EXIF at all. A crop replaces the original
  with a re-encode that has none, and the upgrade note asks every operator to
  regenerate, which would otherwise have blanked a cropped photo's camera
  details. A photo cropped before this release has lost its location for good.
- DR-5: reading time is computed in whole numbers (the same rule, exact).
- DR-3: `BlogStandingTest` now writes its not-yet-due row directly, since a
  save can no longer produce one.
- The API description of a weblog's `active` field said "False takes the
  weblog offline"; it now states the ruling.

Found during the work and not fixed (none is in this spec's scope):

- The by-letter blog directory (`Weblog.getByLetterOrderByHandle`,
  `Weblog.orm.xml:23`, used by `WeblogsPager`) filters on neither `active`
  nor `visible`, so it lists unlisted blogs.
- `getWeblogEntriesPinnedToMain` (`WeblogEntry.orm.xml:17`, the `frontpage`
  theme) filters on neither flag.
- The admin rail shows its dot only for a blog with `active=true`
  (`app/frontend/src/admin/frame/Frame.tsx:89`); it now means "listed".
- `PageRulesParentTest.corruptChainFailsClosed` failed once in three full
  builds (expected `PARENT_INVALID`, got `PARENT_TOO_DEEP`) and passes alone:
  an intermittent test of code this work did not touch.

Source: a read-only hunt of `master` at 0.22.6. Eight defects, each traced in
the code; DR-2, DR-4 and DR-5 were also confirmed with probes of the functions
involved. Paths are under `app/src/main/java/com/wikantik/pressroom/` unless
they start with `app/`, `docs/` or `bin/`.

## Rulings

- **"Weblog is active" means listed, nothing more.** An unticked blog stays
  readable, commentable and followable at its own address. It is left out of
  community listings only: discovery, site search, its sitemap, the site-wide
  feed and the `frontpage` theme's "Latest across the site". `visible` stays
  the only flag that takes a blog offline. This undoes, for `active`, the
  0.22.6 change RDR-22 (commit `1f8c36b50`).
- **Photo locations are kept.** The `uploads.exif.stripGps` site setting is
  removed; an upload's GPS coordinates are always recorded. The photos are
  taken for the purpose or generated, and `[map]` needs the coordinates. The
  gate that keeps a private directory's photos off a public map stays.

## Defects and what "done" means

**DR-1. The active flag means different things in different places.**
`business/reader/ReaderVisibility.java` and `ReaderStore.java` require
`active`, so comments and reader saves, reads and follows answer 404 on a
blog that `ui/rendering/util/WeblogRequest.java:270` still serves. The
site-wide entry list (`business/jpa/JPAWeblogEntryManagerImpl.java:956`, no
weblog given) filters on `visible` only, so the site feed and "Latest across
the site" list unlisted blogs, the site space and `noindex` posts.

- A signed-in reader can comment on, save and follow a blog with
  `active=false`; a blog with `visible=false` still answers `NOT_FOUND`.
- The site-wide list pager returns no entry of a blog with `active=false`, no
  entry of the site space, and no `noindex` entry.
- The scheduled-entries task still promotes a due entry of an unlisted blog
  (it uses the same query with no weblog).

**DR-2. A control character in a title makes the feed invalid XML.**
`ui/rendering/model/UtilitiesModel.java:437` escapes with the XML 1.1 escaper
(`&#11;`), but the feeds declare XML 1.0.

- `$utils.escapeXML` drops every character XML 1.0 forbids and unpaired
  surrogates; tab, line feed and carriage return are kept.
- An Atom feed holding an entry titled `a\u000Bb` parses as XML.

**DR-3. A post published up to 60 s ahead stays out of cached pages.**
`pojos/WeblogEntry.java:774` leaves it PUBLISHED with a future `pubTime`;
listings ask for `pubTime <= now` and nothing moves `weblog.lastModified`
when the time comes.

- A PUBLISHED entry saved with a `pubTime` after now and at most a minute
  ahead is stored with `pubTime` = now.
- More than a minute ahead is SCHEDULED, as before; a past `pubTime` is not
  moved.

**DR-4. `[faq]` does not render Markdown, and a blank line breaks it.**
`business/shortcodes/FaqShortcode.java` writes questions and answers raw into
a `<dl>`; `business/jsonld/EntryJsonLd.java:293` sends the same raw text to
FAQPage structured data.

- Questions and answers render as Markdown. A one-paragraph side has no
  wrapping `<p>`, so today's plain FAQs render as they do now.
- An answer of two paragraphs renders as two `<p>` inside one `<dd>`, and the
  `<dl>` survives the outer Markdown pass whole.
- FAQPage `name` and `text` carry the rendered words, with no `**`, `[..](..)`
  or tags.

**DR-5. Text without spaces: one-word snippets and "1 min" reading time.**
`business/search/lucene/Snippets.java` (`WindowFormatter`) walks to a
whitespace boundary and collapses to the matched term when there is none;
`pojos/wrapper/WeblogEntryWrapper.java:349` counts words by splitting on
spaces.

- A match inside text with no whitespace gets a window of about `maxChars`,
  never cut inside a surrogate pair.
- Reading time counts Han, Hiragana, Katakana, Thai, Lao, Khmer and Myanmar
  characters at 500 a minute and other words at 230 a minute, summed and
  rounded up, never under one.

**DR-6. Day archive "previous" points at today for a future date.**
`ui/rendering/pagers/WeblogEntriesPeriodPager.java:49,59` sets
`Calendar.HOUR` (the 12-hour field).

- From 15:30 on a day, `prev` is 23:59:59 the day before and `next` is
  00:00:00 the day after.

**DR-7. Changing `user.hideUserNames` does not expire cached pages.**
`ui/controllers/SiteSettingsEffects.java:41` lists the settings whose change
touches every weblog; it misses three a template can read.

- A change to `user.hideUserNames`, `site.adminemail` or
  `site.frontpage.weblog.aggregated` moves every weblog's `lastModified`.
- A test fails when a rendering model or wrapper reads a runtime setting
  that is not in the list.

**DR-8. "Strip GPS location data" only blanks two columns.**
`business/jpa/ImageDerivatives.java:150`; the public original keeps its GPS
block. Per the ruling the setting goes and the coordinates stay.

- No `uploads.exif.stripGps` definition, message key, stored row or mention
  in main code or `docs/dev`.
- An upload with a GPS block has its coordinates on `MediaFile` with no
  setting involved; regenerating renditions fills them in for a photo
  uploaded before.
- A `[map]` of a private directory still renders no pins.

## Out of scope

Stripping metadata from stored originals (EXIF, or the prompt text some image
generators embed); contributors commenting as owner; sharing a newsletter
list between blogs; the API's date filters in the server's time zone.
