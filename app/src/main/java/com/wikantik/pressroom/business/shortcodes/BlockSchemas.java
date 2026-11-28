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

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Map;
import java.util.Set;

import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** The block shortcodes' field schemas, loaded once from {@code block-schemas.json}. */
final class BlockSchemas {

    private static final String RESOURCE = "block-schemas.json";

    private static final Map<String, BlockSchema> SCHEMAS = load();

    private BlockSchemas() {
    }

    /** The schema of the named block, or null for a shortcode that has none. */
    static BlockSchema of(String name) {
        return name == null ? null : SCHEMAS.get(name);
    }

    /** The names of the blocks that have a schema. */
    static Set<String> names() {
        return SCHEMAS.keySet();
    }

    private static Map<String, BlockSchema> load() {
        try (InputStream in = BlockSchemas.class.getResourceAsStream(RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException(RESOURCE + " is missing from the classpath");
            }
            return Map.copyOf(JsonMapper.builder().build()
                    .readValue(in, new TypeReference<Map<String, BlockSchema>>() { }));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (JacksonException e) {
            throw new IllegalStateException(RESOURCE + " is malformed", e);
        }
    }
}
