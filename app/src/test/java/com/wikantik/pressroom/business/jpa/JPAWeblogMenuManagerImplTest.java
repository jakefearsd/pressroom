package com.wikantik.pressroom.business.jpa;

import java.util.Date;
import java.util.List;

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.WeblogManager;
import com.wikantik.pressroom.business.WeblogMenuManager;
import com.wikantik.pressroom.business.WeblogPageManager;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.pojos.MenuKind;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogCategory;
import com.wikantik.pressroom.pojos.WeblogMenuItem;
import com.wikantik.pressroom.pojos.WeblogPage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * A weblog's menu rows on the real database (V059): a replace keeps the
 * order it was given, clears with an empty list and moves the weblog's
 * {@code lastModified}, and the rows go with their page, category or weblog
 * through the table's cascades.
 */
class JPAWeblogMenuManagerImplTest {

    private User user;
    private Weblog weblog;

    @BeforeEach
    void setUp() throws Exception {
        TestUtils.setupWeblogger();
        user = TestUtils.setupUser("menuuser");
        weblog = TestUtils.setupWeblog("menublog", user);
        TestUtils.endSession(true);
    }

    @AfterEach
    void tearDown() throws Exception {
        TestUtils.endSession(false);
        if (weblogs().getWeblog(weblog.getId()) != null) {
            TestUtils.teardownWeblog(weblog.getId());
        }
        TestUtils.teardownUser(user.getUserName());
        TestUtils.endSession(true);
    }

    @Test
    void replaceKeepsOrderAndPositions() throws Exception {
        WeblogPage about = savePage("about");
        WeblogCategory travel = TestUtils.setupWeblogCategory(managed(), "Travel");
        TestUtils.endSession(true);

        replace(item(MenuKind.PAGE, "About us", about.getId(), null, null),
                item(MenuKind.POSTS, null, null, null, null),
                item(MenuKind.CATEGORY, null, null, travel.getId(), null),
                item(MenuKind.URL, "Shop", null, null, "https://shop.example.com/"));

        List<WeblogMenuItem> menu = menu().getMenu(managed());
        assertEquals(List.of(MenuKind.PAGE, MenuKind.POSTS, MenuKind.CATEGORY, MenuKind.URL),
                menu.stream().map(WeblogMenuItem::getKind).toList());
        assertEquals(List.of(0, 1, 2, 3), menu.stream().map(WeblogMenuItem::getPosition).toList());
        assertEquals("About us", menu.get(0).getLabel());
        assertEquals(about.getId(), menu.get(0).getPageId());
        assertNull(menu.get(1).getLabel());
        assertEquals(travel.getId(), menu.get(2).getCategoryId());
        assertEquals("https://shop.example.com/", menu.get(3).getOutsideUrl());

        // A second replace takes every position again, in its own order.
        replace(item(MenuKind.URL, "Shop", null, null, "https://shop.example.com/"),
                item(MenuKind.PAGE, null, about.getId(), null, null));

        menu = menu().getMenu(managed());
        assertEquals(List.of(MenuKind.URL, MenuKind.PAGE), menu.stream().map(WeblogMenuItem::getKind).toList());
        assertEquals(List.of(0, 1), menu.stream().map(WeblogMenuItem::getPosition).toList());
    }

    /**
     * The rows getMenu returned can be handed back, reordered: a reorder that
     * reads the menu and saves it again must not lose the rows its own delete
     * removed.
     */
    @Test
    void replaceAcceptsTheRowsGetMenuReturned() throws Exception {
        replace(item(MenuKind.POSTS, null, null, null, null),
                item(MenuKind.URL, "Shop", null, null, "https://shop.example.com/"));

        List<WeblogMenuItem> read = new java.util.ArrayList<>(menu().getMenu(managed()));
        java.util.Collections.reverse(read);
        menu().replaceMenu(managed(), read);
        TestUtils.endSession(true);

        List<WeblogMenuItem> menu = menu().getMenu(managed());
        assertEquals(List.of(MenuKind.URL, MenuKind.POSTS), menu.stream().map(WeblogMenuItem::getKind).toList());
        assertEquals(List.of(0, 1), menu.stream().map(WeblogMenuItem::getPosition).toList());
        assertEquals("https://shop.example.com/", menu.get(0).getOutsideUrl());
    }

    /** A PAGE item's dropdown switch (sites phase 6, V065) is stored and read back; unset is false. */
    @Test
    void showChildrenRoundTripsAndDefaultsToFalse() throws Exception {
        WeblogPage services = savePage("services");
        WeblogPage about = savePage("about");
        WeblogMenuItem dropdown = item(MenuKind.PAGE, null, services.getId(), null, null);
        dropdown.setShowChildren(true);

        replace(dropdown, item(MenuKind.PAGE, null, about.getId(), null, null));

        List<WeblogMenuItem> menu = menu().getMenu(managed());
        assertEquals(List.of(true, false), menu.stream().map(WeblogMenuItem::isShowChildren).toList());

        List<WeblogMenuItem> read = new java.util.ArrayList<>(menu);
        java.util.Collections.reverse(read);
        menu().replaceMenu(managed(), read);
        TestUtils.endSession(true);
        assertEquals(List.of(false, true),
                menu().getMenu(managed()).stream().map(WeblogMenuItem::isShowChildren).toList(),
                "a re-save of the rows read keeps it");
    }

    @Test
    void replaceWithEmptyListClearsMenu() throws Exception {
        replace(item(MenuKind.POSTS, null, null, null, null));
        assertEquals(1, menu().getMenu(managed()).size());

        replace();

        assertEquals(List.of(), menu().getMenu(managed()));
    }

    @Test
    void replaceMovesLastModifiedForward() throws Exception {
        Date before = managed().getLastModified();
        Thread.sleep(20);

        replace(item(MenuKind.POSTS, null, null, null, null));

        assertTrue(managed().getLastModified().after(before), "the stamp moved: " + before
                + " then " + managed().getLastModified());
    }

    @Test
    void deletingAPageCascadesItsItem() throws Exception {
        WeblogPage about = savePage("about");
        replace(item(MenuKind.PAGE, null, about.getId(), null, null), item(MenuKind.POSTS, null, null, null, null));

        pages().removePage(pages().getPage(about.getId()));
        TestUtils.endSession(true);

        List<WeblogMenuItem> menu = menu().getMenu(managed());
        assertEquals(List.of(MenuKind.POSTS), menu.stream().map(WeblogMenuItem::getKind).toList());
    }

    @Test
    void deletingACategoryCascadesItsItem() throws Exception {
        WeblogCategory travel = TestUtils.setupWeblogCategory(managed(), "Travel");
        TestUtils.endSession(true);
        replace(item(MenuKind.CATEGORY, null, null, travel.getId(), null), item(MenuKind.POSTS, null, null, null, null));

        TestUtils.weblogger().getWeblogEntryManager().removeWeblogCategory(
                TestUtils.weblogger().getWeblogEntryManager().getWeblogCategory(travel.getId()));
        TestUtils.endSession(true);

        List<WeblogMenuItem> menu = menu().getMenu(managed());
        assertEquals(List.of(MenuKind.POSTS), menu.stream().map(WeblogMenuItem::getKind).toList());
    }

    @Test
    void deletingAWeblogRemovesItsRows() throws Exception {
        WeblogPage about = savePage("about");
        replace(item(MenuKind.PAGE, null, about.getId(), null, null), item(MenuKind.POSTS, null, null, null, null));
        Weblog removed = managed();

        weblogs().removeWeblog(removed);
        TestUtils.endSession(true);

        assertNull(weblogs().getWeblog(weblog.getId()), "the weblog is gone");
        assertEquals(List.of(), menu().getMenu(removed), "and so are its menu rows");
    }

    /** A save that cannot take the lock in time stores nothing and says so. */
    @Test
    void aSaveThatCannotTakeTheLockReplacesNothing() throws Exception {
        JPAPersistenceStrategy strategy = mock(JPAPersistenceStrategy.class);
        Weblogger tier = mock(Weblogger.class);
        when(strategy.lockUntilCommit(any(), anyInt())).thenReturn(false);
        Weblog blog = new Weblog();
        blog.setHandle("locked");

        JPAWeblogMenuManagerImpl manager = new JPAWeblogMenuManagerImpl(tier, strategy);

        WebloggerException failure = assertThrows(WebloggerException.class,
                () -> manager.replaceMenu(blog, List.of(item(MenuKind.POSTS, null, null, null, null))));
        assertTrue(failure.getMessage().contains("locked"), failure.getMessage());
        verify(strategy).lockUntilCommit(JPAWeblogMenuManagerImpl.LOCK_PREFIX + blog.getId(),
                JPAWeblogMenuManagerImpl.LOCK_TIMEOUT_SECONDS);
        verify(strategy, never()).getNamedUpdate(any());
        verify(strategy, never()).store(any());
        verifyNoInteractions(tier);
    }

    private void replace(WeblogMenuItem... items) throws Exception {
        menu().replaceMenu(managed(), List.of(items));
        TestUtils.endSession(true);
    }

    private static WeblogMenuItem item(MenuKind kind, String label, String page, String category, String url) {
        WeblogMenuItem item = new WeblogMenuItem();
        item.setKind(kind);
        item.setLabel(label);
        item.setPageId(page);
        item.setCategoryId(category);
        item.setOutsideUrl(url);
        return item;
    }

    private WeblogPage savePage(String slug) throws Exception {
        WeblogPage page = new WeblogPage();
        page.setWeblog(managed());
        page.setSlug(slug);
        page.setTitle(slug);
        page.setStatus(WeblogPage.PubStatus.PUBLISHED);
        pages().savePage(page);
        TestUtils.endSession(true);
        return page;
    }

    private Weblog managed() throws Exception {
        return TestUtils.getManagedWebsite(weblog);
    }

    private static WeblogMenuManager menu() {
        return TestUtils.weblogger().getWeblogMenuManager();
    }

    private static WeblogManager weblogs() {
        return TestUtils.weblogger().getWeblogManager();
    }

    private static WeblogPageManager pages() {
        return TestUtils.weblogger().getWeblogPageManager();
    }
}
