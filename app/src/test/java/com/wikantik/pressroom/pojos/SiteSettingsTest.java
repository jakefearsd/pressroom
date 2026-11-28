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

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The site theme's closed lists: lenient on read, strict on input (sites phase 2, Task 1). */
class SiteSettingsTest {

    @Test
    void nullBlankAndUnknownReadAsTheDefault() {
        for (String stored : new String[] {null, "", "  ", "neon"}) {
            assertEquals(SiteSettings.Palette.CHALK, SiteSettings.Palette.of(stored));
            assertEquals(SiteSettings.TypePair.SYSTEM, SiteSettings.TypePair.of(stored));
            assertEquals(SiteSettings.HeaderStyle.INLINE, SiteSettings.HeaderStyle.of(stored));
            assertEquals(SiteSettings.Density.COMFORTABLE, SiteSettings.Density.of(stored));
            assertEquals(SiteSettings.ImageStyle.ROUNDED, SiteSettings.ImageStyle.of(stored));
        }
    }

    @Test
    void parseIsCaseInsensitiveAndStrict() {
        assertEquals(Optional.of(SiteSettings.Palette.HARBOR), SiteSettings.Palette.parse("harbor"));
        assertEquals(Optional.empty(), SiteSettings.Palette.parse("neon"));
        assertEquals(Optional.of(SiteSettings.TypePair.PLEX), SiteSettings.TypePair.parse(" Plex "));
        assertEquals(Optional.empty(), SiteSettings.TypePair.parse(null));
        assertEquals(Optional.of(SiteSettings.HeaderStyle.MINIMAL), SiteSettings.HeaderStyle.parse("minimal"));
        assertEquals(Optional.of(SiteSettings.Density.COMPACT), SiteSettings.Density.parse("compact"));
        assertEquals(Optional.of(SiteSettings.ImageStyle.SQUARE), SiteSettings.ImageStyle.parse("square"));
        assertEquals(Optional.empty(), SiteSettings.ImageStyle.parse("round"));
    }

    @Test
    void theListsAreExactlyTheApprovedOnes() {
        assertEquals("[CHALK, HARBOR, LINEN, SAGE, PLUM, NEWSPRINT, SLATE, EMBER]",
                java.util.Arrays.toString(SiteSettings.Palette.values()));
        assertEquals("[SYSTEM, STUDIO, EDITORIAL, PLEX, GALLERY, WARM]",
                java.util.Arrays.toString(SiteSettings.TypePair.values()));
        assertEquals("[INLINE, CENTRED, MINIMAL]", java.util.Arrays.toString(SiteSettings.HeaderStyle.values()));
        assertEquals("[COMFORTABLE, COMPACT]", java.util.Arrays.toString(SiteSettings.Density.values()));
        assertEquals("[ROUNDED, SQUARE]", java.util.Arrays.toString(SiteSettings.ImageStyle.values()));
    }

    @Test
    void onlySlateAndEmberAreDark() {
        for (SiteSettings.Palette palette : SiteSettings.Palette.values()) {
            boolean dark = palette == SiteSettings.Palette.SLATE || palette == SiteSettings.Palette.EMBER;
            assertEquals(dark, palette.isDark(), palette.name());
        }
        assertFalse(SiteSettings.Palette.CHALK.isDark());
        assertTrue(SiteSettings.Palette.EMBER.isDark());
    }

    @Test
    void siteClassesOfTheDefaultsIs() {
        assertEquals("st-pal-chalk st-tp-system st-hd-inline", new SiteSettings(
                SiteSettings.Palette.CHALK, SiteSettings.TypePair.SYSTEM, SiteSettings.HeaderStyle.INLINE,
                SiteSettings.Density.COMFORTABLE, SiteSettings.ImageStyle.ROUNDED).siteClasses());
        assertEquals("st-pal-chalk st-tp-system st-hd-inline", new Weblog().siteSettings().siteClasses());
    }

    @Test
    void siteClassesOfTheNonDefaults() {
        assertEquals("st-pal-slate st-tp-gallery st-hd-centred st-compact st-square", new SiteSettings(
                SiteSettings.Palette.SLATE, SiteSettings.TypePair.GALLERY, SiteSettings.HeaderStyle.CENTRED,
                SiteSettings.Density.COMPACT, SiteSettings.ImageStyle.SQUARE).siteClasses());
    }

    @Test
    void theWeblogViewReadsAHandEditedValueAsTheDefault() {
        Weblog blog = new Weblog();
        blog.setSitePalette("neon");
        blog.setSiteTypePair("harbor");
        blog.setSiteHeader("minimal");
        assertEquals("st-pal-chalk st-tp-system st-hd-minimal", blog.siteSettings().siteClasses());
    }
}
