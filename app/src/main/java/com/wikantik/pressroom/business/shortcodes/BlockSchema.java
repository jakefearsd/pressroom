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

import java.util.List;

/**
 * The fields of one block shortcode, as the editor's form needs them. The
 * single source is {@code block-schemas.json}; the admin mirrors it.
 *
 * @param fields attributes in serialisation order; a {@code body} field is
 *               the Markdown (or opaque) body between the tags
 * @param child  the repeated child tag of a container block, else null
 */
public record BlockSchema(List<Field> fields, Child child) {

    /**
     * One field. {@code kind} is text, choice, media, markdown, number, icon
     * or opaque (an opaque body is preserved verbatim, not shown in the form).
     * The nullable members apply to some kinds only.
     */
    public record Field(String name, String kind, boolean required, List<String> choices,
                        String defaultValue, Boolean imagesOnly, Integer min, Integer max) {
    }

    /** The repeated child tag of a container block and its fields. */
    public record Child(String name, List<Field> fields) {
    }
}
