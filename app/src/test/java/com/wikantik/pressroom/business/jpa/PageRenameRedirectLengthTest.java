package com.wikantik.pressroom.business.jpa;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.WeblogPageManager;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogPage;

/**
 * A rename mints a redirect from the old path to the new, and a redirect path
 * is a varchar(255) that starts with a slash: a page slug may be 255 characters,
 * so its path may not fit. The save is refused cleanly, naming the page path,
 * and changes nothing, instead of failing at commit with a database error.
 */
class PageRenameRedirectLengthTest {

    private User user;
    private Weblog weblog;

    @BeforeEach
    void setUp() throws Exception {
        TestUtils.setupWeblogger();
        String suffix = Long.toString(System.nanoTime(), 36);
        user = TestUtils.setupUser("pglenuser" + suffix);
        weblog = TestUtils.setupWeblog("pglenblog" + suffix, user);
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

    private WeblogPage create(String slug) throws Exception {
        WeblogPage page = new WeblogPage();
        page.setWeblog(TestUtils.getManagedWebsite(weblog));
        page.setSlug(slug);
        page.setTitle("T");
        page.setContent("Body");
        page.setStatus(WeblogPage.PubStatus.PUBLISHED);
        pages().savePage(page);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
        return page;
    }

    @Test
    void aRenameWhoseRedirectPathCannotFitIsRefusedCleanly() throws Exception {
        WeblogPage page = create("short-slug");
        WeblogPage managed = pages().getPage(page.getId());
        managed.setSlug("x".repeat(255));

        WebloggerException refused = assertThrows(WebloggerException.class, () -> pages().savePage(managed));

        assertNotNull(refused.getMessage());
        TestUtils.endSession(false);
        assertEquals("short-slug", pages().getPage(page.getId()).getSlug(), "a refused rename changes nothing");
    }

    @Test
    void aRenameThatFitsStillMintsItsRedirect() throws Exception {
        WeblogPage page = create("old-slug");
        WeblogPage managed = pages().getPage(page.getId());
        managed.setSlug("x".repeat(254));

        pages().savePage(managed);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);

        assertEquals("x".repeat(254), pages().getPage(page.getId()).getSlug());
    }
}
