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
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.business.EntryHtmlCache;
import com.wikantik.pressroom.business.EntryRenderer;
import com.wikantik.pressroom.business.WeblogEntryManager;
import com.wikantik.pressroom.business.plugins.PluginManager;
import com.wikantik.pressroom.business.runnable.ScheduledEntriesTask;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogCategory;
import com.wikantik.pressroom.pojos.WeblogEntry;
import com.wikantik.pressroom.pojos.WeblogEntry.PubStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The freshness guarantee of {@code [posts]}: a host page that lists posts is
 * kept in the entry HTML cache, which expires only through the weblog's
 * {@code lastModified}, so every change to the list (a post published
 * directly or by the schedule, edited, trashed, unpublished, its category
 * renamed or removed) must move that timestamp. Each test renders a host
 * through {@link EntryRenderer#cachedTransformedText} with the cache on, makes
 * the change through the real tier, and renders again.
 *
 * <p>Characterisation tests of existing behaviour: they passed on first run
 * (the scheduled-publish and category paths included), so no
 * {@code lastModified} fix was needed.
 */
class PostsShortcodeFreshnessTest {

    private User user;
    private Weblog blog;
    private EntryRenderer renderer;
    private WeblogEntry host;
    /** How often the handler really ran: a cache hit leaves it unchanged. */
    private final AtomicInteger handlerRuns = new AtomicInteger();

    @BeforeEach
    void setUp() throws Exception {
        TestUtils.setupWeblogger();
        user = TestUtils.setupUser("postsFreshUser");
        blog = TestUtils.setupWeblog("postsfreshblog", user);
        TestUtils.endSession(true);

        PluginManager plugins = mock(PluginManager.class);
        when(plugins.getWeblogEntryPlugins(any())).thenReturn(Map.of());
        renderer = new EntryRenderer(
                new ShortcodeExpander(List.of(new PostsShortcode(TestUtils.weblogger()) {
                    @Override
                    public String render(Map<String, String> attributes, String body, ShortcodeContext content,
                                         ShortcodeReads reads) {
                        handlerRuns.incrementAndGet();
                        return super.render(attributes, body, content, reads);
                    }
                })), plugins,
                TestUtils.weblogger().getUrlStrategy(),
                new EntryHtmlCache(1024 * 1024, 64 * 1024, 3_600_000L, System::currentTimeMillis));

        host = new WeblogEntry();
        host.setId("posts-host");
        host.setAnchor("posts-host");
        host.setStatus(PubStatus.PUBLISHED);
        host.setUpdateTime(new Timestamp(500_000L));
        host.setText("[posts count=\"12\"]");
        host.setSummary("");
    }

    @AfterEach
    void tearDown() throws Exception {
        TestUtils.teardownWeblog(blog.getId());
        TestUtils.teardownUser(user.getUserName());
        TestUtils.endSession(true);
    }

    // ----------------------------------------------------------------- helpers

    private static WeblogEntryManager entries() {
        return TestUtils.weblogger().getWeblogEntryManager();
    }

    /** The host page's text through the cached path, against the weblog as stored now. */
    private String render() throws Exception {
        Weblog stored = TestUtils.weblogger().getWeblogManager().getWeblog(blog.getId());
        host.setWebsite(stored);
        String html = renderer.cachedTransformedText(host);
        TestUtils.endSession(false);
        return html;
    }

    /** Distinct millisecond stamps: lastModified is compared by value. */
    private static void tick() throws Exception {
        Thread.sleep(15);
    }

    private String publishedPost(String anchor) throws Exception {
        WeblogEntry post = TestUtils.setupWeblogEntry(anchor, blog, user, PubStatus.PUBLISHED);
        TestUtils.endSession(true);
        return post.getId();
    }

    private String postInCategory(String anchor, String category) throws Exception {
        WeblogCategory cat = TestUtils.categoryNamed(blog, category);
        WeblogEntry post = TestUtils.setupWeblogEntry(anchor, cat, PubStatus.PUBLISHED, blog, user);
        TestUtils.endSession(true);
        return post.getId();
    }

    private void change(String id, java.util.function.Consumer<WeblogEntry> edit) throws Exception {
        WeblogEntry post = entries().getWeblogEntry(id);
        edit.accept(post);
        entries().saveWeblogEntry(post);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
    }

    // ------------------------------------------------------------------- tests

    @Test
    void aPostPublishedDirectlyAppearsInTheNextRender() throws Exception {
        publishedPost("base-post");
        String before = render();
        int runs = handlerRuns.get();
        assertEquals(before, render(), "an unchanged weblog is served from the cache");
        assertEquals(runs, handlerRuns.get(), "served from the cache: the handler did not run again");
        tick();

        publishedPost("brand-new-post");
        String after = render();

        assertNotEquals(before, after);
        assertTrue(after.contains("brand-new-post"), after);
    }

    @Test
    void aPostPublishedByTheScheduledTaskAppearsInTheNextRender() throws Exception {
        publishedPost("base-post");
        String before = render();
        Date lastModifiedBefore = TestUtils.weblogger().getWeblogManager().getWeblog(blog.getId()).getLastModified();
        TestUtils.endSession(false);
        tick();

        WeblogEntry created = TestUtils.setupWeblogEntry("scheduled-post", blog, user, PubStatus.DRAFT);
        created.setStatus(PubStatus.SCHEDULED);
        created.setPubTime(new Timestamp(System.currentTimeMillis() - 3_600_000L));
        entries().saveWeblogEntry(created);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
        assertEquals(before, render(), "a scheduled post is not listed, and saving it moved nothing");

        ScheduledEntriesTask task = new ScheduledEntriesTask();
        task.init(TestUtils.weblogger());
        task.runTask();
        TestUtils.endSession(true);

        Date lastModifiedAfter = TestUtils.weblogger().getWeblogManager().getWeblog(blog.getId()).getLastModified();
        TestUtils.endSession(false);
        assertTrue(lastModifiedAfter.after(lastModifiedBefore),
                "the schedule must move lastModified: " + lastModifiedBefore + " -> " + lastModifiedAfter);
        String after = render();
        assertNotEquals(before, after);
        assertTrue(after.contains("scheduled-post"), after);
    }

    @Test
    void aPostEditedShowsItsNewTitle() throws Exception {
        String id = publishedPost("edit-me");
        String before = render();
        assertTrue(before.contains("edit-me"), before);
        tick();

        change(id, post -> post.setTitle("Renamed headline"));
        String after = render();

        assertNotEquals(before, after);
        assertTrue(after.contains("Renamed headline"), after);
        assertFalse(after.contains(">edit-me<"), after);
    }

    @Test
    void aPostTrashedLeavesTheList() throws Exception {
        publishedPost("base-post");
        String id = publishedPost("trash-me");
        String before = render();
        assertTrue(before.contains("trash-me"), before);
        tick();

        entries().trashWeblogEntry(entries().getWeblogEntry(id));
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
        String after = render();

        assertNotEquals(before, after);
        assertFalse(after.contains("trash-me"), after);
        assertTrue(after.contains("base-post"), after);
    }

    @Test
    void aPostUnpublishedToDraftLeavesTheList() throws Exception {
        publishedPost("base-post");
        String id = publishedPost("unpublish-me");
        String before = render();
        assertTrue(before.contains("unpublish-me"), before);
        tick();

        change(id, post -> post.setStatus(PubStatus.DRAFT));
        String after = render();

        assertNotEquals(before, after);
        assertFalse(after.contains("unpublish-me"), after);
    }

    /** The control: a draft is not listed, so saving one changes nothing and the cache may keep serving. */
    @Test
    void aDraftSaveChangesNothing() throws Exception {
        publishedPost("base-post");
        String draftId = TestUtils.setupWeblogEntry("just-a-draft", blog, user, PubStatus.DRAFT).getId();
        TestUtils.endSession(true);
        String before = render();
        int runs = handlerRuns.get();
        tick();

        change(draftId, post -> post.setTitle("Draft, edited"));

        assertEquals(before, render());
        assertEquals(runs, handlerRuns.get(), "a draft save leaves the cached render in place: the handler did not run");
        assertFalse(before.contains("just-a-draft"), before);
    }

    @Test
    void renamingTheFilteredCategoryChangesTheList() throws Exception {
        host.setText("[posts category=\"Gear\" count=\"12\"]");
        String categoryId = category("Gear");
        postInCategory("tent-review", "Gear");
        String listed = render();
        assertTrue(listed.contains("tent-review"), listed);
        tick();

        changeCategory(categoryId, cat -> cat.setName("Equipment"));
        String renamed = render();

        assertNotEquals(listed, renamed, "renaming the category must change the list");
        assertFalse(renamed.contains("tent-review"), renamed);
    }

    @Test
    void deletingTheFilteredCategoryChangesTheList() throws Exception {
        host.setText("[posts category=\"Gear\" count=\"12\"]");
        String categoryId = category("Gear");
        postInCategory("tent-review", "Gear");
        String listed = render();
        assertTrue(listed.contains("tent-review"), listed);
        tick();

        // The posts move to the weblog's default category, which is not "Gear".
        WeblogCategory moveTo = TestUtils.getManagedWebsite(blog).getWeblogCategories().stream()
                .filter(cat -> !cat.getId().equals(categoryId)).findFirst().orElseThrow();
        entries().removeWeblogCategory(entries().getWeblogCategory(categoryId), moveTo);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
        String removed = render();

        assertNotEquals(listed, removed, "deleting the category must change the list");
        assertFalse(removed.contains("tent-review"), removed);
    }

    private String category(String name) throws Exception {
        String id = TestUtils.setupWeblogCategory(TestUtils.getManagedWebsite(blog), name).getId();
        TestUtils.endSession(true);
        return id;
    }

    private void changeCategory(String categoryId, java.util.function.Consumer<WeblogCategory> edit) throws Exception {
        WeblogCategory cat = entries().getWeblogCategory(categoryId);
        edit.accept(cat);
        entries().saveWeblogCategory(cat);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
    }
}
