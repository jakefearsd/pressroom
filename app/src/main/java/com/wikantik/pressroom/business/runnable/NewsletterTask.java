package com.wikantik.pressroom.business.runnable;

import com.wikantik.pressroom.WebloggerException;

/** Mails the published posts whose hour has passed, on the weblogs set to do so ({@code EntryMailer.sendDue}). */
public class NewsletterTask extends PressroomTaskWithLeasing {

    @Override
    protected int defaultInterval() {
        return 1;
    }

    @Override
    public void runTask() throws WebloggerException {
        weblogger().getEntryMailer().sendDue();
    }
}
