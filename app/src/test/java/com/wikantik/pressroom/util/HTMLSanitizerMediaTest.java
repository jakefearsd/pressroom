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
package com.wikantik.pressroom.util;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * Pins the media allow-list (sites phase 5, spec "Sanitizer change"): exactly
 * {@code video}, {@code audio}, {@code source src} and {@code track} with the
 * attributes in the spec's table, and nothing else.
 *
 * <p>Every assertion compares the whole sanitized output, so a refused
 * attribute is shown gone <em>and</em> the rest of the element is shown intact.
 * The serializer writes a boolean attribute as {@code controls="controls"}, a
 * void element as {@code <source ... />} and {@code =} inside an attribute as
 * {@code &#61;} (a browser decodes it before resolving the URL); the expected
 * strings say so literally.
 *
 * <p>The refusals are one test per forbidden thing, so a later widening fails
 * the test that names it.
 */
class HTMLSanitizerMediaTest {

    private static final String SRC = "/h/mediaresource/v1";

    /** The fixed head every surviving player gets: controls and preload forced. */
    private static final String FORCED = "controls=\"controls\" preload=\"metadata\"";

    private static String sanitize(String html) {
        return HTMLSanitizer.sanitize(html);
    }

    /** A video carrying only {@code attr} after a known-good src. */
    private static String videoWith(String attr) {
        return sanitize("<video src=\"" + SRC + "\" " + attr + "></video>");
    }

    private static final String PLAIN_VIDEO = "<video src=\"" + SRC + "\" " + FORCED + "></video>";

    @Nested
    class Allowed {

        @Test
        void shortcodeStyleVideoSurvivesUnchanged() {
            assertEquals("<video class=\"media-player\" controls=\"controls\" preload=\"metadata\""
                            + " playsinline=\"playsinline\" poster=\"/h/mediaresource/p1?w&#61;960\">"
                            + "<source src=\"/h/mediaresource/v1\" type=\"video/mp4\" />"
                            + "<track kind=\"captions\" src=\"/h/mediaresource/c1\" srclang=\"de\" label=\"Deutsch\" />"
                            + "<a class=\"media-fallback\" href=\"/h/mediaresource/v1\">x</a></video>",
                    sanitize("<video class=\"media-player\" controls preload=\"metadata\" playsinline"
                            + " poster=\"/h/mediaresource/p1?w=960\">"
                            + "<source src=\"/h/mediaresource/v1\" type=\"video/mp4\">"
                            + "<track kind=\"captions\" src=\"/h/mediaresource/c1\" srclang=\"de\" label=\"Deutsch\">"
                            + "<a class=\"media-fallback\" href=\"/h/mediaresource/v1\">x</a></video>"));
        }

        @Test
        void audioSurvivesUnchanged() {
            assertEquals("<audio class=\"media-player\" controls=\"controls\" preload=\"metadata\">"
                            + "<source src=\"/h/mediaresource/a1\" type=\"audio/mpeg\" />"
                            + "<a class=\"media-fallback\" href=\"/h/mediaresource/a1\">x</a></audio>",
                    sanitize("<audio class=\"media-player\" controls preload=\"metadata\">"
                            + "<source src=\"/h/mediaresource/a1\" type=\"audio/mpeg\">"
                            + "<a class=\"media-fallback\" href=\"/h/mediaresource/a1\">x</a></audio>"));
        }

        @Test
        void audioSrcAttributeSurvives() {
            assertEquals("<audio src=\"/h/mediaresource/a1\" " + FORCED + "></audio>",
                    sanitize("<audio src=\"/h/mediaresource/a1\" " + FORCED + "></audio>"));
        }

        @Test
        void figureWrapperSurvives() {
            assertEquals("<figure class=\"media media-video\"><video src=\"" + SRC + "\" " + FORCED + "></video>"
                            + "<figcaption class=\"media-caption\">At dusk</figcaption></figure>",
                    sanitize("<figure class=\"media media-video\"><video src=\"" + SRC + "\" " + FORCED + "></video>"
                            + "<figcaption class=\"media-caption\">At dusk</figcaption></figure>"));
        }

        @Test
        void globalAttributesStayOnVideo() {
            assertEquals("<video class=\"c\" id=\"v\" lang=\"de\" dir=\"ltr\" title=\"T\" style=\"max-width:100%\" "
                            + FORCED + "></video>",
                    sanitize("<video class=\"c\" id=\"v\" lang=\"de\" dir=\"ltr\" title=\"T\" style=\"max-width:100%\" "
                            + FORCED + "></video>"));
        }

        @Test
        void videoInsideAnchorStillSanitized() {
            assertEquals("<a href=\"/2026/08/post\"><video " + FORCED + "></video></a>",
                    sanitize("<a href=\"/2026/08/post\"><video src=\"https://evil.example/x.mp4\" autoplay"
                            + " onerror=\"steal()\"></video></a>"));
        }

        @Test
        void posterWithTrueThumbnailQuerySurvives() {
            assertEquals("<video poster=\"/h/mediaresource/p1?t&#61;true\" " + FORCED + "></video>",
                    sanitize("<video poster=\"/h/mediaresource/p1?t=true\" " + FORCED + "></video>"));
        }

        @Test
        void srcWithWidthQueryAndNestedPathSurvives() {
            assertEquals("<video src=\"/pressroom/h/mediaresource/0a1b-C2d3?w&#61;1600\" " + FORCED + "></video>",
                    sanitize("<video src=\"/pressroom/h/mediaresource/0a1b-C2d3?w=1600\" " + FORCED + "></video>"));
        }

        /**
         * Characterisation: written against the pre-phase-5 policy and passing
         * there. The picture's {@code source} keeps exactly its old shape.
         */
        @Test
        void pictureSourceWithSrcsetUnchanged() {
            assertEquals("<picture><source type=\"image/webp\" srcset=\"/m/1?w&#61;480 480w\" sizes=\"100vw\""
                            + " media=\"(min-width: 40em)\" /><img src=\"/m/1\" alt=\"a\" /></picture>",
                    sanitize("<picture><source type=\"image/webp\" srcset=\"/m/1?w=480 480w\" sizes=\"100vw\""
                            + " media=\"(min-width: 40em)\"><img src=\"/m/1\" alt=\"a\"></picture>"));
        }
    }

    @Nested
    class ForcedValues {

        @Test
        void missingControlsIsAddedOnVideoAndAudio() {
            assertEquals("<video src=\"" + SRC + "\" preload=\"none\" controls=\"controls\"></video>",
                    sanitize("<video src=\"" + SRC + "\" preload=\"none\"></video>"));
            assertEquals("<audio src=\"" + SRC + "\" preload=\"none\" controls=\"controls\"></audio>",
                    sanitize("<audio src=\"" + SRC + "\" preload=\"none\"></audio>"));
        }

        @Test
        void controlsValueNormalisedToControls() {
            assertEquals("<video controls=\"controls\" preload=\"none\"></video>",
                    sanitize("<video controls=\"false\" preload=\"none\"></video>"));
            assertEquals("<audio controls=\"controls\" preload=\"none\"></audio>",
                    sanitize("<audio controls=\"\" preload=\"none\"></audio>"));
        }

        @Test
        void preloadAutoBecomesMetadata() {
            assertEquals("<video controls=\"controls\" preload=\"metadata\"></video>",
                    sanitize("<video controls preload=\"auto\"></video>"));
            assertEquals("<audio controls=\"controls\" preload=\"metadata\"></audio>",
                    sanitize("<audio controls preload></audio>"));
        }

        @Test
        void preloadMissingBecomesMetadata() {
            assertEquals("<video src=\"" + SRC + "\" " + FORCED + "></video>",
                    sanitize("<video src=\"" + SRC + "\"></video>"));
            assertEquals("<audio src=\"" + SRC + "\" " + FORCED + "></audio>",
                    sanitize("<audio src=\"" + SRC + "\"></audio>"));
        }

        @Test
        void preloadNoneKept() {
            assertEquals("<video controls=\"controls\" preload=\"none\"></video>",
                    sanitize("<video controls preload=\"NONE\"></video>"));
        }

        @Test
        void preloadMetadataKept() {
            assertEquals("<audio controls=\"controls\" preload=\"metadata\"></audio>",
                    sanitize("<audio controls preload=\"metadata\"></audio>"));
        }

        @Test
        void playsinlineNormalised() {
            assertEquals("<video playsinline=\"playsinline\" " + FORCED + "></video>",
                    sanitize("<video playsinline=\"no\" " + FORCED + "></video>"));
        }
    }

    @Nested
    class Refused {

        @Test
        void autoplayDropped() {
            assertEquals(PLAIN_VIDEO, videoWith(FORCED + " autoplay"));
            assertEquals(PLAIN_VIDEO, videoWith(FORCED + " autoplay=\"autoplay\""));
        }

        @Test
        void loopDropped() {
            assertEquals(PLAIN_VIDEO, videoWith(FORCED + " loop"));
        }

        @Test
        void mutedDropped() {
            assertEquals(PLAIN_VIDEO, videoWith(FORCED + " muted"));
        }

        @Test
        void crossoriginDropped() {
            assertEquals(PLAIN_VIDEO, videoWith(FORCED + " crossorigin=\"anonymous\""));
        }

        @Test
        void controlslistDropped() {
            assertEquals(PLAIN_VIDEO, videoWith(FORCED + " controlslist=\"nodownload\""));
        }

        @Test
        void disablepictureinpictureDropped() {
            assertEquals(PLAIN_VIDEO, videoWith(FORCED + " disablepictureinpicture"));
        }

        @Test
        void disableremoteplaybackDropped() {
            assertEquals(PLAIN_VIDEO, videoWith(FORCED + " disableremoteplayback"));
        }

        @Test
        void widthAndHeightDropped() {
            assertEquals(PLAIN_VIDEO, videoWith(FORCED + " width=\"640\" height=\"360\""));
        }

        @Test
        void dataAttributesDropped() {
            assertEquals(PLAIN_VIDEO, videoWith(FORCED + " data-x=\"1\" data-video-id=\"abc\""));
        }

        @Test
        void srcsetOnVideoDropped() {
            assertEquals(PLAIN_VIDEO, videoWith(FORCED + " srcset=\"/h/mediaresource/v2 2x\""));
        }

        @Test
        void playsinlineOnAudioDropped() {
            assertEquals("<audio src=\"" + SRC + "\" " + FORCED + "></audio>",
                    sanitize("<audio src=\"" + SRC + "\" " + FORCED + " playsinline></audio>"));
        }

        @Test
        void posterOnAudioDropped() {
            assertEquals("<audio src=\"" + SRC + "\" " + FORCED + "></audio>",
                    sanitize("<audio src=\"" + SRC + "\" " + FORCED + " poster=\"/h/mediaresource/p1\"></audio>"));
        }

        @Test
        void defaultOnTrackDropped() {
            assertEquals("<video " + FORCED + "><track kind=\"captions\" src=\"/h/mediaresource/c1\" /></video>",
                    sanitize("<video " + FORCED + "><track kind=\"captions\" src=\"/h/mediaresource/c1\" default></video>"));
        }

        @Test
        void onerrorOnVideoDropped() {
            assertEquals(PLAIN_VIDEO, videoWith(FORCED + " onerror=\"steal()\""));
        }

        @Test
        void onloadstartOnAudioDropped() {
            assertEquals("<audio src=\"" + SRC + "\" " + FORCED + "></audio>",
                    sanitize("<audio src=\"" + SRC + "\" " + FORCED + " onloadstart=\"steal()\"></audio>"));
        }

        @Test
        void onerrorOnSourceDropped() {
            assertEquals("<video " + FORCED + "><source src=\"" + SRC + "\" type=\"video/mp4\" /></video>",
                    sanitize("<video " + FORCED + "><source src=\"" + SRC + "\" type=\"video/mp4\""
                            + " onerror=\"steal()\"></video>"));
        }

        @Test
        void scriptInsideVideoRemoved() {
            assertEquals("<video " + FORCED + ">after</video>",
                    sanitize("<video " + FORCED + "><script>alert(1)</script>after</video>"));
        }

        @Test
        void iframeInsideVideoStripped() {
            assertEquals("<video " + FORCED + "></video>",
                    sanitize("<video " + FORCED + "><iframe src=\"https://evil.example/\"></iframe></video>"));
        }

        @Test
        void embedAndObjectInsideVideoStripped() {
            assertEquals("<video " + FORCED + "></video>",
                    sanitize("<video " + FORCED + "><embed src=\"x.swf\"><object data=\"x.swf\"></object></video>"));
        }

        @Test
        void styleWithExternalUrlIsDropped() {
            assertEquals(PLAIN_VIDEO, videoWith(FORCED + " style=\"background:url(//evil.example/x)\""));
        }
    }

    /**
     * {@code src} (video, audio, source, track) and {@code poster} admit only a
     * root-relative {@code .../mediaresource/<id>} path. Each refusal shows the
     * attribute gone while the element survives.
     */
    @Nested
    class UrlPolicy {

        private static final String BARE_VIDEO = "<video " + FORCED + "></video>";

        private String videoSrc(String src) {
            return sanitize("<video src=\"" + src + "\" " + FORCED + "></video>");
        }

        private String poster(String poster) {
            return sanitize("<video poster=\"" + poster + "\" " + FORCED + "></video>");
        }

        @Test
        void absoluteHttpsSrcDropped() {
            assertEquals(BARE_VIDEO, videoSrc("https://evil.example/x.mp4"));
            assertEquals(BARE_VIDEO, poster("https://evil.example/p.jpg"));
        }

        @Test
        void protocolRelativeSrcDropped() {
            assertEquals(BARE_VIDEO, videoSrc("//evil.example/x.mp4"));
            assertEquals(BARE_VIDEO, videoSrc("//evil.example/h/mediaresource/v1"));
            assertEquals(BARE_VIDEO, poster("//evil.example/h/mediaresource/p1"));
        }

        @Test
        void javascriptSrcDropped() {
            assertEquals(BARE_VIDEO, videoSrc("javascript:alert(1)"));
            assertEquals(BARE_VIDEO, poster("javascript:alert(1)"));
        }

        @Test
        void dataSrcDropped() {
            assertEquals("<audio " + FORCED + "></audio>",
                    sanitize("<audio src=\"data:audio/mp3;base64,SUQzBAAAAAAA\"></audio>"));
            assertEquals(BARE_VIDEO, poster("data:image/png;base64,iVBORw0KGgo"));
        }

        @Test
        void blobSrcDropped() {
            assertEquals(BARE_VIDEO, videoSrc("blob:https://evil.example/0f3c"));
        }

        @Test
        void vbscriptSrcDropped() {
            assertEquals(BARE_VIDEO, videoSrc("vbscript:msgbox(1)"));
        }

        @Test
        void pathOutsideMediaRouteDropped() {
            assertEquals(BARE_VIDEO, videoSrc("/h/other/v1"));
            assertEquals(BARE_VIDEO, videoSrc("/h/other/v1?w=960"));
            assertEquals(BARE_VIDEO, videoSrc("/h/mediaresource/"));
            assertEquals(BARE_VIDEO, videoSrc("/h/mediaresource/v1/more"));
            assertEquals(BARE_VIDEO, videoSrc("h/mediaresource/v1"));
            assertEquals(BARE_VIDEO, poster("/h/resource/p1"));
        }

        @Test
        void dotDotDropped() {
            assertEquals(BARE_VIDEO, videoSrc("/h/../x/mediaresource/v1"));
            assertEquals(BARE_VIDEO, videoSrc("/../mediaresource/v1"));
            assertEquals(BARE_VIDEO, videoSrc("/./mediaresource/v1"));
            assertEquals(BARE_VIDEO, videoSrc("/a..b/mediaresource/v1"));
        }

        /*
         * Pins from the review of the URL policy. Each passed when it was written (characterisation):
         * they hold today's refusals so a later loosening fails a test that names the case.
         */

        /** A slash that only looks like one (DIVISION SLASH, FULLWIDTH SOLIDUS, FRACTION SLASH) is no path separator. */
        @Test
        void unicodeLookalikeSlashIsDropped() {
            assertEquals(BARE_VIDEO, videoSrc("/h\u2215mediaresource/v1"));
            assertEquals(BARE_VIDEO, videoSrc("\uFF0Fh/mediaresource/v1"));
            assertEquals(BARE_VIDEO, videoSrc("/h/mediaresource\u2044v1"));
        }

        /** Absolute, even naming this very site: only a root-relative path is the site's own media. */
        @Test
        void absoluteSameHostHttpsIsDropped() {
            assertEquals(BARE_VIDEO, videoSrc("https://localhost/h/mediaresource/v1"));
            assertEquals(BARE_VIDEO, videoSrc("https://blog.example.com/h/mediaresource/v1"));
            assertEquals(BARE_VIDEO, videoSrc("http://localhost:8080/h/mediaresource/v1"));
        }

        /** The servlet's route is lower case; any other spelling names no media file. */
        @Test
        void uppercaseMediaresourceIsDropped() {
            assertEquals(BARE_VIDEO, videoSrc("/h/MEDIARESOURCE/v1"));
            assertEquals(BARE_VIDEO, videoSrc("/h/MediaResource/v1"));
        }

        @Test
        void doubleSlashMidPathIsDropped() {
            assertEquals(BARE_VIDEO, videoSrc("/h//mediaresource/v1"));
            assertEquals(BARE_VIDEO, videoSrc("/a//b/mediaresource/v1"));
            assertEquals(BARE_VIDEO, videoSrc("/h/mediaresource//v1"));
        }

        @Test
        void percentEncodedTraversalIsDropped() {
            assertEquals(BARE_VIDEO, videoSrc("/h/%2e%2e/mediaresource/v1"));
            assertEquals(BARE_VIDEO, videoSrc("/h/mediaresource/v1%2F..%2Fx"));
        }

        @Test
        void fragmentDropped() {
            assertEquals(BARE_VIDEO, videoSrc("/h/mediaresource/v1#t=10"));
        }

        @Test
        void nonWQueryDropped() {
            assertEquals(BARE_VIDEO, videoSrc("/h/mediaresource/v1?x=1"));
            assertEquals(BARE_VIDEO, videoSrc("/h/mediaresource/v1?w=960&x=1"));
            assertEquals(BARE_VIDEO, videoSrc("/h/mediaresource/v1?t=true"));
        }

        @Test
        void posterWithOtherQueryIsDropped() {
            assertEquals(BARE_VIDEO, poster("/h/mediaresource/p1?x=1"));
            assertEquals(BARE_VIDEO, poster("/h/mediaresource/p1?t=false"));
            assertEquals(BARE_VIDEO, poster("/h/mediaresource/p1?w=960&t=true"));
        }

        @Test
        void queryWTooShortOrLongDropped() {
            assertEquals(BARE_VIDEO, videoSrc("/h/mediaresource/v1?w=1"));
            assertEquals(BARE_VIDEO, videoSrc("/h/mediaresource/v1?w=12345"));
            assertEquals(BARE_VIDEO, poster("/h/mediaresource/p1?w=1"));
        }

        @Test
        void trackSrcHttpsDropped() {
            assertEquals("<video " + FORCED + "><track kind=\"captions\" /></video>",
                    sanitize("<video " + FORCED + "><track kind=\"captions\" src=\"https://evil.example/c.vtt\"></video>"));
        }

        @Test
        void sourceSrcProtocolRelativeDropped() {
            assertEquals("<video " + FORCED + "><source type=\"video/mp4\" /></video>",
                    sanitize("<video " + FORCED + "><source src=\"//evil.example/y.mp4\" type=\"video/mp4\"></video>"));
        }

        @Test
        void idOver64CharsDropped() {
            String id64 = "a".repeat(64);
            assertEquals("<video src=\"/h/mediaresource/" + id64 + "\" " + FORCED + "></video>",
                    videoSrc("/h/mediaresource/" + id64));
            assertEquals(BARE_VIDEO, videoSrc("/h/mediaresource/" + id64 + "a"));
        }

        @Test
        void backslashAndWhitespaceDropped() {
            assertEquals(BARE_VIDEO, videoSrc("/\\evil.example/h/mediaresource/v1"));
            assertEquals(BARE_VIDEO, videoSrc("/h\\mediaresource/v1"));
            assertEquals(BARE_VIDEO, videoSrc(" /h/mediaresource/v1"));
            assertEquals(BARE_VIDEO, videoSrc("/h/mediaresource/v1 "));
            assertEquals(BARE_VIDEO, videoSrc("/h/media resource/v1"));
            assertEquals(BARE_VIDEO, videoSrc("/h/mediaresource/v1&#10;"));
        }

        @Test
        void uppercaseSchemeJavascriptDropped() {
            assertEquals(BARE_VIDEO, videoSrc("JaVaScRiPt:alert(1)"));
        }

        @Test
        void entityObfuscatedJavascriptDropped() {
            assertEquals(BARE_VIDEO, videoSrc("&#x6A;avascript:alert(1)"));
            assertEquals(BARE_VIDEO, videoSrc("&#47;&#47;evil.example/h/mediaresource/v1"));
        }

        @Test
        void emptySrcDropped() {
            assertEquals(BARE_VIDEO, videoSrc(""));
            assertEquals(BARE_VIDEO, poster(""));
        }

        /** Characterisation: {@code src} was refused off these elements before phase 5 and still is. */
        @Test
        void srcStillRefusedOnElementsOutsideTheTable() {
            assertEquals("<div>x</div><figure>y</figure>",
                    sanitize("<div src=\"" + SRC + "\">x</div><figure src=\"" + SRC + "\">y</figure>"));
        }
    }

    @Nested
    class Track {

        private String track(String attrs) {
            return sanitize("<video " + FORCED + "><track " + attrs + "></video>");
        }

        private String expectTrack(String attrs) {
            return "<video " + FORCED + "><track " + attrs + " /></video>";
        }

        @Test
        void kindCaptionsAndSubtitlesKept() {
            assertEquals(expectTrack("kind=\"captions\""), track("kind=\"captions\""));
            assertEquals(expectTrack("kind=\"subtitles\""), track("kind=\"subtitles\""));
        }

        @Test
        void kindMetadataDropped() {
            assertEquals(expectTrack("src=\"/h/mediaresource/c1\""), track("kind=\"metadata\" src=\"/h/mediaresource/c1\""));
        }

        @Test
        void kindChaptersDropped() {
            assertEquals(expectTrack("src=\"/h/mediaresource/c1\""), track("kind=\"chapters\" src=\"/h/mediaresource/c1\""));
        }

        @Test
        void kindDescriptionsDropped() {
            assertEquals(expectTrack("src=\"/h/mediaresource/c1\""),
                    track("kind=\"descriptions\" src=\"/h/mediaresource/c1\""));
        }

        @Test
        void srclangPatternEnforced() {
            assertEquals(expectTrack("srclang=\"de\""), track("srclang=\"de\""));
            assertEquals(expectTrack("srclang=\"pt-BR\""), track("srclang=\"pt-BR\""));
            assertEquals(expectTrack("kind=\"captions\""), track("kind=\"captions\" srclang=\"x y\""));
            assertEquals(expectTrack("kind=\"captions\""), track("kind=\"captions\" srclang=\"&lt;b&gt;\""));
            assertEquals(expectTrack("kind=\"captions\""), track("kind=\"captions\" srclang=\"abcdefghijklmnopqrst\""));
            assertEquals(expectTrack("kind=\"captions\""), track("kind=\"captions\" srclang=\"DE\""));
        }

        @Test
        void labelLongerThan40Dropped() {
            String forty = "L".repeat(40);
            assertEquals(expectTrack("label=\"" + forty + "\""), track("label=\"" + forty + "\""));
            assertEquals(expectTrack("kind=\"captions\""), track("kind=\"captions\" label=\"" + forty + "L\""));
        }

        @Test
        void hostileLabelIsEncoded() {
            assertEquals(expectTrack("label=\"&#34;&gt;&lt;script&gt;\""), track("label='\"><script>'"));
        }

        @Test
        void trackAttributesOutsideTheTableDropped() {
            assertEquals(expectTrack("kind=\"captions\""),
                    track("kind=\"captions\" onload=\"x()\" crossorigin=\"anonymous\" data-x=\"1\""));
        }
    }

    /**
     * Characterisation: these elements were removed before phase 5 and must
     * still be; the media allow-list widened nothing else. (The full
     * {@code HTMLSanitizerTest} runs unmodified alongside.)
     */
    @Nested
    class OtherElementsUnchanged {

        @ParameterizedTest
        @ValueSource(strings = {"canvas", "embed", "object", "iframe", "form", "input", "link", "meta",
                "base", "svg"})
        void noOtherElementBehaviourChanged(String element) {
            String out = sanitize("<p>a</p><" + element + " src=\"" + SRC + "\" data=\"" + SRC
                    + "\" href=\"" + SRC + "\"></" + element + "><p>b</p>");
            assertFalse(out.contains("<" + element), out);
            assertFalse(out.contains("mediaresource"), out);
        }
    }
}
