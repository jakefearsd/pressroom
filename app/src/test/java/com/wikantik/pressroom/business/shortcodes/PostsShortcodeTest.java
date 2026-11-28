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

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.MediaFileManager;
import com.wikantik.pressroom.business.URLStrategy;
import com.wikantik.pressroom.business.WeblogEntryManager;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.pojos.MediaFile;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogEntry;
import com.wikantik.pressroom.pojos.WeblogEntry.PubStatus;
import com.wikantik.pressroom.pojos.WeblogEntrySearchCriteria;
import com.wikantik.pressroom.pojos.WeblogEntrySearchCriteria.SortBy;
import com.wikantik.pressroom.pojos.WeblogEntrySearchCriteria.SortOrder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The {@code [posts]} block against a mocked tier: the markup Task 2's block
 * CSS styles, the count and category rules, the empty and degraded outcomes.
 * Freshness (the entry cache) is PostsShortcodeFreshnessTest.
 */
class PostsShortcodeTest {

    private static final String IMAGE_URL = "http://example.com/blog/mediaresource/mf-1";

    private Weblog weblog;
    private Weblogger weblogger;
    private WeblogEntryManager entries;
    private MediaFileManager mediaFiles;
    private PostsShortcode shortcode;
    private final List<Weblog> reads = new ArrayList<>();
    private final List<WeblogEntry> posts = new ArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        weblog = new Weblog();
        weblog.setHandle("blog");
        weblog.setLocale("en_US");
        weblog.setTimeZone("UTC");

        entries = mock(WeblogEntryManager.class);
        when(entries.getWeblogEntries(any())).thenAnswer(call -> List.copyOf(posts));
        mediaFiles = mock(MediaFileManager.class);
        URLStrategy urls = mock(URLStrategy.class);
        when(urls.getWeblogEntryURL(any(Weblog.class), any(), any(), any(Boolean.class)))
                .thenAnswer(call -> "http://example.com/blog/entry/" + call.getArgument(2));
        when(urls.getMediaFileURL(weblog, "mf-1", true)).thenReturn(IMAGE_URL);
        weblogger = mock(Weblogger.class);
        when(weblogger.getWeblogEntryManager()).thenReturn(entries);
        when(weblogger.getMediaFileManager()).thenReturn(mediaFiles);
        when(weblogger.getUrlStrategy()).thenReturn(urls);
        shortcode = new PostsShortcode(weblogger);
    }

    private WeblogEntry post(String anchor, String title, long pubTime) {
        WeblogEntry post = new WeblogEntry();
        post.setWebsite(weblog);
        post.setAnchor(anchor);
        post.setTitle(title);
        post.setStatus(PubStatus.PUBLISHED);
        post.setPubTime(new Timestamp(pubTime));
        posts.add(post);
        return post;
    }

    private void featuredImage(WeblogEntry post) throws WebloggerException {
        MediaFile photo = new MediaFile();
        photo.setId("mf-1");
        photo.setWeblog(weblog);
        photo.setName("hawk.jpg");
        photo.setContentType("image/jpeg");
        photo.setWidth(1200);
        photo.setHeight(800);
        when(mediaFiles.getMediaFile("mf-1")).thenReturn(photo);
        post.setFeaturedImageId("mf-1");
    }

    private String render(Map<String, String> attributes) {
        return shortcode.render(attributes, null, weblogContext(), reads::add);
    }

    private ShortcodeContext weblogContext() {
        WeblogEntry host = new WeblogEntry();
        host.setWebsite(weblog);
        return host;
    }

    private WeblogEntrySearchCriteria lastQuery() throws WebloggerException {
        ArgumentCaptor<WeblogEntrySearchCriteria> captor = ArgumentCaptor.forClass(WeblogEntrySearchCriteria.class);
        verify(entries).getWeblogEntries(captor.capture());
        return captor.getValue();
    }

    @Test
    void rendersDocumentedMarkupForThreePosts() throws Exception {
        WeblogEntry first = post("one", "First post", 1_700_000_000_000L);
        post("two", "Second post", 1_690_000_000_000L);
        post("three", "Third post", 1_680_000_000_000L);
        featuredImage(first);

        String html = render(Map.of("title", "Latest <news>"));

        assertTrue(html.startsWith("\n\n<div class=\"pb-posts\"><h2 class=\"pb-posts-title\">Latest &lt;news&gt;</h2>\n"
                + "<div class=\"pb-posts-list\"><div class=\"pb-post\">"
                + "<div class=\"pb-post-media\"><a href=\"http://example.com/blog/entry/one\"><picture>"), html);
        assertTrue(html.contains("sizes=\"(min-width: 48rem) 25vw, 50vw\""), html);
        assertTrue(html.contains("<div class=\"pb-post-body\"><p class=\"pb-post-date\">Nov 14, 2023</p>\n"
                + "<h3 class=\"pb-post-title\"><a href=\"http://example.com/blog/entry/one\">First post</a></h3>"), html);
        assertEquals(3, html.split("class=\"pb-post\"", -1).length - 1);
        assertTrue(html.indexOf("First post") < html.indexOf("Second post")
                && html.indexOf("Second post") < html.indexOf("Third post"), html);
        assertTrue(html.endsWith("</div>\n\n"), html);
        assertTrue(reads.isEmpty() || reads.stream().allMatch(weblog::equals),
                "it reads only its own weblog: " + reads);
        BlockAssertions.assertSurvivesSanitizer(html);
    }

    @Test
    void queryIsThisBlogsPublishedPostsNewestFirst() throws Exception {
        post("one", "One", 1L);
        render(Map.of());

        WeblogEntrySearchCriteria wesc = lastQuery();
        assertEquals(weblog, wesc.getWeblog());
        assertEquals(PubStatus.PUBLISHED, wesc.getStatus());
        assertEquals(SortBy.PUBLICATION_TIME, wesc.getSortBy());
        assertEquals(SortOrder.DESCENDING, wesc.getSortOrder());
        assertNull(wesc.getCatName());
    }

    @Test
    void countDefaultsToThreeAndClampsToTwelve() throws Exception {
        post("one", "One", 1L);
        for (String[] each : new String[][] {
                {null, "3"}, {"", "3"}, {"lots", "3"}, {"2.5", "3"}, {"0", "1"}, {"-4", "1"},
                {"1", "1"}, {" 7 ", "7"}, {"12", "12"}, {"13", "12"}, {"99999999999", "3"}}) {
            Map<String, String> attributes = each[0] == null ? Map.of() : Map.of("count", each[0]);
            WeblogEntryManager manager = mock(WeblogEntryManager.class);
            when(weblogger.getWeblogEntryManager()).thenReturn(manager);
            when(manager.getWeblogEntries(any())).thenReturn(List.of());

            render(attributes);

            ArgumentCaptor<WeblogEntrySearchCriteria> captor = ArgumentCaptor.forClass(WeblogEntrySearchCriteria.class);
            verify(manager).getWeblogEntries(captor.capture());
            assertEquals(Integer.parseInt(each[1]), captor.getValue().getMaxResults(), "count=" + each[0]);
        }
    }

    @Test
    void categoryFiltersByName() throws Exception {
        post("one", "One", 1L);
        render(Map.of("category", " Travel "));
        assertEquals("Travel", lastQuery().getCatName());
    }

    @Test
    void rendersNothingWithoutPostsOrWithAnUnknownCategory() {
        assertEquals("", render(Map.of("title", "Latest")));
        assertEquals("", render(Map.of("category", "No such category", "title", "Latest")));
        assertTrue(reads.isEmpty());
    }

    @Test
    void aPostWithoutAFeaturedImageDropsOnlyTheThumbnail() throws Exception {
        WeblogEntry withImage = post("one", "One", 2L);
        post("two", "Two", 1L);
        featuredImage(withImage);

        String html = render(Map.of());

        assertEquals(1, html.split("pb-post-media", -1).length - 1, html);
        assertEquals(2, html.split("class=\"pb-post-title\"", -1).length - 1, html);
        assertFalse(html.contains("pb-posts-title"), html);
    }

    @Test
    void aPrivateOrForeignFeaturedImageIsRefusedButThePostStays() throws Exception {
        WeblogEntry one = post("one", "One", 1L);
        featuredImage(one);
        Weblog other = new Weblog();
        other.setHandle("other");
        mediaFiles.getMediaFile("mf-1").setWeblog(other);

        String html = render(Map.of());

        assertFalse(html.contains("<picture"), html);
        assertTrue(html.contains(">One</a>"), html);
        assertEquals(List.of(other), reads, "the foreign owner is reported, not hidden");
    }

    @Test
    void titleIsEmittedBareBecauseEntryTitlesAreStoredEscaped() {
        post("tj", "Tom &amp; Jerry", 1L);

        String html = render(Map.of());

        assertEquals(1, html.split("Tom &amp; Jerry", -1).length - 1, html);
        assertFalse(html.contains("&amp;amp;"), html);
    }

    /** A post saved without a title still gets a link a reader can see and a screen reader can name. */
    @Test
    void aPostWithoutATitleIsLinkedByItsDateOrElseItsAnchor() {
        post("untitled", "  ", 1_700_000_000_000L);
        WeblogEntry undated = post("no-date", "", 1L);
        undated.setPubTime(null);

        String html = render(Map.of());

        assertFalse(html.contains("\"></a>"), html);
        assertTrue(html.matches("(?s).*<h3 class=\"pb-post-title\"><a href=\"[^\"]+\">Nov 14, 2023</a></h3>.*"), html);
        assertTrue(html.contains(">no-date</a></h3>"), html);
    }

    @Test
    void aFailedQueryLeavesTheTextAndReportsNullToReads() throws Exception {
        when(entries.getWeblogEntries(any())).thenThrow(new WebloggerException("db down"));

        assertNull(render(Map.of()));
        assertEquals(1, reads.size());
        assertNull(reads.get(0));
    }

    @Test
    void anUnexpectedFailureNeverEscapes() throws Exception {
        when(entries.getWeblogEntries(any())).thenThrow(new IllegalStateException("boom"));

        assertNull(render(Map.of()));
        assertNull(reads.get(0));
    }

    @Test
    void outsideAnyWeblogTheTextStaysAsWritten() {
        assertNull(shortcode.render(Map.of(), null, null));
        assertNull(shortcode.render(Map.of(), null, new WeblogEntry()));
    }

    @Test
    void aPostWithoutAPublicationTimeDropsOnlyTheDate() {
        WeblogEntry post = post("one", "One", 1L);
        post.setPubTime(null);

        String html = shortcode.render(Map.of(), null, weblogContext());

        assertFalse(html.contains("pb-post-date"), html);
        assertTrue(html.contains(">One</a>"), html);
    }

    @Test
    void outputSurvivesTheSanitizer() throws Exception {
        WeblogEntry first = post("one", "Tom &amp; Jerry", 3L);
        post("two", "Two", 2L);
        featuredImage(first);
        String html = render(Map.of("title", "Latest"));

        BlockAssertions.assertSurvivesSanitizer(html);
    }

    @Test
    void snippetRendersABlock() {
        ShortcodeCard card = shortcode.getCard();
        assertNotNull(card);
        assertEquals("posts", card.name());
        post("one", "One", 1L);
        String html = render(Map.of("count", "3", "title", "Latest articles"));
        assertTrue(html.contains("Latest articles") && html.contains("pb-post"), html);
    }
}
