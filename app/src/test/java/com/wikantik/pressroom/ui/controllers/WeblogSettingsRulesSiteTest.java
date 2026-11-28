/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  The ASF licenses this file to You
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

import com.wikantik.pressroom.business.BusinessManager;
import com.wikantik.pressroom.business.MockWeblogger;
import com.wikantik.pressroom.business.WeblogManager;
import com.wikantik.pressroom.business.WeblogPageManager;
import com.wikantik.pressroom.pojos.MediaFile;
import com.wikantik.pressroom.pojos.MediaFileDirectory;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.ui.controllers.editor.WeblogConfigBean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.function.BiConsumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The site theme's settings rules (sites phase 2, Task 1): each choice is one
 * of its closed list, and the logo is a public image of this very blog.
 */
class WeblogSettingsRulesSiteTest {

    private MockWeblogger mock;
    private Weblog own;
    private Weblog other;
    private WeblogSettingsRules.Context context;

    @BeforeEach
    void setUp() {
        mock = MockWeblogger.create();
        own = new Weblog();
        own.setId("own-id");
        own.setHandle("myblog");
        other = new Weblog();
        other.setId("other-id");
        context = new WeblogSettingsRules.Context(own, 30, "https://blog.example.com",
                mock(BusinessManager.class), mock(WeblogManager.class), mock(WeblogPageManager.class),
                mock.weblogger());
    }

    private static WeblogConfigBean valid() {
        WeblogConfigBean bean = new WeblogConfigBean();
        bean.setEntryDisplayCount(15);
        bean.setLocale("en_US");
        bean.setTimeZone("Europe/Berlin");
        return bean;
    }

    private void file(String id, Weblog owner, String contentType, boolean privateDirectory) throws Exception {
        MediaFileDirectory directory = new MediaFileDirectory();
        directory.setWeblog(owner);
        directory.setPrivate(privateDirectory);
        MediaFile file = new MediaFile();
        file.setId(id);
        file.setDirectory(directory);
        file.setWeblog(owner);
        file.setContentType(contentType);
        when(mock.weblogger().getMediaFileManager().getMediaFile(id)).thenReturn(file);
    }

    private void expectOne(WeblogConfigBean bean, String field, WeblogSettingsRules.Reason reason) {
        List<WeblogSettingsRules.Violation> found = WeblogSettingsRules.check(bean, context);
        assertEquals(1, found.size(), field + ": " + found);
        assertEquals(field, found.get(0).field());
        assertEquals(reason, found.get(0).reason());
        assertEquals("weblogSettings.error." + field, found.get(0).messageKey());
    }

    @Test
    void defaultsAreAccepted() {
        assertEquals(List.of(), WeblogSettingsRules.check(valid(), context));
    }

    @Test
    void everyListedValueIsAcceptedInAnyCase() {
        WeblogConfigBean bean = valid();
        bean.setSitePalette("ember");
        bean.setSiteTypePair("Warm");
        bean.setSiteHeader("MINIMAL");
        bean.setSiteDensity("compact");
        bean.setSiteImages("square");
        assertEquals(List.of(), WeblogSettingsRules.check(bean, context));
    }

    @Test
    void eachSettingRefusesAValueOutsideItsList() {
        WeblogConfigBean bean = valid();
        bean.setSitePalette("neon");
        expectOne(bean, "sitePalette", WeblogSettingsRules.Reason.SITE_PALETTE);
        bean = valid();
        bean.setSiteTypePair("comic");
        expectOne(bean, "siteTypePair", WeblogSettingsRules.Reason.SITE_TYPE_PAIR);
        bean = valid();
        bean.setSiteHeader("sideways");
        expectOne(bean, "siteHeader", WeblogSettingsRules.Reason.SITE_HEADER);
        bean = valid();
        bean.setSiteDensity("roomy");
        expectOne(bean, "siteDensity", WeblogSettingsRules.Reason.SITE_DENSITY);
        bean = valid();
        bean.setSiteImages("round");
        expectOne(bean, "siteImages", WeblogSettingsRules.Reason.SITE_IMAGES);
        bean = valid();
        bean.setSitePalette("");
        expectOne(bean, "sitePalette", WeblogSettingsRules.Reason.SITE_PALETTE);
    }

    @Test
    void siteLogoMustBeAPublicImageOfThisBlog() throws Exception {
        file("mine", own, "image/png", false);
        file("theirs", other, "image/png", false);
        file("private", own, "image/png", true);
        file("pdf", own, "application/pdf", false);
        BiConsumer<String, Boolean> check = (id, ok) -> {
            WeblogConfigBean bean = valid();
            bean.setSiteLogo(id);
            if (ok) {
                assertEquals(List.of(), WeblogSettingsRules.check(bean, context), id);
            } else {
                expectOne(bean, "siteLogo", WeblogSettingsRules.Reason.SITE_LOGO);
            }
        };
        check.accept("mine", true);
        check.accept(null, true);
        check.accept("  ", true);
        check.accept("theirs", false);
        check.accept("private", false);
        check.accept("pdf", false);
        check.accept("deleted", false);
    }

    @Test
    void anUnchangedStoredLogoIsNotReJudged() {
        own.setSiteLogoId("gone-since");
        WeblogConfigBean bean = valid();
        bean.setSiteLogo("gone-since");
        assertEquals(List.of(), WeblogSettingsRules.check(bean, context));
        bean.setSiteLogo("another-gone");
        expectOne(bean, "siteLogo", WeblogSettingsRules.Reason.SITE_LOGO);
    }

    @Test
    void aFaviconThatIsAPublicImageOfThisBlogIsAccepted() throws Exception {
        file("mine", own, "image/png", false);
        WeblogConfigBean bean = valid();
        bean.setFavicon("mine");
        assertEquals(List.of(), WeblogSettingsRules.check(bean, context));
    }

    @Test
    void aForeignPrivateMissingOrNonImageFaviconIsRefusedOnTheFaviconField() throws Exception {
        file("theirs", other, "image/png", false);
        file("private", own, "image/png", true);
        file("pdf", own, "application/pdf", false);
        String message = null;
        for (String id : List.of("theirs", "private", "pdf", "deleted")) {
            WeblogConfigBean bean = valid();
            bean.setFavicon(id);
            expectOne(bean, "favicon", WeblogSettingsRules.Reason.FAVICON);
            WeblogSettingsRules.Violation v = WeblogSettingsRules.check(bean, context).get(0);
            assertEquals("weblogSettings.error.favicon", v.messageKey());
            if (message == null) {
                message = v.detail();
            }
            assertEquals(message, v.detail(), "one message for every case: " + id);
        }
    }

    @Test
    void anUnchangedStoredFaviconIsNotRejudged() {
        own.setFaviconId("gone-since");
        WeblogConfigBean bean = valid();
        bean.setFavicon("gone-since");
        assertEquals(List.of(), WeblogSettingsRules.check(bean, context));
        bean.setFavicon("another-gone");
        expectOne(bean, "favicon", WeblogSettingsRules.Reason.FAVICON);
    }

    @Test
    void aBlankFaviconClearsIt() {
        own.setFaviconId("old");
        WeblogConfigBean bean = valid();
        for (String blank : new String[] {null, "", "  "}) {
            bean.setFavicon(blank);
            assertEquals(List.of(), WeblogSettingsRules.check(bean, context), "blank: " + blank);
        }
    }
}
