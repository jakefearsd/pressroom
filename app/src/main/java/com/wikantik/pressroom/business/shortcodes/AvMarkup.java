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

import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import org.apache.commons.lang3.StringUtils;
import com.wikantik.pressroom.business.MediaKinds;
import com.wikantik.pressroom.business.PreviewRendering;
import com.wikantik.pressroom.business.URLStrategy;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.wrapper.MediaFileWrapper;
import com.wikantik.pressroom.util.I18nMessages;
import com.wikantik.pressroom.util.I18nUtils;

/**
 * The {@code [video id=]} and {@code [audio id=]} players: a {@code <figure>}
 * holding the browser's own player for one uploaded file of the weblog, with a
 * download link as the element's fallback content and the body as its caption.
 *
 * <p>The file is resolved through {@link PublicMedia} (this weblog's, public)
 * and must be of the player's kind by its <em>stored</em> content type
 * ({@link MediaKinds#kindOf} with no name): an unknown, private, foreign or
 * wrong-kind id renders nothing, a blank one leaves the text as written. A
 * video's {@code poster} (an image, its 960 rendition) and {@code captions}
 * (a stored {@code text/vtt}) are optional parts: one that does not resolve
 * drops only that part.
 *
 * <p>The player's attributes are fixed: {@code controls}, {@code
 * preload="metadata"} and, for video, {@code playsinline}, written in the long
 * form the sanitizer re-serialises them to, so the markup passes it unchanged.
 * No author attribute reaches the player but the title; nothing autoplays,
 * loops or starts muted. Every URL is the weblog's root-relative media URL
 * ({@code URLStrategy.getMediaFileURL(weblog, id, false)}), the only shape the
 * sanitizer admits for these elements, built from the weblog and never from
 * the request; only the owner's preview of a custom-domain blog differs (see
 * {@link #url}). {@code ShortcodeContext} cannot say it is rendering for a feed
 * or an email, so the same markup goes there (feed readers drop the player and
 * show the link).
 */
final class AvMarkup {

    /** The caption track's language: a tag the sanitizer's track rule admits. */
    private static final Pattern LANGUAGE_TAG = Pattern.compile("[a-z]{2,3}(?:-[A-Za-z0-9]{2,8})*");

    /** The longest caption label the sanitizer keeps, in code points. */
    static final int LABEL_MAX = 40;

    /** The poster's rendition width (a rung of the image ladder). */
    private static final int POSTER_WIDTH = 960;

    /** Which player a figure holds: the element it writes and the stored kind of file it accepts. */
    enum Player {
        VIDEO("video", MediaKinds.Kind.VIDEO, "shortcode.video.download"),
        AUDIO("audio", MediaKinds.Kind.AUDIO, "shortcode.audio.download");

        private final String element;
        private final MediaKinds.Kind kind;
        private final String downloadMessage;

        Player(String element, MediaKinds.Kind kind, String downloadMessage) {
            this.element = element;
            this.kind = kind;
            this.downloadMessage = downloadMessage;
        }
    }

    /** One caption track: its root-relative URL, language tag and label. */
    record Track(String src, String lang, String label) {
    }

    private AvMarkup() {
    }

    /**
     * The player block for {@code [video]} ({@link Player#VIDEO}) or {@code [audio]}, finished as a
     * block result: null when {@code id} is blank (the text stays as written), {@code ""} when the
     * file cannot be shown (no weblog, or an id that is unknown, private, another weblog's or of the
     * wrong kind), else the figure.
     *
     * @param weblogger the media tier; null (a handler built without one) leaves every tag as written
     */
    static String render(Weblogger weblogger, Player player, Map<String, String> attributes, String body,
                         ShortcodeContext content, ShortcodeReads reads) {
        String id = attributes.get("id");
        if (StringUtils.isBlank(id) || weblogger == null) {
            return null;
        }
        Weblog weblog = content == null ? null : content.getWeblog();
        if (weblog == null) {
            return "";
        }
        MediaFileWrapper media = PublicMedia.file(weblogger, weblog, id, reads);
        if (media == null || MediaKinds.kindOf(media.getContentType(), null) != player.kind) {
            return "";
        }
        I18nMessages messages = I18nMessages.getMessages(weblog.getLocale());
        String poster = null;
        Track track = null;
        if (player == Player.VIDEO) {
            poster = poster(weblogger, weblog, attributes.get("poster"), reads);
            track = track(weblogger, weblog, attributes, messages, reads);
        }
        String title = StringUtils.defaultIfBlank(StringUtils.strip(attributes.get("title")),
                GalleryMarkup.fileNameAsAlt(media.getName()));
        String fallback = messages.getString(player.downloadMessage);
        return BlockMarkup.finish(figure(player, url(weblogger, weblog, media.getId()),
                MediaKinds.canonicalType(media.getContentType(), null), poster, track, title,
                BlockMarkup.body(body), fallback));
    }

    /**
     * {@code <figure class="media media-video|audio">} holding the player (one {@code <source>},
     * for video an optional {@code poster} and caption {@code <track>}, then the fallback link) and,
     * when {@code captionHtml} is not blank, {@code <figcaption class="media-caption">}.
     * Text values are escaped here; {@code captionHtml} is markup ({@link BlockMarkup#body}).
     *
     * @param poster       the poster URL, or null; ignored for audio
     * @param track        the caption track, or null; ignored for audio
     * @param title        the player's {@code title}; blank writes none
     * @param fallbackText the download link's words, shown only where the browser has no player
     */
    @SuppressFBWarnings(
            value = "POTENTIAL_XML_INJECTION",
            justification = "The element names and fixed attributes are constants; src, type, poster and the "
                    + "track's URL are built by the URL strategy from a media id and the media kinds table, and "
                    + "every value, title and label included, goes through BlockMarkup.esc. The expanded entry "
                    + "then passes through HTMLSanitizer, the one content boundary, which admits these elements "
                    + "only with root-relative media URLs.")
    static String figure(Player player, String src, String type, String poster, Track track, String title,
                         String captionHtml, String fallbackText) {
        boolean video = player == Player.VIDEO;
        String element = player.element;
        StringBuilder markup = new StringBuilder(480);
        markup.append('<').append(element).append(" class=\"media-player\" controls=\"controls\" preload=\"metadata\"");
        if (video) {
            markup.append(" playsinline=\"playsinline\"");
        }
        if (StringUtils.isNotBlank(title)) {
            markup.append(" title=\"").append(BlockMarkup.esc(title)).append('"');
        }
        if (video && poster != null) {
            markup.append(" poster=\"").append(BlockMarkup.esc(poster)).append('"');
        }
        markup.append("><source src=\"").append(BlockMarkup.esc(src)).append("\" type=\"")
                .append(BlockMarkup.esc(type)).append("\">");
        if (video && track != null) {
            markup.append("<track kind=\"captions\" src=\"").append(BlockMarkup.esc(track.src()))
                    .append("\" srclang=\"").append(BlockMarkup.esc(track.lang()))
                    .append("\" label=\"").append(BlockMarkup.esc(track.label())).append("\">");
        }
        markup.append(BlockMarkup.link("media-fallback", src, BlockMarkup.esc(fallbackText)))
                .append("</").append(element).append('>');
        String caption = StringUtils.isBlank(captionHtml) ? "" : BlockMarkup.tag("figcaption", "media-caption", captionHtml);
        return BlockMarkup.tag("figure", "media media-" + element, markup + caption);
    }

    /** The poster's 960 rendition URL, or null: no id, or one that is not a public image of this weblog. */
    private static String poster(Weblogger weblogger, Weblog weblog, String id, ShortcodeReads reads) {
        MediaFileWrapper image = PublicMedia.image(weblogger, weblog, id, reads);
        return image == null ? null : url(weblogger, weblog, image.getId()) + "?w=" + POSTER_WIDTH;
    }

    /**
     * The caption track, or null: no {@code captions} id, or one that is not a public stored
     * {@code text/vtt} of this weblog. {@code lang} is used when it is a language tag, else the
     * weblog's language; {@code label} is trimmed and cut to {@link #LABEL_MAX} code points, and a
     * blank one is the weblog locale's word for captions.
     */
    private static Track track(Weblogger weblogger, Weblog weblog, Map<String, String> attributes,
                               I18nMessages messages, ShortcodeReads reads) {
        MediaFileWrapper captions = PublicMedia.file(weblogger, weblog, attributes.get("captions"), reads);
        if (captions == null || MediaKinds.kindOf(captions.getContentType(), null) != MediaKinds.Kind.CAPTIONS) {
            return null;
        }
        String lang = StringUtils.strip(attributes.get("lang"));
        if (lang == null || !LANGUAGE_TAG.matcher(lang).matches()) {
            lang = weblogLanguage(weblog);
        }
        String label = StringUtils.strip(attributes.get("label"));
        if (StringUtils.isEmpty(label)) {
            label = messages.getString("shortcode.video.captions");
        }
        if (label.codePointCount(0, label.length()) > LABEL_MAX) {
            label = label.substring(0, label.offsetByCodePoints(0, LABEL_MAX)).strip();
        }
        return new Track(url(weblogger, weblog, captions.getId()), lang, label);
    }

    /**
     * The weblog's locale as a language tag ({@code en_US} is {@code en-US}); its language alone when the
     * whole tag is not one the track accepts ({@code ja_JP_JP} is {@code ja-JP-u-ca-japanese}, so {@code ja});
     * English when it is none.
     */
    static String weblogLanguage(Weblog weblog) {
        String locale = weblog.getLocale();
        if (StringUtils.isBlank(locale)) {
            return "en";
        }
        Locale parsed = I18nUtils.toLocale(locale);
        String tag = parsed.toLanguageTag();
        if (LANGUAGE_TAG.matcher(tag).matches() && !"und".equals(tag)) {
            return tag;
        }
        String language = parsed.getLanguage();
        return LANGUAGE_TAG.matcher(language).matches() ? language : "en";
    }

    /**
     * A file's root-relative media URL. In the owner's preview of a custom-domain blog
     * ({@link PreviewRendering}) the preview's own media route, {@code
     * <ctx>/pressroom-ui/authoring/preview/<handle>/mediaresource/<id>}: the preview runs on the main
     * address, where the domain's {@code /mediaresource/<id>} is nobody's, and the preview servlet hands
     * the weblog's editors the file there. Every other render, the published one included, gets the
     * weblog's own media URL.
     */
    private static String url(Weblogger weblogger, Weblog weblog, String id) {
        URLStrategy urls = weblogger.getUrlStrategy();
        if (weblog.hasSiteChrome() && PreviewRendering.active()) {
            urls = urls.getPreviewURLStrategy(null);
        }
        return urls.getMediaFileURL(weblog, id, false);
    }
}
