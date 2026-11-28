package com.wikantik.pressroom.business;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.config.RuntimeConfigAttachment;
import com.wikantik.pressroom.pojos.RuntimeConfigProperty;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogPage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * A blog's footer privacy link (sites phase 1, acceptance criterion 3): the
 * blog's chosen page when it is published, else the install's
 * {@code site.privacy.page}, else no link. Resolved per call; the setting is
 * never written, so a page that comes back brings the link back.
 */
class ColophonPrivacyTest {

    private static final Clock NOW = Clock.fixed(Instant.parse("2026-10-24T12:00:00Z"), ZoneOffset.UTC);
    private static final String CHOSEN_URL = "https://blog.example.com/privacy";
    private static final String SITE_URL = "https://main.example/legal/privacy";

    private PropertiesManager properties;
    private RuntimeConfigAttachment runtimeConfig;
    private Weblogger weblogger;
    private WeblogPageManager pages;
    private URLStrategy urls;
    private Weblog blog;
    private WeblogPage chosen;

    @BeforeEach
    void setUp() throws WebloggerException {
        properties = mock(PropertiesManager.class);
        runtimeConfig = RuntimeConfigAttachment.of(properties);
        weblogger = mock(Weblogger.class);
        pages = mock(WeblogPageManager.class);
        urls = mock(URLStrategy.class);
        WeblogManager weblogManager = mock(WeblogManager.class);
        when(weblogger.getWeblogManager()).thenReturn(weblogManager);
        when(weblogger.getWeblogPageManager()).thenReturn(pages);
        when(weblogger.getUrlStrategy()).thenReturn(urls);

        blog = weblog("blog-id", "blog");
        blog.setCustomDomain("blog.example.com");
        chosen = page("chosen-id", blog, WeblogPage.PubStatus.PUBLISHED);
        blog.setPrivacyPageId("chosen-id");
        when(urls.getWeblogStaticPageURL(blog, chosen, true)).thenReturn(CHOSEN_URL);

        // the install's fallback: page "privacy" of the blog "legal"
        Weblog legal = weblog("legal-id", "legal");
        when(weblogManager.getWeblogByHandle("legal")).thenReturn(legal);
        when(urls.getWeblogStaticPageURL(legal, "privacy", true)).thenReturn(SITE_URL);
    }

    @AfterEach
    void tearDown() {
        runtimeConfig.close();
    }

    private void siteSetting(String value) throws WebloggerException {
        when(properties.getProperty("site.privacy.page"))
                .thenReturn(new RuntimeConfigProperty("site.privacy.page", value));
    }

    private static Weblog weblog(String id, String handle) {
        Weblog weblog = new Weblog();
        weblog.setId(id);
        weblog.setHandle(handle);
        weblog.setName(handle);
        return weblog;
    }

    private WeblogPage page(String id, Weblog owner, WeblogPage.PubStatus status) throws WebloggerException {
        WeblogPage page = new WeblogPage();
        page.setId(id);
        page.setWeblog(owner);
        page.setStatus(status);
        when(pages.getPage(id)).thenReturn(page);
        return page;
    }

    private String privacy() {
        return Colophon.of(weblogger, blog, NOW).privacyUrl();
    }

    @Test
    void chosenPublishedPageWins() throws WebloggerException {
        siteSetting("legal/privacy");
        assertEquals(CHOSEN_URL, privacy());
    }

    @Test
    void draftChosenPageFallsBackToSitePrivacyPage() throws WebloggerException {
        siteSetting("legal/privacy");
        chosen.setStatus(WeblogPage.PubStatus.DRAFT);
        assertEquals(SITE_URL, privacy());
    }

    @Test
    void trashedChosenPageFallsBackThenNoLinkWhenSiteUnset() throws WebloggerException {
        siteSetting("legal/privacy");
        chosen.setStatus(WeblogPage.PubStatus.TRASHED);
        assertEquals(SITE_URL, privacy());
        siteSetting("");
        assertNull(privacy());
    }

    @Test
    void noSettingNoSiteReferenceMeansNull() throws WebloggerException {
        blog.setPrivacyPageId(null);
        siteSetting("");
        assertNull(privacy());
    }

    @Test
    void noSettingFallsBackToTheSitePrivacyPage() throws WebloggerException {
        blog.setPrivacyPageId(null);
        siteSetting("legal/privacy");
        assertEquals(SITE_URL, privacy());
    }

    /** The setting is never written: unpublishing, trashing and restoring leave it as it was. */
    @Test
    void restoredAndRepublishedPageBringsTheLinkBackWithoutTouchingTheSetting() throws WebloggerException {
        siteSetting("");
        chosen.setStatus(WeblogPage.PubStatus.TRASHED);
        assertNull(privacy());
        assertEquals("chosen-id", blog.getPrivacyPageId());
        chosen.setStatus(WeblogPage.PubStatus.DRAFT);
        assertNull(privacy());
        chosen.setStatus(WeblogPage.PubStatus.PUBLISHED);
        assertEquals(CHOSEN_URL, privacy());
        assertEquals("chosen-id", blog.getPrivacyPageId());
    }

    @Test
    void pageOfAnotherBlogStoredByHandIsIgnored() throws WebloggerException {
        siteSetting("legal/privacy");
        Weblog elsewhere = weblog("else-id", "else");
        WeblogPage foreign = page("foreign-id", elsewhere, WeblogPage.PubStatus.PUBLISHED);
        when(urls.getWeblogStaticPageURL(elsewhere, foreign, true)).thenReturn("https://else.example/x");
        blog.setPrivacyPageId("foreign-id");
        assertEquals(SITE_URL, privacy());
    }

    @Test
    void anIdThatResolvesToNothingFallsBack() throws WebloggerException {
        siteSetting("legal/privacy");
        blog.setPrivacyPageId("no-such-page");
        assertEquals(SITE_URL, privacy());
    }

    @Test
    void aLookupThatThrowsFallsBackRatherThanLosingTheFooter() throws WebloggerException {
        siteSetting("legal/privacy");
        when(pages.getPage("chosen-id")).thenThrow(new WebloggerException("down"));
        assertEquals(SITE_URL, privacy());
    }

    @Test
    void theSiteSpaceIgnoresAnyBlogSetting() throws WebloggerException {
        siteSetting("");
        blog.setSiteSpace(true);
        assertNull(privacy());
    }
}
