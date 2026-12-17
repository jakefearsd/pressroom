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

package com.wikantik.pressroom.business.related;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Which language a post is compared in (spec 2026-12-17, "Choosing posts", rule 1).
 * Written after {@code language()}, whose main cases {@code RelatedPostsManagerTest}
 * pinned first (and saw fail); this adds the edges, and passed on its first run.
 */
class RelatedPostLanguageTest {

    @Test
    void theLanguagePartOfThePostsLocaleLowerCase() {
        assertEquals("en", JPARelatedPostsManagerImpl.language("en_US", "de_DE"));
        assertEquals("en", JPARelatedPostsManagerImpl.language("EN_gb", null));
        assertEquals("pt", JPARelatedPostsManagerImpl.language(" pt-BR ", null), "a language tag too");
        assertEquals("fr", JPARelatedPostsManagerImpl.language("fr", null));
    }

    @Test
    void aPostWithNoLocaleTakesItsBlogs() {
        assertEquals("de", JPARelatedPostsManagerImpl.language(null, "de_DE"));
        assertEquals("de", JPARelatedPostsManagerImpl.language("  ", "de_DE"));
    }

    @Test
    void noLocaleAnywhereIsNoLanguage() {
        assertEquals("", JPARelatedPostsManagerImpl.language(null, null));
        assertEquals("", JPARelatedPostsManagerImpl.language("", " "));
        assertEquals("", JPARelatedPostsManagerImpl.language("_US", null), "a country alone names no language");
    }
}
