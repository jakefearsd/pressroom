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

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import org.apache.commons.lang3.StringUtils;
import com.wikantik.pressroom.pojos.wrapper.MediaFileWrapper;

/**
 * The responsive {@code <picture>} an image renders as in content: the
 * {@code [image]} shortcode's (inside its {@code <figure>}) and every
 * block's. Its {@code srcset} climbs the rendition ladder ({@code ?w=}
 * URLs, WebP negotiated by the media servlet via the Accept header on those
 * same URLs); the box is reserved by the intrinsic dimensions and, while the
 * pixels load, the BlurHash average colour.
 */
final class ImageMarkup {

    private ImageMarkup() {
    }

    /**
     * The {@code <picture>..</picture>} of a resolved media file (see
     * {@link PublicMedia#resolve}), without a trailing newline.
     *
     * @param sizes     the browser's hint for how wide the image renders
     * @param altOrNull the alt text when the caller has one, used verbatim
     *                  even when empty (an author's {@code alt=""} declares
     *                  the image decorative); null falls to the media file's
     *                  stored alt text, then its filename as words (a blank
     *                  stored alt text counts as absent)
     */
    static String picture(MediaFileWrapper media, String sizes, String altOrNull) {
        return picture(media, sizes, altOrNull, true);
    }

    /**
     * As {@link #picture(MediaFileWrapper, String, String)}, with the loading hint chosen.
     *
     * @param lazy {@code loading="lazy"} when true; {@code loading="eager"} for a picture at the
     *             top of the page (a hero), which the browser should fetch at once
     */
    @SuppressFBWarnings(
            value = "POTENTIAL_XML_INJECTION",
            justification = "src and srcset are built by the media wrapper from ids and widths, and sizes, alt "
                    + "and the blurhash go through BlockMarkup.esc; the expanded entry then passes through "
                    + "HTMLSanitizer, the one content boundary, whenever weblogAdminsUntrusted is on (the "
                    + "shipped default; with it off, authors are trusted with raw HTML anyway).")
    static String picture(MediaFileWrapper media, String sizes, String altOrNull, boolean lazy) {
        // srcset: every ladder rung narrower than the original, then the
        // original itself as the largest candidate. Null -- a plain <img> --
        // for pre-ladder uploads without width metadata AND for formats the
        // ladder does not cover (gif/bmp), where every ?w= URL silently
        // serves the full-size original. Shared with the showResponsiveImage
        // macro via the wrapper so both emitters stay aligned.
        String srcset = media.getSrcset();
        String sizesValue = BlockMarkup.esc(sizes);

        StringBuilder html = new StringBuilder(320);
        html.append("<picture>\n");
        if (srcset != null) {
            // WebP is negotiated on the same URLs via the Accept header, so
            // this source just gives webp-capable browsers an early pick.
            html.append("<source type=\"image/webp\" srcset=\"").append(srcset)
                    .append("\" sizes=\"").append(sizesValue).append("\">\n");
        }

        html.append("<img src=\"").append(media.getPermalink()).append('"');
        if (srcset != null) {
            html.append(" srcset=\"").append(srcset)
                    .append("\" sizes=\"").append(sizesValue).append('"');
        }
        if (media.getWidth() > 0 && media.getHeight() > 0) {
            html.append(" width=\"").append(media.getWidth())
                    .append("\" height=\"").append(media.getHeight()).append('"');
        }
        String alt = altOrNull != null ? altOrNull
                : StringUtils.isNotBlank(media.getAltText()) ? media.getAltText()
                : GalleryMarkup.fileNameAsAlt(media.getName());
        html.append(" alt=\"").append(BlockMarkup.esc(alt))
                .append("\" loading=\"").append(lazy ? "lazy" : "eager").append("\" decoding=\"async\"");
        if (StringUtils.isNotBlank(media.getBlurhash())) {
            html.append(" data-blurhash=\"").append(BlockMarkup.esc(media.getBlurhash())).append('"');
            // JS-free blur-up: the BlurHash average color as an inline
            // background shows through until the real pixels arrive (the
            // width/height attributes above reserve the box).
            String averageColor = media.getAverageColor();
            if (averageColor != null) {
                html.append(" style=\"background-color:").append(averageColor).append('"');
            }
        }
        html.append(">\n</picture>");
        return html.toString();
    }
}
