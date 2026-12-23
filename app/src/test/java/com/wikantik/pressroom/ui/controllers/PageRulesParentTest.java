package com.wikantik.pressroom.ui.controllers;

import java.lang.reflect.Field;
import java.util.List;

import jakarta.persistence.Query;

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.SiteSlugClashException;
import com.wikantik.pressroom.business.WeblogManager;
import com.wikantik.pressroom.business.WeblogPageManager;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.business.jpa.JPAPersistenceStrategy;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogPage;
import com.wikantik.pressroom.ui.controllers.RuleViolation.Kind;
import com.wikantik.pressroom.ui.restapi.ProblemCode;
import org.eclipse.persistence.config.QueryHints;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@link PageRules#parentProblem}: the parent a page may name (spec
 * 2026-11-28-sites-phase6-page-hierarchy, "Data"; criteria 7 and 8; Review Focus 1),
 * on the real tier. An unknown, foreign or trashed id and the page itself are one
 * refusal with one body; a parent with a parent, or a page with children of any status,
 * is too deep; a corrupt chain refuses rather than loops.
 */
class PageRulesParentTest {

    private User user;
    private Weblog weblog;
    private Weblog other;

    @BeforeEach
    void setUp() throws Exception {
        TestUtils.setupWeblogger();
        user = TestUtils.setupUser("parentrulesuser");
        weblog = TestUtils.setupWeblog("parentrulesblog", user);
        other = TestUtils.setupWeblog("parentrulesother", user);
        TestUtils.endSession(true);
    }

    @AfterEach
    void tearDown() throws Exception {
        TestUtils.endSession(false);
        TestUtils.teardownWeblog(weblog.getId());
        TestUtils.teardownWeblog(other.getId());
        if (weblogs().getSiteSpace() != null) {
            weblogs().removeWeblog(weblogs().getSiteSpace());
            TestUtils.endSession(true);
        }
        TestUtils.teardownUser(user.getUserName());
        TestUtils.endSession(true);
    }

    private static Weblogger tier() {
        return TestUtils.weblogger();
    }

    private static WeblogManager weblogs() {
        return tier().getWeblogManager();
    }

    private static WeblogPageManager pages() {
        return tier().getWeblogPageManager();
    }

    private Weblog managed(Weblog target) throws Exception {
        return TestUtils.getManagedWebsite(target);
    }

    private WeblogPage save(Weblog target, String slug, WeblogPage parent, WeblogPage.PubStatus status)
            throws Exception {
        WeblogPage page = new WeblogPage();
        page.setWeblog(managed(target));
        page.setSlug(slug);
        page.setTitle("Title " + slug);
        page.setContent("Body");
        page.setStatus(status);
        page.setParent(parent == null ? null : pages().getPage(parent.getId()));
        pages().savePage(page);
        commit();
        return page;
    }

    private WeblogPage save(Weblog target, String slug) throws Exception {
        return save(target, slug, null, WeblogPage.PubStatus.PUBLISHED);
    }

    private static WeblogPage reload(WeblogPage page) throws Exception {
        return pages().getPage(page.getId());
    }

    private static void commit() throws Exception {
        tier().flush();
        TestUtils.endSession(true);
    }

    private RuleViolation problem(WeblogPage page, String parentId) throws Exception {
        return PageRules.parentProblem(tier(), managed(weblog), page == null ? null : reload(page), parentId);
    }

    private static void isInvalid(RuleViolation v) {
        assertEquals(RuleViolation.invalid("parent", "pageEdit.error.parentInvalid", List.of(),
                ProblemCode.PARENT_INVALID), v);
        assertEquals(Kind.INVALID, v.kind());
        assertEquals(List.of(), v.codeArgs(), "nothing about the id is echoed back");
    }

    private static void isTooDeep(RuleViolation v) {
        assertEquals(RuleViolation.invalid("parent", "pageEdit.error.parentTooDeep", List.of(),
                ProblemCode.PARENT_TOO_DEEP), v);
    }

    @Test
    void theConstantsAreThoseTheOtherTasksRelyOn() {
        assertEquals(2, PageRules.MAX_DEPTH);
        assertEquals("parent", PageRules.PARENT);
        assertEquals("parent.invalid", ProblemCode.PARENT_INVALID.code());
        assertEquals("parent.tooDeep", ProblemCode.PARENT_TOO_DEEP.code());
    }

    @Test
    void aLiveTopLevelPageOfTheSameWeblogIsAValidParent() throws Exception {
        WeblogPage services = save(weblog, "services");
        WeblogPage draft = save(weblog, "draft-section", null, WeblogPage.PubStatus.DRAFT);
        WeblogPage photography = save(weblog, "photography");

        assertNull(problem(photography, services.getId()));
        assertNull(problem(photography, draft.getId()), "a draft parent is allowed (its children stay served)");
        assertNull(problem(null, services.getId()), "a page not yet created may name one");
    }

    @Test
    void noParentIsAlwaysAllowed() throws Exception {
        WeblogPage services = save(weblog, "services");
        save(weblog, "photography", services, WeblogPage.PubStatus.PUBLISHED);

        assertNull(problem(services, null), "a page with children may stay at the top level");
        assertNull(problem(null, null));
    }

    @Test
    void invalidForForeignBlogPage() throws Exception {
        WeblogPage foreign = save(other, "services");
        WeblogPage photography = save(weblog, "photography");

        isInvalid(problem(photography, foreign.getId()));
    }

    @Test
    void invalidForTrashedParent() throws Exception {
        WeblogPage services = save(weblog, "services");
        pages().trashPage(reload(services));
        commit();
        WeblogPage photography = save(weblog, "photography");

        isInvalid(problem(photography, services.getId()));
    }

    @Test
    void invalidForUnknownId() throws Exception {
        WeblogPage photography = save(weblog, "photography");

        isInvalid(problem(photography, "no-such-page"));
        isInvalid(problem(photography, ""));
        isInvalid(problem(photography, "  "));
    }

    @Test
    void invalidForSelf() throws Exception {
        WeblogPage photography = save(weblog, "photography");

        isInvalid(problem(photography, photography.getId()));
    }

    /** The four refusals are one body: a token learns nothing about another blog's ids. */
    @Test
    void theFourInvalidCasesAreTheSameRefusal() throws Exception {
        WeblogPage foreign = save(other, "services");
        WeblogPage trashed = save(weblog, "old");
        pages().trashPage(reload(trashed));
        commit();
        WeblogPage photography = save(weblog, "photography");

        RuleViolation first = problem(photography, foreign.getId());
        assertEquals(first, problem(photography, trashed.getId()));
        assertEquals(first, problem(photography, "no-such-page"));
        assertEquals(first, problem(photography, photography.getId()));
    }

    @Test
    void tooDeepWhenParentHasParent() throws Exception {
        WeblogPage services = save(weblog, "services");
        WeblogPage photography = save(weblog, "photography", services, WeblogPage.PubStatus.PUBLISHED);
        WeblogPage weddings = save(weblog, "weddings");

        isTooDeep(problem(weddings, photography.getId()));
        isTooDeep(problem(null, photography.getId()));
    }

    @Test
    void tooDeepWhenPageHasChildOfAnyStatusIncludingTrash() throws Exception {
        WeblogPage work = save(weblog, "work");
        for (WeblogPage.PubStatus status : WeblogPage.PubStatus.values()) {
            WeblogPage section = save(weblog, "section-" + status.name().toLowerCase(java.util.Locale.ROOT));
            WeblogPage child = save(weblog, "child-" + status.name().toLowerCase(java.util.Locale.ROOT), section,
                    status == WeblogPage.PubStatus.TRASHED ? WeblogPage.PubStatus.PUBLISHED : status);
            if (status == WeblogPage.PubStatus.TRASHED) {
                pages().trashPage(reload(child));
                commit();
            }
            isTooDeep(problem(section, work.getId()));
        }
    }

    /** A page keeping the parent it has is no change, even while that parent is in the trash. */
    @Test
    void keepingTheCurrentParentIsNoProblemEvenWhenItIsTrashed() throws Exception {
        WeblogPage services = save(weblog, "services");
        WeblogPage photography = save(weblog, "photography", services, WeblogPage.PubStatus.PUBLISHED);
        pages().trashPage(reload(services));
        commit();

        assertNull(problem(photography, services.getId()));
    }

    @Test
    void legacyBadSlugParentInvalid() throws Exception {
        WeblogPage legacy = save(weblog, "legacy");
        WeblogPage photography = save(weblog, "photography");
        for (String bad : new String[] {"entry", "de", "en_US", "a/b"}) {
            rawUpdate("UPDATE pressroom_weblogpage SET slug = ? WHERE id = ?", bad, legacy.getId());
            isInvalid(problem(photography, legacy.getId()));
        }
    }

    /** In the site space a legacy slug that is now a blog handle, a protected path or sitemap-* cannot be a parent. */
    @Test
    void legacySitePageClashingWithTheSiteNamespaceIsAnInvalidParent() throws Exception {
        Weblog site = siteSpace();
        WeblogPage legacy = save(site, "legacy");
        WeblogPage berlin = save(site, "berlin");
        for (String bad : new String[] {"parentrulesother", "PARENTRULESOTHER", "sitemap-x", "pressroom-ui",
                Weblog.SITE_SPACE_HANDLE}) {
            rawUpdate("UPDATE pressroom_weblogpage SET slug = ? WHERE id = ?", bad, legacy.getId());
            isInvalid(PageRules.parentProblem(tier(), managed(site), reload(berlin), legacy.getId()));
        }
        rawUpdate("UPDATE pressroom_weblogpage SET slug = ? WHERE id = ?", "guides", legacy.getId());
        assertNull(PageRules.parentProblem(tier(), managed(site), reload(berlin), legacy.getId()));
    }

    /**
     * Corrupt data (written behind the rules) is refused, never walked forever: a cycle
     * among other pages and a chain longer than {@code MAX_DEPTH + 1}.
     */
    @Test
    @Timeout(30)
    void corruptChainFailsClosed() throws Exception {
        WeblogPage a = save(weblog, "a");
        WeblogPage b = save(weblog, "b");
        WeblogPage c = save(weblog, "c");
        WeblogPage d = save(weblog, "d");
        WeblogPage page = save(weblog, "subject");
        rawUpdate("UPDATE pressroom_weblogpage SET parent_id = ? WHERE id = ?", c.getId(), b.getId());
        rawUpdate("UPDATE pressroom_weblogpage SET parent_id = ? WHERE id = ?", b.getId(), c.getId());
        isInvalid(problem(page, b.getId()));

        rawUpdate("UPDATE pressroom_weblogpage SET parent_id = NULL WHERE id = ?", c.getId());
        rawUpdate("UPDATE pressroom_weblogpage SET parent_id = ? WHERE id = ?", a.getId(), c.getId());
        rawUpdate("UPDATE pressroom_weblogpage SET parent_id = ? WHERE id = ?", d.getId(), a.getId());
        // b -> c -> a -> d: four pages in one chain, longer than MAX_DEPTH + 1
        isInvalid(problem(page, b.getId()));
    }

    /**
     * A page can never be its own ancestor: naming its own child is a cycle, refused as
     * invalid before the depth rule is asked.
     */
    @Test
    void cycleRefused() throws Exception {
        WeblogPage services = save(weblog, "services");
        WeblogPage photography = save(weblog, "photography", services, WeblogPage.PubStatus.PUBLISHED);

        isInvalid(problem(services, photography.getId()));
    }

    /** A rule that needs the store fails closed: a children lookup that cannot run refuses, never passes. */
    @Test
    void aFailedChildrenLookupThrowsRatherThanPassing() throws Exception {
        WeblogPage services = save(weblog, "services");
        WeblogPage photography = save(weblog, "photography");
        WeblogPage storedServices = reload(services);
        WeblogPage storedPhotography = reload(photography);
        Weblog managedWeblog = managed(weblog);
        WeblogPageManager failing = mock(WeblogPageManager.class);
        when(failing.getPage(services.getId())).thenReturn(storedServices);
        when(failing.getChildren(any())).thenThrow(new WebloggerException("db down"));
        when(failing.hasChildren(any())).thenThrow(new WebloggerException("db down"));
        when(failing.slugBreaksRules(any(), any())).thenReturn(false);
        Weblogger broken = mock(Weblogger.class);
        when(broken.getWeblogPageManager()).thenReturn(failing);

        assertThrows(WebloggerException.class,
                () -> PageRules.parentProblem(broken, managedWeblog, storedPhotography, services.getId()));
    }

    /**
     * Every slug rule applies at depth two (criterion 8). A characterisation of the rules
     * (they were per segment already): they pass once a child page can exist at all.
     */
    @Test
    void slugRulesApplyAtDepthTwo() throws Exception {
        WeblogPage services = save(weblog, "services");
        for (String bad : new String[] {"entry", "de"}) {
            assertEquals(ProblemCode.SLUG_RESERVED, PageRules.slugShapeProblem(bad).code());
            WeblogPage child = child(weblog, services, bad);
            assertThrows(WebloggerException.class, () -> pages().savePage(child), bad);
            TestUtils.endSession(false);
        }

        Weblog site = siteSpace();
        WeblogPage guides = save(site, "guides");
        SiteSlugClashException handle = assertThrows(SiteSlugClashException.class,
                () -> pages().savePage(child(site, guides, "parentrulesother")));
        assertEquals("pageEdit.error.slugIsWeblog", handle.getMessageKey());
        TestUtils.endSession(false);
        SiteSlugClashException sitemap = assertThrows(SiteSlugClashException.class,
                () -> pages().savePage(child(site, guides, "sitemap-x")));
        assertEquals("pageEdit.error.slugIsReservedPath", sitemap.getMessageKey());
        TestUtils.endSession(false);
    }

    private WeblogPage child(Weblog target, WeblogPage parent, String slug) throws Exception {
        WeblogPage page = new WeblogPage();
        page.setWeblog(managed(target));
        page.setSlug(slug);
        page.setTitle("t");
        page.setParent(reload(parent));
        return page;
    }

    private Weblog siteSpace() throws Exception {
        Weblog site = weblogs().getOrCreateSiteSpace(tier().getUserManager().getUserByUserName(user.getUserName()));
        commit();
        return site;
    }

    private static JPAPersistenceStrategy strategy() throws Exception {
        Object manager = pages();
        Field f = manager.getClass().getDeclaredField("strategy");
        f.setAccessible(true);
        return (JPAPersistenceStrategy) f.get(manager);
    }

    /** Writes one page row behind the manager's back, then forgets every cached row. */
    static void rawUpdate(String sql, Object... parameters) throws Exception {
        Query update = strategy().getEntityManager(true).createNativeQuery(sql);
        for (int i = 0; i < parameters.length; i++) {
            update.setParameter(i + 1, parameters[i]);
        }
        assertEquals(1, update.executeUpdate());
        commit();
        strategy().getEntityManager(false).getEntityManagerFactory().getCache().evictAll();
        // The search index reads each saved page on its own thread, and may put a row it read before the update back
        // into the cache after the line above: every page is read again over whatever is there.
        strategy().getEntityManager(false).createQuery("SELECT p FROM WeblogPage p")
                .setHint(QueryHints.REFRESH, true).getResultList();
        TestUtils.endSession(true);
    }
}
