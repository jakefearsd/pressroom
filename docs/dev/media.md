# Media pipeline

Developer notes moved out of `CLAUDE.md` (which is sent with every
request) so they are read only when this area is being changed. Section
names are unchanged, so an older "see CLAUDE.md, <section>" pointer
resolves through the index at the end of `CLAUDE.md`.

## Media Pipeline (Stage 2 Wave 1)
- Rendition ladder (480/960/1600/2400px, JPEG/PNG only, never upscaled) via
  `RenditionSupport`; WebP siblings when `cwebp` is present (feature-detected
  `CwebpEncoder`; the prod Docker image installs it, dev works without).
  `MediaResourceServlet` serves them via `?w=<width>` + `Accept: image/webp`
  negotiation. Renditions are excluded from upload quotas.
- Upload extracts EXIF (`ExifSupport`) and a BlurHash placeholder onto
  `MediaFile`; the GPS coordinates are always recorded
  (the `[map]` shortcode's photo pins read them; DR-8 removed the strip
  setting, migration V068). Upload and regeneration never modify the original, so
  it keeps its GPS block; a crop is the exception: it replaces the original with
  a re-encode that has no EXIF block, and the stored details are kept
  (regenerating leaves the fields alone when the file yields none), and a private directory's photos never reach a
  public map (`MapShortcode` refuses the directory).
- **Decoding is bounded** (`ImageDecoding.read`): the header's width and
  height are read first and an image over 64 megapixels is refused before
  any pixel is decoded (a 1.5 MB PNG can declare 20000x20000, 1.6 GB of
  raster). Such a file is stored and served; it gets no thumbnail,
  renditions or crop, and a WARN says why. Every decode goes through it
  (`ImageDecodingTest` fails on a plain `ImageIO.read(...)` in main code).
- **A content type may be 255 characters** (`ColumnWidths.MEDIA_CONTENT_TYPE`,
  V062). It was 50 until 0.19.0, which refused every Office upload (a `.pptx`
  is 73); `MediaUploads` refuses a longer type before opening the stream.
- **Serving** (`MediaResponseHeaders`): a stored content type is the
  uploader's claim, so every response is `nosniff`; raster images, audio,
  video, PDF and plain text are inline; SVG is inline under a script-free
  `sandbox` CSP; anything else (HTML, XML, JS, unknown) is an `attachment`
  under `sandbox`, so an uploaded page can never run on the site's origin.
- Backfill for pre-pipeline uploads: Maintenance page →
  `MediaFileManager.regenerateRenditions(weblog)`. It rebuilds the `_sm`
  admin thumbnail as well as the ladder, and deletes every derived sibling
  first (once the original has decoded): orientation correction can drop a
  rung the old raster reached, and a leftover rung serves the old pixels.
- **The row and the disk describe the same bytes.**
  - A new upload (`persistNewMediaFile`) writes the file *before* the row
    commits (the id is assigned at construction); a failed write commits no
    row, and a failed commit deletes the just-written file.
  - Replacing content (`updateMediaFile(…, InputStream)`) checks first (`FileContentManager.canReplace`: the file being
    replaced is not counted against the quota twice), then writes, then
    stores the entity; a refusal commits nothing. It deletes the old `_sm`,
    ladder and WebP siblings (`deleteDerivedFilesQuietly`, shared with crop)
    and clears dimensions, blurhash, EXIF and GPS, which an image then gets
    back from its new bytes. The focal point is author-set and kept. The
    edit form's content type falls back to the file name's for a missing or
    `octet-stream` type, as uploads do (`MediaUploads.effectiveContentType`).
    The API's replace operation (`PUT /v1/weblogs/{handle}/media/{id}/content`)
    and the media screen's replace-file input are the way in.
  - Deriving (`updateThumbnail`): an image that cannot be read or decoded
    gets a WARN naming the file and no derived data; a store or commit
    failure propagates to the caller rather than passing as a thumbnail
    problem.
  - `ExifSupport.extract`/`readOrientation` close the stream they are given,
    as `ImageDecoding.read` does (`FileContent.getInputStream()` opens a new
    file descriptor on every call).
- **`MediaFile.originalPath`** is how a custom theme's `/resource/...` URLs
  find the files theme import stored (`ResourceServlet`). The React media
  screen does not edit it, and no setting enables editing it.
- Crop (Stage 2 Wave 2): `MediaFileManager.cropMediaFile` destructively
  re-encodes the original (orientation composed first, atomic temp+move
  write) and regenerates the whole ladder + thumbnail + blurhash; stored
  EXIF fields are kept. Focal point (`MediaFile.focalX/Y`,
  set on MediaFileEdit) emits `object-position` via `#showResponsiveImage`
  only — never into entry content.
- Private directories (`MediaFileDirectory.isPrivate()`, toggled on
  MediaFileView): 404 on the base media path except for logged-in editors of
  the owning weblog (a permission on it **and** the global `login` action:
  a reader demoted from "Can write" keeps its weblog membership but holds no
  `login`), excluded from sitemaps, refused by `[gallery]`. The toggle
  saves the weblog, bumping `lastModified`: that, not
  `CacheManager.invalidate`, is what expires cached galleries and the
  cached sitemap. `[image id=..]` refuses the same way (renders nothing):
  the id is global, so it also refuses another weblog's file, the rule the
  API applies to `featuredImageId`. A pure
  visibility flag with no bypass of any kind. The share-link feature that
  once punched a tokened hole through it (a `ShareController` and the
  `roller_share_link` table) is gone and not coming back. <!-- rebrand:keep -->
- **Alt text (W4): `MediaFile.altText`.** Before W4 every alt fell back to
  `MediaFile.getName()`, the filename. The chain:
  - `ImageShortcode`: an `alt` attribute **present** on the shortcode wins
    verbatim, *including empty* (`[image id=".." alt=""]` means decorative).
    Only an **absent** attribute falls to `altText`, then the caption (body
    or `caption` attribute, as plain text: markup removed, whitespace
    collapsed), then the filename as words.
  - `GalleryMarkup`: `altText` → `description` (the figure's caption) →
    filename as words (no per-image override attribute).
  - At the `altText` link, **blank counts as absent** at both sites — an
    author who clears the edit field did not declare the image decorative,
    and the field cannot express that. Deliberately unlike the
    shortcode-attribute link.
  - `firstNonBlank` returns `""`, never null (null once rendered a literal
    `alt="null"` in `GalleryMarkup`).
  - "Filename as words" is `GalleryMarkup.fileNameAsAlt`: the extension and
    the `-`/`_` separators are stripped, so `IMG_2034.jpg` reads "IMG 2034".
  - **The filename stays the last fallback rather than `alt=""`**: empty alt
    asserts "decorative", wrong for a photograph, and would hide undescribed
    images from the marker.
- **The media library (React; it was `MediaFileView.jsp`) renders the "no alt text" marker** for both the
  unpaged folder-browse view and search results. Its
  gate trims, so whitespace-only alt text counts as missing,
  matching the renderer's `isNotBlank`.
- **Alt text is deliberately absent from the upload form**: it is per-image;
  one shared box across a thirty-file batch writes thirty wrong descriptions
  the marker then reports as done.
- **`#showResponsiveImage`'s `$alt` stays caller-supplied.** Theme callers
  pass `$entry.title` for a featured image — right in a card context, not
  the file's own description. Do not "unify" it.
- **Bulk upload (W4) was a form change only.** The upload endpoint
  always bound `MultipartFile[]` and looped; the five-file ceiling was five
  `<input type="file">` elements. Now one `multiple` input plus a drop zone;
  `spring.servlet.multipart.max-request-size` is 1,000,000,000 B (parsed lazily since phase 5: see
  "Video, audio and captions"). The add form's inert
  Name field went too (overwritten by the uploaded filename).
  **A batch is not a transaction**: `createMediaFile` reports quota and
  forbidden-extension refusals per file *without throwing*, so the
  `MediaUploads` snapshots `PressroomMessages.getErrorCount()` around each call,
  and a partly-failed batch shows both what landed and what did not.
- **`MediaFile.sharedForGallery` / `pressroom_mediafile.is_public` are gone** (`V024`).
- "New entry from media" (`useMediaPrefill` in `EntryEditor.tsx`) seeds the draft with what the chooser
  inserts (`mediaInsertText`): `[image id=".."]` for an image, `[file id=".."]`
  for anything else, never hand-built `<img>` or `<a>` markup, so alt text, the
  rendition ladder and the download card arrive through the normal path.
- **`MediaFile.contentHash` (V032)** is SHA-256 lower-case hex, set from the bytes as they stream
  to disk in `persistNewMediaFile` (a `DigestInputStream`, so no upload is held in memory). It is
  cleared by `updateMediaFile(…, InputStream)` and `cropMediaFile`, since the file is no longer the
  bytes it was imported as. `MediaImports` matches per directory by it, and a file without one
  (from before V032) is simply not matched. There is no unique constraint, so two concurrent
  identical imports can both store.

## No document previews

A `[file]` card shows its type icon for every kind of file, PDFs included:
Pressroom renders no document previews (Jake's ruling in Sites phase 4; the
spec's first-page thumbnail was dropped). The dormant support phase 4 had built
for one is gone: no `_pv` sibling file, no `?pv=true` serving branch (the
parameter is ignored, so such a URL serves the original under the usual refusal
rules; `MediaResourceServletPvParameterTest`), no preview URL on
`URLStrategy` or `MediaFileWrapper`.

## Video, audio and captions (Sites phase 5)

Spec: `docs/superpowers/specs/2026-11-28-sites-phase5-video-audio-design.md`.

**`MediaKinds` is the one table** of what an author may upload as a player
file, by stored content type first, then the file name's last extension:

| Kind | Canonical stored type | Also accepted as stated type | Extensions |
|---|---|---|---|
| VIDEO | `video/mp4` | `video/x-m4v` | `mp4`, `m4v` |
| VIDEO | `video/webm` | | `webm` |
| AUDIO | `audio/mpeg` | `audio/mp3`, `audio/x-mp3` | `mp3` |
| AUDIO | `audio/mp4` | `audio/x-m4a`, `audio/m4a` | `m4a` |
| AUDIO | `audio/ogg` | `audio/x-vorbis+ogg`, `audio/opus`; `application/ogg` on an Ogg name | `ogg`, `oga`, `opus` |
| CAPTIONS | `text/vtt` | `text/plain` on a `.vtt` | `vtt` |

- The extension decides only when the stated type is missing, blank,
  `application/octet-stream` or `application/ogg`. Any other stated type is
  never rescued by the name: `text/html` named `clip.mp4` is no kind, and
  `text/plain` on a video or audio name stays no kind. `text/plain` on a
  `.vtt` is captions, because browsers commonly send it.
- **Stored under the canonical type.** Every upload path, the content
  replacement and the import by URL store a player file under the table's
  canonical type, whatever alias was sent (`MediaUploads.effectiveContentType`:
  `application/ogg` on a `.ogg` is `audio/ogg`, `audio/x-m4a` is `audio/mp4`,
  `text/plain` on a `.vtt` and `text/vtt; charset=utf-8` are `text/vtt`). The
  players read the stored type with no name and Range reads it alone, so an
  `application/ogg` stored as sent would never play or seek. `video/ogg` and
  `audio/aac` are deliberately not in the table. The admin's
  `mediaKindOf` (`screens/media/shared.ts`) is a hand mirror, pinned by tests.
- **Byte ranges** (`MediaResourceServlet.serveRangeable`, `ByteRanges`) apply
  only to an original (no `?t=`, no ladder `?w=`) whose stored type is any
  `video/*` or `audio/*`; the name is never consulted. They run after every
  refusal (unknown id, another weblog's, a private folder to someone who may
  not edit: all 404, with or without `Range`) and after the 304 check.
  Decisions: a single range only (`a-b`, `a-`, `-n`); a comma list, several
  `Range` header lines (joined, so they read as a list), another unit or
  anything malformed is a plain 200 with `Accept-Ranges: bytes`; `If-Range`
  matches only an HTTP date equal to the file's Last-Modified second (an
  ETag form never matches); a start at or past the end is 416 with
  `Content-Range: bytes */N`; no `Cache-Control` is added (the editor's copy
  of a private file keeps `private, no-store`). The length is the file's
  size on disk, so a stale `MediaFile.length` can neither cut a reply short
  nor let a range reach past the file; the row's length is used only when
  no stored file can be found (`lengthOnDisk`), which a real request never
  reaches because `getMediaFile(id, true)` 404s first. The stream is opened
  inside `send`'s guard: a file gone since its length was taken is a 500,
  never a 206 with no body. A `.vtt` is served whole (it is small), inline
  as `text/vtt` with `nosniff` (`MediaResponseHeaders.PASSIVE`).
- **Limits** (`UploadLimits`, the one rule): video and audio answer to
  `uploads.av.maxsize` (90 MB: under the Cloudflare tunnel's 100 MB body
  limit), everything else, captions included, to `uploads.file.maxsize`
  (25 MB). The AV limit applied and reported in `meta` is at most
  `UploadLimits.MULTIPART_CAP_BYTES`, the multipart parser's 1,000,000,000 B
  (953.67 MB; `UploadLimitDefaultsTest` pins it to `application.properties`),
  and Global Config refuses a larger value (`config.aboveUploadCap`). A stored
  limit that is not a number reads as the shipped default. Multipart parsing
  is lazy (`spring.servlet.multipart.resolve-lazily`), so a body over the
  parser's limit fails inside the API and `ApiExceptionHandler` answers 413
  `upload.tooLarge`; eagerly it failed before a handler was chosen, where the
  API's advice is never asked, and the reader got Tomcat's bare 413. An
  operator who overrides Spring's multipart limits at deploy time is not
  seen by `MULTIPART_CAP_BYTES`.
- **Quota**: the per-blog default (`uploads.dir.maxsize`) is 3072 MB. V064
  raises a stored `1024.00` (phase 4's default) to `3072.00` and keeps any
  other value; renditions stay outside the quota.
- **No derived files for video or audio**: no thumbnail, rendition or poster
  frame is made (posters are author-chosen images), so replacing or deleting
  the file removes the one file there is.
- **Captions are inline** text served from the media route, referenced by the
  player's `<track>`; only a CAPTIONS-kind file is accepted as `captions=`.
- **Preview of a custom-domain blog**: its players' URLs become the preview's
  media route (`PreviewRendering`; `routing.md`, "Virtual hosts"), because the
  preview runs on the main address where `/mediaresource/<id>` is not served.
- **Import by URL streams** (`RemoteImageFetcher.fetchMedia`): the body goes
  to a temp file in the fetcher's private owner-only directory while it is
  hashed, never into memory; its first 4,096 bytes (`AvKind`) choose the cap
  (the AV or the file limit) and the deadline. Images and documents keep the
  30 s whole-fetch deadline; video and audio get `Policy.avDeadline`, 30 s
  plus the AV limit at 1 MiB/s, at most 90 s (90 MB reaches the cap). The cap
  keeps the whole fetch inside the Cloudflare tunnel's 100 s request limit, so
  a client never sees a 524 while the server goes on storing; a source slower
  than about 1 MB/s cannot deliver a 90 MB file in time (use the LAN upload).
  The fetch starts on the AV allowance and the request's alarm is brought
  forward to 30 s from the start as soon as the first bytes show anything
  else, so a document whose first bytes are slow (a stalled redirect chain)
  may take up to the AV allowance, never more; the per-read socket timeout
  (30 s) still ends a stalled read. `AvKind` takes the EBML magic for WebM,
  and Matroska (`.mkv`) starts with the same bytes, so an imported `.mkv` is
  stored as `video/webm` under a `.webm` name; a browser that cannot play it
  shows the player's own error (accepted: telling them apart means reading
  the EBML DocType, for a format the upload rules never named). `MediaImports` closes the
  `FetchedFile`, deleting it, once the import is decided.
