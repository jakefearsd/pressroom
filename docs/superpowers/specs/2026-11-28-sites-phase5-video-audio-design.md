# Sites phase 5: video and audio (design)

Status: Jake approved the caps on 2026-11-28 ("those are reasonable caps, make
them configurable"); see "What Jake said" before "Left to the builder". The
other Questions keep their recommended answers as working answers, which Jake
has not explicitly confirmed and may revise. Parent: `2026-11-28-sites-from-pages-design.md`
("Phase 5", "Constraints", "Anti-goals"), which fixes this phase at the
decision level and says it gets its own spec. Read that spec's phase 3
("page blocks") and phase 4 ("documents") sections first: this phase follows
their conventions and builds on `[file]`, `mediaInsert.ts`, the 25 MB / 1 GB
defaults and the document import. It starts from a master that holds phases
1, 3 and 4. Phase 2 (the `site` theme, branch `sites-p2`) adds a fifth theme
whose templates carry the same CSP and must be changed with the rest.

## Why

A photographer's site and a personal site need a showreel, a talk, a
recording or a podcast clip. Today the only video is `[video url=]`, a
click-to-load YouTube or Vimeo placeholder, so the media must live on
someone else's platform, and there is no audio at all. The roadmap promises
"documents, then video and audio" as first-class media. The code is partly
ready: `MediaResponseHeaders` already serves `video/*` and `audio/*` inline.
It is not enough: `HTMLSanitizer` strips `<video>`/`<audio>`, no theme CSP
allows media (`default-src 'none'`), and `MediaResourceServlet` ignores
`Range`, so Safari will not play a file and nothing seeks.

## Goals

1. An author uploads an MP4 (H.264/AAC) or WebM and writes
   `[video id= poster= captions=]`; the reader gets a native player.
2. The same for audio: `[audio id=]` with MP3, M4A or OGG.
3. Captions (`.vtt`) and a poster image are optional and author-chosen.
4. Seeking works in every current browser, including Safari and iOS.
5. The editor's Insert menu and media chooser handle both, with forms.
6. API and MCP parity: whatever the editor does, a token can do, including
   import from a public URL.
7. Operators know the cost: upload ceiling, disk and backup growth.

## Non-goals

- Transcoding, thumbnails extracted from the video, adaptive streaming
  (HLS/DASH), duration or codec probing. The parent spec rules out
  transcoding; the author supplies a web-ready file and a poster.
- Autoplay, looping, muted autoplay as a "background video" hero. Not in
  this phase and not as a later quiet option; it would need its own ruling.
- External media URLs in `<video src>` (only this blog's own uploads).
- Multiple caption languages on one video, chapters, audio descriptions
  (`kind` other than captions/subtitles). The shortcode takes one track.
- Playing media inside the admin media library (it keeps type icons).
- A playlist or podcast feed (`<enclosure>`). Audio in a post is a player.
- Replacing `[video url=]`. It is unchanged, byte for byte.

## Anti-goals (failure even if it works)

- Any media element, attribute or URL reaching a page without passing the
  sanitizer's narrow allow-list; any way to play a file off the blog's own
  origin, or to autoplay, or to make a third-party request at render time.
- A private media file playable by an anonymous reader, directly or through
  a Range request, or a Range response that skips the privacy and ownership
  checks.
- A Range implementation that can be made to read more than the file, hold a
  file in memory, or loop (multi-range amplification).
- A theme whose CSP blocks media, so the player renders and nothing plays.
- A video that overflows its column on a phone, or ignores the theme.
- An upload that appears to work through the public address and then dies at
  100 MB with no explanation.

## Constraints

- Sanitizer is the only content boundary; no bypass by role (parent spec).
- Generated URLs derive from the weblog, never the request. Rendered pages
  expire only through `weblog.lastModified`; a shortcode reading beyond its
  own weblog reports it through `ShortcodeReads`.
- Each theme's CSP is in its templates and pinned byte-for-byte by rendering
  tests (`ThemeCspCoverageTest` plus the per-theme rendering tests that
  carry the `frame-src` constant).
- Velocity is lenient; no bare macro names in comments (CLAUDE.md hazards).
- The tunnel (`cloudflared`) caps a request body at 100 MB on the current
  plan; `uploads.file.maxsize` and `uploads.dir.maxsize` are global
  `runtimeConfigDefs.xml` settings, 25 MB / 1 GB after phase 4.
- `MediaImports` / `RemoteImageFetcher` buffer a whole body in a `byte[]`
  (`readCapped`), so a large import is a heap problem today.
- Java 25, TDD, every gate in CLAUDE.md (zero PMD/SpotBugs findings; JaCoCo
  floors, security-boundary package L 0.96 / B 0.90 covers the sanitizer and
  servlet changes below).

## Approaches considered

**A. Native `<video>`/`<audio>` from shortcodes, same-origin files, Range in
the existing servlet (chosen).** Smallest surface, uses what is already
stored and served, no new moving parts, works behind the tunnel, honours
every standing ruling. Costs: the sanitizer boundary widens (narrowly), and
the author must produce a web-ready file.

**B. Only embeds** (extend `[video url=]` to more providers, add SoundCloud
etc.). No sanitizer or CSP change and no disk growth, but it does not meet
the stated goal (first-party media), and each provider adds a `frame-src`
and a privacy trade-off. Kept as the answer for long videos (see
Questions, Cloudflare).

**C. Transcode on upload (ffmpeg in the image) with HLS.** Best playback
and any input format. Adds a large native dependency, a CPU-heavy worker on
a home server, a new attack surface (ffmpeg on untrusted files) and a
storage multiple. Ruled out by the parent spec and by scale (a few videos
on two sites).

## The design

### Accepted files

No new upload rule is needed for acceptance: the default policy allows every
type but `exe`, and `MediaUploads.effectiveContentType` already falls back to
the extension for a missing or `octet-stream` type. Phase 5 adds one table,
`MediaKinds` (next to phase 4's `DocumentKind`; reuse it if phase 4 has
shipped an extension table), mapping extension to the canonical type the
player uses:

| Extension | Kind | Canonical type |
|---|---|---|
| `.mp4`, `.m4v` | video | `video/mp4` |
| `.webm` | video | `video/webm` |
| `.mp3` | audio | `audio/mpeg` |
| `.m4a` | audio | `audio/mp4` |
| `.ogg`, `.oga`, `.opus` | audio | `audio/ogg` |
| `.vtt` | captions | `text/vtt` |

A file's kind comes from its stored content type (base type, case-folded),
then its extension; an unknown file is none of these. The canonical type is
what `<source type>` carries, whatever the browser claimed at upload
(`audio/x-m4a` becomes `audio/mp4`). Bytes are not sniffed or validated as
H.264: a file the browser cannot play shows the player's own error. This is
safe because every response is `nosniff`.

`MediaResponseHeaders.PASSIVE` gains `text/vtt` so captions are served
inline (today they would be an `attachment` under `sandbox`). Nothing else in
that class changes; `video/*`, `audio/*` are already inline.

### Shortcodes

Registered in `ShortcodeExpander.builtIn`, each with a `ShortcodeCard`
(schema, label key, snippet) and an entry in `block-schemas.json`, its
TypeScript mirror `blockSchemas.ts`, `shortcodeCards.ts`, a case in
`block-forms.json` and the eight message bundles. Built only through
`BlockMarkup` (`tag`, `esc`, `choice`), `PublicMedia` and `ImageMarkup`, as
phases 3 and 4 do; do not copy that skeleton.

**`[video id= poster= captions= lang= label= title=]`** body is an optional
caption (plain Markdown, rendered by `BlockMarkup.body`). Output:

```html
<figure class="media media-video">
  <video class="media-player" controls preload="metadata" playsinline poster="...">
    <source src="/<handle>/mediaresource/<id>" type="video/mp4">
    <track kind="captions" src="/<handle>/mediaresource/<vttId>" srclang="en" label="English">
    <a class="media-fallback" href="/<handle>/mediaresource/<id>">Download the video</a>
  </video>
  <figcaption class="media-caption">...</figcaption>
</figure>
```

- `id` is required and must resolve through `PublicMedia` to a public file of
  this weblog whose kind is video. Blank `id` is malformed (null, text left
  as written). An id that is unknown, private, another weblog's or the wrong
  kind renders `""` and reports the read through `ShortcodeReads`, exactly as
  `[image]` does (the degraded output is never cached).
- `poster` is a media id resolved with `imagesOnly=true`; it becomes
  `poster="<url>?w=960"` (the 960 rendition, existing ladder). Unresolvable,
  private or non-image: no poster, the block still renders.
- `captions` is a media id of kind captions (public, same weblog). One track.
  `lang` is a language tag (must match `[a-z]{2,3}(-[A-Za-z0-9]{2,8})*`, else
  the weblog's language); `label` is plain text up to 40 characters, default
  from the message key `shortcode.video.captions` in the weblog locale.
  A bad captions id drops only the track.
- `title` is the fallback link's text and the player's `title` attribute
  (a global attribute the sanitizer already allows). Default is the file
  name as words (`GalleryMarkup.fileNameAsAlt`).
- Fixed, never author-set: `controls`, `preload="metadata"`, `playsinline`.
  There is no attribute for autoplay, loop, muted or preload.

**`[audio id= title=]`**: the same shape, `<figure class="media media-audio">`
containing `<audio class="media-player" controls preload="metadata">` with one
`<source>` and the fallback link. A body is the caption. No poster or tracks.

**`[video url=]`** is untouched. A `[video]` with both `url` and `id`: `id`
wins only if `url` is absent; the existing handler runs first for a `url`
attribute, so one handler class must dispatch on which attribute is present
and keep `VideoShortcode`'s code and tests unchanged for `url` (builder:
rename nothing, wrap or extend; a regression test asserts the old output).

**URLs** come from the weblog's `URLStrategy.getMediaFileURL`, in its
root-relative form even for an absolute request context, because the
sanitizer admits only path URLs (below). Feeds and emails that render entry
HTML get the fallback link instead of a broken player when the handler can
tell it is rendering for them (`ShortcodeContext`); if it cannot, root-relative
is acceptable (feed readers drop `<video>` anyway). Builder confirms which.

### Sanitizer change (security boundary)

`HTMLSanitizer.POLICY` gains exactly the following and nothing else. Every
other element and attribute is unchanged; `<source>` already exists for
`<picture>` with `srcset sizes type media`.

| Element | Attributes allowed | Rule |
|---|---|---|
| `video` | `controls`, `preload`, `playsinline`, `poster`, `src`, plus global `class id lang dir title style` | see below |
| `audio` | `controls`, `preload`, `src`, plus globals | see below |
| `source` | existing `srcset sizes type media`, plus `src` | `src` through the media-URL policy |
| `track` | `kind`, `srclang`, `label`, `src` | see below |

Rules, implemented as a custom `AttributePolicy` per attribute and one
`ElementPolicy` for `video`/`audio` (the OWASP builder cannot require an
attribute, an element policy can add it):

- **Media-URL policy** for `src` (on video, audio, source, track) and
  `poster`: the value must match, whole string, `/` then zero or more path
  segments `[A-Za-z0-9._~-]+` then `mediaresource/` then `[A-Za-z0-9-]{1,64}`,
  with an optional query of exactly `w=<2-4 digits>` or `t=true` (poster
  only). No scheme, no host, no `//` prefix, no `..`, no `%`, no fragment.
  Anything else removes the attribute. So `https://evil/x.mp4`,
  `//evil/x.mp4`, `javascript:`, `data:`, `blob:` and a path outside the
  media route all lose their `src`. (A `<source src>` inside a `<picture>`
  is ignored by browsers and passes the same filter: harmless.)
- `controls`: always present on `video` and `audio`; the element policy adds
  it (value normalised to `controls`) when the author omits it.
- `preload`: kept only when `metadata` or `none`; the element policy sets
  `preload="metadata"` when absent or any other value (`auto` included).
- `playsinline`: boolean, normalised to `playsinline`.
- `track.kind`: only `captions` or `subtitles`; `srclang`: the language-tag
  pattern above; `label`: at most 40 characters, text only (the output
  encoder escapes it).
- Never allowed: `autoplay`, `loop`, `muted`, `crossorigin`, `controlslist`,
  `disablepictureinpicture`, `disableremoteplayback`, `width`/`height`,
  `on*`, `data-*`, `srcset` on video, `default` on track. Sizing is the
  stylesheet's job (`max-width: 100%`).
- The `media-src 'self'` CSP below is the second wall: even a URL that
  slipped the filter cannot load off-origin.

Sanitizer tests (`HTMLSanitizerTest`, extended; each fails first): the
shortcode output survives unchanged (`BlockAssertions.assertSurvivesSanitizer`
for both handlers, with poster and captions); every row above in both the
allowed and the refused direction; `autoplay`, `onerror`, `onloadstart`,
`<video><script>`, `<video src="javascript:...">`, `<audio src="data:...">`,
`<track src="https://...">`, `<source src="//x/y.mp4">`, `preload="auto"` (becomes
`metadata`), missing `controls` (added), `kind="metadata"` and
`kind="chapters"` (dropped), an `<iframe>` inside `<video>` (stripped),
`<video>` nested in `<a>` still sanitized, and a hostile `label`.

### Serving with Range (`MediaResourceServlet`)

Seeking and Safari/iOS playback require byte ranges. Implemented in one
helper (`ByteRanges`: parse, decide, copy) so the servlet stays readable.

Order in `serve(...)` is unchanged up to the body: `servableMediaFile`
(unknown id / foreign weblog / private directory refusals, same 404 for all
three), then the `ModDateHeaderUtil.respondIfNotModified` 304, then headers.
Range is considered only after those, so a private file never reaches it and
a refused request never learns the length.

- Applies only when the bytes sent are the original file (not `?t=`, `?w=`,
  `?pv=`) **and** the stored type's base is `video/*` or `audio/*` (or
  `text/vtt`, whole-file only; it is small and gets no Range). Everything
  else behaves exactly as today.
- Such responses carry `Accept-Ranges: bytes` and an explicit
  `Content-Length` (the file's length, from `MediaFile.getLength()`; the
  builder confirms it equals the file on disk, and uses the file's size if a
  row can be stale).
- A `Range: bytes=...` header with **one** satisfiable range answers **206**
  with `Content-Range: bytes first-last/length`, a `Content-Length` of the
  slice, and the same `Content-Type`, `Last-Modified`, `nosniff` and (for a
  private directory's editor copy) `Cache-Control: private, no-store`.
  Accepted forms: `a-b`, `a-` and suffix `-n`; `last` is clamped to
  `length-1`.
- A single range wholly past the end (or a zero-length suffix, or a file of
  length 0) answers **416** with `Content-Range: bytes */length` and no body.
- **Ignored, answered 200 with the whole file** (RFC 9110 permits ignoring
  Range): a malformed header, a unit other than `bytes`, and **more than one
  range** (no multipart/byteranges, so no amplification).
- `If-Range`: honoured only in HTTP-date form, and only when it equals the
  file's `Last-Modified` to the second; a mismatch, or an ETag-form value
  (the servlet sets no ETag), means the Range is ignored and the full 200 is
  sent. This keeps a resumed download from splicing two versions.
- `HEAD` answers the same headers as `GET` (builder verifies the base
  servlet supports it; today's behaviour is kept where it already does).
- The copy reads from the file's stream: skip the offset (`skipNBytes`), then
  copy exactly the slice length with the existing 8 KB buffer; never buffer
  the slice. A reader that goes away is handled as today (`readerWentAway`).
- Tests (`MediaResourceServletTest` or its sibling; each fails first): first
  bytes, middle, open-ended, suffix, last byte, clamped end, 416 past end,
  416 on empty file, multi-range gives 200, malformed gives 200, `bytes=0-0`,
  If-Range match / mismatch / ETag-form, 304 still wins, private directory
  gives 404 with and without Range for an anonymous reader and 206 with
  `private, no-store` for an editor, foreign-weblog id 404, an image with a
  Range header ignores it (200, no `Accept-Ranges`), `?t=` with Range ignored.

### CSP

Every theme template that carries the `Content-Security-Policy` meta gains
`media-src 'self'`, placed directly after `img-src * data:;` so the diff is
one phrase. On master that is the four themes (journal, portfolio, travel,
frontpage): every `weblog.vm`, `permalink.vm`, `page.vm`, `searchresults.vm`,
`preview.vm`, and `frontpage/_header.vm`; the `site` theme (branch
`sites-p2`) has the same five plus its shared header. The builder finds them
by `grep -rn "Content-Security-Policy" app/src/main/webapp/themes` rather
than from this list, and the count of changed lines equals the count of
matches. The per-theme constants pinned in the rendering tests and
`ThemeCspCoverageTest` change in the same commit; add a test that every
shipped theme's policy contains `media-src 'self'` and no `media-src` with
any other source (no `*`, no `https:`). The admin and installer JSP CSPs and
`MediaResponseHeaders`' per-response policies do not change. Custom
(imported) themes are the author's own and are not edited.

### Block styling

`[video]` and `[audio]` markup uses only `figure figcaption video audio
source track a` plus `class`, so `BlockClassContractTest` must learn the new
class names (`media`, `media-video`, `media-audio`, `media-player`,
`media-caption`, `media-fallback`), and the showBlockStyles macro in
`weblog.vm` gains rules for them in the same commit (the macro's markup
comment is updated; write "the showX macro", never the macro's literal name
in a comment). Rules use only the `--pb-*` contract with its fallbacks, no
new property: video `width: 100%; height: auto; aspect-ratio: 16 / 9;
background: var(--pb-ink, #000)` before metadata loads; `border-radius:
var(--pb-radius, 6px)`; audio `width: 100%`; caption in `--pb-ink-soft`;
the fallback link visually hidden while the player works (it shows only
when the browser has no `<video>`, which is what element fallback does by
itself, so it needs no hiding rule). The figure's margins follow
`--pb-gap`. `BlockThemeRenderingTest` and `BlockStylesThemeContractTest` are
extended to the new classes on all shared themes; a viewport test asserts no
horizontal overflow at 360 px.

### Editor and forms

- Insert menu: two `ShortcodeCard`s with form schemas. The `[video]` form has
  the media id (chooser, video files only), poster (chooser, images),
  captions (chooser, `.vtt` only), language, label, caption; the `[audio]`
  form has the id and caption. Choosers filter by `MediaKinds` (list API
  already filters by content type: `MediaListing` type search).
- `mediaInsert.ts` (phase 4's single place a chosen file becomes text):
  chosen video file inserts `[video id=".."]`, audio `[audio id=".."]`,
  `.vtt` is not insertable alone (it is chosen in the video form), everything
  else unchanged.
- Round-trip rule from phase 3 holds: the form preserves attributes it does
  not know (`BlockFormFixturesTest`, new cases in `block-forms.json`,
  parser fixtures only if the grammar changes, which it does not).
- A hand-written `<video>` in a page is kept by the sanitizer under the
  policy above; the editor shows it as raw HTML and does not form-edit it.

### API and MCP parity

- Upload is REST multipart as before; a video up to the media limit uses the
  same `POST .../media` and the response already reports `quota_exceeded`.
- **Import by URL** (`media import` over MCP and the REST import endpoint)
  accepts `video/mp4`, `video/webm`, `audio/mpeg`, `audio/mp4`, `audio/ogg`
  and `.vtt` through the **same SSRF-guarded download** (`RemoteImageFetcher`'s
  policy: public addresses only, ports 80/443, redirects bounded, no
  credentials, timeouts, `readCapped`). Types are recognised by leading bytes
  (ftyp box for MP4/M4A, EBML header for WebM, `ID3`/MPEG frame sync for MP3,
  `OggS` for OGG, `WEBVTT` for captions), never by header or URL, extending
  the `ImageKind`/phase 4 `FetchedDocument` pattern; extension and canonical
  type are then set from the kind. The fetched size cap is the media limit
  below, but **a 90 MB body must not be held in the heap**: the media import
  path streams to a temp file (deleted in `finally`) and hands `MediaUploads`
  a stream; if `MediaUploads.Source` cannot take a stream, the builder adds
  that, not a bigger `byte[]`. An import of HTML or an executable still goes
  through the forbidden-extension rule and is stored as attachment or refused.
- The shortcodes are text, so API entry and page bodies, `[video]` and
  `[audio]` need no new endpoints. `docs/api/README.md` ("Page blocks")
  documents both shortcodes and the media types; the MCP tool description
  for `media import` lists them. `FormBodyParityTest` is untouched (no new
  form field outside the shortcode forms) but runs.

### Upload size, the tunnel and the LAN path

The tunnel's 100 MB body cap applies to a multipart upload through the
public address, form overhead included. Phase 4's 25 MB per-file default
would refuse most video, and raising the one global `uploads.file.maxsize`
to 90 MB would also raise it for images and documents.

**Decision:** add a second global setting, `uploads.av.maxsize` (MB, default
**90**), that replaces `uploads.file.maxsize` for files whose effective kind
is video, audio or captions (captions are tiny; they use the file limit).
90 MB leaves margin under 100 MB for multipart framing. `uploads.dir.maxsize`
(per-blog quota) default rises from 1 GB to **3 GB** (see Questions). The
check lives where `uploads.file.maxsize` is read today (`MediaUploads`,
`FileContentManager` path), the error key is `error.upload.filemax` with the
limit shown being the one that applied, a test pins both defaults, and an
install that set its own values keeps them. Spring's multipart limit
(`1000000000B`) already admits it; `ApiBodyLimitFilter` exempts multipart.

The failure the author would otherwise meet is a dropped connection at 100 MB.
So: the React upload screen shows the effective limit for the chosen file
before sending, and the operator docs (`docker_deployment.md`, a new
"Large uploads" paragraph beside "Behind a tunnel or a proxy") state that
uploads above 90 MB, or any upload an author does not want to push through
the tunnel, go over the LAN: open the admin at the host's LAN address
(`http://<host>:<SITE_HTTP_PORT>`, the same Caddy that the connector points
at) or `curl -F` to that address with an API token, after raising
`uploads.av.maxsize` in Global Config. The builder checks that login, CSRF and
the SPA work on the LAN origin and documents what does not (the site's
absolute URL setting governs generated links, not where an upload may go).
The web-ready advice (re-encode to H.264 / AAC, 1080p at most, about 5 Mbit/s,
`ffmpeg -movflags +faststart` so metadata is at the front and playback
starts before the download ends) goes in the author-facing API doc too.

### Storage and backup growth (operator docs)

`docker_deployment.md` "Backup and restore" and `docs/dev/media.md` get:
media volumes grow by the video size; `backup.sh` tars `mediafiles`/`uploads`
into one `volumes-<timestamp>.tar.gz` and compression does nothing for
MP4/WebM/MP3, so each retained daily backup is roughly the full media size
(retention days times media size on the backups volume). With the
3 GB per-blog quota and the 10-50 blog scale, a host needs disk for media
plus `BACKUP_RETENTION_DAYS` copies; the doc gives that formula and tells
the operator to check `df` on docker1 before enabling video on a site. The
`tar` of live multi-GB files lengthens the backup window; mention it. No
code change to backup in this phase. `docs/dev/media.md` documents Range,
the type table, `uploads.av.maxsize`, and that video has no derived files
(a replace or delete already removes the one file; nothing new to clean).

### Bandwidth and the CDN (note, not code)

Video through the tunnel is served by the home connection, and Cloudflare's
terms restrict serving video through its proxy on plans without a video
product (see Questions). Range support makes seeking cost only the bytes
watched. The servlet sets no `Cache-Control` on media today; the builder adds
`Cache-Control: public, max-age=86400` to **public** video/audio/vtt responses
only if a test shows `Last-Modified` revalidation behaves (private responses
keep `private, no-store`); otherwise leaves caching alone.

## Acceptance criteria

1. `[video id=]` for an uploaded MP4 and a WebM renders the figure above; the
   markup survives `HTMLSanitizer` unchanged; the player has `controls`,
   `preload="metadata"`, `playsinline`, and never `autoplay`.
2. `[video id= poster= captions= lang="de" label="Deutsch"]` adds the poster
   (960 rendition) and one `track`; unresolvable, private, foreign or
   wrong-kind `poster`/`captions` drop only that part; an unresolvable `id`
   renders `""` and the read is reported through `ShortcodeReads`; a blank
   `id` leaves the text as written.
3. `[audio id=]` for MP3, M4A and OGG renders an `<audio controls
   preload="metadata">`; a video id in `[audio]` renders `""`.
4. `[video url="https://youtu.be/..."]` renders exactly what it did (its test
   unchanged and passing).
5. Sanitizer: every refused case in the sanitizer section is refused, every
   allowed one survives; no other element or attribute behaviour changes
   (`HTMLSanitizerTest` existing cases pass untouched).
6. Range: all cases listed under Serving pass; responses to non-AV and
   `?t=`/`?w=` requests are byte-identical to today; a private file answers
   404 to an anonymous reader with or without `Range`.
7. Captions: a `.vtt` upload is served `text/vtt` inline with `nosniff`;
   `MediaResponseHeadersTest` pins it; an uploaded `.html` is still an
   attachment under `sandbox`.
8. CSP: every shipped theme template's policy contains `media-src 'self'`
   and no other `media-src`; the pinned rendering tests changed with it;
   a rendered page of each theme with a `[video]` has a policy that permits
   the player's own-origin source.
9. Styling: on every shared theme (and `site` if present) the figure is
   within its column at 360 px and 1280 px, uses only `--pb-*` with
   fallbacks, and `BlockClassContractTest` passes with the new classes.
10. Limits: with defaults, a 60 MB MP4 uploads, a 60 MB PDF is refused with
    `error.upload.filemax` naming 25 MB, a 95 MB MP4 is refused naming 90 MB,
    an install that set `uploads.file.maxsize` keeps it; the per-blog default
    is 3 GB; the upload screen shows the applicable limit.
11. Import by URL stores an MP4, WebM, MP3, M4A, OGG and VTT from a public
    URL, recognised by bytes; a private-address, non-80/443, redirect-loop,
    oversize (over the media limit, refused at the first byte over), and
    `text/html`-claiming-video response are refused as the image import's
    equivalents are; a 90 MB import never allocates a 90 MB array (test with
    a small heap bound or by asserting the temp-file path is used).
12. The Insert menu shows Video and Audio cards with forms; the media chooser
    inserts `[video id]` for video files and `[audio id]` for audio;
    `block-forms.json` round-trip cases pass in Java and Vitest.
13. Operator docs: `docker_deployment.md` has the large-upload and backup
    growth text; `media.md`, `content-features.md`, `api.md`,
    `docs/api/README.md` and the release notes are updated; the release
    note says the per-blog default rises to 3 GB for installs that never set it.
14. Browser IT (nightly tier, both context paths): a page with a `[video]`
    shows a player, a ranged request returns 206, and seeking does not fail
    (play to a second, set `currentTime`, read it back).
15. All gates green: PMD/CPD/SpotBugs zero, javac lint zero, JaCoCo floors and
    the security-boundary package rule held, diff coverage about 90%.

## Calls I made (Jake to check)

- Native player, same-origin files only; embeds stay the answer for long video.
- No autoplay, loop or muted in any form, even hand-written.
- Separate `uploads.av.maxsize` default 90 MB; documents and images keep 25 MB.
- Per-blog quota default 3 GB.
- One caption track per video; captions only (no chapters).
- Sanitizer `src` admits root-relative `mediaresource/<id>` paths only, via an
  attribute policy; `controls` and `preload` are forced, not merely allowed.
- Multi-range requests are ignored (200), not served as multipart.
- Range applies to video and audio originals only (a stored `video/*` or
  `audio/*` type), not to `.vtt` captions (served whole, as "Serving with
  Range" says; corrected at close, the earlier wording here listed `.vtt`),
  renditions, PDFs or other files.
- Import by URL for AV streams to a temp file instead of a `byte[]`.
- Content type from a fixed extension table; uploaded bytes are not validated
  as playable media.
- Phase 5 needs no SA decision entry: nothing here binds another repository
  (the only external effect is operator docs). It needed one migration after
  all, V064, for the quota raise Jake asked for (see "What Jake said").

## Questions for Jake

1. **Video file size limit.** Recommend **90 MB per video/audio file**
   (separate setting `uploads.av.maxsize`), 25 MB for everything else, so a
   file fits the 100 MB tunnel cap. About 90 MB is roughly 2.5 minutes of
   1080p at 5 Mbit/s or 20 minutes of 720p; longer pieces go to YouTube/Vimeo
   via `[video url=]` or are uploaded over the LAN after raising the limit.
2. **Does uploading video through the public address matter, or is LAN
   upload enough?** Recommend **LAN is fine**: you and Maiia upload at home or
   an agent uses a token against the LAN address; the public path works up
   to 90 MB and the UI says so. This saves building chunked or resumable
   upload, which this spec does not include.
3. **Is audio wanted at all for jakefear.com and maiiavorobiova.com?**
   Recommend **yes, build it**: it is the same code path (about a fifth of
   the work), but if neither site will ever carry audio, drop `[audio]` and
   the MP3/M4A/OGG rows and ship video alone.
4. **Per-blog quota.** Recommend **3 GB default** (from 1 GB) for video. This
   multiplies backup size (see Storage). Check free space on docker1 first;
   if it is tight, keep 1 GB and raise per blog later.
5. **Cloudflare terms.** Cloudflare restricts serving large video through its
   proxy/tunnel on plans without Stream/R2. Recommend **short clips only
   (showreel, a minute or two) served first-party, longer ones embedded**,
   and re-checking Cloudflare's current terms before launch. If you want
   hour-long video first-party, that needs a different delivery path and a
   new spec.
6. **Captions policy.** Recommend **captions optional but encouraged**: the
   form nudges ("add a .vtt for deaf and hard-of-hearing readers") and does
   not block publishing. Say if you want a missing-captions warning like the
   missing-alt-text marker.
7. **`tel:`** is out of scope here (phase 3's `href` rule stands); only
   mentioned because the roadmap's sanitizer note groups protocols. Recommend
   no change.

## What Jake said (2026-11-28)

- Caps: "those are reasonable caps, make them configurable." `uploads.av.maxsize`
  (default 90 MB) and the per-blog quota `uploads.dir.maxsize` (default 3 GB)
  are runtime settings (Global Config, API, MCP). The quota default raise follows
  phase 4's V061 pattern: an install still on the previous default (1024.00) is
  raised; a value the site set is kept.
- `tel:` links: "don't need them to be links" — they stay refused.
- PDF previews: dropped from phase 4, so there is no preview precedent; posters
  are author-chosen images only.
- Later the same day: "lan only is fine" (large uploads go over the LAN; no
  chunked upload) and, on audio, "its fine, I'll barely use this" (audio stays).
- Not explicitly answered: caption nudge, first-party vs embedded clips. The
  recommendations above stand.

## Left to the builder

- Whether `ByteRanges` is a class or two methods; the exact `Content-Length`
  source if `MediaFile.getLength()` can differ from the file.
- Whether `[video]` becomes one dispatching class or two handlers sharing the
  name (it must register once), and the extension-table home (`MediaKinds`
  or phase 4's `DocumentKind`).
- How the handler learns it is rendering for a feed, and the fallback link's
  exact wording (message keys, eight bundles).
- The streaming import's temp-file mechanics and whether `Source` takes a stream.
- Whether to add `Cache-Control` on public AV responses (see above).
- The editor form layout, the exact `ffmpeg` advice text, and the split into
  tasks and worktrees (suggested groups: Range plus headers; sanitizer plus
  CSP; handlers plus styles; editor plus forms; import plus limits plus docs;
  the CSP sweep touches every theme template, so it runs alone and rebases
  nothing: base pinned per `build-and-ci.md`).
