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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The media grid's "not described yet" marker is 11px text, so WCAG AA asks
 * 4.5:1 of its colour against its ground, in both palettes. {@code --warn} on
 * {@code --paper} was 4.46:1 in the light one.
 */
class MarkerContrastCssTest {

    private static final String STYLES = "src/main/webapp/pressroom-ui/styles/";

    @Test
    void theAltMissingMarkerMeetsAaInBothPalettes() throws IOException {
        String css = Files.readString(Paths.get(STYLES + "pressroom.css"), StandardCharsets.UTF_8);
        String tokens = Files.readString(Paths.get(STYLES + "pressroom-tokens.css"), StandardCharsets.UTF_8);
        Matcher rule = Pattern.compile("\\.media-alt-missing\\s*\\{([^}]*)}").matcher(css);
        assertTrue(rule.find(), "pressroom.css has no .media-alt-missing rule");
        String color = token(rule.group(1), "color");
        String background = token(rule.group(1), "background");

        int dark = tokens.indexOf("prefers-color-scheme: dark");
        Map<String, String> light = palette(tokens.substring(0, dark));
        Map<String, String> darkPalette = palette(tokens.substring(dark));
        for (Map<String, String> palette : java.util.List.of(light, darkPalette)) {
            double ratio = contrast(palette.get(color), palette.get(background));
            assertTrue(ratio >= 4.5, color + " on " + background + " is " + ratio + ":1 in " + palette);
        }
    }

    /** The token a declaration names, as in {@code color: var(--warn)}. */
    private static String token(String block, String property) {
        Matcher m = Pattern.compile("(?m)^\\s*" + property + ":\\s*var\\((--[a-z-]+)\\)").matcher(block);
        assertTrue(m.find(), property + " is not a token in: " + block);
        return m.group(1);
    }

    private static Map<String, String> palette(String css) {
        Map<String, String> values = new HashMap<>();
        Matcher m = Pattern.compile("(--[a-z-]+):\\s*(#[0-9A-Fa-f]{6})").matcher(css);
        while (m.find()) {
            values.putIfAbsent(m.group(1), m.group(2));
        }
        return values;
    }

    private static double contrast(String a, String b) {
        assertNotNull(a);
        assertNotNull(b);
        double la = luminance(a);
        double lb = luminance(b);
        return (Math.max(la, lb) + 0.05) / (Math.min(la, lb) + 0.05);
    }

    private static double luminance(String hex) {
        double[] weights = {0.2126, 0.7152, 0.0722};
        double sum = 0;
        for (int i = 0; i < 3; i++) {
            double c = Integer.parseInt(hex.substring(1 + 2 * i, 3 + 2 * i), 16) / 255.0;
            c = c <= 0.04045 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
            sum += weights[i] * c;
        }
        return sum;
    }
}
