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

import java.util.List;
import java.util.Map;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.pojos.MediaFile;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.wrapper.MediaFileWrapper;

/**
 * The built-in {@code [gallery dir="Name" row="260" max="0"]} shortcode:
 * renders every image in the entry's weblog's named media directory as a
 * justified grid ({@code <div class="jgrid">} of {@code <figure>}s packed by
 * the flex-grow CSS from {@link GalleryMarkup#gridStyles()}).
 *
 * <p>Each figure carries the image's aspect ratio as an {@code ar-NNN} class
 * (the ratio in hundredths, quantised), because the HTML sanitizer drops an
 * inline {@code --ar} custom property; it wraps the {@code <img>}
 * in an anchor to the full-size original for the lightbox (Wave 2 T4):
 * {@code data-pswp-width}/{@code data-pswp-height} full-size dimensions,
 * {@code data-caption}, {@code data-exif-*} overlay payload, and
 * {@code data-blurhash}, all double-quoted and null-skipped so the sanitizer
 * keeps them and the lightbox never sees empty values.
 *
 * <p>Ordering is the curated block first -- {@code sortOrder} ascending with
 * ties broken by name -- then the never-ordered files ({@code sortOrder}
 * null) by name, matching the contract documented on
 * {@link MediaFile#getSortOrder()}.
 *
 * <p>Returns null -- the expander's "leave the shortcode text exactly as
 * written" failure signal -- when the {@code dir} attribute is missing, the
 * directory does not exist, it is {@linkplain com.wikantik.pressroom.pojos.MediaFileDirectory#isPrivate()
 * private} (a private directory is never rendered inline), or it contains
 * no image files.
 */
public class GalleryShortcode implements ShortcodeHandler {

    private static final Logger log = LoggerFactory.getLogger(GalleryShortcode.class);

    @Override
    public String getName() {
        return "gallery";
    }

    private final Weblogger weblogger;

    /**
     * @param weblogger the tier whose media manager resolves the directory and
     *                  whose url strategy the files are wrapped with; never
     *                  dereferenced at construction, so a lazy proxy is fine
     */
    public GalleryShortcode(Weblogger weblogger) {
        this.weblogger = weblogger;
    }

    @Override
    public ShortcodeCard getCard() {
        return ShortcodeCard.snippet("gallery", "shortcode.gallery.label",
                "[gallery dir=\"default\" row=\"320\"]");
    }

    /** Reports a failed directory lookup to {@code reads}: a render that could not look is not kept. */
    @Override
    public String render(Map<String, String> attributes, String body, ShortcodeContext content,
                         ShortcodeReads reads) {
        String directoryName = attributes.get("dir");
        if (StringUtils.isBlank(directoryName)) {
            log.debug("[gallery] shortcode without a dir attribute; leaving it as written");
            return null;
        }
        Weblog weblog = content == null ? null : content.getWeblog();
        if (weblog == null) {
            return null;
        }

        List<MediaFileWrapper> images = PublicMedia.inPublicDirectory(weblogger::getMediaFileManager, weblog,
                directoryName, "[gallery] shortcode dir", reads,
                directory -> directory.getMediaFiles().stream()
                        .filter(MediaFile::isImageFile)
                        .sorted(GalleryMarkup.GALLERY_ORDER)
                        .map(f -> MediaFileWrapper.wrap(f, weblogger.getUrlStrategy(), weblogger))
                        .toList());
        if (images == null) {
            return null;
        }

        int max = ShortcodeSyntax.positiveInt(attributes.get("max"));
        if (max > 0 && images.size() > max) {
            images = images.subList(0, max);
        }
        if (images.isEmpty()) {
            log.debug("[gallery] shortcode dir \"{}\" holds no image files; leaving it as written",
                    directoryName);
            return null;
        }

        int rowHeight = ShortcodeSyntax.positiveInt(attributes.get("row"));
        // Emission lives in GalleryMarkup, which the theme macros also use;
        // the inline path uses the public permalink URL space.
        return GalleryMarkup.grid(images, rowHeight, GalleryMarkup.PERMALINKS);
    }
}
