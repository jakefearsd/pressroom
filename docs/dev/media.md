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
  `MediaFile`; `uploads.exif.stripGps` (default on) nulls GPS coordinates
  before persist. The original file on disk is never modified.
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
    The edit form's **Replace file** input (`uploadedFile`, restored after
    the Struts-era rework dropped it; `MediaJspStructureTest` pins it) is
    the only way in: the API has no replace operation.
  - Deriving (`updateThumbnail`): an image that cannot be read or decoded
    gets a WARN naming the file and no derived data; a store or commit
    failure propagates to the caller rather than passing as a thumbnail
    problem.
  - `ExifSupport.extract`/`readOrientation` close the stream they are given,
    as `ImageDecoding.read` does (`FileContent.getInputStream()` opens a new
    file descriptor on every call).
- **`MediaFile.originalPath`** is how a custom theme's `/resource/...` URLs
  find the files theme import stored (`ResourceServlet`). The edit form shows
  it, and `MediaFileBean.copyTo` copies it, only under
  `mediafile.originalPathEdit.enabled` (default off).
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
  once punched a tokened hole through it (`ShareController`,
  `roller_share_link`) is gone and not coming back. <!-- rebrand:keep -->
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
- **The media library (React; `MediaFileView.jsp` before wave 2) renders the "no alt text" marker from TWO `c:forEach`
  loops**: `childFiles` (primary — the unpaged folder-browse view an author
  sees on every visit) and `pager.items` (`MediaFileViewController` sets
  `pager` only in `mediaFileView!search.rol`, so only after a search). Its
  gate uses `fn:trim` so whitespace-only alt text counts as missing,
  matching the renderer's `isNotBlank`, not EL's `empty`.
- **Alt text is deliberately absent from the upload form**: it is per-image;
  one shared box across a thirty-file batch writes thirty wrong descriptions
  the marker then reports as done.
- **`#showResponsiveImage`'s `$alt` stays caller-supplied.** Theme callers
  pass `$entry.title` for a featured image — right in a card context, not
  the file's own description. Do not "unify" it.
- **Bulk upload (W4) was a form change only.** `MediaFileAddController.save`
  always bound `MultipartFile[]` and looped; the five-file ceiling was five
  `<input type="file">` elements. Now one `multiple` input plus a drop zone;
  `spring.servlet.multipart.max-request-size` is 1GB. The add form's inert
  Name field went too (overwritten by the uploaded filename right after
  `bean.copyTo`).
  **A batch is not a transaction**: `createMediaFile` reports quota and
  forbidden-extension refusals per file *without throwing*, so the
  controller snapshots `PressroomMessages.getErrorCount()` around each call,
  and a partly-failed batch shows both what landed and what did not.
- **`MediaFile.sharedForGallery` / `pressroom_mediafile.is_public` are gone** (`V024`).
- "New entry from media" (`useMediaPrefill` in `EntryEditor.tsx`, once
  `EntryAddWithMediaFileController`) seeds the draft with what the chooser
  inserts (`mediaInsertText`): `[image id=".."]` for an image, `[file id=".."]`
  for anything else, never hand-built `<img>` or `<a>` markup, so alt text, the
  rendition ladder and the download card arrive through the normal path.
- **`MediaFile.contentHash` (V032)** is SHA-256 lower-case hex, set from the bytes as they stream
  to disk in `persistNewMediaFile` (a `DigestInputStream`, so no upload is held in memory). It is
  cleared by `updateMediaFile(…, InputStream)` and `cropMediaFile`, since the file is no longer the
  bytes it was imported as. `MediaImports` matches per directory by it, and a file without one
  (from before V032) is simply not matched. There is no unique constraint, so two concurrent
  identical imports can both store.

## Document previews (`_pv`): DORMANT

Sites phase 4 built the storage and serving half of a PDF's first-page
preview; the renderer that would write it is **parked** (an in-process PDFBox
render of an untrusted file could not be bounded in memory; Jake to choose a
child-process renderer or dropping previews). **Nothing writes a `_pv` file in
0.19.0**, so every `[file]` card shows its type icon and `?pv=true` answers 404.
What exists, ready for a renderer:

- **Storage.** `PreviewFiles`: a JPEG stored as the derived sibling
  `<mediaId>_pv` beside the original, written through `saveFileContent` (temp
  file, then move). It is derived data like `_sm` and the ladder:
  `deleteDerivedFilesQuietly` deletes it on replace, crop and delete, so it
  never describes bytes the row no longer has.
- **Serving.** `?pv=true` on the media URL (`WeblogMediaResourceRequest.isPreview`;
  `?t=true` wins when both are set) serves the `_pv` file as `image/jpeg` through
  the same `MediaResponseHeaders.apply`. A missing preview is a 404, never the
  original (an `<img>` must not be handed a PDF), decided **before** the 304
  check so a revalidation cannot answer for a preview that is gone. A private
  directory answers 404 on the base path for `?pv=true` exactly as for `?t=true`.
- **Use.** `MediaFileWrapper.getPreviewURL()` (null without a stored preview;
  `URLStrategy.getMediaFilePreviewURL`); `FileShortcode` shows it as
  `img alt=""` in the card's thumbnail, with no link around it.

**Preconditions for any future renderer** (from the parked attempt's review):

- Render untrusted PDFs in a **memory-capped child process** (its own `-Xmx`,
  a hard kill on a deadline), never in the app's JVM: object streams and
  cross-reference streams are decoded whole at load, before any per-image
  check can run, and concurrent decoded streams are not bounded by a
  per-stream cap. Reuse `ImageDecoding.MAX_PIXELS` for the page raster bound.
- **Bump the media row's `lastUpdated`** (or serve the `_pv` file's own mtime)
  when writing a preview: the servlet's 304 uses the row's date, so a stale
  preview would otherwise be revalidated forever.
- **Bump `weblog.lastModified`** when a preview lands: a page rendered while the
  preview was missing is cached with the icon card, and only `lastModified`
  expires it (`WeblogPageCache`).
- Write only from bytes the row still describes (check the content hash or
  `lastUpdated` after rendering), and on any failure keep the icon and log a
  WARN naming the file (acceptance criterion 2, unmet until then).
