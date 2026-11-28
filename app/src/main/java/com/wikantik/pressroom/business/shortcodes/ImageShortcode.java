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

import java.util.Map;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.wikantik.pressroom.business.RenditionSupport;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.wrapper.MediaFileWrapper;
import com.wikantik.pressroom.util.HTMLSanitizer;
import com.wikantik.pressroom.util.Utilities;

/**
 * The built-in {@code [image id=<mediaFileId> caption="..." alt="..."]}
 * shortcode: renders an uploaded image as a responsive
 * {@code <figure><picture>} block whose {@code srcset} climbs the
 * {@link RenditionSupport} width ladder ({@code ?w=} URLs, WebP negotiated
 * by the media servlet via the Accept header on those same URLs).
 *
 * <p>A body ({@code [image id=x]caption markup[/image]}) is used as the
 * caption verbatim -- it is entry HTML like any other and flows through the
 * downstream sanitizer -- while a {@code caption} attribute is escaped.
 * When the media file cannot be resolved -- unknown, not an image, another
 * weblog's, or in a private directory -- the handler returns null so the
 * expander leaves the shortcode text visible to the author.
 */
public class ImageShortcode implements ShortcodeHandler {

    private static final Logger log = LoggerFactory.getLogger(ImageShortcode.class);

    /** The browser hint for how wide the image renders; themes show entry images full-column. */
    private static final String SIZES = "100vw";

    private final Weblogger weblogger;

    /**
     * @param weblogger the tier whose media manager resolves the id and whose
     *                  url strategy the rendered file is wrapped with; never
     *                  dereferenced at construction, so a lazy proxy is fine
     */
    public ImageShortcode(Weblogger weblogger) {
        this.weblogger = weblogger;
    }

    @Override
    public String getName() {
        return "image";
    }

    /**
     * The chooser, not a snippet: an [image] is addressed by media-file id,
     * which is a UUID no author is going to type.
     */
    @Override
    public ShortcodeCard getCard() {
        return ShortcodeCard.mediaChooser("image", "shortcode.image.label");
    }

    @Override
    public String render(Map<String, String> attributes, String body, ShortcodeContext content) {
        return render(attributes, body, content, ShortcodeReads.IGNORED);
    }

    /**
     * Reports the media file's weblog to {@code reads} ({@link PublicMedia}):
     * the id is global, so it may name another weblog's file, whose changes
     * move that weblog's {@code lastModified} and never this entry's.
     */
    @Override
    @SuppressFBWarnings(
            value = "POTENTIAL_XML_INJECTION",
            justification = "The picture comes from ImageMarkup (its own review), the caption attribute "
                    + "goes through escape(), and a body caption is the author's own "
                    + "markup; the expanded entry then passes through HTMLSanitizer, the one content "
                    + "boundary, whenever weblogAdminsUntrusted is on (the shipped default; with it off, "
                    + "authors are trusted with raw HTML anyway).")
    public String render(Map<String, String> attributes, String body, ShortcodeContext content,
                         ShortcodeReads reads) {
        String id = attributes.get("id");
        if (StringUtils.isBlank(id)) {
            log.debug("[image] shortcode without an id attribute; leaving it as written");
            return null;
        }

        Weblog weblog = content == null ? null : content.getWeblog();
        if (weblog == null) {
            log.debug("[image] shortcode outside any weblog; leaving it as written");
            return null;
        }

        MediaFileWrapper media = PublicMedia.resolve(weblogger, weblog, id, true, reads);
        if (media == null) {
            return null;
        }

        // An explicit alt="" attribute is an author's deliberate assertion
        // that the image is decorative -- the standard way to say so -- and
        // must be honoured verbatim, so this link of the chain is gated on
        // containsKey (attribute present at all), not blankness. The stored
        // altText link below it is gated on blankness instead: an author who
        // clears the edit field leaves "" behind and has no way to express
        // "decorative" through that field, so a blank altText still falls
        // through to the caption and the filename rather than being taken as an assertion.
        // Between the stored alt text and the filename sits the caption the
        // author wrote for this placement (as plain text): it describes the
        // picture, where "IMG_2034.jpg" describes nothing. A null alt hands
        // ImageMarkup the rest of the chain: stored alt text, then filename.
        String alt;
        if (attributes.containsKey("alt")) {
            alt = StringUtils.defaultString(attributes.get("alt"));
        } else if (StringUtils.isBlank(media.getAltText())) {
            alt = StringUtils.trimToNull(captionText(body, attributes.get("caption")));
        } else {
            alt = null;
        }

        StringBuilder html = new StringBuilder(320);
        html.append("<figure class=\"shortcode-image\">\n")
                .append(ImageMarkup.picture(media, SIZES, alt)).append('\n');

        String caption = StringUtils.isNotBlank(body)
                ? body.trim()
                : escape(StringUtils.trimToNull(attributes.get("caption")));
        if (caption != null) {
            html.append("<figcaption>").append(caption).append("</figcaption>\n");
        }

        html.append("</figure>");
        return html.toString();
    }

    /** The caption as plain text: a body caption's markup removed, whitespace collapsed. */
    private static String captionText(String body, String captionAttribute) {
        String caption = StringUtils.isNotBlank(body) ? Utilities.removeHTML(body) : captionAttribute;
        return StringUtils.normalizeSpace(caption);
    }

    private static String escape(String value) {
        return value == null ? null : HTMLSanitizer.htmlEncodeApexesAndTags(value);
    }
}
