package com.wikantik.pressroom.business.jpa;

import java.lang.reflect.Field;
import java.util.Date;
import java.util.List;

import jakarta.persistence.Query;

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.WeblogManager;
import com.wikantik.pressroom.business.WeblogPageManager;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogPage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A parent's lifecycle and its children (spec 2026-11-28-sites-phase6-page-hierarchy,
 * "Data", "Lifecycle of a parent"; criteria 10 and 17; Review Focus 6), on the real
 * tier: unpublishing, trashing and restoring a parent leave its children exactly as
 * they were; deleting it for good (directly or by the purge) moves them to its own
 * parent in the same transaction; removing the weblog succeeds with nested pages; every
 * change that moves an address moves {@code weblog.lastModified}; and {@code savePage}
 * is the backstop behind the parent rules.
 */
class PageParentLifecycleTest {

    private User user;
    private Weblog weblog;
    private Weblog other;

    @BeforeEach
    void setUp() throws Exception {
        TestUtils.setupWeblogger();
        user = TestUtils.setupUser("pagelifecycleuser");
        weblog = TestUtils.setupWeblog("pagelifecycleblog", user);
        other = TestUtils.setupWeblog("pagelifecycleother", user);
        TestUtils.endSession(true);
    }

    @AfterEach
    void tearDown() throws Exception {
        TestUtils.endSession(false);
        for (Weblog blog : new Weblog[] {weblog, other}) {
            if (weblogs().getWeblog(blog.getId()) != null) {
                TestUtils.teardownWeblog(blog.getId());
            }
        }
        TestUtils.teardownUser(user.getUserName());
        TestUtils.endSession(true);
    }

    private static WeblogManager weblogs() {
        return TestUtils.weblogger().getWeblogManager();
    }

    private static WeblogPageManager pages() {
        return TestUtils.weblogger().getWeblogPageManager();
    }

    private static void commit() throws Exception {
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
    }

    private WeblogPage save(Weblog target, String slug, WeblogPage parent, WeblogPage.PubStatus status)
            throws Exception {
        WeblogPage page = new WeblogPage();
        page.setWeblog(TestUtils.getManagedWebsite(target));
        page.setSlug(slug);
        page.setTitle("Title " + slug);
        page.setContent("Body");
        page.setStatus(status);
        page.setParent(parent == null ? null : reload(parent));
        pages().savePage(page);
        commit();
        return page;
    }

    private WeblogPage published(String slug, WeblogPage parent) throws Exception {
        return save(weblog, slug, parent, WeblogPage.PubStatus.PUBLISHED);
    }

    private static WeblogPage reload(WeblogPage page) throws Exception {
        return pages().getPage(page.getId());
    }

    /** The child as its row stands: parent id, status and path. */
    private static String state(WeblogPage page) throws Exception {
        WeblogPage row = reload(page);
        return (row.getParent() == null ? "-" : row.getParent().getId()) + "|" + row.getStatus() + "|"
                + row.getPath();
    }

    private static String parentColumn(WeblogPage page) throws Exception {
        Query q = strategy().getEntityManager(false).createNativeQuery(
                "SELECT parent_id FROM pressroom_weblogpage WHERE id = ?");
        q.setParameter(1, page.getId());
        List<?> rows = q.getResultList();
        assertEquals(1, rows.size(), "the row exists");
        return (String) rows.get(0);
    }

    private Date stamp() throws Exception {
        TestUtils.endSession(true);
        return TestUtils.getManagedWebsite(weblog).getLastModified();
    }

    /** lastModified is millisecond-stamped; let the clock move between writes. */
    private static void pause() throws InterruptedException {
        Thread.sleep(20);
    }

    // ---------------------------------------------------------------- the tree

    @Test
    void aChildKnowsItsParentAndPath() throws Exception {
        WeblogPage services = published("services", null);
        WeblogPage photography = published("photography", services);

        WeblogPage row = reload(photography);
        assertEquals(services.getId(), row.getParent().getId());
        assertEquals("services/photography", row.getPath());
        assertEquals("services", reload(services).getPath());
        assertEquals(List.of(services.getId()), row.getAncestors().stream().map(WeblogPage::getId).toList());
        assertEquals(services.getId(), parentColumn(photography));
    }

    @Test
    void childrenComeInNavOrderAnyStatusAndPublishedChildrenOnlyPublished() throws Exception {
        WeblogPage services = published("services", null);
        WeblogPage b = save(weblog, "b-draft", services, WeblogPage.PubStatus.DRAFT);
        WeblogPage a = published("a-live", services);
        WeblogPage c = published("c-trashed", services);
        published("elsewhere", null);
        order(a, 1);
        order(b, 2);
        order(c, 3);
        pages().trashPage(reload(c));
        commit();

        WeblogPage parent = reload(services);
        assertEquals(List.of("a-live", "b-draft", "c-trashed"),
                pages().getChildren(parent).stream().map(WeblogPage::getSlug).toList());
        assertEquals(List.of("a-live"), pages().getPublishedChildren(parent).stream().map(WeblogPage::getSlug).toList());
        assertTrue(pages().hasChildren(parent));
        assertFalse(pages().hasChildren(reload(a)));
        assertEquals(List.of(), pages().getChildren(null));
        assertEquals(List.of(), pages().getPublishedChildren(null));
        assertFalse(pages().hasChildren(null));
    }

    private static void order(WeblogPage page, int navOrder) throws Exception {
        WeblogPage row = reload(page);
        row.setNavOrder(navOrder);
        pages().savePage(row);
        commit();
    }

    // ----------------------------------------------------------- parent events

    @Test
    void unpublishingTrashingAndRestoringTheParentLeaveItsChildrenAsTheyWere() throws Exception {
        WeblogPage services = published("services", null);
        WeblogPage photography = published("photography", services);
        WeblogPage draft = save(weblog, "draft-child", services, WeblogPage.PubStatus.DRAFT);
        String live = state(photography);
        String drafted = state(draft);

        WeblogPage parent = reload(services);
        parent.setStatus(WeblogPage.PubStatus.DRAFT);
        pages().savePage(parent);
        commit();
        assertEquals(live, state(photography), "unpublished parent");
        assertEquals(drafted, state(draft));

        pages().trashPage(reload(services));
        commit();
        assertEquals(live, state(photography), "trashed parent");
        assertEquals("services/photography", reload(photography).getPath(), "the trashed parent keeps its slug");

        pages().restorePage(reload(services));
        commit();
        assertEquals(live, state(photography), "restored parent");
        assertEquals(drafted, state(draft));
    }

    /** A child of a trashed parent still saves: keeping the parent it has is no parent change. */
    @Test
    void aChildOfATrashedParentStillSaves() throws Exception {
        WeblogPage services = published("services", null);
        WeblogPage photography = published("photography", services);
        pages().trashPage(reload(services));
        commit();

        WeblogPage child = reload(photography);
        child.setTitle("Renamed title");
        pages().savePage(child);
        commit();

        assertEquals("Renamed title", reload(photography).getTitle());
        assertEquals(services.getId(), parentColumn(photography));
    }

    @Test
    void removePageReparentsChildrenToGrandparent() throws Exception {
        WeblogPage services = published("services", null);
        WeblogPage photography = published("photography", services);
        WeblogPage trashedChild = published("old-child", services);
        pages().trashPage(reload(trashedChild));
        commit();

        pages().removePage(reload(services));
        commit();

        assertNull(parentColumn(photography), "at depth two the grandparent is the top level");
        assertNull(parentColumn(trashedChild), "a trashed child moves too");
        assertEquals("photography", reload(photography).getPath());
        assertEquals(WeblogPage.PubStatus.PUBLISHED, reload(photography).getStatus());
    }

    /** With a chain deeper than two (written behind the rules), a deleted middle page's children join its parent. */
    @Test
    void removingAMiddlePageMovesItsChildrenToItsOwnParent() throws Exception {
        WeblogPage top = published("top", null);
        WeblogPage middle = published("middle", top);
        WeblogPage leaf = published("leaf", null);
        rawUpdate("UPDATE pressroom_weblogpage SET parent_id = ? WHERE id = ?", middle.getId(), leaf.getId());

        pages().removePage(reload(middle));
        commit();

        assertEquals(top.getId(), parentColumn(leaf));
        assertEquals("top/leaf", reload(leaf).getPath());
    }

    /** Children already loaded in the deleting session are refreshed: none answers the deleted parent. */
    @Test
    void managedChildrenAreRefreshedNotLeftStale() throws Exception {
        WeblogPage services = published("services", null);
        WeblogPage photography = published("photography", services);

        WeblogPage loadedChild = reload(photography);
        assertEquals(services.getId(), loadedChild.getParent().getId());
        pages().removePage(reload(services));

        assertNull(loadedChild.getParent(), "the managed child no longer holds the deleted parent");
        assertSame(loadedChild, reload(photography));
        assertEquals("photography", loadedChild.getPath());
        commit();
        assertNull(parentColumn(photography));
    }

    @Test
    void theTrashPurgeReparentsChildrenToo() throws Exception {
        WeblogPage services = published("services", null);
        WeblogPage photography = published("photography", services);
        pages().trashPage(reload(services));
        commit();

        assertEquals(1, pages().purgeTrash(TestUtils.getManagedWebsite(weblog), 0));
        commit();

        assertNull(reload(services));
        assertNull(parentColumn(photography));
        assertEquals(WeblogPage.PubStatus.PUBLISHED, reload(photography).getStatus());
    }

    @Test
    void removePagesWithNestedPagesSucceeds() throws Exception {
        WeblogPage services = published("services", null);
        published("photography", services);
        WeblogPage trashed = published("trashed-child", services);
        pages().trashPage(reload(trashed));
        commit();

        pages().removePages(TestUtils.getManagedWebsite(weblog));
        commit();
        assertEquals(List.of(), pages().getPages(TestUtils.getManagedWebsite(weblog)));
        assertEquals(List.of(), pages().getTrashedPages(TestUtils.getManagedWebsite(weblog)));
    }

    @Test
    void removingAWeblogWithNestedPagesSucceeds() throws Exception {
        WeblogPage services = published("services", null);
        published("photography", services);

        weblogs().removeWeblog(TestUtils.getManagedWebsite(weblog));
        commit();

        assertNull(weblogs().getWeblog(weblog.getId()));
    }

    // --------------------------------------------------------- the stamp moves

    @Test
    void everyAddressChangeMovesTheStamp() throws Exception {
        WeblogPage services = published("services", null);
        WeblogPage photography = published("photography", null);

        Date before = stamp();
        pause();
        WeblogPage child = reload(photography);
        child.setParent(reload(services));
        pages().savePage(child);
        assertMoved(before, "set parent");

        before = stamp();
        pause();
        child = reload(photography);
        child.setParent(null);
        pages().savePage(child);
        assertMoved(before, "clear parent");

        child = reload(photography);
        child.setParent(reload(services));
        pages().savePage(child);
        commit();

        before = stamp();
        pause();
        WeblogPage parent = reload(services);
        parent.setSlug("work");
        pages().savePage(parent);
        assertMoved(before, "rename");

        before = stamp();
        pause();
        pages().trashPage(reload(services));
        assertMoved(before, "trash");

        before = stamp();
        pause();
        pages().restorePage(reload(services));
        assertMoved(before, "restore");

        before = stamp();
        pause();
        parent = reload(services);
        parent.setStatus(WeblogPage.PubStatus.PUBLISHED);
        pages().savePage(parent);
        assertMoved(before, "publish");

        before = stamp();
        pause();
        pages().removePage(reload(services));
        assertMoved(before, "delete");
    }

    private void assertMoved(Date before, String what) throws Exception {
        commit();
        assertTrue(stamp().after(before), what + " moves weblog.lastModified");
    }

    // ------------------------------------------------------------- the backstop

    @Test
    void savePageRejectsForeignParentWithWebloggerException() throws Exception {
        WeblogPage foreign = save(other, "services", null, WeblogPage.PubStatus.PUBLISHED);
        WeblogPage photography = published("photography", null);

        WeblogPage child = reload(photography);
        child.setParent(reload(foreign));
        assertThrows(WebloggerException.class, () -> pages().savePage(child));
        TestUtils.endSession(false);
        assertNull(parentColumn(photography));

        WeblogPage fresh = new WeblogPage();
        fresh.setWeblog(TestUtils.getManagedWebsite(weblog));
        fresh.setSlug("fresh");
        fresh.setTitle("Fresh");
        fresh.setParent(reload(foreign));
        assertThrows(WebloggerException.class, () -> pages().savePage(fresh), "a new page too");
        TestUtils.endSession(false);
    }

    @Test
    void savePageRejectsATrashedSelfOrTooDeepParent() throws Exception {
        WeblogPage services = published("services", null);
        WeblogPage photography = published("photography", services);
        WeblogPage trashed = published("trashed", null);
        pages().trashPage(reload(trashed));
        commit();
        WeblogPage loose = published("loose", null);

        assertRefused(loose, trashed, "a trashed parent");
        assertRefused(loose, loose, "itself");
        assertRefused(loose, photography, "a parent with a parent");
        WeblogPage section = reload(services);
        section.setParent(reload(loose));
        assertThrows(WebloggerException.class, () -> pages().savePage(section), "a page with children");
        TestUtils.endSession(false);
        assertNull(parentColumn(services));
    }

    private void assertRefused(WeblogPage page, WeblogPage parent, String what) throws Exception {
        WeblogPage row = reload(page);
        row.setParent(pages().getPage(parent.getId()));
        assertThrows(WebloggerException.class, () -> pages().savePage(row), what);
        TestUtils.endSession(false);
        assertNull(parentColumn(page), what);
    }

    static JPAPersistenceStrategy strategy() throws Exception {
        Object manager = pages();
        Field f = manager.getClass().getDeclaredField("strategy");
        f.setAccessible(true);
        return (JPAPersistenceStrategy) f.get(manager);
    }

    private static void rawUpdate(String sql, Object... parameters) throws Exception {
        Query update = strategy().getEntityManager(true).createNativeQuery(sql);
        for (int i = 0; i < parameters.length; i++) {
            update.setParameter(i + 1, parameters[i]);
        }
        assertEquals(1, update.executeUpdate());
        commit();
        strategy().getEntityManager(false).getEntityManagerFactory().getCache().evictAll();
        TestUtils.endSession(true);
    }
}
