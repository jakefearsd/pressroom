package com.wikantik.pressroom.business;

import java.util.List;

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogPage;
import com.wikantik.pressroom.pojos.WeblogRedirect;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The redirect rules a page's moves leave (spec 2026-11-28-sites-phase6-page-hierarchy,
 * "Old addresses keep working"; criteria 2 to 4, the data half). A rename of the page's
 * own slug mints a {@code SLUG_HISTORY} rule in path form; a move alone mints nothing
 * (the request's last segment answers 301) and re-points rules that targeted the old
 * path; a renamed parent mints a rule for itself and none for its children.
 */
class PageParentRenameRuleTest {

    private User user;
    private Weblog weblog;

    @BeforeEach
    void setUp() throws Exception {
        TestUtils.setupWeblogger();
        user = TestUtils.setupUser("pagerenameuser");
        weblog = TestUtils.setupWeblog("pagerenameblog", user);
        TestUtils.endSession(true);
    }

    @AfterEach
    void tearDown() throws Exception {
        TestUtils.endSession(false);
        TestUtils.teardownWeblog(weblog.getId());
        TestUtils.teardownUser(user.getUserName());
        TestUtils.endSession(true);
    }

    private static WeblogPageManager pages() {
        return TestUtils.weblogger().getWeblogPageManager();
    }

    private static WeblogRedirectManager redirects() {
        return TestUtils.weblogger().getWeblogRedirectManager();
    }

    private static void commit() throws Exception {
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
    }

    private WeblogPage save(String slug, WeblogPage parent) throws Exception {
        WeblogPage page = new WeblogPage();
        page.setWeblog(TestUtils.getManagedWebsite(weblog));
        page.setSlug(slug);
        page.setTitle("Title " + slug);
        page.setContent("Body");
        page.setStatus(WeblogPage.PubStatus.PUBLISHED);
        page.setParent(parent == null ? null : pages().getPage(parent.getId()));
        pages().savePage(page);
        commit();
        return page;
    }

    /** Sets the page's slug and parent (null: top level) in one save. */
    private static void change(WeblogPage page, String slug, WeblogPage parent) throws Exception {
        WeblogPage row = pages().getPage(page.getId());
        row.setSlug(slug);
        row.setParent(parent == null ? null : pages().getPage(parent.getId()));
        pages().savePage(row);
        commit();
    }

    private List<String> rules() throws Exception {
        return redirects().getRedirects(TestUtils.getManagedWebsite(weblog)).stream()
                .map(r -> r.getSourcePath() + " -> " + r.getTargetPath() + " " + r.getOrigin())
                .sorted().toList();
    }

    private void manualRule(String source, String target) throws Exception {
        WeblogRedirect rule = new WeblogRedirect();
        rule.setWeblog(TestUtils.getManagedWebsite(weblog));
        rule.setSourcePath(source);
        rule.setTargetPath(target);
        redirects().saveRedirect(rule);
        commit();
    }

    @Test
    void renamingAChildMintsARuleInPathForm() throws Exception {
        WeblogPage services = save("services", null);
        WeblogPage photography = save("photos", services);

        change(photography, "photography", services);

        assertEquals(List.of("/services/photos -> /services/photography SLUG_HISTORY"), rules());
    }

    @Test
    void aParentAndSlugChangeInOneSaveMintsOneRuleFromTheOldPathToTheNew() throws Exception {
        WeblogPage services = save("services", null);
        WeblogPage photography = save("photos", null);

        change(photography, "photography", services);

        assertEquals(List.of("/photos -> /services/photography SLUG_HISTORY"), rules());
    }

    @Test
    void movingOutOfAParentAndRenamingMintsFromTheNestedPath() throws Exception {
        WeblogPage services = save("services", null);
        WeblogPage photography = save("photos", services);

        change(photography, "photography", null);

        assertEquals(List.of("/services/photos -> /photography SLUG_HISTORY"), rules());
    }

    @Test
    void reparentAloneMintsNothing() throws Exception {
        WeblogPage services = save("services", null);
        WeblogPage photography = save("photography", null);

        change(photography, "photography", services);
        assertEquals(List.of(), rules(), "the old address answers by its last segment");

        change(photography, "photography", null);
        assertEquals(List.of(), rules(), "and so does the way back");
    }

    @Test
    void reparentAloneRepointsRulesWhoseTargetWasTheOldPath() throws Exception {
        WeblogPage services = save("services", null);
        WeblogPage photography = save("photography", null);
        manualRule("/old-photos", "/photography");

        change(photography, "photography", services);

        assertEquals(List.of("/old-photos -> /services/photography MANUAL"), rules(),
                "one hop to the new address, nothing minted");
    }

    /** A rule on the new path could only loop back once re-pointed; the move removes it, as a rename does. */
    @Test
    void reparentRemovesARuleSittingOnTheNewPath() throws Exception {
        WeblogPage services = save("services", null);
        WeblogPage photography = save("photography", null);
        manualRule("/services/photography", "/photography");

        change(photography, "photography", services);

        assertEquals(List.of(), rules(), "no self-loop is left behind");
    }

    /** An owner's rule for the old path stays: at a mismatch it wins over the inferred 301. */
    @Test
    void reparentKeepsARuleOnTheOldPath() throws Exception {
        WeblogPage services = save("services", null);
        WeblogPage photography = save("photography", services);
        save("elsewhere", null);
        manualRule("/services/photography", "/elsewhere");

        change(photography, "photography", null);

        assertEquals(List.of("/services/photography -> /elsewhere MANUAL"), rules());
    }

    @Test
    void renamingAParentMintsItsRuleAndNoneForItsChildren() throws Exception {
        WeblogPage services = save("services", null);
        save("photography", services);
        save("weddings", services);

        change(services, "work", null);

        assertEquals(List.of("/services -> /work SLUG_HISTORY"), rules());
    }

    @Test
    void aChildRenameRoundTripConvergesToOneRule() throws Exception {
        WeblogPage services = save("services", null);
        WeblogPage photography = save("a", services);

        change(photography, "b", services);
        change(photography, "a", services);

        assertEquals(List.of("/services/b -> /services/a SLUG_HISTORY"), rules());
    }

    /** The old path is built from the parent the page was loaded with, even when the old parent was deleted since. */
    @Test
    void aRenameAfterTheParentWasDeletedMintsFromTheTopLevelPath() throws Exception {
        WeblogPage services = save("services", null);
        WeblogPage photography = save("photos", services);
        pages().removePage(pages().getPage(services.getId()));
        commit();

        change(photography, "photography", null);

        assertEquals(List.of("/photos -> /photography SLUG_HISTORY"), rules());
    }
}
