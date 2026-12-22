package com.wikantik.pressroom.business.sso;

/** An account that {@link ReaderMerge} will not merge into another. Nothing has changed. */
public class MergeRefused extends Exception {

    private static final long serialVersionUID = 1L;

    /** @param reason a fixed phrase, fit for a log line */
    MergeRefused(String reason) {
        super(reason);
    }
}
