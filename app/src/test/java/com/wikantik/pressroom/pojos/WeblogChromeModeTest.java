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
package com.wikantik.pressroom.pojos;

import java.util.Arrays;

import com.wikantik.pressroom.business.URLStrategy;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.pojos.wrapper.WeblogWrapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * Chrome mode is a pure function of the weblog (sites phase 1, AC 2): a blog
 * with a custom domain is a site and renders without the platform's pieces;
 * the site space never is one. Whether a page may show other blogs follows
 * from it, then from the blog's "more from the site" setting.
 */
class WeblogChromeModeTest {

    @Test
    void hasSiteChromeIsTrueOnlyForAnAddressedNonSiteSpaceBlog() {
        String[] domains = {null, "", "  ", "a.example.com"};
        boolean[] expected = {false, false, false, true};
        for (int i = 0; i < domains.length; i++) {
            Weblog blog = blog(domains[i]);
            assertEquals(expected[i], blog.hasSiteChrome(), "custom domain \"" + domains[i] + "\"");
        }
        Weblog site = blog("site.example.com");
        site.setSiteSpace(true);
        assertFalse(site.hasSiteChrome(), "the site space is never a site, even with a domain set");
    }

    @Test
    void mayShowOtherBlogsIsFalseOnASiteEvenWhenTheSettingIsOn() {
        for (Boolean setting : Arrays.asList(Boolean.TRUE, null, Boolean.FALSE)) {
            Weblog blog = blog("a.example.com");
            blog.setShowMoreFromSite(setting);
            assertFalse(blog.mayShowOtherBlogs(), "setting " + setting);
        }
    }

    @Test
    void mayShowOtherBlogsFollowsTheSettingOffASite() {
        Boolean[] settings = {Boolean.TRUE, null, Boolean.FALSE};
        boolean[] expected = {true, true, false};
        for (int i = 0; i < settings.length; i++) {
            Weblog blog = blog(null);
            blog.setShowMoreFromSite(settings[i]);
            assertEquals(expected[i], blog.mayShowOtherBlogs(), "setting " + settings[i]);
        }
    }

    /** Templates read {@code $model.weblog.siteChrome} and {@code $model.weblog.mayShowOtherBlogs}. */
    @Test
    void theWrapperDelegatesBoth() {
        URLStrategy urls = mock(URLStrategy.class);
        Weblogger weblogger = mock(Weblogger.class);

        Weblog site = blog("a.example.com");
        WeblogWrapper siteView = WeblogWrapper.wrap(site, urls, weblogger);
        assertTrue(siteView.isSiteChrome());
        assertFalse(siteView.isMayShowOtherBlogs());

        Weblog platform = blog(null);
        WeblogWrapper platformView = WeblogWrapper.wrap(platform, urls, weblogger);
        assertFalse(platformView.isSiteChrome());
        assertTrue(platformView.isMayShowOtherBlogs());
        platform.setShowMoreFromSite(Boolean.FALSE);
        assertFalse(platformView.isMayShowOtherBlogs(), "read live, not copied at wrap time");
    }

    private static Weblog blog(String customDomain) {
        Weblog blog = new Weblog();
        blog.setHandle("chromemode");
        blog.setCustomDomain(customDomain);
        return blog;
    }
}
