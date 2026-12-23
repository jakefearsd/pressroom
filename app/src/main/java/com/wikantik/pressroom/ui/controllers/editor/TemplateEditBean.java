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

package com.wikantik.pressroom.ui.controllers.editor;

import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.pojos.CustomTemplateRendition;
import com.wikantik.pressroom.pojos.TemplateRendition.RenditionType;
import com.wikantik.pressroom.pojos.WeblogTemplate;

/**
 * What an edit of one template may change. A template's action (WEBLOG, STYLESHEET, CUSTOM) is not here:
 * it is fixed once the template exists.
 */
public class TemplateEditBean {

    private String name;
    private String description;
    private String link;
    private String contents;
    private boolean navbar;
    private boolean hidden;
    /** Null or empty: the rendering engine chooses. */
    private String contentType;

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public String getLink() {
        return link;
    }

    public void setLink(String link) {
        this.link = link;
    }

    public String getContents() {
        return contents;
    }

    public void setContents(String contents) {
        this.contents = contents;
    }

    public boolean isNavbar() {
        return navbar;
    }

    public void setNavbar(boolean navbar) {
        this.navbar = navbar;
    }

    public boolean isHidden() {
        return hidden;
    }

    public void setHidden(boolean hidden) {
        this.hidden = hidden;
    }

    public String getContentType() {
        return contentType;
    }

    public void setContentType(String contentType) {
        this.contentType = contentType;
    }

    /**
     * Copies the edit onto the template and its STANDARD rendition. Persists nothing:
     * {@code CustomTemplates.save} stores both, the rendition through
     * {@code dataHolder.getTemplateRendition(RenditionType.STANDARD)}, which the rendition's
     * constructor registers itself for.
     */
    public void copyTo(WeblogTemplate dataHolder) throws WebloggerException {
        CustomTemplateRendition rendition = dataHolder.getTemplateRendition(RenditionType.STANDARD);
        if (rendition == null) {
            rendition = new CustomTemplateRendition(dataHolder, RenditionType.STANDARD);
        }
        // The column is NOT NULL.
        rendition.setTemplate(contents == null ? "" : contents);
        dataHolder.setOutputContentType(contentType == null || contentType.isEmpty() ? null : contentType);

        // The rest can be changed only on a CUSTOM template.
        if (dataHolder.isCustom()) {
            dataHolder.setName(name);
            dataHolder.setDescription(description);
            dataHolder.setLink(link);
            dataHolder.setNavbar(navbar);
            dataHolder.setHidden(hidden);
        }
    }

    public void copyFrom(WeblogTemplate dataHolder) throws WebloggerException {
        this.name = dataHolder.getName();
        this.description = dataHolder.getDescription();
        this.link = dataHolder.getLink();
        CustomTemplateRendition rendition = dataHolder.getTemplateRendition(RenditionType.STANDARD);
        this.contents = rendition == null ? "" : rendition.getTemplate();
        this.navbar = dataHolder.isNavbar();
        this.hidden = dataHolder.isHidden();
        this.contentType = dataHolder.getOutputContentType();
    }
}
