package com.wikantik.pressroom.business;

import com.wikantik.pressroom.WebloggerException;

/**
 * Subscribes to committed weblog writes (added, saved, removed). The weblog
 * manager is the only publisher, so a side effect that follows a weblog
 * (analytics registration, search reindexing) is kept in one place and not
 * hand-called at each write. Registered as a Spring bean, in {@code @Order};
 * the manager takes every one and tells them in that order.
 *
 * <p>A listener that throws is logged and skipped: the write has committed and
 * the other listeners still run. The manager's own caches (host map, template
 * ids) are not listeners; they are invalidated inline, and the site-wide
 * rendered-page caches are deliberately not told of weblog saves at all.
 */
@FunctionalInterface
public interface WeblogChangeListener {

    void weblogChanged(WeblogChanged change) throws WebloggerException;
}
