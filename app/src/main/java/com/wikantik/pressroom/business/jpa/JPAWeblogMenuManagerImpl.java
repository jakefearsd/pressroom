package com.wikantik.pressroom.business.jpa;

import java.util.List;

import jakarta.persistence.TypedQuery;

import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.WeblogMenuManager;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogMenuItem;

/**
 * JPA implementation of {@link WeblogMenuManager}.
 *
 * <p>The replace is a bulk delete, run at once, then one insert per item at
 * commit. The order matters: EclipseLink writes inserts before deletes at
 * commit, so removing the old rows as managed objects would insert the new
 * position 0 beside the old one and fail {@code wmi_weblog_position_uq}.
 */
public class JPAWeblogMenuManagerImpl implements WeblogMenuManager {

    /** Names the lock two saves of one weblog's menu take in turn. */
    static final String LOCK_PREFIX = "weblog_menu_item:";

    /** The longest a save waits for another save of the same menu to commit. */
    static final int LOCK_TIMEOUT_SECONDS = 10;

    private final Weblogger pressroom;
    private final JPAPersistenceStrategy strategy;

    protected JPAWeblogMenuManagerImpl(Weblogger pressroom, JPAPersistenceStrategy strategy) {
        this.pressroom = pressroom;
        this.strategy = strategy;
    }

    @Override
    public List<WeblogMenuItem> getMenu(Weblog weblog) throws WebloggerException {
        TypedQuery<WeblogMenuItem> query = strategy.getNamedQuery("WeblogMenuItem.getByWeblog", WeblogMenuItem.class);
        query.setParameter(1, weblog);
        return query.getResultList();
    }

    /**
     * {@inheritDoc}
     *
     * <p>The lock is taken before the delete, so a second save's delete runs
     * after the first save committed and sees its rows: without it both
     * deleted the rows they saw and the second's inserts collided with the
     * first's.
     */
    @Override
    public void replaceMenu(Weblog weblog, List<WeblogMenuItem> items) throws WebloggerException {
        if (!strategy.lockUntilCommit(LOCK_PREFIX + weblog.getId(), LOCK_TIMEOUT_SECONDS)) {
            throw new WebloggerException("Gave up after " + LOCK_TIMEOUT_SECONDS
                    + "s waiting for another save of the menu of weblog " + weblog.getHandle());
        }
        strategy.getNamedUpdate("WeblogMenuItem.removeByWeblog").setParameter(1, weblog).executeUpdate();
        int position = 0;
        for (WeblogMenuItem item : items) {
            strategy.store(newRow(weblog, position++, item));
        }
        // saveWeblog moves lastModified: rendered pages expire only against it.
        pressroom.getWeblogManager().saveWeblog(weblog);
    }

    /**
     * A new row with {@code item}'s content. Always a copy: an item read
     * through {@link #getMenu} is managed, so storing it would store nothing,
     * and the bulk delete has just removed its row.
     */
    private static WeblogMenuItem newRow(Weblog weblog, int position, WeblogMenuItem item) {
        WeblogMenuItem row = new WeblogMenuItem();
        row.setWeblog(weblog);
        row.setPosition(position);
        row.setLabel(item.getLabel());
        row.setKind(item.getKind());
        row.setPageId(item.getPageId());
        row.setCategoryId(item.getCategoryId());
        row.setOutsideUrl(item.getOutsideUrl());
        row.setShowChildren(item.isShowChildren());
        return row;
    }
}
