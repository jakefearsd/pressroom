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

import com.wikantik.pressroom.business.MediaFileManager;
import com.wikantik.pressroom.pojos.WeblogEntry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The {@code [file]} download card. */
class FileShortcodeTest {

    private static final String PDF_URL = "http://example.com/blog/mediaresource/pdf-1";

    private ChildBlockFixture fixture;
    private FileShortcode file;

    @BeforeEach
    void setUp() throws Exception {
        fixture = new ChildBlockFixture();
        fixture.addFile("pdf-1", "Annual_Report-2024.pdf", "application/pdf", 1_258_291);
        file = new FileShortcode(fixture.weblogger);
    }

    private String render(Map<String, String> attributes) {
        return file.render(attributes, null, fixture.context, fixture.reads::add);
    }

    @Test
    void pdfRendersACardWithPreviewTypeLabelSizeAndTitle() {
        fixture.previews.add("pdf-1");

        String html = render(Map.of("id", "pdf-1", "title", "Annual report"));

        assertEquals("\n\n<div class=\"pb-file pb-file-pdf\">"
                + "<div class=\"pb-file-thumb\">"
                + "<img src=\"" + PDF_URL + "?pv=true\" alt=\"\"></div>"
                + "<div class=\"pb-file-body\"><h3 class=\"pb-file-title\"><a href=\"" + PDF_URL
                + "\">Annual report</a></h3>"
                + "<p class=\"pb-file-meta\"><span class=\"pb-file-type\">PDF</span>"
                + "<span class=\"pb-file-size\">1.2 MB</span></p></div></div>\n\n", html);
        assertEquals(1, html.split("<a ", -1).length - 1, "one link per card, on the title: " + html);
    }

    @Test
    void pdfWithoutAPreviewRendersTheTypeIconInstead() {
        String html = render(Map.of("id", "pdf-1"));

        assertTrue(html.contains("<div class=\"pb-file-thumb\"><span class=\"pb-icon pb-icon-file-text\"></span></div>"), html);
        assertFalse(html.contains("<img"), html);
        assertFalse(html.contains("pb-file-link"), html);
        assertEquals(1, html.split("<a ", -1).length - 1, "one link per card, on the title: " + html);
    }

    @ParameterizedTest
    @CsvSource({"letter.docx,,document,Document", "sheet.xlsx,,spreadsheet,Spreadsheet",
            "deck.pptx,,slides,Slides", "photos.zip,,archive,Archive", "data.xyz,,other,File",
            "blob,application/octet-stream,other,File"})
    void nonPdfRendersTheTypeIconAndNoThumbnailImage(String name, String type, String token, String label)
            throws Exception {
        fixture.addFile("f-1", name, type, 2048);
        fixture.previews.add("f-1");

        String html = render(Map.of("id", "f-1"));

        assertTrue(html.contains("class=\"pb-file pb-file-" + token + "\""), html);
        assertTrue(html.contains("<span class=\"pb-file-type\">" + label + "</span>"), html);
        assertTrue(html.contains("<span class=\"pb-file-size\">2 KB</span>"), html);
        assertTrue(html.contains("<span class=\"pb-icon pb-icon-"), html);
        assertFalse(html.contains("<img"), html);
    }

    @Test
    void aPrivateOrForeignOrUnknownIdRendersNothing() throws Exception {
        assertEquals("", render(Map.of("id", "nope")));
        assertEquals("", render(Map.of("id", "mf-private")));
        assertEquals("", render(Map.of("id", "mf-foreign")));

        assertEquals(List.of("blog", "other"), fixture.reads.stream().map(w -> w.getHandle()).toList());

        MediaFileManager failing = mock(MediaFileManager.class);
        when(failing.getMediaFile("boom")).thenThrow(new com.wikantik.pressroom.WebloggerException("down"));
        when(fixture.weblogger.getMediaFileManager()).thenReturn(failing);
        fixture.reads.clear();
        List<com.wikantik.pressroom.pojos.Weblog> reported = new java.util.ArrayList<>();
        assertEquals("", file.render(Map.of("id", "boom"), null, fixture.context, reported::add));
        assertEquals(java.util.Collections.singletonList(null), reported);
    }

    @Test
    void aBlankIdLeavesTheTextAsWritten() {
        assertNull(render(Map.of()));
        assertNull(render(Map.of("id", "  ")));
    }

    /**
     * Characterisation (written against the code before the explicit {@code weblog == null} guard,
     * and passing there because {@link PublicMedia#resolve} refuses a null weblog first): no
     * context, or a context without a weblog, renders nothing and never reaches the media tier.
     * The guard makes it hold without relying on that, so the locale lookup can never meet null.
     */
    @Test
    void aMissingContextRendersNothingNotAnError() {
        assertEquals("", file.render(Map.of("id", "pdf-1"), null, null, ShortcodeReads.IGNORED));
        assertEquals("", file.render(Map.of("id", "pdf-1"), null, new WeblogEntry(),
                ShortcodeReads.IGNORED));
        verify(fixture.weblogger, never()).getMediaFileManager();
        assertTrue(file.render(Map.of("id", "pdf-1"), null, fixture.context).contains("pb-file-pdf"));
    }

    @Test
    void titleAndNameAreEscapedOnce() throws Exception {
        String html = render(Map.of("id", "pdf-1", "title", "<script>&\"'"));
        // one level: the shared escape leaves a bare ampersand to the sanitizer, as [card] titles do
        assertTrue(html.contains(">&lt;script&gt;&&quot;&#39;</a></h3>"), html);
        assertFalse(html.contains("<script>"), html);

        fixture.addFile("amp", "a&b.pdf", "application/pdf", 10);
        html = render(Map.of("id", "amp"));
        assertTrue(html.contains(">a&b</a></h3>"), html);
        assertFalse(html.contains("&amp;amp;"), html);

        fixture.addFile("markup", "<b>x.pdf", "application/pdf", 10);
        html = render(Map.of("id", "markup"));
        assertFalse(html.contains("<b>"), html);
        assertTrue(html.contains("x</a></h3>"), html);
    }

    @Test
    void titleFallsBackToFileNameAsWords() throws Exception {
        fixture.addFile("w", "IMG_2034 resume-final.pdf", "application/pdf", 10);
        assertTrue(render(Map.of("id", "w")).contains(">IMG 2034 resume final</a></h3>"));
        assertTrue(render(Map.of("id", "w", "title", "  ")).contains(">IMG 2034 resume final</a></h3>"));
    }

    @Test
    void extensionlessAndEmptyNames() throws Exception {
        fixture.addFile("e1", "README", null, 10);
        assertTrue(render(Map.of("id", "e1")).contains(">README</a></h3>"));
        fixture.addFile("e2", null, null, 10);
        String html = render(Map.of("id", "e2"));
        assertTrue(html.contains("<h3 class=\"pb-file-title\"><a href=\"http://example.com/blog/mediaresource/e2\"></a></h3>"),
                html);
    }

    @Test
    void sizeFormatting() {
        assertEquals("", FileShortcode.size(0));
        assertEquals("", FileShortcode.size(-5));
        assertEquals("1 B", FileShortcode.size(1));
        assertEquals("812 B", FileShortcode.size(812));
        assertEquals("1023 B", FileShortcode.size(1023));
        assertEquals("1 KB", FileShortcode.size(1024));
        assertEquals("1.5 KB", FileShortcode.size(1536));
        assertEquals("340 KB", FileShortcode.size(348_160));
        assertEquals("1 MB", FileShortcode.size(1_048_576));
        assertEquals("1.2 MB", FileShortcode.size(1_258_291));
        assertEquals("25 MB", FileShortcode.size(25L * 1024 * 1024));
        assertEquals("1 MB", FileShortcode.size(1_048_575), "never 1024 KB");
        assertEquals("8388608 TB", FileShortcode.size(Long.MAX_VALUE));
    }

    @Test
    void sizeIsLocaleIndependent() {
        java.util.Locale before = java.util.Locale.getDefault();
        try {
            java.util.Locale.setDefault(java.util.Locale.GERMANY);
            assertEquals("1.2 MB", FileShortcode.size(1_258_291));
        } finally {
            java.util.Locale.setDefault(before);
        }
    }

    @Test
    void anUnknownSizeLeavesOutTheSizeSpan() throws Exception {
        fixture.addFile("z", "x.pdf", "application/pdf", 0);
        String html = render(Map.of("id", "z"));
        assertFalse(html.contains("pb-file-size"), html);
        assertTrue(html.contains("pb-file-type"), html);
    }

    @Test
    void outputSurvivesTheSanitizerUnchanged() throws Exception {
        fixture.addFile("d", "a.docx", null, 5000);
        fixture.addFile("n", "a.xyz", null, 0);
        BlockAssertions.assertSurvivesSanitizer(render(Map.of("id", "pdf-1", "title", "A <b>&</b>")));
        fixture.previews.add("pdf-1");
        BlockAssertions.assertSurvivesSanitizer(render(Map.of("id", "pdf-1", "title", "A")));
        BlockAssertions.assertSurvivesSanitizer(render(Map.of("id", "d")));
        BlockAssertions.assertSurvivesSanitizer(render(Map.of("id", "n")));
    }

    @Test
    void cardShowsPreviewOnceItExists() {
        String without = render(Map.of("id", "pdf-1"));
        fixture.previews.add("pdf-1");
        String with = render(Map.of("id", "pdf-1"));

        assertFalse(without.contains("?pv=true"), without);
        assertTrue(with.contains("?pv=true"), with);
    }

    @Test
    void aFailingPreviewLookupRendersTheIconCard() {
        when(fixture.weblogger.getFileContentManager()).thenThrow(new IllegalStateException("down"));

        String html = render(Map.of("id", "pdf-1"));

        assertTrue(html.contains("pb-icon-file-text"), html);
        assertFalse(html.contains("<img"), html);
    }

    @Test
    void fileInsideASectionAndInAPostRenders() {
        fixture.previews.add("pdf-1");
        ShortcodeExpander expander = ShortcodeExpander.builtIn(fixture.weblogger, mock(MediaFileManager.class));

        String inSection = expander.expand(fixture.context, "[section tone=\"soft\"]Get it:\n\n[file id=\"pdf-1\" title=\"Report\"][/section]");
        String inPost = expander.expand(fixture.context, "Read the [file id=\"pdf-1\"] now");

        assertTrue(inSection.contains("class=\"pb-section pb-tone-soft\"") && inSection.contains("class=\"pb-file pb-file-pdf\""),
                inSection);
        assertTrue(inPost.contains("class=\"pb-file pb-file-pdf\"") && inPost.contains("Annual Report 2024"), inPost);
        BlockAssertions.assertSurvivesSanitizer(inSection.strip());
    }

    @Test
    void theCardOffersAFormWithTheNonImageMediaField() {
        ShortcodeCard card = file.getCard();

        assertEquals("file", card.name());
        assertEquals("shortcode.file.label", card.labelKey());
        assertEquals("[file id=\"media-id\" title=\"Document title\"]", card.snippet());
        assertEquals("id", card.schema().fields().get(0).name());
        assertFalse(card.schema().fields().get(0).imagesOnly());
        assertEquals("file", file.getName());
    }
}
