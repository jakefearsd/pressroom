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

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.wrapper.MediaFileWrapper;
import com.wikantik.pressroom.util.I18nMessages;

/**
 * The {@code [file id= title=]} download card: the file's type icon (a PDF
 * with a first-page preview shows that instead), its title (else the file
 * name as words), its type label and its size, linked to the media URL, so
 * the serving rules (a PDF inline, anything else a download) apply unchanged.
 * A blank {@code id} leaves the text as written; an id that is unknown, private
 * or another weblog's renders nothing, as {@code [image]} does.
 */
public class FileShortcode implements ShortcodeHandler {

    private static final Logger log = LoggerFactory.getLogger(FileShortcode.class);

    private static final String[] UNITS = {"KB", "MB", "GB", "TB"};

    private final Weblogger weblogger;

    /** @param weblogger the tier the handler reads media through; never dereferenced at construction */
    public FileShortcode(Weblogger weblogger) {
        this.weblogger = weblogger;
    }

    @Override
    public String getName() {
        return "file";
    }

    @Override
    public ShortcodeCard getCard() {
        return ShortcodeCard.snippet("file", "shortcode.file.label",
                "[file id=\"media-id\" title=\"Document title\"]").withSchema();
    }

    @Override
    public String render(Map<String, String> attributes, String body, ShortcodeContext content) {
        return render(attributes, body, content, ShortcodeReads.IGNORED);
    }

    @Override
    public String render(Map<String, String> attributes, String body, ShortcodeContext content,
                         ShortcodeReads reads) {
        if (StringUtils.isBlank(attributes.get("id"))) {
            return null;
        }
        Weblog weblog = content == null ? null : content.getWeblog();
        MediaFileWrapper media = PublicMedia.resolve(weblogger, weblog, attributes.get("id"), false, reads);
        if (media == null) {
            return "";
        }
        DocumentKind kind = DocumentKind.of(media.getContentType(), media.getName());
        String title = StringUtils.defaultIfBlank(StringUtils.strip(attributes.get("title")),
                GalleryMarkup.fileNameAsAlt(media.getName()));
        String href = media.getPermalink();

        String preview = kind == DocumentKind.PDF ? previewURL(media) : null;
        String thumb = preview == null
                ? BlockMarkup.tag("div", "pb-file-thumb", BlockIcons.span(kind.icon()))
                : BlockMarkup.link("pb-file-link", href, BlockMarkup.tag("div", "pb-file-thumb",
                        "<img src=\"" + BlockMarkup.esc(preview) + "\" alt=\"\">"));
        String label = I18nMessages.getMessages(weblog.getLocale()).getString(kind.labelKey());
        String size = size(media.getLength());
        String meta = BlockMarkup.tag("span", "pb-file-type", BlockMarkup.esc(label))
                + (size.isEmpty() ? "" : BlockMarkup.tag("span", "pb-file-size", size));
        String text = BlockMarkup.tag("h3", "pb-file-title", BlockMarkup.link(null, href, BlockMarkup.esc(title)))
                + BlockMarkup.tag("p", "pb-file-meta", meta);
        return BlockMarkup.finish(BlockMarkup.tag("div", "pb-file pb-file-" + kind.token(),
                thumb + BlockMarkup.tag("div", "pb-file-body", text)));
    }

    /** The preview image URL, or null: none stored, or the lookup failed (the card then shows its icon). */
    private static String previewURL(MediaFileWrapper media) {
        try {
            return media.getPreviewURL();
        } catch (RuntimeException e) {
            // a display path: the card is complete without its thumbnail
            log.warn("Could not look up the preview of media file {}", media.getId(), e);
            return null;
        }
    }

    /**
     * A byte count for readers: {@code 812 B}, {@code 340 KB}, {@code 1.2 MB}.
     * One decimal above a kilobyte, dropped when it is zero; built from integers,
     * so no locale changes the separator. Zero or negative (unknown) is {@code ""}.
     */
    static String size(long bytes) {
        if (bytes <= 0) {
            return "";
        }
        if (bytes < 1024) {
            return bytes + " B";
        }
        double value = bytes / 1024.0;
        int unit = 0;
        // 1023.96 KB would round to 1024.0: call it the next unit up
        while (value >= 1023.95 && unit < UNITS.length - 1) {
            value /= 1024.0;
            unit++;
        }
        long tenths = Math.round(value * 10);
        String number = tenths % 10 == 0 ? Long.toString(tenths / 10) : tenths / 10 + "." + tenths % 10;
        return number + " " + UNITS[unit];
    }
}
