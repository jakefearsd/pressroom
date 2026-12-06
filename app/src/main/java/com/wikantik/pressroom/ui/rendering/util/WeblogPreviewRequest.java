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

import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.business.WeblogEntryManager;
import com.wikantik.pressroom.pojos.Theme;
import com.wikantik.pressroom.pojos.WeblogEntry;


/**
 * Represents a request for a weblog preview.
 */
public class WeblogPreviewRequest extends WeblogPageRequest {
    
    private static final Logger log = LoggerFactory.getLogger(WeblogPreviewRequest.class);
    
    private static final String PREVIEW_SERVLET = "/pressroom-ui/authoring/preview";

    /** The longest page id the store holds ({@code pressroom_weblogpage.id}, varchar(48)). */
    static final int MAX_PAGE_ID = 48;

    /** The longest entry anchor the store holds ({@code weblogentry.anchor}, varchar(255)). */
    static final int MAX_ANCHOR = 255;
    
    // lightweight attributes
    private String themeName;
    private String previewEntry;
    private final String previewPage;
    private String type = "standard";
    
    // heavyweight attributes
    private Theme theme;
    private WeblogEntry weblogEntry;
    
    public WeblogPreviewRequest(Weblogger weblogger, HttpServletRequest request)
            throws InvalidRequestException {

        // let parent go first
        super(weblogger, request);
        
        // we may have a specific theme to preview
        if(request.getParameter("theme") != null) {
            this.themeName = request.getParameter("theme");
        }

        //we may need to know the type of page we are going to preview
         if(request.getParameter("type") != null) {
             this.setType(request.getParameter("type"));
         }
        
        // we may also have a specific entry to preview
        if(request.getParameter("previewEntry") != null) {
            this.previewEntry = storable(decodeOrReject(request.getParameter("previewEntry"), request),
                    MAX_ANCHOR, "previewEntry");
        }

        // or a saved page, by id: an opaque key, looked up only through
        // WeblogOwnership by the servlet, so it is kept exactly as sent
        this.previewPage = storable(request.getParameter("previewPage"), MAX_PAGE_ID, "previewPage");

        log.debug("theme = {}", this.themeName);
    }
    
    
    /**
     * The value as sent, or a refusal of the request (the 404 an unknown one gets) when no stored row can
     * have it: longer than its column, or holding a control character. The store is never asked about
     * those: a NUL in a query parameter is a database error, which would be a 500.
     */
    private static String storable(String value, int maxLength, String parameter) throws InvalidRequestException {
        if (value == null) {
            return null;
        }
        if (value.length() > maxLength || value.chars().anyMatch(Character::isISOControl)) {
            throw new InvalidRequestException("malformed " + parameter + " in a preview request");
        }
        return value;
    }

    @Override
    boolean isValidDestination(String servlet) {
        return servlet != null && PREVIEW_SERVLET.equals(servlet);
    }
    
    
    /**
     * The {@code ?theme=} value naming the theme to preview, unchecked; null to preview the weblog's own theme.
     */
    public String getThemeName() {
        return themeName;
    }

    public void setThemeName(String theme) {
        this.themeName = theme;
    }
    
    // override so that previews never show login status
    @Override
    public String getAuthenticUser() {
        return null;
    }
    
    // override so that previews never show login status
    @Override
    public boolean isLoggedIn() {
        return false;
    }

    /**
     * The theme for {@link #getThemeName()}, looked up on first call; null when no theme was named or none matches.
     */
    public Theme getTheme() {
        
        // no theme named means nothing to look up -- and no facade needed
        if (theme == null && themeName != null) {
            theme = PreviewThemeLookup.byName(themeName, weblogger().getThemeManager());
        }

        return theme;
    }

    public void setTheme(Theme theme) {
        this.theme = theme;
    }

    /**
     * The decoded {@code ?previewEntry=} anchor, already checked to fit the store; null when absent. Takes precedence over an entry anchor in the path.
     */
    public String getPreviewEntry() {
        return previewEntry;
    }

    public void setPreviewEntry(String previewEntry) {
        this.previewEntry = previewEntry;
    }

    /**
     * The id of the saved page this preview shows whole ({@code ?previewPage=<id>}), draft or
     * published, or null on every other preview. Present but blank is still a page preview, of a page
     * that does not exist. Unresolved: the servlet resolves it against the weblog in the path.
     */
    public String getPreviewPage() {
        return previewPage;
    }
    
    // if we have a preview entry we would prefer to return that
    /**
     * The entry to preview: {@link #getPreviewEntry()} if given, else the path's anchor; looked up on first call, null when neither is given or no entry has it.
     */
    @Override
    public WeblogEntry getWeblogEntry() {
        
        if(weblogEntry == null && 
                (previewEntry != null || super.getWeblogAnchor() != null)) {
            
            String anchor = previewEntry;
            if(previewEntry == null) {
                anchor = super.getWeblogAnchor();
            }
            
            try {
                WeblogEntryManager wmgr = weblogger().getWeblogEntryManager();
                weblogEntry = wmgr.getWeblogEntryByAnchor(getWeblog(), anchor);
            } catch (WebloggerException ex) {
                log.error("Error getting weblog entry {}", anchor, ex);
            }
        }
        
        return weblogEntry;
    }
    
    @Override
    public void setWeblogEntry(WeblogEntry weblogEntry) {
        this.weblogEntry = weblogEntry;
    }

    /**
     * The {@code ?type=} page type to preview; {@code standard} unless the request said otherwise.
     */
    public String getType() {
        return type;
    }

    public void setType(String type) {
        this.type = type;
    }
}
