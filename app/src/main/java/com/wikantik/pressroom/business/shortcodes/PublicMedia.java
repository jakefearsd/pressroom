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
package com.wikantik.pressroom.business.shortcodes;

import java.util.function.Function;
import java.util.function.Supplier;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.MediaFileManager;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.pojos.MediaFile;
import com.wikantik.pressroom.pojos.MediaFileDirectory;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.wrapper.MediaFileWrapper;

/**
 * A media id written into content ({@code [image id=..]}, a block's
 * {@code image=} or {@code file=}) resolved to a file the content may show.
 * The id is global, so it can name any weblog's file: only the content's own
 * weblog's files outside every private directory resolve, the rule the API
 * applies to featuredImageId and [gallery] applies to a private directory.
 */
final class PublicMedia {

    private static final Logger log = LoggerFactory.getLogger(PublicMedia.class);

    private PublicMedia() {
    }

    /** {@link #file} that must also be an image. */
    static MediaFileWrapper image(Weblogger weblogger, Weblog weblog, String id, ShortcodeReads reads) {
        return resolve(weblogger, weblog, id, true, reads);
    }

    /** {@link #file} of any kind. */
    static MediaFileWrapper file(Weblogger weblogger, Weblog weblog, String id, ShortcodeReads reads) {
        return resolve(weblogger, weblog, id, false, reads);
    }

    /**
     * The files of the weblog's public directory {@code directoryName}, as {@code reader} reads them,
     * or null when the directory cannot be shown: it does not exist, it is private (its files are for
     * the weblog's own editors, and a public page showing them or their photo coordinates would leak
     * exactly what the private flag protects), or the lookup or {@code reader} threw. A failure is
     * reported to {@code reads} as a degraded render, which is never kept. The caller decides what
     * null means; both shortcodes that use this leave their own text as written, so a broken tag stays
     * visible to the author and only the log says why.
     *
     * @param what the shortcode and attribute for the log lines, such as {@code "[gallery] shortcode dir"}
     * @param mediaFiles asked inside the guard, so a lazy proxy that fails costs the render and not the page
     */
    static <T> T inPublicDirectory(Supplier<MediaFileManager> mediaFiles, Weblog weblog, String directoryName,
                                   String what, ShortcodeReads reads, Function<MediaFileDirectory, T> reader) {
        try {
            MediaFileDirectory directory = mediaFiles.get().getMediaFileDirectoryByName(weblog, directoryName);
            if (directory == null) {
                log.debug("{} \"{}\" does not exist in weblog {}", what, directoryName, weblog.getHandle());
                return null;
            }
            if (directory.isPrivate()) {
                log.debug("{} \"{}\" is private; not showing it", what, directoryName);
                return null;
            }
            return reader.apply(directory);
        } catch (Exception e) {
            log.warn("{} \"{}\" could not be resolved", what, directoryName, e);
            reads.readFrom(null);
            return null;
        }
    }

    /**
     * The weblog's public media file with this id, wrapped for rendering, or
     * null: a blank id, no weblog, an unknown id, a non-image when
     * {@code imagesOnly}, another weblog's file, or one in a private
     * directory. The owner is reported to {@code reads} before the checks,
     * refusal included, so the render cache keeps nothing that read another
     * weblog; a lookup that throws reports null (a degraded render, never
     * kept).
     */
    private static MediaFileWrapper resolve(Weblogger weblogger, Weblog weblog, String id, boolean imagesOnly,
                                            ShortcodeReads reads) {
        if (StringUtils.isBlank(id) || weblog == null) {
            return null;
        }
        try {
            MediaFile mediaFile = weblogger.getMediaFileManager().getMediaFile(id);
            if (mediaFile == null) {
                log.debug("Media id {} names no media file", id);
                return null;
            }
            Weblog owner = ownerOf(mediaFile);
            reads.readFrom(owner);
            if (imagesOnly && !mediaFile.isImageFile()) {
                log.debug("Media id {} is not an image media file", id);
                return null;
            }
            if (owner == null || !weblog.getId().equals(owner.getId()) || isPrivate(mediaFile)) {
                log.debug("Media id {} is not a public media file of weblog {}", id, weblog.getHandle());
                return null;
            }
            return MediaFileWrapper.wrap(mediaFile, weblogger.getUrlStrategy(), weblogger);
        } catch (WebloggerException | RuntimeException e) {
            // a display path: any failure renders without the media, never breaks the page
            log.warn("Could not resolve media file {}", id, e);
            reads.readFrom(null);
            return null;
        }
    }

    /**
     * The weblog that owns a media file: its directory's, falling back to
     * the file's own field (the shape {@code WeblogOwnership.mediaFile}
     * uses; business code cannot import it, and it swallows exceptions).
     */
    private static Weblog ownerOf(MediaFile mediaFile) {
        MediaFileDirectory directory = mediaFile.getDirectory();
        return directory != null && directory.getWeblog() != null ? directory.getWeblog() : mediaFile.getWeblog();
    }

    private static boolean isPrivate(MediaFile mediaFile) {
        return mediaFile.getDirectory() != null && mediaFile.getDirectory().isPrivate();
    }
}
