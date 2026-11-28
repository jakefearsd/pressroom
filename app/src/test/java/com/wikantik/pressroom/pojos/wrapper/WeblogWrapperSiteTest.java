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
package com.wikantik.pressroom.pojos.wrapper;

import com.wikantik.pressroom.business.URLStrategy;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.pojos.Weblog;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;

/** {@code getSiteClasses} is what the site theme's body tag reads (sites phase 2, Task 1). */
class WeblogWrapperSiteTest {

    private final Weblog weblog = new Weblog();
    private final WeblogWrapper wrapper = WeblogWrapper.wrap(weblog, mock(URLStrategy.class), mock(Weblogger.class));

    @Test
    void siteClassesReadsTheStoredChoices() {
        weblog.setSitePalette("EMBER");
        weblog.setSiteTypePair("WARM");
        weblog.setSiteHeader("MINIMAL");
        weblog.setSiteDensity("COMPACT");
        weblog.setSiteImages("SQUARE");
        assertEquals("st-pal-ember st-tp-warm st-hd-minimal st-compact st-square", wrapper.getSiteClasses());
    }

    @Test
    void anUnknownStoredValueGivesTheDefaultClass() {
        weblog.setSitePalette("neon");
        weblog.setSiteTypePair(null);
        weblog.setSiteHeader("");
        weblog.setSiteDensity("roomy");
        weblog.setSiteImages("round");
        assertEquals("st-pal-chalk st-tp-system st-hd-inline", wrapper.getSiteClasses());
    }
}
