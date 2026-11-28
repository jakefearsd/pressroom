package com.wikantik.pressroom.ui.controllers;

import java.util.List;
import java.util.Set;
import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.BusinessManager;
import com.wikantik.pressroom.business.WeblogManager;
import com.wikantik.pressroom.business.WeblogPageManager;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogPage;
import com.wikantik.pressroom.ui.controllers.editor.WeblogConfigBean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The privacy-page rule (sites phase 1): a published page of this very blog,
 * and nothing else. Another blog's page, a site page, a trashed page, a draft
 * and an unknown id are one refusal, so a caller never learns what another
 * blog holds. Unlike the front door, a blog's front page is a fine choice.
 */
class WeblogSettingsRulesPrivacyTest {

    private WeblogPageManager pages;
    private Weblog own;
    private WeblogSettingsRules.Context context;

    @BeforeEach
    void setUp() {
        pages = mock(WeblogPageManager.class);
        own = new Weblog();
        own.setId("own-id");
        own.setHandle("myblog");
        context = new WeblogSettingsRules.Context(own, 30, "https://blog.example.com",
                mock(BusinessManager.class), mock(WeblogManager.class), pages, null);
    }

    private void page(String id, Weblog owner, WeblogPage.PubStatus status) throws WebloggerException {
        WeblogPage page = new WeblogPage();
        page.setId(id);
        page.setWeblog(owner);
        page.setStatus(status);
        when(pages.getPage(id)).thenReturn(page);
    }

    private static WeblogConfigBean valid() {
        WeblogConfigBean bean = new WeblogConfigBean();
        bean.setEntryDisplayCount(15);
        bean.setLocale("en_US");
        bean.setTimeZone("Europe/Berlin");
        return bean;
    }

    private List<WeblogSettingsRules.Violation> check(String privacyPageId) {
        WeblogConfigBean bean = valid();
        bean.setPrivacyPageId(privacyPageId);
        return WeblogSettingsRules.check(bean, context);
    }

    @Test
    void privacyPageMustBeAPublishedPageOfThisBlog() throws Exception {
        Weblog other = new Weblog();
        other.setId("other-id");
        Weblog site = new Weblog();
        site.setId("site-id");
        site.setSiteSpace(true);
        page("mine", own, WeblogPage.PubStatus.PUBLISHED);
        page("front", own, WeblogPage.PubStatus.PUBLISHED);
        own.setFrontPageId("front");
        page("foreign", other, WeblogPage.PubStatus.PUBLISHED);
        page("sitepage", site, WeblogPage.PubStatus.PUBLISHED);
        page("trashed", own, WeblogPage.PubStatus.TRASHED);
        page("draft", own, WeblogPage.PubStatus.DRAFT);

        assertEquals(List.of(), check("mine"));
        assertEquals(List.of(), check("front"), "the front-door page is a fine privacy page");
        assertEquals(List.of(), check(null));
        assertEquals(List.of(), check("   "), "blank is no privacy page");
        for (String id : List.of("foreign", "sitepage", "trashed", "draft", "nope")) {
            var found = check(id);
            assertEquals(List.of("privacyPageId"), found.stream().map(WeblogSettingsRules.Violation::field).toList(),
                    id);
            assertEquals(WeblogSettingsRules.Reason.PRIVACY_PAGE, found.get(0).reason(), id);
            assertEquals("weblogSettings.error.privacyPage", found.get(0).messageKey());
            assertEquals("privacyPage must be the id of a published page of this blog.", found.get(0).detail());
        }
    }

    @Test
    void aLookupThatCannotRunRefusesRatherThanPasses() throws Exception {
        when(pages.getPage("p1")).thenThrow(new WebloggerException("db down"));
        assertEquals(Set.of("privacyPageId"),
                Set.copyOf(check("p1").stream().map(WeblogSettingsRules.Violation::field).toList()));
    }

    @Test
    void theSiteSpaceHasNoPrivacyPageSetting() throws Exception {
        own.setSiteSpace(true);
        page("p1", own, WeblogPage.PubStatus.PUBLISHED);
        assertEquals(List.of("privacyPageId"),
                check("p1").stream().map(WeblogSettingsRules.Violation::field).toList());
        assertEquals(List.of(), check(null));
    }
}
