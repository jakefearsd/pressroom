/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  The ASF licenses this file to You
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

package com.wikantik.pressroom.util;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import org.apache.commons.text.StringEscapeUtils;
import com.wikantik.pressroom.config.WebloggerConfig;
import org.owasp.html.AttributePolicy;
import org.owasp.html.ElementPolicy;
import org.owasp.html.HtmlPolicyBuilder;
import org.owasp.html.PolicyFactory;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The boundary between what an author writes and what a visitor's browser
 * executes.
 *
 * <p>Entries are stored as Markdown and rendered to HTML, and raw HTML passes
 * through that rendering untouched -- both because authors paste embed
 * snippets and because the shortcodes ({@code [image]}, {@code [gallery]},
 * {@code [map]}, {@code [cta]}, {@code [faq]}) expand into HTML before Markdown
 * runs. Nothing upstream of here is a security control; this is.
 *
 * <p>Built on the OWASP Java HTML Sanitizer, which <em>parses</em> the document
 * and re-serializes only what the policy below permits. The implementation this
 * replaced pattern-matched HTML with regular expressions -- the class of
 * sanitizer that loses to markup a browser will "repair" into something
 * executable. Wave 3 hit exactly that: literal {@code &quot;} text survived two
 * escaping passes, and the browser's own attribute decoding then manufactured
 * real quotes inside a JSON payload.
 *
 * <p>The policy is deliberately permissive about <em>structure</em> and strict
 * about <em>behaviour</em>: everything the shortcodes emit survives intact,
 * relative links work (Markdown authors link to their own posts constantly, and
 * the previous sanitizer stripped those), and anything that can execute --
 * {@code <script>}, {@code <iframe>}, {@code <form>}, {@code on*} handlers,
 * {@code javascript:} and {@code data:} URLs -- is removed.
 *
 * <p><b>One thing this policy cannot express:</b> CSS custom properties.
 * {@code CssSchema.withProperties("--ar")} throws outright, so an inline
 * {@code style="--ar:1.34"} is dropped. The gallery grid therefore carries its
 * aspect ratio as an {@code ar-NNN} class resolved by rules in the theme's own
 * (unsanitized) style block -- see {@code GalleryMarkup} and the
 * {@code #showGalleryGridStyles} macro.
 *
 * <p><b>Media allow-list</b> (sites phase 5; spec
 * {@code 2026-11-28-sites-phase5-video-audio-design.md}, "Sanitizer change").
 * Exactly this, pinned one refusal per test by {@code HTMLSanitizerMediaTest}:
 * <pre>
 *   video   controls preload playsinline poster src  (+ the global attributes)
 *   audio   controls preload src                     (+ the global attributes)
 *   source  srcset sizes type media (as before) + src
 *   track   kind srclang label src
 * </pre>
 * {@code src} on those four and {@code poster} admit only a root-relative
 * {@code /<segments>/mediaresource/<id>} path ({@code id} 1-64 of
 * {@code [A-Za-z0-9-]}), optionally {@code ?w=<2-4 digits>}, or on a poster
 * {@code ?t=true}: no scheme, host, {@code //}, {@code ..}, {@code %},
 * backslash, whitespace or fragment, so only this site's own uploads can play.
 * {@code controls} and {@code preload="metadata"} are forced onto every player
 * ({@code preload} may also stay {@code none}); {@code track kind} is
 * {@code captions} or {@code subtitles}; {@code srclang} is a language tag;
 * {@code label} is at most 40 characters. Everything else -- {@code autoplay},
 * {@code loop}, {@code muted}, {@code crossorigin}, {@code width}/{@code height},
 * {@code default} on a track, {@code data-*}, every {@code on*} handler -- is
 * dropped because nothing allows it. The theme's {@code media-src 'self'} CSP is
 * the second wall, not a reason to relax this one.
 */
public final class HTMLSanitizer {

    /**
     * Whether authored entry content is sanitized at all.
     *
     * <p>Mutable and public because tests flip it; {@code pressroom.properties}
     * ships it enabled. Turning it off trusts every blog author with raw script
     * on their own pages -- defensible for a single-owner install, dangerous the
     * moment a blog has members.
     */
    @SuppressFBWarnings(
            value = "MS_SHOULD_BE_FINAL",
            justification = "Deliberately mutable, not an oversight (see the javadoc above): at "
                    + "least seven test classes (HTMLSanitizerTest, WeblogEntryWrapperTest, "
                    + "WeblogWrapperTest, MediaFileWrapperTest, UserAccountTest, and others) save "
                    + "the previous value, assign a new one for the duration of one test, and "
                    + "restore it in a finally. Making this final would remove the only seam those "
                    + "tests have for exercising both the sanitized and unsanitized code paths.")
    @SuppressWarnings("PMD.MutableStaticState") // test seam, see the SpotBugs justification above
    public static Boolean xssEnabled =
            WebloggerConfig.getBooleanProperty("weblogAdminsUntrusted", Boolean.FALSE);

    private static final String MEDIA_ROUTE = "/mediaresource/";

    private static final Pattern MEDIA_ID = Pattern.compile("[A-Za-z0-9-]{1,64}");

    /** What may precede the route: {@code /}, then segment characters and slashes. */
    private static final Pattern MEDIA_SEGMENTS = Pattern.compile("/[A-Za-z0-9._~/-]*");

    /** The query a {@code src} may carry: one rendition width. */
    private static final Pattern SRC_QUERY = Pattern.compile("w=[0-9]{2,4}");

    /** The query a {@code poster} may carry: a width, or the thumbnail. */
    private static final Pattern POSTER_QUERY = Pattern.compile("w=[0-9]{2,4}|t=true");

    private static final AttributePolicy MEDIA_SRC = (element, attribute, value) ->
            isMediaUrl(value, SRC_QUERY) ? value : null;

    private static final AttributePolicy MEDIA_POSTER = (element, attribute, value) ->
            isMediaUrl(value, POSTER_QUERY) ? value : null;

    /** A boolean attribute: present means on, whatever the value says. */
    private static final AttributePolicy BOOLEAN = (element, attribute, value) -> attribute;

    private static final AttributePolicy LANGUAGE_TAG =
            wholeMatch(Pattern.compile("[a-z]{2,3}(?:-[A-Za-z0-9]{2,8})*"));

    private static final int MAX_TRACK_LABEL = 40;

    private static final AttributePolicy TRACK_LABEL = (element, attribute, value) ->
            value.codePointCount(0, value.length()) <= MAX_TRACK_LABEL ? value : null;

    /**
     * Forces the player's controls and a metadata-only preload. Runs after the
     * attribute policies, so an author's refused {@code preload="auto"} is
     * already gone and gets {@code metadata} here.
     */
    private static final ElementPolicy PLAYER = (element, attributes) -> {
        addIfAbsent(attributes, "controls", "controls");
        addIfAbsent(attributes, "preload", "metadata");
        return element;
    };

    private static final PolicyFactory POLICY = new HtmlPolicyBuilder()
            // http/https/mailto only. Protocol checks do not apply to relative
            // or fragment URLs, so "/2026/08/post" and "#section" survive.
            .allowStandardUrlProtocols()

            // ---- structure an author (or Markdown) can produce
            .allowElements(
                    "p", "div", "span", "br", "hr",
                    "h1", "h2", "h3", "h4", "h5", "h6",
                    "ul", "ol", "li", "dl", "dt", "dd",
                    "blockquote", "pre", "code", "kbd", "samp", "var",
                    "b", "i", "em", "strong", "s", "strike", "del", "ins",
                    "sub", "sup", "small", "big", "mark", "abbr", "cite", "q",
                    "table", "thead", "tbody", "tfoot", "caption",
                    "colgroup", "col", "tr", "th", "td")

            // ---- media and links, including everything the shortcodes emit
            .allowElements("a", "img", "figure", "figcaption", "picture", "source")

            .allowAttributes("href", "title", "rel").onElements("a")
            // A new tab, and only that (CtaShortcode's booking card, outbound
            // references): _top or _parent would let a link replace the
            // page around a framed preview. The policy adds rel="noopener
            // noreferrer" to every link it keeps a target on.
            .allowAttributes("target").matching(true, "_blank").onElements("a")
            // the lightbox reads these off the gallery anchor
            .allowAttributes("data-pswp-width", "data-pswp-height", "data-caption",
                    "data-exif-camera", "data-exif-lens", "data-exif-exposure",
                    "data-exif-aperture", "data-exif-iso", "data-exif-focal",
                    "data-blurhash").onElements("a")
            // Umami's declarative click tracking (CtaShortcode). Exactly these three names:
            // a data-umami-* wildcard would let authors attach arbitrary event properties.
            .allowAttributes("data-umami-event", "data-umami-event-entry",
                    "data-umami-event-dest").onElements("a")

            .allowAttributes("src", "srcset", "sizes", "alt", "title",
                    "width", "height", "loading", "decoding", "data-blurhash")
            .onElements("img")

            .allowAttributes("srcset", "sizes", "type", "media").onElements("source")

            // ---- native players: the media allow-list in the class comment, and
            // nothing more. allowStandardUrlProtocols above still runs on src and
            // poster; MEDIA_SRC/MEDIA_POSTER are the stricter filter.
            .allowElements(PLAYER, "video", "audio")
            .allowElements("track")
            .allowAttributes("src").matching(MEDIA_SRC).onElements("video", "audio", "source", "track")
            .allowAttributes("poster").matching(MEDIA_POSTER).onElements("video")
            .allowAttributes("controls").matching(BOOLEAN).onElements("video", "audio")
            .allowAttributes("playsinline").matching(BOOLEAN).onElements("video")
            .allowAttributes("preload").matching(oneOf("metadata", "none")).onElements("video", "audio")
            .allowAttributes("kind").matching(oneOf("captions", "subtitles")).onElements("track")
            .allowAttributes("srclang").matching(LANGUAGE_TAG).onElements("track")
            .allowAttributes("label").matching(TRACK_LABEL).onElements("track")

            // the map shortcode's payload: pins as JSON in a data attribute;
            // the video shortcode's provider + id, which #showEmbedAssets
            // reads to build the frame on click; and the contact/subscribe
            // shortcodes' placeholder ids (plus the contact form's
            // server-built submit endpoint), which #showAudienceAssets reads
            // to build the real form client-side
            .allowAttributes("data-pins", "data-center", "data-zoom", "data-route",
                    "data-provider", "data-video-id", "data-weblog", "data-list-uuid",
                    "data-endpoint")
            .onElements("div")

            .allowAttributes("colspan", "rowspan", "align", "valign", "scope")
            .onElements("td", "th")

            .allowAttributes("class", "id", "lang", "dir", "title").globally()

            // style is validated declaration by declaration against OWASP's own
            // CSS schema, which is what keeps expression() and url(javascript:)
            // out. The blurhash placeholder's background-color survives it.
            .allowAttributes("style").globally()
            .allowStyling()

            .toFactory();

    private HTMLSanitizer() {
    }

    /**
     * A media upload's URL, whole string: {@code /}, any number of non-empty
     * path segments (never {@code .} or {@code ..}), {@code mediaresource/}, an
     * id, then optionally {@code ?} and a query {@code allowedQuery} matches.
     * Checked against the value as the OWASP lexer hands it over, entities
     * already decoded and nothing trimmed, so {@code &#x6A;avascript:} arrives
     * as {@code javascript:} and fails on its first character. Written as
     * steps rather than one pattern with a repeated segment group, which
     * find-sec-bugs reads (REDOS) as a backtracking risk.
     */
    private static boolean isMediaUrl(String value, Pattern allowedQuery) {
        int query = value.indexOf('?');
        if (query < 0) {
            return isMediaPath(value);
        }
        return isMediaPath(value.substring(0, query))
                && allowedQuery.matcher(value.substring(query + 1)).matches();
    }

    private static boolean isMediaPath(String path) {
        int route = path.lastIndexOf(MEDIA_ROUTE);
        if (route < 0 || path.contains("..")) {
            return false;
        }
        // "/" or "/h/" or "/pressroom/h/": the slash before the route included
        String segments = path.substring(0, route + 1);
        return MEDIA_SEGMENTS.matcher(segments).matches()
                && !segments.contains("//")
                && !segments.contains("/./")
                && MEDIA_ID.matcher(path.substring(route + MEDIA_ROUTE.length())).matches();
    }

    /** Keeps the value only when the whole of it matches. */
    private static AttributePolicy wholeMatch(Pattern pattern) {
        return (element, attribute, value) -> pattern.matcher(value).matches() ? value : null;
    }

    /** An enumerated attribute: one of {@code allowed}, case ignored, written lower-case. */
    private static AttributePolicy oneOf(String... allowed) {
        Set<String> values = Set.of(allowed);
        return (element, attribute, value) -> {
            String lower = value.toLowerCase(Locale.ROOT);
            return values.contains(lower) ? lower : null;
        };
    }

    /** {@code attributes} alternates name and value, as {@link ElementPolicy} hands it over. */
    private static void addIfAbsent(List<String> attributes, String name, String value) {
        for (int i = 0; i < attributes.size(); i += 2) {
            if (name.equals(attributes.get(i))) {
                return;
            }
        }
        attributes.add(name);
        attributes.add(value);
    }

    /**
     * A policy that permits no markup at all, used to reduce a value to its
     * text content.
     */
    private static final PolicyFactory TEXT_ONLY = new HtmlPolicyBuilder().toFactory();

    /** Sanitize unconditionally. */
    public static String sanitize(String html) {
        return html == null ? null : POLICY.sanitize(html);
    }

    /** Sanitize only when {@link #xssEnabled} is on. */
    public static String conditionallySanitize(String html) {
        return Boolean.TRUE.equals(xssEnabled) ? sanitize(html) : html;
    }

    /**
     * Strip markup from a value that is <em>text</em>, not a document -- a
     * screen name, an email address, an entry title, a photo caption.
     *
     * <p>These must not go through {@link #sanitize}. It is an HTML processor:
     * handed {@code jake@example.com} it returns {@code jake&#64;example.com},
     * which is correct HTML and completely wrong as a stored email address.
     * The regex implementation this replaced passed such values through
     * untouched, so the distinction never had to be made until now.
     *
     * <p>Tags are removed and the surviving text is returned as text --
     * entities the sanitizer introduced are decoded again, so
     * {@code Tom &amp; Jerry} comes back as {@code Tom & Jerry}. Escaping for
     * output is the caller's job and happens at the template or attribute
     * boundary, as it did before.
     *
     * <p><b>The result is NOT safe to print as HTML.</b> Stripping and then
     * decoding can create markup that was not in the input:
     * {@code <b>&lt;script&gt;</b>} comes back as {@code <script>}. A template
     * emits it through {@code $utils.escapeHTML}, every time. It was called
     * {@code sanitizeText} until 2026-11-03 (code review), a name that invited
     * printing it bare; {@code HTMLSanitizerTest.PlainText} pins the contract.
     */
    public static String toPlainText(String text) {
        if (text == null || text.indexOf('<') < 0) {
            // Nothing that could open a tag, so there is nothing to strip --
            // and returning the value untouched is what makes this safe for
            // both families of field. Some are stored already-escaped (entry
            // titles: EntryFieldRules.escapeTitle escapes on save and themes emit them
            // raw), and re-encoding or decoding those would corrupt them in
            // opposite directions. Others are stored raw (emails, screen
            // names, EXIF strings) and must survive byte for byte.
            return text;
        }
        // Markup is present: reduce to text content. The unescape undoes the
        // entities the sanitizer's serializer introduces, so what comes back
        // is text rather than escaped text.
        return StringEscapeUtils.unescapeHtml4(TEXT_ONLY.sanitize(text));
    }

    /**
     * {@link #toPlainText} when {@link #xssEnabled} is on, else the value
     * untouched, markup and all. Either way the result is not HTML-safe.
     */
    public static String conditionallyToPlainText(String text) {
        return Boolean.TRUE.equals(xssEnabled) ? toPlainText(text) : text;
    }

    // ---------------------------------------------------------------- escaping
    //
    // Plain-text escaping used by the shortcode emitters to place author text
    // into attributes and element bodies. These parse nothing and are not a
    // security boundary: the policy above is.

    public static String htmlEncodeApexesAndTags(String source) {
        return htmlEncodeTag(htmlEncodeApexes(source));
    }

    public static String htmlEncodeApexes(String source) {
        return replaceAllNoRegex(source, new String[]{"\"", "'"},
                new String[]{"&quot;", "&#39;"});
    }

    public static String htmlEncodeTag(String source) {
        return replaceAllNoRegex(source, new String[]{"<", ">"},
                new String[]{"&lt;", "&gt;"});
    }

    public static String replaceAllNoRegex(String source, String[] searches, String[] replaces) {
        if (source == null) {
            return null;
        }
        String result = source;
        for (int i = 0; i < searches.length; i++) {
            result = result.replace(searches[i], replaces[i]);
        }
        return result;
    }
}
