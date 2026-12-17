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

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * One post as a scorer sees it: the plain text search indexes, with the title
 * and the tag names kept apart so a scorer may weight them.
 * {@code published} breaks ties between equally good matches (the newer post wins).
 *
 * @param entryId   the entry's id
 * @param weblogId  the blog it belongs to
 * @param language  the lower-case ISO language code of the post's locale ({@code en} for
 *                  {@code en_GB}), as {@code Locale.getLanguage()} gives it; a null becomes
 *                  empty, and the code is lower-cased so every comparison agrees
 *
 * <p>Ids, title, tags and text must not be null: a null would put the word "null" in the
 * scored document.
 */
public record PostText(String entryId, String weblogId, String language, String title,
        List<String> tags, String text, Instant published, Instant updated) {

    public PostText {
        Objects.requireNonNull(entryId, "entryId");
        Objects.requireNonNull(weblogId, "weblogId");
        Objects.requireNonNull(title, "title");
        Objects.requireNonNull(text, "text");
        tags = List.copyOf(tags);
        language = language == null ? "" : language.toLowerCase(Locale.ROOT);
    }
}
