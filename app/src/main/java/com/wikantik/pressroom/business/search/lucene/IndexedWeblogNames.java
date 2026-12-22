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

package com.wikantik.pressroom.business.search.lucene;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogCategory;

/**
 * The weblog and category names the index holds, remembered so that a rename
 * is noticed: they are part of every one of the weblog's documents, so a
 * rename means indexing the whole weblog again.
 */
final class IndexedWeblogNames {

    /** Each blog's searchable name and tagline as last noted, by handle. */
    private final ConcurrentMap<String, String> blogText = new ConcurrentHashMap<>();

    /** Each blog's category names as last noted, id to name, by handle. */
    private final ConcurrentMap<String, Map<String, String>> blogCategories = new ConcurrentHashMap<>();

    /**
     * Remembers the weblog's names as they are now.
     *
     * @return whether one of them differs from what was remembered; false for
     *         a weblog not seen before
     */
    boolean note(Weblog weblog) {
        String handle = weblog.getHandle();
        String textNow = searchableText(weblog);
        String textBefore = blogText.put(handle, textNow);
        Map<String, String> categoriesNow = categoryNames(weblog);
        Map<String, String> categoriesBefore = blogCategories.put(handle, categoriesNow);
        return textBefore != null && !textBefore.equals(textNow)
                || categoriesBefore != null && anyRenamed(categoriesBefore, categoriesNow);
    }

    private static Map<String, String> categoryNames(Weblog weblog) {
        Map<String, String> names = new HashMap<>();
        for (WeblogCategory category : weblog.getWeblogCategories()) {
            names.put(category.getId(), category.getName());
        }
        return names;
    }

    /** Whether a category present in both had its name changed; one added or removed changes no post. */
    private static boolean anyRenamed(Map<String, String> before, Map<String, String> now) {
        for (Map.Entry<String, String> category : now.entrySet()) {
            if (before.containsKey(category.getKey())
                    && !Objects.equals(before.get(category.getKey()), category.getValue())) {
                return true;
            }
        }
        return false;
    }

    private static String searchableText(Weblog weblog) {
        String tagline = weblog.getTagline();
        return weblog.getName() + "\n" + (tagline == null ? "" : tagline);
    }
}
