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
package com.wikantik.pressroom.business.shortcodes;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * The block icons: CSS masks over the vendored Lucide SVGs
 * ({@code images/blocks/icons.css}), named by {@code block-icons.txt}, the
 * single list the CSS, the editor's picker and this class share. Author
 * input never becomes SVG or a free class name: a name outside the list
 * renders no icon at all.
 */
final class BlockIcons {

    private static final String RESOURCE = "block-icons.txt";

    private static final List<String> NAMES = load();

    private static final Set<String> KNOWN = Set.copyOf(NAMES);

    private BlockIcons() {
    }

    /** Whether {@code name} (trimmed, case-insensitive) is in the list. */
    static boolean known(String name) {
        return name != null && KNOWN.contains(name.strip().toLowerCase(Locale.ROOT));
    }

    /**
     * {@code <span class="pb-icon pb-icon-name"></span>} for a listed name,
     * else {@code ""}. No {@code aria-hidden}: the sanitizer does not allow
     * it, and an empty span has nothing for a screen reader to announce.
     */
    static String span(String name) {
        if (!known(name)) {
            return "";
        }
        return BlockMarkup.tag("span", "pb-icon pb-icon-" + name.strip().toLowerCase(Locale.ROOT), "");
    }

    /** The icon names, in list order. */
    static List<String> names() {
        return NAMES;
    }

    private static List<String> load() {
        InputStream in = Objects.requireNonNull(BlockIcons.class.getResourceAsStream(RESOURCE),
                RESOURCE + " is missing from the classpath");
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            return reader.lines().map(String::strip).filter(line -> !line.isEmpty()).toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
