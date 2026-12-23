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

package com.wikantik.pressroom.business.jpa;

import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.ApiTokenManager;
import com.wikantik.pressroom.business.BusinessManager;
import com.wikantik.pressroom.business.CommentManager;
import com.wikantik.pressroom.business.EntryRenderer;
import com.wikantik.pressroom.business.EventManager;
import com.wikantik.pressroom.business.FileContentManager;
import com.wikantik.pressroom.business.FormSubmissionManager;
import com.wikantik.pressroom.business.InitializationException;
import com.wikantik.pressroom.business.MediaFileManager;
import com.wikantik.pressroom.business.PropertiesManager;
import com.wikantik.pressroom.business.URLStrategy;
import com.wikantik.pressroom.business.UserManager;
import com.wikantik.pressroom.business.UserTokenManager;
import com.wikantik.pressroom.business.VirtualHostRegistry;
import com.wikantik.pressroom.business.WeblogEntryManager;
import com.wikantik.pressroom.business.WeblogManager;
import com.wikantik.pressroom.business.WeblogMenuManager;
import com.wikantik.pressroom.business.WeblogPageManager;
import com.wikantik.pressroom.business.WeblogRedirectManager;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.business.analytics.AnalyticsManager;
import com.wikantik.pressroom.business.discovery.DiscoveryManager;
import com.wikantik.pressroom.business.plugins.PluginManager;
import com.wikantik.pressroom.business.newsletter.EntryMailer;
import com.wikantik.pressroom.business.related.RelatedPostsManager;
import com.wikantik.pressroom.business.runnable.ThreadManager;
import com.wikantik.pressroom.business.search.IndexManager;
import com.wikantik.pressroom.business.themes.ThemeManager;

/**
 * The business tier's facade: hands out the managers, starts and stops them
 * in order, and ends the current thread's unit of work
 * ({@link #flush()} to commit, {@link #release()} to let go).
 */
public class JPAWebloggerImpl implements Weblogger {
    
    private static final Logger log = LoggerFactory.getLogger(JPAWebloggerImpl.class);
    
    private static final String BUILD_PROPERTIES = "/pressroom-version.properties";

    private final JPAPersistenceStrategy strategy;

    private final IndexManager         indexManager;
    private final MediaFileManager     mediaFileManager;
    private final FileContentManager   fileContentManager;
    private final WeblogPageManager    weblogPageManager;
    private final WeblogRedirectManager weblogRedirectManager;
    private final WeblogMenuManager    weblogMenuManager;
    private final BusinessManager     businessManager;
    private final CommentManager      commentManager;
    private final EventManager         eventManager;
    private final FormSubmissionManager formSubmissionManager;
    private final UserTokenManager     userTokenManager;
    private final ApiTokenManager      apiTokenManager;
    private final PluginManager        pluginManager;
    private final PropertiesManager    propertiesManager;
    private final ThemeManager         themeManager;
    private final ThreadManager        threadManager;
    private final UserManager          userManager;
    private final WeblogManager        weblogManager;
    private final WeblogEntryManager   weblogEntryManager;

    private final URLStrategy          urlStrategy;
    private final VirtualHostRegistry  virtualHostRegistry;
    private final EntryRenderer        entryRenderer;
    private final DiscoveryManager     discoveryManager;
    private final RelatedPostsManager  relatedPostsManager;
    private final EntryMailer          entryMailer;
    private final AnalyticsManager     analyticsManager;
    
    // what build this is, from pressroom-version.properties
    private final String version;
    private final String revision;
    private final String buildTime;
    private final String buildUser;

    public JPAWebloggerImpl(
        JPAPersistenceStrategy strategy,
        IndexManager         indexManager,
        MediaFileManager     mediaFileManager,
        FileContentManager   fileContentManager,
        WeblogPageManager    weblogPageManager,
        WeblogRedirectManager weblogRedirectManager,
        WeblogMenuManager    weblogMenuManager,
        BusinessManager      businessManager,
        CommentManager       commentManager,
        EventManager         eventManager,
        FormSubmissionManager formSubmissionManager,
        UserTokenManager     userTokenManager,
        ApiTokenManager      apiTokenManager,
        PluginManager        pluginManager,
        PropertiesManager    propertiesManager,
        ThemeManager         themeManager,
        ThreadManager        threadManager,
        UserManager          userManager,
        WeblogManager        weblogManager,
        WeblogEntryManager   weblogEntryManager,
        URLStrategy          urlStrategy,
        VirtualHostRegistry  virtualHostRegistry,
        EntryRenderer        entryRenderer,
        DiscoveryManager     discoveryManager,
        RelatedPostsManager  relatedPostsManager,
        EntryMailer          entryMailer,
        AnalyticsManager     analyticsManager) {

        this.strategy            = strategy;
        this.indexManager        = indexManager;
        this.mediaFileManager    = mediaFileManager;
        this.fileContentManager  = fileContentManager;
        this.weblogPageManager   = weblogPageManager;
        this.weblogRedirectManager = weblogRedirectManager;
        this.weblogMenuManager   = weblogMenuManager;
        this.businessManager     = businessManager;
        this.commentManager      = commentManager;
        this.eventManager        = eventManager;
        this.formSubmissionManager = formSubmissionManager;
        this.userTokenManager    = userTokenManager;
        this.apiTokenManager     = apiTokenManager;
        this.pluginManager       = pluginManager;
        this.propertiesManager   = propertiesManager;
        this.themeManager        = themeManager;
        this.threadManager       = threadManager;
        this.userManager         = userManager;
        this.weblogManager       = weblogManager;
        this.weblogEntryManager  = weblogEntryManager;
        this.urlStrategy         = urlStrategy;
        this.virtualHostRegistry = virtualHostRegistry;
        this.entryRenderer       = entryRenderer;
        this.discoveryManager    = discoveryManager;
        this.relatedPostsManager = relatedPostsManager;
        this.entryMailer         = entryMailer;
        this.analyticsManager    = analyticsManager;

        Properties build = buildProperties();
        version = build.getProperty("ro.version", "UNKNOWN");
        revision = build.getProperty("ro.revision", "UNKNOWN");
        buildTime = build.getProperty("ro.buildTime", "UNKNOWN");
        buildUser = build.getProperty("ro.buildUser", "UNKNOWN");
    }

    /** The build's facts; empty, logged, when the file is missing or unreadable, which must not stop the site. */
    private static Properties buildProperties() {
        Properties build = new Properties();
        try (InputStream in = JPAWebloggerImpl.class.getResourceAsStream(BUILD_PROPERTIES)) {
            if (in == null) {
                log.error("{} not found", BUILD_PROPERTIES);
            } else {
                build.load(in);
            }
        } catch (IOException e) {
            log.error("{} could not be read", BUILD_PROPERTIES, e);
        }
        return build;
    }

    @Override
    public ThreadManager getThreadManager() {
        return threadManager;
    }

    @Override
    public IndexManager getIndexManager() {
        return indexManager;
    }

    @Override
    public ThemeManager getThemeManager() {
        return themeManager;
    }

    @Override
    public UserManager getUserManager() {
        return userManager;
    }

    @Override
    public MediaFileManager getMediaFileManager() {
        return mediaFileManager;
    }
    
    @Override
    public FileContentManager getFileContentManager() {
        return fileContentManager;
    }

    @Override
    public WeblogPageManager getWeblogPageManager() {
        return weblogPageManager;
    }

    @Override
    public WeblogRedirectManager getWeblogRedirectManager() {
        return weblogRedirectManager;
    }

    @Override
    public WeblogMenuManager getWeblogMenuManager() {
        return weblogMenuManager;
    }

    @Override
    public BusinessManager getBusinessManager() {
        return businessManager;
    }

    @Override
    public CommentManager getCommentManager() {
        return commentManager;
    }

    @Override
    public EventManager getEventManager() {
        return eventManager;
    }

    @Override
    public FormSubmissionManager getFormSubmissionManager() {
        return formSubmissionManager;
    }

    @Override
    public UserTokenManager getUserTokenManager() {
        return userTokenManager;
    }

    @Override
    public ApiTokenManager getApiTokenManager() {
        return apiTokenManager;
    }

    @Override
    public WeblogEntryManager getWeblogEntryManager() {
        return weblogEntryManager;
    }

    @Override
    public WeblogManager getWeblogManager() {
        return weblogManager;
    }

    @Override
    public PropertiesManager getPropertiesManager() {
        return propertiesManager;
    }

    @Override
    public PluginManager getPluginManager() {
        return pluginManager;
    }

    @Override
    public URLStrategy getUrlStrategy() {
        return urlStrategy;
    }

    @Override
    public VirtualHostRegistry getVirtualHostRegistry() {
        return virtualHostRegistry;
    }

    @Override
    public EntryRenderer getEntryRenderer() {
        return entryRenderer;
    }

    @Override
    public DiscoveryManager getDiscoveryManager() {
        return discoveryManager;
    }

    @Override
    public RelatedPostsManager getRelatedPostsManager() {
        return relatedPostsManager;
    }

    @Override
    public EntryMailer getEntryMailer() {
        return entryMailer;
    }

    @Override
    public AnalyticsManager getAnalyticsManager() {
        return analyticsManager;
    }
	
    @Override
    public void flush() throws WebloggerException {
        strategy.flush();
    }

    @Override
    public void release() {
        try {
            mediaFileManager.release();
            fileContentManager.release();
            pluginManager.release();
            threadManager.release();
            userManager.release();
            weblogManager.release();
        } catch (Exception e) {
            log.error("Error calling Weblogger.release()", e);
        }
        // whatever became of the managers: this ends the thread's unit of work
        strategy.release();
    }

    @Override
    public void initialize() throws InitializationException {
        
        log.info("Initializing Pressroom Weblogger business tier");
        
        // The order matters: each step may use what the ones before it set up.
        getPropertiesManager().initialize();
        getThemeManager().initialize();
        getThreadManager().initialize();
        getIndexManager().initialize();
        getMediaFileManager().initialize();
        // last: loads the registrations, then schedules the backfill sync on the pool
        getAnalyticsManager().initialize();

        // we always need to do a flush after initialization because it's
        // possible that some changes need to be persisted
        try {
            flush();
        } catch(WebloggerException ex) {
            throw new InitializationException("Error flushing after initialization", ex);
        } 
        
        log.info("Pressroom Weblogger business tier successfully initialized");
    }

    /**
     * {@inheritDoc}
     *
     * <p>Background tasks stop before the search index closes: the index notes
     * at its shutdown whether it is complete, and a task still writing to it
     * would make that note wrong. One step that fails does not keep the
     * others from running.
     */
    @Override
    public void shutdown() {
        release();
        shutDown("thread manager", threadManager == null ? null : threadManager::shutdown);
        shutDown("search index", indexManager == null ? null : indexManager::shutdown);
        strategy.shutdown();
    }

    private static void shutDown(String part, Runnable shutdown) {
        if (shutdown == null) {
            return;
        }
        try {
            shutdown.run();
        } catch (RuntimeException e) {
            log.error("Error shutting down the {}", part, e);
        }
    }

    /**
     * Weblogger version
     */
    @Override
    public String getVersion() {
        return version;
    }
    
    /**
     * Get source code repository revision # used to create build
     */
    @Override
    public String getRevision() {
        return revision;
    }
        
    /**
     * Weblogger build time
     */
    @Override
    public String getBuildTime() {
        return buildTime;
    }

    /**
     * Get username that built Weblogger
     */
    @Override
    public String getBuildUser() {
        return buildUser;
    }
    
}
