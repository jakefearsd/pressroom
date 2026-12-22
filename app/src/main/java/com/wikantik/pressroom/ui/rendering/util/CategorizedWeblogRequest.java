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

import jakarta.servlet.http.HttpServletRequest;
import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.pojos.WeblogCategory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A weblog request that can be narrowed to one category by name, the name
 * coming from the path ({@code /category/<name>}) or from {@code ?cat=}
 * ({@link RequestParams#category}). The category row is looked up on first use
 * and never at parse time, so parsing stays free of database access.
 */
public abstract class CategorizedWeblogRequest extends WeblogRequest {

    private static final Logger log = LoggerFactory.getLogger(CategorizedWeblogRequest.class);

    private String weblogCategoryName;
    private WeblogCategory weblogCategory;

    protected CategorizedWeblogRequest() {
    }

    /** A request object that can look things up but parsed nothing. */
    protected CategorizedWeblogRequest(Weblogger weblogger) {
        super(weblogger);
    }

    /** Parses the handle and locale; the subclass then parses what follows. */
    protected CategorizedWeblogRequest(Weblogger weblogger, HttpServletRequest request,
            boolean admitSiteSpace) throws InvalidRequestException {
        super(weblogger, request, admitSiteSpace);
    }

    /**
     * The decoded category name; null when the request is not narrowed to a category. Use
     * {@link #getWeblogCategory()} for the category itself.
     */
    public String getWeblogCategoryName() {
        return weblogCategoryName;
    }

    public void setWeblogCategoryName(String weblogCategoryName) {
        this.weblogCategoryName = weblogCategoryName;
    }

    /**
     * The category for {@link #getWeblogCategoryName()}, looked up on first call; null when none was named, none matches, or the lookup fails (logged).
     */
    public WeblogCategory getWeblogCategory() {
        if (weblogCategory == null && weblogCategoryName != null) {
            try {
                weblogCategory = weblogger().getWeblogEntryManager()
                        .getWeblogCategoryByName(getWeblog(), weblogCategoryName);
            } catch (WebloggerException ex) {
                log.error("Error getting weblog category {}", weblogCategoryName, ex);
            }
        }
        return weblogCategory;
    }

    public void setWeblogCategory(WeblogCategory weblogCategory) {
        this.weblogCategory = weblogCategory;
    }
}
