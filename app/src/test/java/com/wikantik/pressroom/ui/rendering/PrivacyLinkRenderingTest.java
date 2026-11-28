package com.wikantik.pressroom.ui.rendering;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.business.PropertiesManager;
import com.wikantik.pressroom.pojos.RuntimeConfigProperty;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogPage;
import com.wikantik.pressroom.ui.rendering.SiteChromeFixture.PageType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The footer privacy link of a blog with a custom domain, on every bundled
 * theme (sites phase 1, acceptance criterion 3): the blog's chosen page while
 * it is published, else the install's {@code site.privacy.page} as an
 * absolute main-address URL, else no link; the link returns with its page.
 *
 * <p>Pages reach readers through the render cache, which expires only through
 * {@code weblog.lastModified}: after each step the test renders again, and
 * the render must have changed. A change to the install's setting moves no
 * blog's stamp (existing behaviour, as for {@code site.name}), so the step
 * that unsets it saves the blog's settings, as an author's next save would.
 */
class PrivacyLinkRenderingTest {

    private static final String SLUG = "our-privacy";
    private static final String SITE_REFERENCE_SLUG = SiteChromeFixture.PAGE_SLUG;
    private static final Pattern PRIVACY = Pattern.compile(
            "<span class=\"colophon-privacy\"><a href=\"([^\"]*)\"");

    private final SiteChromeFixture fixture = new SiteChromeFixture("privlink");
    private String originalSiteSetting;

    @BeforeEach
    void setUp() throws Exception {
        fixture.setUp();
        originalSiteSetting = siteSetting();
    }

    @AfterEach
    void tearDown() throws Exception {
        siteSetting(originalSiteSetting);
        fixture.tearDown();
    }

    @Test
    void theLinkFollowsTheChosenPageThenTheSiteSettingThenNothing() throws Exception {
        List<String> failures = new ArrayList<>();
        for (String theme : SiteChromeFixture.THEMES) {
            Weblog platform = fixture.blog("privplat" + theme, theme, false);
            Weblog blog = fixture.blog("privsite" + theme, theme, true);
            String domain = SiteChromeFixture.customDomainOf(blog.getHandle());
            String siteReference = platform.getHandle() + "/" + SITE_REFERENCE_SLUG;
            siteSetting(siteReference);
            String siteUrlTail = "/" + platform.getHandle() + "/" + SITE_REFERENCE_SLUG;

            // nothing chosen yet: the install's page, on the main address
            String link = privacyHref(blog);
            if (link == null || !link.endsWith(siteUrlTail) || link.contains(domain)) {
                failures.add(theme + " without a choice: " + link);
            }
            String before = fixture.render(blog, PageType.PAGE);

            // chosen and published: the blog's own page, on its own domain
            String pageId = savePrivacyPage(blog, WeblogPage.PubStatus.PUBLISHED);
            choose(blog, pageId);
            String chosen = fixture.render(blog, PageType.PAGE);
            assertNotEquals(before, chosen, theme + ": choosing a page did not change the render");
            link = hrefOf(chosen);
            if (link == null || !link.startsWith("https://" + domain) || !link.endsWith("/" + SLUG)) {
                failures.add(theme + " chosen: " + link);
            }

            // trashed: back to the install's page, the setting kept
            setStatus(blog, pageId, WeblogPage.PubStatus.TRASHED);
            String trashed = fixture.render(blog, PageType.PAGE);
            assertNotEquals(chosen, trashed, theme + ": trashing the page did not change the render");
            link = hrefOf(trashed);
            if (link == null || !link.endsWith(siteUrlTail) || link.contains(domain)) {
                failures.add(theme + " trashed: " + link);
            }

            // the install's setting unset as well: no link at all
            siteSetting("");
            touch(blog);
            String none = fixture.render(blog, PageType.PAGE);
            assertNotEquals(trashed, none, theme + ": the touch did not change the render");
            if (none.contains("colophon-privacy")) {
                failures.add(theme + " nothing to link: " + hrefOf(none));
            }

            // restored (a draft) and republished: the link is back, untouched setting
            setStatus(blog, pageId, WeblogPage.PubStatus.DRAFT);
            setStatus(blog, pageId, WeblogPage.PubStatus.PUBLISHED);
            String back = fixture.render(blog, PageType.PAGE);
            assertNotEquals(none, back, theme + ": republishing the page did not change the render");
            link = hrefOf(back);
            if (link == null || !link.startsWith("https://" + domain) || !link.endsWith("/" + SLUG)) {
                failures.add(theme + " republished: " + link);
            }
            if (!pageId.equals(TestUtils.getManagedWebsite(blog).getPrivacyPageId())) {
                failures.add(theme + ": the setting did not survive the trash");
            }
        }
        assertTrue(failures.isEmpty(), "privacy link failures:\n  " + String.join("\n  ", failures));
    }

    private String privacyHref(Weblog blog) throws Exception {
        return hrefOf(fixture.render(blog, PageType.PAGE));
    }

    private static String hrefOf(String body) {
        Matcher m = PRIVACY.matcher(body);
        return m.find() ? m.group(1).replace("&amp;", "&") : null;
    }

    private static String savePrivacyPage(Weblog blog, WeblogPage.PubStatus status) throws Exception {
        WeblogPage page = new WeblogPage();
        page.setWeblog(TestUtils.getManagedWebsite(blog));
        page.setSlug(SLUG);
        page.setTitle("Our privacy");
        page.setContent("We keep little.");
        page.setStatus(status);
        page.setShowInNav(false);
        page.setNavOrder(9);
        TestUtils.weblogger().getWeblogPageManager().savePage(page);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
        return TestUtils.weblogger().getWeblogPageManager()
                .getPageBySlug(TestUtils.getManagedWebsite(blog), SLUG).getId();
    }

    private static void choose(Weblog blog, String pageId) throws Exception {
        Weblog managed = TestUtils.getManagedWebsite(blog);
        managed.setPrivacyPageId(pageId);
        TestUtils.weblogger().getWeblogManager().saveWeblog(managed);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
    }

    private static void touch(Weblog blog) throws Exception {
        Weblog managed = TestUtils.getManagedWebsite(blog);
        TestUtils.weblogger().getWeblogManager().saveWeblog(managed);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
    }

    /** Trash, or save as a draft or published, through the page manager as the Pages screen does. */
    private static void setStatus(Weblog blog, String pageId, WeblogPage.PubStatus status) throws Exception {
        var pages = TestUtils.weblogger().getWeblogPageManager();
        WeblogPage page = pages.getPage(pageId);
        if (status == WeblogPage.PubStatus.TRASHED) {
            pages.trashPage(page);
        } else if (page.getStatus() == WeblogPage.PubStatus.TRASHED) {
            pages.restorePage(page); // comes back a draft
        } else {
            page.setStatus(status);
            pages.savePage(page);
        }
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
    }

    private static String siteSetting() throws Exception {
        return TestUtils.weblogger().getPropertiesManager().getProperties().get("site.privacy.page").getValue();
    }

    private static void siteSetting(String value) throws Exception {
        PropertiesManager pmgr = TestUtils.weblogger().getPropertiesManager();
        Map<String, RuntimeConfigProperty> config = pmgr.getProperties();
        config.get("site.privacy.page").setValue(value == null ? "" : value);
        pmgr.saveProperties(config);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
    }
}
