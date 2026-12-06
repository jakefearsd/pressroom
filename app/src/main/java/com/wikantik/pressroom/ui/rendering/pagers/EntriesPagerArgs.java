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
package com.wikantik.pressroom.ui.rendering.pagers;

import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.ui.rendering.util.WeblogPageRequest;
import com.wikantik.pressroom.business.URLStrategy;
import java.util.List;

/**
 * Everything the weblog entries pagers are constructed from: the collaborators
 * and the slice of the page request that selects which entries are shown.
 * Replaces the ten-argument constructor the pagers shared; nulls mean what they
 * meant there (the pager normalises a null tag list to empty).
 */
public record EntriesPagerArgs(URLStrategy urlStrategy, Weblogger weblogger, Weblog weblog, String locale,
        String pageLink, String entryAnchor, String dateString, String catName, List<String> tags, int page) {

    /**
     * The arguments a page request implies for {@code weblog}, restricted to
     * the given category and tags (which the caller has already merged with any
     * template argument).
     */
    public static EntriesPagerArgs of(URLStrategy urlStrategy, Weblogger weblogger, Weblog weblog,
            WeblogPageRequest request, String catName, List<String> tags) {
        return new EntriesPagerArgs(urlStrategy, weblogger, weblog, request.getLocale(),
                request.getWeblogPageName(), request.getWeblogAnchor(), request.getWeblogDate(),
                catName, tags, request.getPageNum());
    }

    /** The same arguments naming a different entry anchor. */
    public EntriesPagerArgs withEntryAnchor(String anchor) {
        return new EntriesPagerArgs(urlStrategy, weblogger, weblog, locale, pageLink, anchor, dateString,
                catName, tags, page);
    }
}
