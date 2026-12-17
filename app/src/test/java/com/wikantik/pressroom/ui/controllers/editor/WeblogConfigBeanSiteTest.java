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
package com.wikantik.pressroom.ui.controllers.editor;

import com.wikantik.pressroom.pojos.Weblog;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** The six site-look fields travel through the settings bean (sites phase 2, Task 1). */
class WeblogConfigBeanSiteTest {

    @Test
    void copyFromAndCopyToRoundTripTheSixFields() throws Exception {
        Weblog source = new Weblog();
        source.setSitePalette("PLUM");
        source.setSiteTypePair("EDITORIAL");
        source.setSiteHeader("CENTRED");
        source.setSiteDensity("COMPACT");
        source.setSiteImages("SQUARE");
        source.setSiteLogoId("logo-1");
        WeblogConfigBean bean = new WeblogConfigBean();
        bean.copyFrom(source);
        assertEquals("PLUM", bean.getSitePalette());
        assertEquals("EDITORIAL", bean.getSiteTypePair());
        assertEquals("CENTRED", bean.getSiteHeader());
        assertEquals("COMPACT", bean.getSiteDensity());
        assertEquals("SQUARE", bean.getSiteImages());
        assertEquals("logo-1", bean.getSiteLogo());

        Weblog target = new Weblog();
        bean.copyTo(target, null, null);
        assertEquals("PLUM", target.getSitePalette());
        assertEquals("EDITORIAL", target.getSiteTypePair());
        assertEquals("CENTRED", target.getSiteHeader());
        assertEquals("COMPACT", target.getSiteDensity());
        assertEquals("SQUARE", target.getSiteImages());
        assertEquals("logo-1", target.getSiteLogoId());
    }

    @Test
    void copyToStoresAnUnparsableValueAsTheDefault() throws Exception {
        WeblogConfigBean bean = new WeblogConfigBean();
        bean.setSitePalette("neon");
        bean.setSiteTypePair(" ");
        bean.setSiteHeader("sideways");
        bean.setSiteDensity(null);
        bean.setSiteImages("round");
        bean.setSiteLogo("  ");
        Weblog target = new Weblog();
        target.setSitePalette("SLATE");
        target.setSiteLogoId("old");
        bean.copyTo(target, null, null);
        assertEquals("CHALK", target.getSitePalette());
        assertEquals("SYSTEM", target.getSiteTypePair());
        assertEquals("INLINE", target.getSiteHeader());
        assertEquals("COMFORTABLE", target.getSiteDensity());
        assertEquals("ROUNDED", target.getSiteImages());
        assertNull(target.getSiteLogoId(), "a blank logo clears it");
    }

    @Test
    void aFreshBeanHoldsTheDefaults() {
        WeblogConfigBean bean = new WeblogConfigBean();
        assertEquals("CHALK", bean.getSitePalette());
        assertEquals("SYSTEM", bean.getSiteTypePair());
        assertEquals("INLINE", bean.getSiteHeader());
        assertEquals("COMFORTABLE", bean.getSiteDensity());
        assertEquals("ROUNDED", bean.getSiteImages());
        assertNull(bean.getSiteLogo());
    }

    @Test
    void beanCopiesFaviconBothWays() throws Exception {
        Weblog source = new Weblog();
        source.setFaviconId("fav-1");
        WeblogConfigBean bean = new WeblogConfigBean();
        assertNull(bean.getFavicon());
        bean.copyFrom(source);
        assertEquals("fav-1", bean.getFavicon());
        Weblog target = new Weblog();
        bean.copyTo(target, null, null);
        assertEquals("fav-1", target.getFaviconId());
        Weblog copy = new Weblog();
        copy.setData(source);
        assertEquals("fav-1", copy.getFaviconId());
        bean.setFavicon("  ");
        bean.copyTo(target, null, null);
        assertNull(target.getFaviconId(), "a blank favicon clears it");
    }
}
