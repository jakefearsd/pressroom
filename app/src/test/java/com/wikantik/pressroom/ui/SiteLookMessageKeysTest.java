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

package com.wikantik.pressroom.ui;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Properties;

import org.junit.jupiter.api.Test;

import com.wikantik.pressroom.pojos.SiteSettings;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The settings screen's "Site look" section names every value of the five {@link SiteSettings}
 * lists by a message key built from the enum name, {@code weblogSettings.site.<list>.<name>}.
 * A value added to an enum without its label would show the raw key, so each name must be in
 * all eight bundles (the section's own keys too).
 */
class SiteLookMessageKeysTest {

    private static final Path RESOURCES = Path.of("src/main/resources");

    private static final List<String> BUNDLES = List.of("", "_de", "_es", "_fr", "_ja", "_ko", "_ru", "_zh_CN");

    private static final List<String> SECTION_KEYS = List.of("title", "help", "notOnSite", "themeLink", "palette",
            "typePair", "header", "density", "images", "logo", "logo.remove", "logo.help");

    private static Properties load(String suffix) throws IOException {
        Properties props = new Properties();
        try (InputStream in = Files.newInputStream(RESOURCES.resolve("ApplicationResources" + suffix + ".properties"))) {
            props.load(in);
        }
        return props;
    }

    private static List<String> expectedKeys() {
        List<String> keys = new ArrayList<>();
        for (SiteSettings.Palette v : SiteSettings.Palette.values()) {
            keys.add("palette." + v.name().toLowerCase(Locale.ROOT));
        }
        for (SiteSettings.TypePair v : SiteSettings.TypePair.values()) {
            keys.add("typePair." + v.name().toLowerCase(Locale.ROOT));
        }
        for (SiteSettings.HeaderStyle v : SiteSettings.HeaderStyle.values()) {
            keys.add("header." + v.name().toLowerCase(Locale.ROOT));
        }
        for (SiteSettings.Density v : SiteSettings.Density.values()) {
            keys.add("density." + v.name().toLowerCase(Locale.ROOT));
        }
        for (SiteSettings.ImageStyle v : SiteSettings.ImageStyle.values()) {
            keys.add("images." + v.name().toLowerCase(Locale.ROOT));
        }
        keys.addAll(SECTION_KEYS);
        return keys;
    }

    @Test
    void everySiteSettingsValueHasALabelInAllEightBundles() throws IOException {
        List<String> keys = expectedKeys();
        assertTrue(keys.size() >= 30, "the scan found only " + keys);
        List<String> missing = new ArrayList<>();
        for (String suffix : BUNDLES) {
            Properties bundle = load(suffix);
            for (String key : keys) {
                String full = "weblogSettings.site." + key;
                String value = bundle.getProperty(full);
                if (value == null || value.isBlank()) {
                    missing.add("ApplicationResources" + suffix + ": " + full);
                }
            }
        }
        assertTrue(missing.isEmpty(), "missing or blank:\n  " + String.join("\n  ", missing));
    }

    /**
     * The six errors the settings rules raise on the site-look fields are shown under the field
     * on the settings screen, so a German owner reads them in German (precedent: the page-width
     * error): each locale carries its own text, not the English copied across.
     */
    @Test
    void theSiteLookErrorsAreTranslatedInEveryLocale() throws IOException {
        Properties english = load("");
        List<String> problems = new ArrayList<>();
        for (String suffix : BUNDLES.subList(1, BUNDLES.size())) {
            Properties bundle = load(suffix);
            for (String field : List.of("sitePalette", "siteTypePair", "siteHeader", "siteDensity", "siteImages",
                    "siteLogo", "favicon")) {
                String key = "weblogSettings.error." + field;
                String value = bundle.getProperty(key);
                if (value == null || value.isBlank() || value.equals(english.getProperty(key))) {
                    problems.add("ApplicationResources" + suffix + ": " + key + " = " + value);
                }
            }
        }
        assertTrue(problems.isEmpty(), "not translated:\n  " + String.join("\n  ", problems));
    }
}
