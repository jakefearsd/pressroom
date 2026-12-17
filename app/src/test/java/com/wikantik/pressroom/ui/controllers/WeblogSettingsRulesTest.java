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

package com.wikantik.pressroom.ui.controllers;

import java.util.List;
import java.util.Set;
import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.BusinessManager;
import com.wikantik.pressroom.business.WeblogManager;
import com.wikantik.pressroom.business.WeblogPageManager;
import com.wikantik.pressroom.pojos.Business;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogPage;
import com.wikantik.pressroom.ui.controllers.editor.WeblogConfigBean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The settings rules, without a request or a form: one bean in, the broken rules out. */
class WeblogSettingsRulesTest {

    private BusinessManager businesses;
    private WeblogManager weblogs;
    private WeblogPageManager pages;
    private Weblog own;
    private WeblogSettingsRules.Context context;

    @BeforeEach
    void setUp() {
        businesses = mock(BusinessManager.class);
        weblogs = mock(WeblogManager.class);
        pages = mock(WeblogPageManager.class);
        own = new Weblog();
        own.setId("own-id");
        own.setHandle("myblog");
        context = new WeblogSettingsRules.Context(own, 30, "https://blog.example.com", businesses, weblogs, pages, null);
    }

    private WeblogPage page(String id, Weblog owner, WeblogPage.PubStatus status)
            throws Exception {
        WeblogPage page = new WeblogPage();
        page.setId(id);
        page.setWeblog(owner);
        page.setStatus(status);
        when(pages.getPage(id)).thenReturn(page);
        return page;
    }

    @Test
    void aPublishedPageOfThisBlogMayBeTheFrontDoor() throws Exception {
        page("p1", own, WeblogPage.PubStatus.PUBLISHED);
        WeblogConfigBean bean = valid();
        bean.setFrontPageId("p1");
        assertEquals(List.of(), WeblogSettingsRules.check(bean, context));
        bean.setFrontPageId("  ");
        assertEquals(List.of(), WeblogSettingsRules.check(bean, context), "blank is the post list");
    }

    @Test
    void aDraftAnotherBlogsPageAnUnknownIdAreRefusedAsUnknown() throws Exception {
        Weblog other = new Weblog();
        other.setId("other-id");
        page("draft", own, WeblogPage.PubStatus.DRAFT);
        page("foreign", other, WeblogPage.PubStatus.PUBLISHED);
        for (String id : List.of("draft", "foreign", "nope")) {
            WeblogConfigBean bean = valid();
            bean.setFrontPageId(id);
            var found = WeblogSettingsRules.check(bean, context);
            assertEquals(List.of("frontPageId"), found.stream().map(WeblogSettingsRules.Violation::field).toList(), id);
            assertEquals("weblogSettings.error.frontDoor", found.get(0).messageKey());
            assertEquals("frontPage must be the id of a published page of this blog.", found.get(0).detail());
        }
    }

    @Test
    void aLookupThatCannotRunRefusesTheFrontDoor() throws Exception {
        when(pages.getPage("p1")).thenThrow(new WebloggerException("db down"));
        WeblogConfigBean bean = valid();
        bean.setFrontPageId("p1");
        assertEquals(List.of("frontPageId"), fieldsOf(bean));
    }

    @Test
    void theSiteSpaceHasNoFrontDoorSetting() throws Exception {
        own.setSiteSpace(true);
        page("p1", own, WeblogPage.PubStatus.PUBLISHED);
        WeblogConfigBean bean = valid();
        bean.setFrontPageId("p1");
        assertEquals(List.of("frontPageId"), fieldsOf(bean));
        bean.setFrontPageId(null);
        assertEquals(List.of(), fieldsOf(bean));
    }

    private static WeblogConfigBean valid() {
        WeblogConfigBean bean = new WeblogConfigBean();
        bean.setEntryDisplayCount(15);
        bean.setLocale("en_US");
        bean.setTimeZone("Europe/Berlin");
        return bean;
    }

    private List<String> fieldsOf(WeblogConfigBean bean) {
        return WeblogSettingsRules.check(bean, context).stream().map(WeblogSettingsRules.Violation::field).toList();
    }

    @Test
    void aValidBeanBreaksNoRule() {
        assertEquals(List.of(), WeblogSettingsRules.check(valid(), context));
    }

    @Test
    void entryDisplayCountMustBeBetweenOneAndTheSiteMaximum() {
        WeblogConfigBean zero = valid();
        zero.setEntryDisplayCount(0);
        WeblogConfigBean over = valid();
        over.setEntryDisplayCount(31);
        assertEquals(List.of("entryDisplayCount"), fieldsOf(zero));
        assertEquals("entryDisplayCount must be between 1 and 30.",
                WeblogSettingsRules.check(over, context).get(0).detail());
    }

    @Test
    void aLocaleOrTimeZoneTheFormDoesNotOfferIsRefused() {
        WeblogConfigBean bean = valid();
        bean.setLocale("xx_NOWHERE");
        bean.setTimeZone("Mars/Olympus_Mons");
        assertEquals(List.of("locale", "timeZone"), fieldsOf(bean));
    }

    @Test
    void aBlankLocaleOrTimeZoneIsRefusedRatherThanStored() {
        // Stored blank, a time zone reads as GMT and a locale as the server's default:
        // the blog changes silently instead of the request failing.
        WeblogConfigBean blank = valid();
        blank.setLocale("  ");
        blank.setTimeZone("");
        WeblogConfigBean absent = valid();
        absent.setLocale(null);
        absent.setTimeZone(null);
        assertEquals(List.of("locale", "timeZone"), fieldsOf(blank));
        assertEquals(List.of("locale", "timeZone"), fieldsOf(absent));
    }

    @Test
    void anEmailAddressMustBeOneWhenGiven() {
        WeblogConfigBean malformed = valid();
        malformed.setEmailAddress("not an address");
        WeblogConfigBean tooLong = valid();
        tooLong.setEmailAddress("a".repeat(250) + "@example.com");
        WeblogConfigBean fine = valid();
        fine.setEmailAddress("owner@example.com");
        WeblogConfigBean none = valid();
        none.setEmailAddress("");

        List<WeblogSettingsRules.Violation> found = WeblogSettingsRules.check(malformed, context);
        assertEquals(List.of("emailAddress"), found.stream().map(WeblogSettingsRules.Violation::field).toList());
        assertEquals(WeblogSettingsRules.Reason.EMAIL_INVALID, found.get(0).reason());
        assertEquals(List.of("emailAddress"), fieldsOf(tooLong));
        assertEquals(List.of(), fieldsOf(fine));
        assertEquals(List.of(), fieldsOf(none));
    }

    @Test
    void iconAndAboutLongerThanTheirColumnAreRefusedWithTheirLabels() {
        WeblogConfigBean bean = valid();
        bean.setIcon("i".repeat(256));
        bean.setAbout("a".repeat(256));
        List<WeblogSettingsRules.Violation> found = WeblogSettingsRules.check(bean, context);
        assertEquals(List.of("icon", "about"), found.stream().map(WeblogSettingsRules.Violation::field).toList());
        assertEquals("websiteSettings.icon", found.get(0).labelKey());
        assertEquals(255, found.get(0).max());
        assertEquals("'icon' must be 255 characters or fewer.", found.get(0).detail());
    }

    @Test
    void aPlaceTypeWithoutALocalityInvolvesBothFields() {
        WeblogConfigBean bean = valid();
        bean.setPlaceType("LodgingBusiness");
        WeblogSettingsRules.Violation v = WeblogSettingsRules.check(bean, context).get(0);
        assertEquals("placeLocality", v.field());
        assertTrue(v.involvesAny(Set.of("placeType")));
    }

    @Test
    void halfACoordinatePairIsRefused() {
        WeblogConfigBean bean = valid();
        bean.setPlaceLng("10");
        assertEquals(List.of("placeLat"), fieldsOf(bean));
    }

    @Test
    void aCustomDomainAnotherWeblogHoldsIsAConflict() throws Exception {
        Weblog other = new Weblog();
        other.setHandle("other");
        when(weblogs.getWeblogByCustomDomain("travel.example.org")).thenReturn(other);
        WeblogConfigBean bean = valid();
        bean.setCustomDomain(" Travel.Example.org ");
        WeblogSettingsRules.Violation v = WeblogSettingsRules.check(bean, context).get(0);
        assertTrue(v.conflict());
        assertEquals("customDomain is already in use by another weblog.", v.detail());
        assertEquals("travel.example.org", bean.getCustomDomain(), "normalised onto the bean");
    }

    @Test
    void aBusinessLookupThatCannotRunIsNotOneThatPassed() throws Exception {
        when(businesses.getBusiness("b1")).thenThrow(new WebloggerException("db down"));
        WeblogConfigBean bean = valid();
        bean.setBusinessId("b1");
        assertEquals(List.of("businessId"), fieldsOf(bean));
    }

    @Test
    void aKnownBusinessPasses() throws Exception {
        when(businesses.getBusiness("b1")).thenReturn(new Business());
        WeblogConfigBean bean = valid();
        bean.setBusinessId("b1");
        assertEquals(List.of(), fieldsOf(bean));
    }

    @Test
    void aRelatedBlogLookupThatCannotRunIsNotOneThatPassed() throws Exception {
        when(weblogs.getWeblogByHandle("other", null)).thenThrow(new WebloggerException("db down"));
        WeblogConfigBean bean = valid();
        bean.setRelatedBlogs(List.of("other"));
        assertEquals(List.of(WeblogSettingsRules.Reason.RELATED_BLOGS),
                WeblogSettingsRules.check(bean, context).stream().map(WeblogSettingsRules.Violation::reason).toList());
    }

    /** Two blogs whose handles differ only in case: a handle in a third case names neither. */
    @Test
    void aHandleInAnotherCaseThatFitsTwoBlogsNamesNeither() throws Exception {
        Weblog upper = new Weblog();
        upper.setId("upper-id");
        upper.setHandle("Travel");
        Weblog lower = new Weblog();
        lower.setId("lower-id");
        lower.setHandle("travel");
        when(weblogs.getWeblogs(null, null, null, null, 0, -1)).thenReturn(List.of(upper, lower));
        WeblogConfigBean bean = valid();
        bean.setRelatedBlogs(List.of("TRAVEL"));
        assertEquals(List.of(WeblogSettingsRules.Reason.RELATED_BLOGS),
                WeblogSettingsRules.check(bean, context).stream().map(WeblogSettingsRules.Violation::reason).toList());

        bean.setRelatedBlogs(List.of("travel"));
        when(weblogs.getWeblogByHandle("travel", null)).thenReturn(lower);
        assertEquals(List.of(), WeblogSettingsRules.check(bean, context));
        assertEquals(List.of("travel"), bean.getRelatedBlogs(), "the exact handle wins");
    }

    /** The refused handle is echoed, so a megabyte of it would come back: at most 100 characters. */
    @Test
    void aRefusedHandleIsEchoedAtMostOneHundredCharacters() {
        WeblogConfigBean bean = valid();
        bean.setRelatedBlogs(List.of("x".repeat(500)));
        WeblogSettingsRules.Violation v = WeblogSettingsRules.check(bean, context).get(0);
        assertEquals(WeblogSettingsRules.Reason.RELATED_BLOGS, v.reason());
        assertTrue(v.args().get(0).length() <= 100, "echoed " + v.args().get(0).length() + " characters");
        assertTrue(v.detail().length() < 200, v.detail());
    }

    /** Handles that miss the exact lookup are matched ignoring case against one read of the weblogs. */
    @Test
    void theWeblogsAreReadAtMostOncePerCheck() throws Exception {
        Weblog one = new Weblog();
        one.setId("one-id");
        one.setHandle("One");
        Weblog two = new Weblog();
        two.setId("two-id");
        two.setHandle("Two");
        when(weblogs.getWeblogs(null, null, null, null, 0, -1)).thenReturn(List.of(one, two));
        WeblogConfigBean bean = valid();
        bean.setRelatedBlogs(List.of("one", "TWO"));

        assertEquals(List.of(), WeblogSettingsRules.check(bean, context));

        assertEquals(List.of("One", "Two"), bean.getRelatedBlogs());
        verify(weblogs, times(1)).getWeblogs(null, null, null, null, 0, -1);
    }
}
