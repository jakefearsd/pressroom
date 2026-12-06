package com.wikantik.pressroom.business;

import com.wikantik.pressroom.pojos.Weblog;

/**
 * What a committed weblog write did, handed to every {@link WeblogChangeListener}
 * once the unit of work that made it has committed. A write that fails or
 * rolls back publishes nothing.
 *
 * @param weblog the weblog as saved (for a removal, as it was)
 * @param kind   what happened to it
 */
public record WeblogChanged(Weblog weblog, Kind kind) {

    /** The write a {@link WeblogChanged} reports. */
    public enum Kind {
        /** A new weblog (or the site space) was stored. */
        ADDED,
        /** An existing weblog was saved; this includes every entry save, which touches its weblog. */
        SAVED,
        /** The weblog and everything under it was deleted. */
        REMOVED
    }
}
