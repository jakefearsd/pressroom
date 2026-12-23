package com.wikantik.pressroom.business.newsletter;

import java.time.Instant;

/**
 * How the automatic email of a post that has not been mailed stands.
 *
 * @param at when it goes out, or is tried again; null in a state that ends it
 */
public record MailingStatus(State state, Instant at) {

    /** Each but the first two ends the automatic email; the post can still be sent by hand. */
    public enum State {
        /** It goes out at the given time. */
        WAITING,
        /** A try failed; the next is at the given time. */
        RETRYING,
        /** A person said not to email this post. */
        CANCELLED,
        /** Every try failed. */
        FAILED,
        /** The weblog had reached its limit of posts mailed in a day. */
        LIMITED
    }
}
