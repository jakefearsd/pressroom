package com.wikantik.pressroom.business;

import java.util.List;

import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogMenuItem;

/**
 * A weblog's menu: its ordered {@link WeblogMenuItem} rows (spec
 * 2026-11-28-sites-from-pages-design, Phase 1, "The menu"). A weblog with no
 * rows has no menu, and renders today's nav.
 *
 * <p>The manager stores what it is given; the rules an item must meet (its
 * kind's one target, a page or category of this weblog, an http, https or
 * mailto address, the limits) are {@code MenuRules}', checked by the caller
 * first. Neither method commits: the caller's {@code Weblogger.flush()} does.
 */
public interface WeblogMenuManager {

    /** The weblog's menu items in position order; empty when it has no menu. */
    List<WeblogMenuItem> getMenu(Weblog weblog) throws WebloggerException;

    /**
     * Replaces the weblog's whole menu with {@code items}, in that order: each
     * item's label, kind and target are stored as a new row of this weblog at
     * its position (0, 1, ...), and every row the weblog had before is
     * removed, all in the caller's unit of work. The items themselves are not
     * stored or changed, so rows read through {@link #getMenu} may be passed
     * back, reordered. An empty list clears the menu. The weblog is saved, which
     * moves its {@code lastModified}, so rendered pages showing the old menu
     * expire.
     *
     * <p>Two saves of one weblog's menu run one after the other: the second
     * waits for the first to commit (a lock held until commit), so it replaces
     * the first's rows instead of colliding with them on a position.
     *
     * @throws WebloggerException when the lock could not be had in time, or
     *         the store failed; nothing is then replaced once the unit of work
     *         is released
     */
    void replaceMenu(Weblog weblog, List<WeblogMenuItem> items) throws WebloggerException;
}
