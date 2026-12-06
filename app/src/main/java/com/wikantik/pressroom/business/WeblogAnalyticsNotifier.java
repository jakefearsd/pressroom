package com.wikantik.pressroom.business;

/**
 * Registers a new or changed weblog with analytics once it is committed (the
 * sync runs on another thread with its own EntityManager, so asked any
 * earlier it could read the old row). Never waits and never queries: the
 * analytics manager asks for a background sync only if the blog is
 * unregistered or its name or domain moved. A removal asks for nothing: the
 * blog's website and events stay in Umami.
 */
public final class WeblogAnalyticsNotifier implements WeblogChangeListener {

    private final Weblogger weblogger;

    /** @param weblogger the business tier, lazily: the analytics manager is asked per event */
    public WeblogAnalyticsNotifier(Weblogger weblogger) {
        this.weblogger = weblogger;
    }

    @Override
    public void weblogChanged(WeblogChanged change) {
        if (change.kind() != WeblogChanged.Kind.REMOVED) {
            weblogger.getAnalyticsManager().weblogSaved(change.weblog());
        }
    }
}
