/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 *  contributor license agreements.  The ASF licenses this file to You
 * under the Apache License, Version 2.0 (the "License"); you may not
 * use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.  For additional information regarding
 * copyright in this work, please see the NOTICE file in the top level
 * directory of this distribution.
 */

package com.wikantik.pressroom.ui.rendering.servlets;

import com.wikantik.pressroom.business.FilePathException;
import com.wikantik.pressroom.business.FileNotFoundException;
import java.io.UncheckedIOException;
import java.io.IOException;
import java.io.FilterOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Enumeration;
import java.util.Objects;
import java.util.function.Supplier;

import jakarta.servlet.ServletConfig;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.business.FileContentManager;
import com.wikantik.pressroom.business.RenditionSupport;
import com.wikantik.pressroom.pojos.FileContent;
import com.wikantik.pressroom.pojos.MediaFile;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.ui.rendering.util.ModDateHeaderUtil;
import com.wikantik.pressroom.ui.rendering.util.WeblogMediaResourceRequest;

/**
 * Serves media files uploaded by users.
 * 
 * Since we keep resources in a location outside of the webapp context we need a
 * way to serve them up. This servlet assumes that resources are stored on a
 * filesystem in the "uploads.dir" directory.
 */
public class MediaResourceServlet extends WeblogRequestServlet<WeblogMediaResourceRequest> {

    private static final long serialVersionUID = 1L;

    private static final Logger log = LoggerFactory.getLogger(MediaResourceServlet.class);

    private final transient Weblogger weblogger;

    /**
     * Constructed by {@code ServletRegistrationConfig} with the (lazily
     * resolved) business-tier facade; there is no default constructor on
     * purpose, so the dependency is visible at the one place this servlet is
     * built.
     */
    public MediaResourceServlet(Weblogger weblogger) {
        this.weblogger = weblogger;
    }

    @Override
    public void init(ServletConfig config) throws ServletException {

        super.init(config);
        log.info("Initializing MediaResourceServlet");

    }

    @Override
    WeblogMediaResourceRequest parseRequest(HttpServletRequest request) throws WebloggerException {
        return new WeblogMediaResourceRequest(weblogger, request);
    }

    /**
     * Handles requests for user uploaded media file resources.
     */
        @Override
    void serve(HttpServletRequest request, HttpServletResponse response,
            WeblogMediaResourceRequest resourceRequest, Weblog weblog)
            throws ServletException, IOException {

        MediaFile mediaFile = servableMediaFile(resourceRequest, weblog, response);
        if (mediaFile == null) {
            return;
        }

        // A ?w= URL serves different bytes and a different Content-Type
        // depending on the request's Accept header (webp sibling vs raster
        // rendition), so any shared cache must key on that header. Set before
        // the 304 branch below so revalidation responses carry it too.
        boolean renditionRequest = RenditionSupport.ladderWidths()
                .contains(resourceRequest.getWidth());
        if (renditionRequest) {
            response.setHeader("Vary", "Accept");
        }

        // Respond with 304 Not Modified if it is not modified.
        long resourceLastMod = mediaFile.getLastModified();
        if (ModDateHeaderUtil.respondIfNotModified(request, response,
                resourceLastMod)) {
            return;
        }
        ModDateHeaderUtil.setLastModifiedHeader(response, resourceLastMod);

        // Byte ranges (seeking, Safari's playback) only for a video or audio
        // original, and only now: every refusal and the 304 above come first,
        // so a refused request never learns the file's length.
        boolean original = !resourceRequest.isThumbnail() && !renditionRequest;
        if (original && rangeable(mediaFile.getContentType())) {
            response.setContentType(MediaResponseHeaders.apply(response, mediaFile.getContentType()));
            serveRangeable(request, response, weblog, mediaFile);
            return;
        }

        Served served = null;
        if (resourceRequest.isThumbnail()) {
            served = thumbnail(mediaFile);
        } else if (renditionRequest) {
            served = rendition(request, weblog, mediaFile, resourceRequest.getWidth());
        }
        if (served == null) {
            served = new Served(mediaFile.getContentType(), mediaFile.getInputStream());
        }
        // The type is the uploader's claim: never sniffed, and anything that
        // could run script on this origin is sandboxed (MediaResponseHeaders).
        response.setContentType(MediaResponseHeaders.apply(response, served.contentType()));

        serve(served.stream(), mediaFile, response);
    }

    /**
     * The media file the request names, when this weblog may serve it to
     * this requester; otherwise null, with the 404 already sent. The three
     * refusals answer alike: an unknown id, a file of another weblog, and a
     * private file asked for by someone who may not edit the weblog.
     */
    private MediaFile servableMediaFile(WeblogMediaResourceRequest resourceRequest, Weblog weblog,
            HttpServletResponse response) throws IOException {
        MediaFile mediaFile;
        try {
            mediaFile = weblogger.getMediaFileManager().getMediaFile(resourceRequest.getResourceId(),
                    true);
        } catch (Exception ex) {
            // still not found? then we don't have it, 404.
            log.debug("Unable to get resource", ex);
            RenderingServletUtils.sendNotFound(response);
            return null;
        }
        if (mediaFile == null || mediaFile.getLastUpdated() == null) {
            log.debug("No servable media file {}", resourceRequest.getResourceId());
            RenderingServletUtils.sendNotFound(response);
            return null;
        }

        // A media file is only addressable through its own weblog's URL
        // space. The id lookup above is global, so without this check any
        // media id would be fetchable through any weblog handle (and the
        // ?t=/?w= variants below with it). Respond exactly as for an
        // unknown id. The directory's weblog is the authority here -- it is
        // also where the manager reads the bytes from.
        Weblog owningWeblog = mediaFile.getDirectory() == null
                ? null : mediaFile.getDirectory().getWeblog();
        if (!weblog.equals(owningWeblog)) {
            log.debug("media file {} does not belong to weblog {}", resourceRequest.getResourceId(),
                    weblog.getHandle());
            RenderingServletUtils.sendNotFound(response);
            return null;
        }

        // A private directory's files are not served publicly at all. The
        // one exception is the owning weblog's own editors:
        // the media-library screens render their thumbnails through this
        // path, and an author must be able to see the photos they just
        // marked private. Those responses are marked private/no-store so no
        // shared cache can replay an editor's copy to an anonymous reader.
        if (mediaFile.getDirectory().isPrivate()) {
            if (!WeblogEditors.requesterMayEdit(weblog, weblogger.getUserManager())) {
                log.debug("media file {} is in a private directory; not serving it on the base path",
                        resourceRequest.getResourceId());
                RenderingServletUtils.sendNotFound(response);
                return null;
            }
            response.setHeader("Cache-Control", "private, no-store");
        }
        return mediaFile;
    }

    /** The bytes to send and the type they are sent as. */
    private record Served(String contentType, InputStream stream) {
    }

    /**
     * The file's thumbnail, or null (the original is served) when it has none
     * or it cannot be read. A file with no stored thumbnail is the normal
     * case for every non-image upload and every image ImageIO cannot decode:
     * {@code getThumbnailInputStream()} answers null without throwing.
     */
    private static Served thumbnail(MediaFile mediaFile) {
        try {
            InputStream thumbnail = mediaFile.getThumbnailInputStream();
            return thumbnail == null ? null : new Served("image/png", thumbnail);
        } catch (Exception e) {
            if (log.isDebugEnabled()) {
                log.debug("ERROR loading thumbnail for {}", mediaFile.getId(), e);
            } else {
                log.warn("ERROR loading thumbnail for {}", mediaFile.getId());
            }
            return null;
        }
    }

    /**
     * A ladder width's rendition: its webp sibling when the reader takes
     * webp and one was generated, else the raster rendition, else null (the
     * original is served). Only a ladder width reaches here; any other ?w=
     * value (including a syntactically valid width Pressroom never
     * generates) falls straight through to the original.
     */
    private Served rendition(HttpServletRequest request, Weblog weblog, MediaFile mediaFile, int width) {
        FileContentManager cmgr = weblogger.getFileContentManager();

        if (acceptsWebp(request)) {
            try {
                FileContent webp = cmgr.getFileContent(weblog, mediaFile.getId() + "_" + width + ".webp");
                return new Served("image/webp", webp.getInputStream());
            } catch (FileNotFoundException | FilePathException | UncheckedIOException e) {
                // no webp sibling (cwebp unavailable at generation time, or
                // this width was never generated) -- fall through
                log.debug("No webp rendition for {} at width {}", mediaFile.getId(), width);
            }
        }

        try {
            FileContent rendition = cmgr.getFileContent(weblog, mediaFile.getId() + "_" + width);
            return new Served(mediaFile.getContentType(), rendition.getInputStream());
        } catch (FileNotFoundException | FilePathException | UncheckedIOException e) {
            // rendition was never generated (narrower than the original,
            // or generation failed) -- 404-safe fallback to the original
            log.debug("No {}w rendition for {}; serving original", width, mediaFile.getId());
            return null;
        }
    }

    /**
     * Whether a file stored as {@code contentType} answers byte ranges: a
     * video or audio type, judged on the stored type alone, never on the
     * file's name (a page uploaded as {@code clip.mp4} is still a page).
     * Captions ({@code text/vtt}) are small and always sent whole.
     */
    static boolean rangeable(String contentType) {
        if (contentType == null) {
            return false;
        }
        String base = MediaResponseHeaders.baseType(contentType);
        return base.startsWith("video/") || base.startsWith("audio/");
    }

    /**
     * A video or audio original: the whole file with its length, one slice
     * of it (206), or 416 for a range past its end. The length is the file's
     * on disk, so a stale row can neither cut a reply short nor let a range
     * reach past the file; the row's length is used only when there is no
     * stored file to measure.
     */
    private void serveRangeable(HttpServletRequest request, HttpServletResponse response, Weblog weblog,
            MediaFile mediaFile) throws IOException {
        long length = lengthOnDisk(weblog, mediaFile);
        response.setHeader("Accept-Ranges", "bytes");
        ByteRanges.Decision decision = ByteRanges.decide(rangeHeader(request),
                request.getHeader("If-Range"), length, mediaFile.getLastModified());
        switch (decision) {
            case ByteRanges.Slice slice -> {
                response.setStatus(HttpServletResponse.SC_PARTIAL_CONTENT);
                response.setHeader("Content-Range",
                        "bytes " + slice.first() + "-" + slice.last() + "/" + length);
                response.setContentLengthLong(slice.length());
                send(mediaFile::getInputStream, mediaFile, response, slice.first(), slice.length());
            }
            case ByteRanges.Unsatisfiable _ -> {
                response.setStatus(HttpServletResponse.SC_REQUESTED_RANGE_NOT_SATISFIABLE);
                response.setHeader("Content-Range", "bytes */" + length);
                response.setContentLength(0);
            }
            case ByteRanges.Whole _ -> {
                response.setContentLengthLong(length);
                send(mediaFile::getInputStream, mediaFile, response, 0, Long.MAX_VALUE);
            }
        }
    }

    /**
     * The Range header, or null for none. Several Range lines are, in effect, a multi-range request, which
     * is answered whole: they are joined with commas, as RFC 9110 reads repeated list headers, so {@link
     * ByteRanges} sees the comma and decides {@code Whole}.
     */
    private static String rangeHeader(HttpServletRequest request) {
        Enumeration<String> lines = request.getHeaders("Range");
        if (!lines.hasMoreElements()) {
            return null;
        }
        String first = lines.nextElement();
        if (!lines.hasMoreElements()) {
            return first;
        }
        StringBuilder joined = new StringBuilder(first);
        while (lines.hasMoreElements()) {
            joined.append(',').append(lines.nextElement());
        }
        return joined.toString();
    }

    /** The stored file's size, or the row's length when no stored file can be found. */
    private long lengthOnDisk(Weblog weblog, MediaFile mediaFile) {
        try {
            return weblogger.getFileContentManager().getFileContent(weblog, mediaFile.getId()).getLength();
        } catch (FileNotFoundException | FilePathException | UncheckedIOException e) {
            log.debug("No stored file to measure for {}; using its recorded length", mediaFile.getId());
            return mediaFile.getLength();
        }
    }

    /** Copies the whole stream to the reader and closes it; a reader who leaves is not an error. */
    private static void serve(InputStream resourceStream, MediaFile mediaFile, HttpServletResponse response)
            throws IOException {
        send(() -> resourceStream, mediaFile, response, 0, Long.MAX_VALUE);
    }

    /**
     * Opens the stream, copies {@code count} bytes of it from {@code skip} on
     * to the reader and closes it. A reader who leaves is not an error; a file
     * that cannot be opened or read (gone since its length was taken) is a 500
     * while nothing has been sent yet, never a 206 that promised bytes.
     */
    private static void send(Supplier<InputStream> resource, MediaFile mediaFile, HttpServletResponse response,
            long skip, long count) throws IOException {
        // make sure stream to resource file is closed
        try (InputStream in = Objects.requireNonNull(resource.get(), "no stored file")) {
            OutputStream out = new ReaderOutput(response.getOutputStream());
            ByteRanges.copy(in, out, skip, count);
            out.close();
        } catch (ReaderGone gone) {
            readerWentAway(mediaFile, gone);
        } catch (IOException | RuntimeException ex) {
            log.error("ERROR serving media file {}", mediaFile.getId(), ex);
            if (!response.isCommitted()) {
                response.reset();
                response.sendError(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
            }
        }
    }

    /**
     * A write to the reader failed: they left mid-file (Tomcat's
     * ClientAbortException), which is routine on a gallery page and not a
     * server error. A failure to READ the file still reaches the ERROR above.
     */
    private static void readerWentAway(MediaFile mediaFile, ReaderGone gone) {
        log.debug("Reader went away while media file {} was being served: {}", mediaFile.getId(),
                String.valueOf(gone.getCause()));
    }

    /** A write to the reader failed, as opposed to a read of the file. */
    private static final class ReaderGone extends IOException {
        private static final long serialVersionUID = 1L;

        ReaderGone(IOException cause) {
            super(cause);
        }
    }

    /** The reader's stream, its failures told apart from the file's as {@link ReaderGone}. */
    private static final class ReaderOutput extends FilterOutputStream {

        ReaderOutput(OutputStream reader) {
            super(reader);
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            try {
                out.write(b, off, len);
            } catch (IOException gone) {
                throw new ReaderGone(gone);
            }
        }

        @Override
        public void close() throws IOException {
            try {
                out.close();
            } catch (IOException gone) {
                throw new ReaderGone(gone);
            }
        }
    }

    /**
     * True if the request's {@code Accept} header indicates the client will
     * take {@code image/webp} (Chrome/Firefox/Edge send this on every image
     * request; browsers that don't understand WebP simply omit it).
     */
    private static boolean acceptsWebp(HttpServletRequest request) {
        String accept = request.getHeader("Accept");
        return accept != null && accept.contains("image/webp");
    }

}
