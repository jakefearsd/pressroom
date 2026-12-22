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

package com.wikantik.pressroom.ui.rendering.util;

import java.util.List;
import java.util.OptionalInt;
import jakarta.servlet.http.HttpServletRequest;
import com.wikantik.pressroom.config.WebloggerConfig;

/**
 * Query parameters that the page, feed and search requests all read, parsed
 * one way so they cannot drift apart.
 */
final class RequestParams {

    private RequestParams() {
    }

    /**
     * The {@code ?cat=} value as a category name, or null when the parameter is absent.
     *
     * <p>The container has already decoded the parameter once, so a name with a literal
     * {@code +} arrives with it. The value still goes through {@code decodeOrReject}, which
     * refuses control characters and malformed escapes, so each {@code +} is escaped first or
     * the decoder would turn it into a space and select a category that does not exist. A name
     * with a {@code %} is refused, as it always was.
     */
    static String category(HttpServletRequest request) throws InvalidRequestException {
        String cat = request.getParameter("cat");
        return cat == null ? null : WeblogRequest.decodeOrReject(cat.replace("+", "%2B"), request);
    }

    /**
     * Refuses a tag list longer than {@code tags.queries.maxIntersectionSize}. The ceiling is a
     * cost guard: each further tag adds a join to the entry intersection query, so it applies to
     * every way a tag list can enter a request.
     */
    static List<String> requireWithinTagCeiling(List<String> tags, HttpServletRequest request)
            throws InvalidRequestException {
        int maxSize = WebloggerConfig.getIntProperty("tags.queries.maxIntersectionSize", 3);
        if (tags.size() > maxSize) {
            throw new InvalidRequestException("max number of tags allowed is "
                    + maxSize + ", " + request.getRequestURL());
        }
        return tags;
    }

    /**
     * The {@code ?page=} number; empty when it is absent or malformed. A malformed one is
     * routine, not a request error: crawlers and hand-edited URLs send them constantly, and
     * parsing simply keeps the default page.
     */
    static OptionalInt pageNumber(HttpServletRequest request) {
        String page = request.getParameter("page");
        if (page != null) {
            try {
                return OptionalInt.of(Integer.parseInt(page));
            } catch (NumberFormatException ignored) {
                // see above: a malformed number keeps the default
            }
        }
        return OptionalInt.empty();
    }
}
