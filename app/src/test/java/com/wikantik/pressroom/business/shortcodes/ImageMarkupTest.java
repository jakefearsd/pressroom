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

import com.wikantik.pressroom.business.MediaFileManager;
import com.wikantik.pressroom.business.URLStrategy;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.pojos.MediaFile;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogEntry;
import com.wikantik.pressroom.pojos.wrapper.MediaFileWrapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The {@code <picture>} markup {@link ImageShortcode} and the block shortcodes share. */
class ImageMarkupTest {

    private static final String URL = "http://example.com/pressroom/blog/mediaresource/mf-1";
    private static final String SRCSET = URL + "?w=480 480w, " + URL + "?w=960 960w, " + URL + " 1200w";
    private static final String PICTURE_A_RED_HAWK = "<picture>\n"
            + "<source type=\"image/webp\" srcset=\"" + SRCSET + "\" sizes=\"100vw\">\n"
            + "<img src=\"" + URL + "\" srcset=\"" + SRCSET + "\" sizes=\"100vw\" width=\"1200\" height=\"800\""
            + " alt=\"A &quot;red&quot; &lt;hawk&gt;\" loading=\"lazy\" decoding=\"async\""
            + " data-blurhash=\"LEHV6nWB2yk8pyo0adR*.7kCMdnj\" style=\"background-color:#979695\">\n"
            + "</picture>";

    private Weblogger weblogger;
    private WeblogEntry entry;
    private MediaFile photo;

    @BeforeEach
    void setUp() throws Exception {
        Weblog weblog = new Weblog();
        weblog.setHandle("blog");
        entry = new WeblogEntry();
        entry.setWebsite(weblog);

        photo = new MediaFile();
        photo.setId("mf-1");
        photo.setWeblog(weblog);
        photo.setName("red_hawk.jpg");
        photo.setContentType("image/jpeg");
        photo.setWidth(1200);
        photo.setHeight(800);
        photo.setBlurhash("LEHV6nWB2yk8pyo0adR*.7kCMdnj");

        MediaFileManager mediaFileManager = mock(MediaFileManager.class);
        when(mediaFileManager.getMediaFile("mf-1")).thenReturn(photo);
        URLStrategy urls = mock(URLStrategy.class);
        when(urls.getMediaFileURL(weblog, "mf-1", true)).thenReturn(URL);
        weblogger = mock(Weblogger.class);
        when(weblogger.getMediaFileManager()).thenReturn(mediaFileManager);
        when(weblogger.getUrlStrategy()).thenReturn(urls);
    }

    /**
     * Characterisation test, written before the {@code <picture>} construction
     * moved out of {@link ImageShortcode} into {@link ImageMarkup}: it passed
     * against the old code and pins the shortcode's whole output byte for byte,
     * so the move changed nothing an entry renders.
     */
    @Test
    void imageShortcodeOutputIsUnchangedByTheMove() {
        String html = new ImageShortcode(weblogger).render(
                Map.of("id", "mf-1", "caption", "A \"red\" <hawk>"), null, entry);

        assertEquals("<figure class=\"shortcode-image\">\n" + PICTURE_A_RED_HAWK + "\n"
                + "<figcaption>A &quot;red&quot; &lt;hawk&gt;</figcaption>\n</figure>", html);
    }

    private MediaFileWrapper media() {
        return MediaFileWrapper.wrap(photo, weblogger.getUrlStrategy(), weblogger);
    }

    @Test
    void pictureMatchesWhatImageShortcodeEmbeds() {
        assertEquals(PICTURE_A_RED_HAWK, ImageMarkup.picture(media(), "100vw", "A \"red\" <hawk>"));
    }

    @Test
    void theSizesHintIsTheCallersAndEscaped() {
        String html = ImageMarkup.picture(media(), "(min-width: 48rem) 50vw, 100vw", null);
        assertTrue(html.contains("<source type=\"image/webp\" srcset=\"" + SRCSET
                + "\" sizes=\"(min-width: 48rem) 50vw, 100vw\">"), html);
        assertTrue(html.contains(" sizes=\"(min-width: 48rem) 50vw, 100vw\" width="), html);
        assertTrue(ImageMarkup.picture(media(), "\"><x", null).contains("sizes=\"&quot;&gt;&lt;x\""));
    }

    @Test
    void onlyBothDimensionsReserveTheBox() {
        photo.setHeight(0);
        assertFalse(ImageMarkup.picture(media(), "100vw", null).contains("width="));
    }

    /** A given alt wins verbatim, even empty (decorative); without one, the stored alt text, then the filename as words. */
    @Test
    void altChainIsGivenAltThenStoredAltTextThenTheFileNameAsWords() {
        photo.setAltText("A hawk on a post");
        assertTrue(ImageMarkup.picture(media(), "100vw", "Placement alt").contains(" alt=\"Placement alt\" "));
        assertTrue(ImageMarkup.picture(media(), "100vw", "").contains(" alt=\"\" "));
        assertTrue(ImageMarkup.picture(media(), "100vw", null).contains(" alt=\"A hawk on a post\" "));
        photo.setAltText("  ");
        assertTrue(ImageMarkup.picture(media(), "100vw", null).contains(" alt=\"red hawk\" "));
        photo.setName(" ");
        assertTrue(ImageMarkup.picture(media(), "100vw", null).contains(" alt=\"\" "));
    }

    @Test
    void anImageOutsideTheLadderWithoutBlurhashIsAPlainImg() {
        photo.setContentType("image/gif");
        photo.setBlurhash(null);
        photo.setWidth(0);

        assertEquals("<picture>\n<img src=\"" + URL + "\" alt=\"red hawk\" loading=\"lazy\" decoding=\"async\">\n"
                + "</picture>", ImageMarkup.picture(media(), "100vw", null));
    }

    @Test
    void aBlurhashWithoutAnAverageColourAddsNoStyle() {
        photo.setBlurhash("x");
        String html = ImageMarkup.picture(media(), "100vw", null);
        assertTrue(html.contains(" data-blurhash=\"x\""), html);
        assertFalse(html.contains("style="), html);
    }

    @Test
    void thePictureSurvivesTheSanitizer() {
        BlockAssertions.assertSurvivesSanitizer("<div class=\"pb-card-media\">"
                + ImageMarkup.picture(media(), "(min-width: 48rem) 33vw, 100vw", "A \"red\" <hawk> & co") + "</div>");
    }

    /** The loading hint: lazy by default, eager when the picture is the first thing on the page. */
    @Test
    void anEagerPictureSaysSo() {
        assertTrue(ImageMarkup.picture(media(), "100vw", null).contains(" loading=\"lazy\" "));
        assertTrue(ImageMarkup.picture(media(), "100vw", null, true).contains(" loading=\"lazy\" "));
        String eager = ImageMarkup.picture(media(), "100vw", null, false);
        assertTrue(eager.contains(" loading=\"eager\" decoding=\"async\""), eager);
        assertFalse(eager.contains("lazy"), eager);
    }
}
