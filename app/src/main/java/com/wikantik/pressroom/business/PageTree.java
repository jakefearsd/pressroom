package com.wikantik.pressroom.business;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.pojos.WeblogPage;

/**
 * Where a page may sit in its weblog's page tree (spec
 * 2026-11-28-sites-phase6-page-hierarchy, "Data"): the one judgement behind
 * both {@code PageRules.parentProblem} (the editor and the API, as a 400) and
 * {@code savePage}'s backstop (as a {@code WebloggerException}).
 *
 * <p>The walk is generic in {@link #MAX_DEPTH}: raising the depth changes the
 * constant, the menu rule and tests, never this code. It refuses a cycle and
 * fails closed on a chain longer than {@code MAX_DEPTH + 1} (data written
 * behind the rules), so it never loops.
 */
public final class PageTree {

    /** Levels a weblog's tree may have: a top-level page and its children. */
    public static final int MAX_DEPTH = 2;

    /** Why a placement is refused. */
    public enum Fault {
        /** Not a parent this page may name: unknown, foreign, trashed, itself, a cycle, a legacy slug, corrupt. */
        INVALID,
        /** The parent has a parent, or the page has children: the tree would pass {@link #MAX_DEPTH}. */
        TOO_DEEP
    }

    private PageTree() {
    }

    /**
     * Why {@code page} may not sit under {@code parent}, or null when it may.
     *
     * @param page   the page as stored, or null for one not yet created (no
     *               children, no id to cycle through)
     * @param parent the parent as resolved for the page's weblog, or null when
     *               the id named none (unknown, foreign): {@link Fault#INVALID}
     * @throws WebloggerException when a lookup the judgement needs cannot run:
     *               a rule that could not be checked never passes
     */
    public static Fault placementFault(WeblogPage page, WeblogPage parent, WeblogPageManager pages)
            throws WebloggerException {
        return placementFault(page, parent, pages, MAX_DEPTH);
    }

    /** {@link #placementFault(WeblogPage, WeblogPage, WeblogPageManager)} at any depth: the walk is generic. */
    static Fault placementFault(WeblogPage page, WeblogPage parent, WeblogPageManager pages, int maxDepth)
            throws WebloggerException {
        if (parent == null || parent.getStatus() == WeblogPage.PubStatus.TRASHED
                || page != null && (parent.getId().equals(page.getId())
                        || page.getWeblog() != null && !page.getWeblog().equals(parent.getWeblog()))
                || pages.slugBreaksRules(parent.getWeblog(), parent.getSlug())) {
            return Fault.INVALID;
        }
        String pageId = page == null ? null : page.getId();
        Set<String> seen = new HashSet<>();
        seen.add(parent.getId());
        int parentDepth = 1;
        for (WeblogPage up = parent.getParent(); up != null; up = up.getParent()) {
            parentDepth++;
            if (up.getId().equals(pageId) || !seen.add(up.getId()) || parentDepth > maxDepth + 1) {
                // the page would be its own ancestor, or the chain is corrupt
                return Fault.INVALID;
            }
        }
        int room = maxDepth - parentDepth;
        if (room < 1 || page != null && taller(page, room, pages, new HashSet<>(Set.of(page.getId())))) {
            return Fault.TOO_DEEP;
        }
        return null;
    }

    /** Whether the subtree under {@code page} (the page included) has more than {@code levels} levels. */
    private static boolean taller(WeblogPage page, int levels, WeblogPageManager pages, Set<String> seen)
            throws WebloggerException {
        if (levels == 1) {
            return pages.hasChildren(page);
        }
        List<WeblogPage> children = pages.getChildren(page);
        for (WeblogPage child : children) {
            if (!seen.add(child.getId()) || taller(child, levels - 1, pages, seen)) {
                return true;
            }
        }
        return false;
    }
}
