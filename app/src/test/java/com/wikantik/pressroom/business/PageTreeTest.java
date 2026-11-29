package com.wikantik.pressroom.business;

import java.util.List;

import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogPage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link PageTree}'s walk is generic in the depth (spec 2026-11-28-sites-phase6-page-hierarchy,
 * "Depth": raising the limit changes a constant and tests, never the walk). The real-tier
 * cases at the shipped depth are {@code PageRulesParentTest}; these run it at depth three too.
 */
class PageTreeTest {

    private Weblog weblog;
    private WeblogPageManager pages;

    @BeforeEach
    void setUp() throws Exception {
        weblog = new Weblog();
        weblog.setHandle("blog");
        pages = mock(WeblogPageManager.class);
        when(pages.getChildren(any())).thenReturn(List.of());
    }

    private WeblogPage page(String id, WeblogPage parent) {
        WeblogPage page = new WeblogPage();
        page.setId(id);
        page.setSlug(id);
        page.setWeblog(weblog);
        page.setParent(parent);
        page.setStatus(WeblogPage.PubStatus.PUBLISHED);
        return page;
    }

    @Test
    void atDepthThreeAGrandchildFitsAndAGreatGrandchildDoesNot() throws Exception {
        WeblogPage top = page("top", null);
        WeblogPage middle = page("middle", top);
        WeblogPage leaf = page("leaf", middle);

        assertNull(PageTree.placementFault(page("new", null), middle, pages, 3));
        assertEquals(PageTree.Fault.TOO_DEEP, PageTree.placementFault(page("new", null), leaf, pages, 3));
        assertEquals(PageTree.Fault.TOO_DEEP, PageTree.placementFault(null, leaf, pages, 3));
    }

    @Test
    void atDepthThreeAPageWithChildrenMayMoveUnderATopLevelPageButNotWithGrandchildren() throws Exception {
        WeblogPage top = page("top", null);
        WeblogPage moving = page("moving", null);
        WeblogPage child = page("child", moving);
        when(pages.getChildren(moving)).thenReturn(List.of(child));

        assertNull(PageTree.placementFault(moving, top, pages, 3), "two levels under a top-level page fit in three");

        when(pages.hasChildren(child)).thenReturn(true);
        assertEquals(PageTree.Fault.TOO_DEEP, PageTree.placementFault(moving, top, pages, 3));
    }

    /** A cycle below the page (corrupt data) ends the walk as a refusal, never a loop. */
    @Test
    void aCycleAmongTheDescendantsIsRefused() throws Exception {
        WeblogPage top = page("top", null);
        WeblogPage moving = page("moving", null);
        WeblogPage child = page("child", moving);
        when(pages.getChildren(moving)).thenReturn(List.of(child, moving));

        assertEquals(PageTree.Fault.TOO_DEEP, PageTree.placementFault(moving, top, pages, 3));
    }

    @Test
    void atTheShippedDepthOnlyTheChildrenCountIsAsked() throws Exception {
        WeblogPage top = page("top", null);
        WeblogPage moving = page("moving", null);

        assertNull(PageTree.placementFault(moving, top, pages));
        verify(pages).hasChildren(moving);
        verify(pages, never()).getChildren(any());
    }

    @Test
    void aParentOfAnotherWeblogIsInvalidEvenWhenTheCallerResolvedIt() throws Exception {
        Weblog other = new Weblog();
        other.setHandle("other");
        WeblogPage foreign = page("foreign", null);
        foreign.setWeblog(other);

        assertEquals(PageTree.Fault.INVALID, PageTree.placementFault(page("p", null), foreign, pages));
        assertNull(PageTree.placementFault(null, foreign, pages), "a new page is judged against the resolved parent");
    }

    @Test
    void aPageWithNoWeblogYetIsJudgedOnTheParentAlone() throws Exception {
        WeblogPage orphan = page("p", null);
        orphan.setWeblog(null);

        assertNull(PageTree.placementFault(orphan, page("top", null), pages));
    }
}
