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

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.sql.Timestamp;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.wikantik.pressroom.business.MediaFileManager;
import com.wikantik.pressroom.business.URLStrategy;
import com.wikantik.pressroom.business.WeblogEntryManager;
import com.wikantik.pressroom.pojos.WeblogEntry;
import com.wikantik.pressroom.pojos.WeblogPage;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The class contract between the block handlers and the showBlockStyles macro in
 * {@code weblog.vm}: the {@code pb-} classes the block handlers emit, and the {@code media}
 * classes of the {@code [video]} and {@code [audio]} players, over every variant (each hero
 * side, each tone, each column count, each card style, every optional part present), are
 * exactly the classes the block styles name. A class styled but never
 * emitted is dead CSS; a class emitted but never styled is a block part no theme sees
 * laid out. The per-icon classes ({@code pb-icon-NAME}) are the icon stylesheet's, pinned
 * by {@code BlockStylesThemeContractTest}, and left out on both sides.
 */
class BlockClassContractTest {

    private static final Pattern EMITTED = Pattern.compile("class=\"([^\"]*)\"");
    private static final Pattern STYLED = Pattern.compile("\\.(pb-[a-z0-9-]+|media(?:-[a-z0-9-]+)?)");

    private static final String EVERY_VARIANT = String.join("\n\n",
            "[hero image=\"mf-1\" side=\"right\" action=\"Go\" href=\"about\"]Hi[/hero]",
            "[hero image=\"mf-1\" side=\"left\"]Hi[/hero]",
            "[hero image=\"mf-1\" side=\"behind\"]Hi[/hero]",
            "[section]Plain[/section]",
            "[section tone=\"soft\"]Soft[/section]",
            "[section tone=\"strong\"]Strong[/section]",
            "[section tone=\"accent\"]Accent[/section]",
            "[features columns=\"2\"][feature icon=\"star\" title=\"A\"]Body[/feature][/features]",
            "[features columns=\"3\"][feature image=\"mf-1\" title=\"B\"]Body[/feature][/features]",
            "[features columns=\"4\"][feature title=\"C\"]Body[/feature][/features]",
            "[cards style=\"list\"][card image=\"mf-1\" title=\"A\" href=\"about\"]Body[/card][/cards]",
            "[cards style=\"grid\"][card title=\"B\"]Body[/card][/cards]",
            "[cards style=\"large\"][card title=\"C\"]Body[/card][/cards]",
            "[timeline][event when=\"2020\" title=\"A\" place=\"Here\"]Body[/event][/timeline]",
            "[posts title=\"Latest\"]",
            "[file id=\"f-pdf\"]",
            "[file id=\"f-doc\"]",
            "[file id=\"f-xls\"]",
            "[file id=\"f-ppt\"]",
            "[file id=\"f-zip\"]",
            "[file id=\"f-other\"]",
            "[video id=\"v-mp4\" poster=\"mf-1\" captions=\"c-vtt\" lang=\"de\" label=\"Deutsch\"]A caption[/video]",
            "[video id=\"v-mp4\"]",
            "[audio id=\"a-mp3\"]A caption[/audio]",
            "[audio id=\"a-mp3\"]");

    @Test
    void theHandlersEmitExactlyTheClassesTheBlockStylesName() throws Exception {
        ChildBlockFixture tier = new ChildBlockFixture();
        onePostWithAPicture(tier);
        tier.addFile("f-pdf", "plain.pdf", "application/pdf", 900);
        tier.addFile("f-doc", "letter.docx", null, 20_000);
        tier.addFile("f-xls", "sheet.xlsx", null, 20_000);
        tier.addFile("f-ppt", "deck.pptx", null, 20_000);
        tier.addFile("f-zip", "photos.zip", null, 20_000);
        tier.addFile("f-other", "thing.xyz", null, 20_000);
        tier.addFile("v-mp4", "clip.mp4", "video/mp4", false, false);
        tier.addFile("c-vtt", "de.vtt", "text/vtt", false, false);
        tier.addFile("a-mp3", "song.mp3", "audio/mpeg", false, false);
        ShortcodeExpander expander = ShortcodeExpander.builtIn(tier.weblogger, mock(MediaFileManager.class));
        String html = expander.expand(tier.context, EVERY_VARIANT)
                // [subpages] renders only on a stored page that has children
                + expander.expand(pageWithAChild(tier), "[subpages]");

        Set<String> emitted = new TreeSet<>();
        Matcher classes = EMITTED.matcher(html);
        while (classes.find()) {
            for (String token : classes.group(1).split(" ")) {
                if (token.startsWith("pb-") && !token.startsWith("pb-icon-") || isMediaClass(token)) {
                    emitted.add(token);
                }
            }
        }
        Set<String> styled = new TreeSet<>();
        Matcher selectors = STYLED.matcher(blockStyles());
        while (selectors.find()) {
            if (!selectors.group(1).startsWith("pb-icon-")) {
                styled.add(selectors.group(1));
            }
        }

        assertTrue(emitted.size() > 30, "every variant renders:\n" + html);
        assertTrue(emitted.containsAll(Set.of("media", "media-video", "media-audio", "media-player", "media-caption",
                "media-fallback")), "the players render:\n" + html);
        Set<String> dead = new TreeSet<>(styled);
        dead.removeAll(emitted);
        Set<String> unstyled = new TreeSet<>(emitted);
        unstyled.removeAll(styled);
        assertEquals(Set.of(), dead, "styled but never emitted");
        assertEquals(Set.of(), unstyled, "emitted but never styled");
    }

    /** {@code media} and {@code media-*}: the video and audio players' classes. */
    private static boolean isMediaClass(String token) {
        return "media".equals(token) || token.startsWith("media-");
    }

    /** The rules of the showBlockStyles macro, comments and the markup-contract comment above it left out. */
    private static String blockStyles() throws Exception {
        String vm = Files.readString(Paths.get("src/main/webapp/WEB-INF/velocity/weblog.vm"), StandardCharsets.UTF_8);
        int start = vm.indexOf("#macro(showBlockStyles)");
        int end = vm.indexOf("\n#end", start);
        assertTrue(start > 0 && end > start, "the showBlockStyles macro is in weblog.vm");
        return vm.substring(start, end).replaceAll("(?s)/\\*.*?\\*/", "");
    }

    private static WeblogPage pageWithAChild(ChildBlockFixture tier) throws Exception {
        WeblogPage section = new WeblogPage();
        section.setId("section");
        section.setWeblog(tier.weblog);
        section.setSlug("section");
        WeblogPage child = new WeblogPage();
        child.setId("child");
        child.setWeblog(tier.weblog);
        child.setSlug("child");
        child.setTitle("Child");
        child.setSearchDescription("About the child");
        child.setStatus(WeblogPage.PubStatus.PUBLISHED);
        child.setParent(section);
        when(tier.weblogger.getWeblogPageManager().getPublishedChildren(section)).thenReturn(List.of(child));
        when(tier.weblogger.getUrlStrategy().getWeblogStaticPageURL(tier.weblog, child, true))
                .thenReturn("http://example.com/blog/section/child");
        return section;
    }

    private static void onePostWithAPicture(ChildBlockFixture tier) throws Exception {
        WeblogEntry post = new WeblogEntry();
        post.setWebsite(tier.weblog);
        post.setAnchor("hello");
        post.setTitle("Hello");
        post.setStatus(WeblogEntry.PubStatus.PUBLISHED);
        post.setPubTime(new Timestamp(1_700_000_000_000L));
        post.setFeaturedImageId("mf-1");
        WeblogEntryManager entries = mock(WeblogEntryManager.class);
        when(entries.getWeblogEntries(any())).thenReturn(List.of(post));
        when(tier.weblogger.getWeblogEntryManager()).thenReturn(entries);
        URLStrategy urls = tier.weblogger.getUrlStrategy();
        when(urls.getWeblogEntryURL(any(com.wikantik.pressroom.pojos.Weblog.class), any(), any(), any(Boolean.class)))
                .thenReturn("http://example.com/blog/entry/hello");
    }
}
