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

package com.wikantik.pressroom.business.themes;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.Strings;
import org.jdom2.JDOMException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import com.wikantik.pressroom.pojos.TemplateRendition.RenditionType;
import com.wikantik.pressroom.pojos.ThemeResource;
import com.wikantik.pressroom.pojos.ThemeTemplate;
import com.wikantik.pressroom.pojos.ThemeTemplate.ComponentType;

/**
 * A {@link SharedTheme} read from one theme directory ({@code theme.xml}, its
 * template files and static resources) and held fully in memory once built.
 *
 * <p>Loading fails differently on purpose: a descriptor that is missing or
 * will not parse, or a missing template file, throws
 * {@link ThemeInitializationException} (nothing could render); a missing
 * preview image, stylesheet or static resource is logged and skipped. Its
 * resources are listed sorted by path.
 *
 * <p>Built by {@code ThemeManagerImpl} for each directory under the themes
 * directory, never from request data; the one reload path is gated by
 * {@code themes.reload.mode}.
 */
@SuppressFBWarnings(
        value = "PATH_TRAVERSAL_IN",
        justification = "Every path in this class is the theme's directory under themes.dir (operator "
                + "configuration) joined with a file name that theme's own theme.xml declares. Themes ship "
                + "in the image or the operator's themes directory; no request, author or upload supplies "
                + "a theme or its descriptor. The one path built from weblog data, "
                + "ThemeManagerImpl.reLoadThemeFromDisk(weblog.getEditorTheme()), runs only with "
                + "themes.reload.mode=true (default false), and editorTheme is only ever a theme id "
                + "ThemeManager.getTheme or WeblogCreationRules accepted, or custom. Class-level because "
                + "all six loaders share this one reason.")
public class SharedThemeFromDir extends SharedTheme {

    private static final long serialVersionUID = 1L;

    private static final Logger log = LoggerFactory.getLogger(SharedThemeFromDir.class);

    // the filesystem directory where we should read this theme from
    private final String themeDir;

    // the theme preview image
    private transient ThemeResource previewImage;

    // the theme stylesheet
    private transient ThemeTemplate stylesheet;

    // we keep templates in a Map for faster lookups by name
    private final transient Map<String, ThemeTemplate> templatesByName = new HashMap<>();

    // we keep templates in a Map for faster lookups by link
    private final transient Map<String, ThemeTemplate> templatesByLink = new HashMap<>();

    // we keep templates in a Map for faster lookups by action
    private final transient Map<ComponentType, ThemeTemplate> templatesByAction = new EnumMap<>(ComponentType.class);

    // we keep resources in a Map for faster lookups by path
    // the Map contains ... (resource path, ThemeResource)
    private final transient Map<String, ThemeResource> resources = new HashMap<>();

    public SharedThemeFromDir(String themeDirPath)
            throws ThemeInitializationException {

        this.themeDir = themeDirPath;

        // load the theme elements and cache 'em
        loadThemeFromDisk();
    }

    /**
     * Get a resource representing the preview image for this theme.
     */
    @Override
    public ThemeResource getPreviewImage() {
        return this.previewImage;
    }

    /**
     * Get the collection of all templates associated with this Theme.
     */
    @Override
    public List<ThemeTemplate> getTemplates() {
        return new ArrayList<>(this.templatesByName.values());
    }

    /**
     * Lookup the stylesheet. Returns null if no stylesheet defined.
     */
    @Override
    public ThemeTemplate getStylesheet() {
        return this.stylesheet;
    }

    /**
     * Looup the default template, action = weblog. Returns null if the template
     * cannot be found.
     */
    @Override
    public ThemeTemplate getDefaultTemplate() {
        return this.templatesByAction.get(ComponentType.WEBLOG);
    }

    /**
     * Lookup the specified template by name. Returns null if the template
     * cannot be found.
     */
    @Override
    public ThemeTemplate getTemplateByName(String name) {
        return this.templatesByName.get(name);
    }

    /**
     * Lookup the specified template by link. Returns null if the template
     * cannot be found.
     */
    @Override
    public ThemeTemplate getTemplateByLink(String link) {
        return this.templatesByLink.get(link);
    }

    /**
     * Lookup the specified template by action. Returns null if the template
     * cannot be found.
     */
    @Override
    public ThemeTemplate getTemplateByAction(ComponentType action) {
        return this.templatesByAction.get(action);
    }

    /**
     * Get the collection of all resources associated with this Theme.
     * 
     * It is assured that the resources are returned sorted by pathname.
     */
    @Override
    public List<ThemeResource> getResources() {

        List<ThemeResource> myResources = new ArrayList<>(this.resources.values());
        // make sure resources are sorted.
        Collections.sort(myResources);

        return myResources;
    }

    /**
     * Lookup the specified resource by path. Returns null if the resource
     * cannot be found.
     */
    @Override
    public ThemeResource getResource(String path) {
        return this.resources.get(path);
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder();
        sb.append(name)
                .append('\n');

        for (ThemeTemplate template : templatesByName.values()) {
            sb.append(template)
                    .append('\n');
        }

        return sb.toString();
    }

    /**
     * Loads every element of this theme from disk and caches them.
     *
     * <p>The five phases below fail differently on purpose, and that is the
     * thing to know before editing any of them: a missing descriptor or a
     * missing TEMPLATE file is fatal, because neither leaves anything that can
     * render; a missing preview image, stylesheet or static resource is logged
     * and skipped, because a theme that renders unstyled or unillustrated is
     * still a theme. This used to be one method at cyclomatic complexity 26,
     * with those five outcomes interleaved.
     */
    private void loadThemeFromDisk() throws ThemeInitializationException {

        ThemeMetadata themeMetadata = parseDescriptor();

        log.debug("Loading Theme {}", themeMetadata.getName());

        applyIdentity(themeMetadata);
        loadPreviewImage(themeMetadata);

        // available types with Pressroom
        List<RenditionType> availableTypesList = new ArrayList<>();
        availableTypesList.add(RenditionType.STANDARD);

        loadStylesheet(themeMetadata, availableTypesList);
        loadResources(themeMetadata);
        loadTemplates(themeMetadata, availableTypesList);
    }

    /** The theme.xml itself. Fatal if it is missing or will not parse. */
    private ThemeMetadata parseDescriptor() throws ThemeInitializationException {


    log.debug("Parsing theme descriptor for {}", this.themeDir);

    ThemeMetadata themeMetadata;
    try (InputStream is = Files.newInputStream(Path.of(this.themeDir, "theme.xml"))) {
        // lookup theme descriptor and parse it
        ThemeMetadataParser parser = new ThemeMetadataParser();
        themeMetadata = parser.unmarshall(is);
    } catch (IOException | JDOMException | ThemeParsingException | RuntimeException ex) {
        // RuntimeException too: an unknown template action or rendition name
        // fails inside the parser's valueOf as an IllegalArgumentException,
        // and is the same unusable theme.
        throw new ThemeInitializationException(
                "Unable to parse theme.xml for theme " + this.themeDir, ex);
    }

    log.debug("Loading Theme {}", themeMetadata.getName());
        return themeMetadata;
    }

    /** Name, description, author -- what the theme picker shows. */
    private void applyIdentity(ThemeMetadata themeMetadata) {
    // use parsed theme descriptor to load Theme data
    setId(themeMetadata.getId());
    setName(themeMetadata.getName());
    if (StringUtils.isNotEmpty(themeMetadata.getDescription())) {
        setDescription(themeMetadata.getDescription());
    } else {
        setDescription(" ");
    }
    setAuthor(themeMetadata.getAuthor());
    setLastModified(null);
    setEnabled(true);
    }

    /** Optional: a theme with no preview picture is still usable. */
    private void loadPreviewImage(ThemeMetadata themeMetadata) {
    // load resource representing preview image
    File previewFile = new File(this.themeDir + File.separator + themeMetadata.getPreviewImage());
    if (!previewFile.exists() || !previewFile.canRead()) {
        log.warn("Couldn't read theme [{}] preview image file [{}]",
                this.getName(), themeMetadata.getPreviewImage());
    } else {
        this.previewImage = new SharedThemeResourceFromDir(
                themeMetadata.getPreviewImage(), previewFile);
    }
    }

    /**
     * Optional: an unreadable stylesheet is logged and dropped, leaving a theme
     * that renders unstyled rather than one that does not render.
     */
    private void loadStylesheet(ThemeMetadata themeMetadata,
                                List<RenditionType> availableTypesList)
            throws ThemeInitializationException {
        ThemeMetadataTemplate stylesheetTmpl = themeMetadata.getStylesheet();
        if (stylesheetTmpl == null) {
            return;
        }
        // getting the template codes for available types
        ThemeMetadataTemplateRendition standardTemplateCode = stylesheetTmpl
                .getTemplateRenditionTable().get(RenditionType.STANDARD);

        // standardTemplateCode required
        if (standardTemplateCode == null) {
            throw new ThemeInitializationException(
                    "Error in getting template codes for template");
        }

        // construct File object from path
        // we are getting the file path from standard as the default and
        // load it to initially.
        File templateFile = new File(this.themeDir + File.separator
                + standardTemplateCode.getContentsFile());

        // read stylesheet contents
        String contents = loadTemplateFile(templateFile);
        if (contents == null) {
            // if we don't have any contents then skip this one
            log.error("Couldn't load stylesheet theme [{}] template file [{}]",
                    this.getName(), templateFile);
            return;
        }

        // construct ThemeTemplate representing this file
        // here we set content and template language from standard
        // template code assuming it is the default
        SharedThemeTemplate themeTemplate = new SharedThemeTemplate(
                themeMetadata.getId() + ":"
                        + stylesheetTmpl.getName(),
                stylesheetTmpl.getAction(), stylesheetTmpl.getName(),
                stylesheetTmpl.getDescription(), contents,
                stylesheetTmpl.getLink(), new Date(
                        templateFile.lastModified()), false, false);

        for (RenditionType type : availableTypesList) {
            SharedThemeTemplateRendition rendition = createRendition(
                    stylesheetTmpl.getTemplateRendition(type));

            themeTemplate.addTemplateRendition(rendition);
            trackLastModified(rendition.getLastModified());
        }
        // store it
        this.stylesheet = themeTemplate;

        // Update last modified
        themeTemplate.setLastModified(getLastModified());

        addTemplate(themeTemplate);
    }

    /** Moves the theme's last-modified date forward to {@code candidate}, never back. */
    private void trackLastModified(Date candidate) {
        if (getLastModified() == null || candidate.after(getLastModified())) {
            setLastModified(candidate);
        }
    }

    /**
     * Optional, per file: one declared resource that is not on disk is skipped
     * without costing the theme its other resources.
     */
    private void loadResources(ThemeMetadata themeMetadata) {
    // go through static resources and add them to the theme
    for (String resourcePath : themeMetadata.getResources()) {
        // construct ThemeResource object from resource
        File resourceFile = new File(this.themeDir + File.separator
                + resourcePath);

        // Continue reading theme even if problem encountered with one file
        if (!resourceFile.exists() || !resourceFile.canRead()) {
            log.warn("Couldn't read  theme [{}] resource file [{}]",
                    this.getName(), resourcePath);
            continue;
        }

        // add it to the theme
        setResource(resourcePath, new SharedThemeResourceFromDir(
                resourcePath, resourceFile));

        // Set Last Modified
        Date lstModified = new Date(resourceFile.lastModified());
        if (getLastModified() == null
                || lstModified.after(getLastModified())) {
            setLastModified(lstModified);
        }

    }
    }

    /** Required: a template that will not load fails the whole theme. */
    private void loadTemplates(ThemeMetadata themeMetadata,
                               List<RenditionType> availableTypesList)
            throws ThemeInitializationException {
    // go through templates and read in contents to a ThemeTemplate
    SharedThemeTemplate themeTemplate;
    for (ThemeMetadataTemplate templateMetadata : themeMetadata.getTemplates()) {

        // getting the template codes for available types
        ThemeMetadataTemplateRendition standardTemplateCode = templateMetadata
                .getTemplateRenditionTable().get(RenditionType.STANDARD);

        // If no template code present for standard type
        if (standardTemplateCode == null) {
            throw new ThemeInitializationException(
                    "Error in getting template codes for template");
        }

        // construct File object from path
        File templateFile = new File(this.themeDir + File.separator
                + standardTemplateCode.getContentsFile());

        String contents = loadTemplateFile(templateFile);
        if (contents == null) {
            // if we don't have any contents then skip this one
            throw new ThemeInitializationException("Couldn't load theme ["
                    + this.getName() + "] template file [" + templateFile
                    + "]");
        }

        // construct ThemeTemplate representing this file
        themeTemplate = new SharedThemeTemplate(
                themeMetadata.getId() + ":" + templateMetadata.getName(),
                templateMetadata.getAction(), templateMetadata.getName(),
                templateMetadata.getDescription(), contents,
                templateMetadata.getLink(), new Date(
                        templateFile.lastModified()),
                templateMetadata.isHidden(), templateMetadata.isNavbar());

        for (RenditionType type : availableTypesList) {
            SharedThemeTemplateRendition templateCode = createRendition(
                    templateMetadata.getTemplateRendition(type));

            themeTemplate.addTemplateRendition(templateCode);

            // Set Last Modified
            Date lstModified = templateCode.getLastModified();
            if (getLastModified() == null
                    || lstModified.after(getLastModified())) {
                setLastModified(lstModified);
            }
        }

        themeTemplate.setLastModified(getLastModified());

        // add it to the theme
        addTemplate(themeTemplate);

    }
    }

    /**
     * Load a single template file as a string, returns null if can't read file.
     */
    private String loadTemplateFile(File templateFile) {
        // Continue reading theme even if problem encountered with one file
        if (!templateFile.exists() && !templateFile.canRead()) {
            return null;
        }

        try {
            // Decoded leniently: a byte that is not UTF-8 becomes U+FFFD rather
            // than failing the whole theme (Files.readString would throw).
            return new String(Files.readAllBytes(templateFile.toPath()), StandardCharsets.UTF_8);
        } catch (IOException noprob) {
            log.error("Exception reading theme [{}] template file [{}]",
                    this.getName(), templateFile);
            log.debug("Exception reading theme [{}] template file [{}]",
                    this.getName(), templateFile, noprob);
            return null;
        }
    }

    /**
     * Set the value for a given template name.
     */
    private void addTemplate(ThemeTemplate template) {
        this.templatesByName.put(template.getName(), template);
        this.templatesByLink.put(template.getLink(), template);
        if (template.getAction() != ComponentType.CUSTOM) {
            this.templatesByAction.put(template.getAction(), template);
        }
    }

    /**
     * Set the value for a given resource path.
     */
    private void setResource(String path, SharedThemeResourceFromDir resource) {
        // normalize to use web-style separators
        String normalizedPath = Strings.CS.replace(path, "\\", "/");
        this.resources.put(normalizedPath, resource);
    }

    private SharedThemeTemplateRendition createRendition(
            ThemeMetadataTemplateRendition templateCodeMetadata) {
        SharedThemeTemplateRendition templateRendition = new SharedThemeTemplateRendition();

        // construct File object from path
        File templateFile = new File(this.themeDir + File.separator
                + templateCodeMetadata.getContentsFile());

        // read stylesheet contents
        String contents = loadTemplateFile(templateFile);
        if (contents == null) {
            // if we don't have any contents then load no string
            contents = "";
            log.error("Couldn't load stylesheet theme [{}] template file [{}]",
                    this.getName(), templateFile);
        }
        templateRendition.setTemplate(contents);
        templateRendition.setTemplateLanguage(templateCodeMetadata.getTemplateLang());
        templateRendition.setType(templateCodeMetadata.getType());
        templateRendition.setLastModified(new Date(templateFile.lastModified()));

        return templateRendition;
    }

}
