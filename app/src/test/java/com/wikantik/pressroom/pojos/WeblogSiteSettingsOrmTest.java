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

import com.wikantik.pressroom.TestUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** The six site-look values persist through the weblog mapping (sites phase 2, Task 1). */
class WeblogSiteSettingsOrmTest {

    private User user;
    private Weblog weblog;

    @BeforeEach
    void setUp() throws Exception {
        TestUtils.setupWeblogger();
        user = TestUtils.setupUser("siteOrmUser");
        weblog = TestUtils.setupWeblog("siteormblog", user);
        TestUtils.endSession(true);
    }

    @AfterEach
    void tearDown() throws Exception {
        TestUtils.teardownWeblog(weblog.getId());
        TestUtils.teardownUser(user.getUserName());
        TestUtils.endSession(true);
    }

    @Test
    void aFreshWeblogHasTheDefaultsAndNoLogo() throws Exception {
        Weblog fresh = TestUtils.weblogger().getWeblogManager().getWeblog(weblog.getId());
        assertEquals("CHALK", fresh.getSitePalette());
        assertEquals("SYSTEM", fresh.getSiteTypePair());
        assertEquals("INLINE", fresh.getSiteHeader());
        assertEquals("COMFORTABLE", fresh.getSiteDensity());
        assertEquals("ROUNDED", fresh.getSiteImages());
        assertNull(fresh.getSiteLogoId());
    }

    @Test
    void theSixValuesRoundTripThroughSaveWeblog() throws Exception {
        Weblog attached = TestUtils.weblogger().getWeblogManager().getWeblog(weblog.getId());
        attached.setSitePalette("EMBER");
        attached.setSiteTypePair("PLEX");
        attached.setSiteHeader("MINIMAL");
        attached.setSiteDensity("COMPACT");
        attached.setSiteImages("SQUARE");
        attached.setSiteLogoId("logo-media-id");
        TestUtils.weblogger().getWeblogManager().saveWeblog(attached);
        TestUtils.endSession(true);

        Weblog reread = TestUtils.weblogger().getWeblogManager().getWeblog(weblog.getId());
        assertEquals("EMBER", reread.getSitePalette());
        assertEquals("PLEX", reread.getSiteTypePair());
        assertEquals("MINIMAL", reread.getSiteHeader());
        assertEquals("COMPACT", reread.getSiteDensity());
        assertEquals("SQUARE", reread.getSiteImages());
        assertEquals("logo-media-id", reread.getSiteLogoId());
    }

    @Test
    void faviconIdRoundTripsThroughTheOrm() throws Exception {
        assertNull(TestUtils.weblogger().getWeblogManager().getWeblog(weblog.getId()).getFaviconId());
        Weblog attached = TestUtils.weblogger().getWeblogManager().getWeblog(weblog.getId());
        attached.setFaviconId("favicon-media-id");
        TestUtils.weblogger().getWeblogManager().saveWeblog(attached);
        TestUtils.endSession(true);

        Weblog reread = TestUtils.weblogger().getWeblogManager().getWeblog(weblog.getId());
        assertEquals("favicon-media-id", reread.getFaviconId());
    }
}
