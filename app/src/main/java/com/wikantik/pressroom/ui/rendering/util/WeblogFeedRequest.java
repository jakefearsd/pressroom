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

package com.wikantik.pressroom.ui.rendering.util;

import java.util.List;

import jakarta.servlet.http.HttpServletRequest;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.config.WebloggerConfig;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.business.WeblogEntryManager;
import com.wikantik.pressroom.pojos.WeblogCategory;
import com.wikantik.pressroom.util.Utilities;


/**
 * A parsed request to the feed servlet, {@code /pressroom-ui/rendering/feed/*}:
 * the path is exactly {@code /<type>/<format>}, and the query string narrows
 * it by category or tags (never both), excerpts, page and search term.
 *
 * <p>Type and format must be alphanumeric because the servlet concatenates
 * them into a template name; anything else is an
 * {@link InvalidRequestException}. Does not admit the site space's handle, so
 * the site space has no feed. Built by {@code FeedServlet}.
 */
public class WeblogFeedRequest extends WeblogRequest {
    
    private static final Logger log = LoggerFactory.getLogger(WeblogFeedRequest.class);
    
    private static final String FEED_SERVLET = "/pressroom-ui/rendering/feed";
    
    // lightweight attributes
    private String type;
    private String format;
    private String weblogCategoryName;
    private List<String> tags;
    private int    page;
    private boolean excerpts;
    private String term;
    
    // heavyweight attributes
    private WeblogCategory weblogCategory;

    public WeblogFeedRequest() {}


    /** A request object that can look things up but parsed nothing. */
    public WeblogFeedRequest(Weblogger weblogger) {
        super(weblogger);
    }


    /**
     * Construct the WeblogFeedRequest by parsing the incoming url
     */
    public WeblogFeedRequest(Weblogger weblogger, HttpServletRequest request)
            throws InvalidRequestException {

        // let our parent take care of their business first
        // parent determines weblog handle and locale if specified
        super(weblogger, request);
        
        String servlet = request.getServletPath();
        
        // we only want the path info left over from after our parents parsing
        String pathInfo = this.getPathInfo();
        
        // parse the request object and figure out what we've got
        log.debug("parsing path {}", pathInfo);
        
        // was this request bound for the feed servlet?
        if (!isValidDestination(servlet)) {
            throw new InvalidRequestException("not a weblog feed request, "+
                    request.getRequestURL());
        }

        parsePathInfo(pathInfo, request);
        parseQueryParameters(request);

        if (this.tags != null && !this.tags.isEmpty() && this.weblogCategoryName != null) {
            throw new InvalidRequestException("please specify either category or tags but not both, " + request.getRequestURL());
        }

        log.debug("type = {}", this.type);
        log.debug("format = {}", this.format);
        log.debug("weblogCategory = {}", this.weblogCategoryName);
        log.debug("tags = {}", this.tags);
        log.debug("excerpts = {}", this.excerpts);
    }

    /**
     * Feeds are served only from the feed servlet. Named to match the same
     * check on {@link WeblogPageRequest}, which the preview request overrides.
     */
    boolean isValidDestination(String servlet) {
        return FEED_SERVLET.equals(servlet);
    }

    /**
     * Reads the view out of the path, which for a feed is always exactly
     * {@code /<type>/<format>} -- there is no optional trailing data the way a
     * page url has.
     *
     * <p>Both segments must be alphanumeric. They are concatenated into a
     * Velocity template name downstream ("weblog-" + type + "-" + format +
     * ".vm"), so anything else is refused here rather than allowed to reach a
     * template lookup built from request text.
     */
    private void parsePathInfo(String pathInfo, HttpServletRequest request)
            throws InvalidRequestException {

        String[] pathElements = pathInfo == null || pathInfo.trim().length() <= 1
                ? new String[0]
                : pathInfo.split("/");

        if (pathElements.length != 2
                || !StringUtils.isAlphanumeric(pathElements[0])
                || !StringUtils.isAlphanumeric(pathElements[1])) {
            throw new InvalidRequestException("invalid feed path info, "+
                    request.getRequestURL());
        }

        this.type = pathElements[0];
        this.format = pathElements[1];
    }

    /**
     * Reads the query string: which category or tags to narrow to, whether to
     * send excerpts, which page, and a search term.
     */
    private void parseQueryParameters(HttpServletRequest request)
            throws InvalidRequestException {

        if (request.getParameter("cat") != null) {
            // replacing plus sign below with its encoded equivalent (http://stackoverflow.com/a/6926987)
            this.weblogCategoryName =
                    decodeOrReject(request.getParameter("cat").replace("+", "%2B"), request);
        }

        if (request.getParameter("tags") != null) {
            this.tags = Utilities.splitStringAsTags(request.getParameter("tags"));
            int maxSize = WebloggerConfig.getIntProperty("tags.queries.maxIntersectionSize", 3);
            if (this.tags.size() > maxSize) {
                throw new InvalidRequestException("max number of tags allowed is " + maxSize + ", "
                        + request.getRequestURL());
            }
        }

        if (request.getParameter("excerpts") != null) {
            this.excerpts = Boolean.parseBoolean(request.getParameter("excerpts"));
        }

        if (request.getParameter("page") != null) {
            try {
                this.page = Integer.parseInt(request.getParameter("page"));
            } catch (NumberFormatException ignored) {
                // A malformed "page" parameter is routine, not a request
                // error -- crawlers and hand-edited feed URLs send these
                // constantly; parsing simply keeps the default page.
            }
        }

        if (request.getParameter("q") != null && !request.getParameter("q").isBlank()) {
            this.term = decodeOrReject(request.getParameter("q"), request);
        }
    }

    /**
     * The feed's type segment (such as {@code entries}), alphanumeric; set on every parsed request.
     */
    public String getType() {
        return type;
    }

    public void setType(String type) {
        this.type = type;
    }

    /**
     * The feed's format segment (such as {@code atom}), alphanumeric; set on every parsed request.
     */
    public String getFormat() {
        return format;
    }

    public void setFormat(String format) {
        this.format = format;
    }

    /**
     * The decoded {@code ?cat=} value; null when the feed is not narrowed to a category.
     */
    public String getWeblogCategoryName() {
        return weblogCategoryName;
    }

    public void setWeblogCategoryName(String weblogCategory) {
        this.weblogCategoryName = weblogCategory;
    }
    
    /**
     * The {@code ?tags=} list, never combined with a category, at most {@code tags.queries.maxIntersectionSize}; null when absent.
     */
    public List<String> getTags() {
      return tags;
    }

    public void setTags(List<String> tags) {
      this.tags = tags;
    }

    /**
     * Whether {@code ?excerpts=true} asked for excerpts instead of full text.
     */
    public boolean isExcerpts() {
        return excerpts;
    }

    public void setExcerpts(boolean excerpts) {
        this.excerpts = excerpts;
    }

    /**
     * The category for {@link #getWeblogCategoryName()}, looked up on first call; null when none was named, none matches, or the lookup fails (logged).
     */
    public WeblogCategory getWeblogCategory() {
        
        if(weblogCategory == null && weblogCategoryName != null) {
            try {
                WeblogEntryManager wmgr = weblogger().getWeblogEntryManager();
                weblogCategory = wmgr.getWeblogCategoryByName(getWeblog(), weblogCategoryName);
            } catch (WebloggerException ex) {
                log.error("Error getting weblog category {}", weblogCategoryName, ex);
            }
        }
        
        return weblogCategory;
    }

    public void setWeblogCategory(WeblogCategory weblogCategory) {
        this.weblogCategory = weblogCategory;
    }


    /**
     * The {@code ?page=} value; 0 when absent or malformed.
     */
    public int getPage() {
        return page;
    }


    public void setPage(int page) {
        this.page = page;
    }

    /**
     * The {@code ?q=} search term, decoded; null when absent or blank.
     */
    public String getTerm() {
        return term;
    }


    public void setTerm(String query) {
        this.term = query;
    }
}
