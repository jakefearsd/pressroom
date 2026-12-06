package com.wikantik.pressroom.business;

import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.search.IndexManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Keeps the search index in step with committed weblog writes: a save lets
 * the index note a rename (the blog's name and tagline are searchable on its
 * posts), a removal drops every document of the weblog. A new weblog has
 * nothing indexed yet, so an addition does nothing. Neither ever fails the
 * write: the trouble is logged.
 */
public final class WeblogIndexer implements WeblogChangeListener {

    private static final Logger log = LoggerFactory.getLogger(WeblogIndexer.class);

    private final Weblogger weblogger;

    /** @param weblogger the business tier, lazily: the index manager is asked per event */
    public WeblogIndexer(Weblogger weblogger) {
        this.weblogger = weblogger;
    }

    @Override
    public void weblogChanged(WeblogChanged change) {
        IndexManager index = weblogger.getIndexManager();
        switch (change.kind()) {
            case SAVED -> {
                try {
                    index.noteWeblog(change.weblog());
                } catch (RuntimeException e) {
                    log.warn("Could not note saved weblog {} for the search index", change.weblog().getHandle(), e);
                }
            }
            case REMOVED -> {
                try {
                    index.removeWeblogIndex(change.weblog());
                } catch (WebloggerException e) {
                    log.warn("Could not remove deleted weblog {} from the search index",
                            change.weblog().getHandle(), e);
                }
            }
            case ADDED -> { }
        }
    }
}
