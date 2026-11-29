package com.wikantik.pressroom.ui.controllers;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.WeblogPageManager;
import com.wikantik.pressroom.pojos.MenuKind;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogCategory;
import com.wikantik.pressroom.pojos.WeblogMenuItem;
import com.wikantik.pressroom.pojos.WeblogPage;
import com.wikantik.pressroom.ui.restapi.ProblemCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * What a weblog's menu must satisfy before it is stored (spec
 * 2026-11-28-sites-from-pages-design, Phase 1, "The menu"; plan Review Focus
 * 5, hostile menu input): at most 50 items, labels of at most 80 characters,
 * outside addresses that are http, https or mailto and nothing else, targets
 * that belong to this blog, and each kind with exactly its own target.
 */
class MenuRulesTest {

    /** A candidate as any surface sends it. */
    record Item(String label, String kind, String page, String category, String url, Boolean children)
            implements MenuRules.Candidate {
        Item(String label, String kind, String page, String category, String url) {
            this(label, kind, page, category, url, null);
        }
    }

    private Weblog blog;
    private Weblog otherBlog;
    private WeblogPageManager pages;
    private WeblogCategory travel;

    @BeforeEach
    void setUp() throws Exception {
        blog = new Weblog();
        blog.setHandle("blog");
        otherBlog = new Weblog();
        otherBlog.setHandle("other");
        pages = mock(WeblogPageManager.class);
        when(pages.getPage("about")).thenReturn(page("about", blog, WeblogPage.PubStatus.PUBLISHED));
        when(pages.getPage("draft")).thenReturn(page("draft", blog, WeblogPage.PubStatus.DRAFT));
        when(pages.getPage("trashed")).thenReturn(page("trashed", blog, WeblogPage.PubStatus.TRASHED));
        when(pages.getPage("theirs")).thenReturn(page("theirs", otherBlog, WeblogPage.PubStatus.PUBLISHED));
        travel = new WeblogCategory(blog, "Travel", null, null);
        travel.setId("travel");
    }

    private static WeblogPage page(String id, Weblog owner, WeblogPage.PubStatus status) {
        WeblogPage page = new WeblogPage();
        page.setId(id);
        page.setWeblog(owner);
        page.setStatus(status);
        return page;
    }

    private List<MenuRules.ItemError> check(Item... items) throws WebloggerException {
        return MenuRules.check(blog, List.of(items), pages, List.of(travel));
    }

    private static Item url(String label, String url) {
        return new Item(label, "URL", null, null, url);
    }

    private static Item posts() {
        return new Item(null, "POSTS", null, null, null);
    }

    private static void assertOneError(List<MenuRules.ItemError> errors, String path, ProblemCode code) {
        assertEquals(1, errors.size(), "one error: " + errors);
        assertEquals(path, errors.get(0).path(), errors.toString());
        assertEquals(code, errors.get(0).code(), errors.toString());
        assertEquals(code.arity(), errors.get(0).args().size(), "the code's arguments: " + errors);
    }

    /** AC 5: an outside address is http, https or mailto, absolute, and names no user. */
    @Test
    void outsideUrlSchemeMustBeHttpHttpsOrMailto() throws Exception {
        for (String hostile : List.of("javascript:alert(1)", "JavaScript:alert(1)", "data:text/html,<b>hi</b>",
                "ftp://files.example.com/", "//evil.example", "//evil.example/path", "https://u:p@h.example/",
                "https://user@h.example/", "/relative/path", "https:///no-host", "https:\\\\evil.example",
                "https://exa mple.com/", "mailto:", "vbscript:msgbox",
                // obfuscated schemes: case, a leading space, control characters inside or before, percent-encoding
                "JAVASCRIPT:alert(1)", " javascript:alert(1)", "java\tscript:alert(1)", "java\nscript:alert(1)",
                "\u0000javascript:alert(1)", "%6aavascript:alert(1)")) {
            assertOneError(check(url("Link", hostile)), "items[0].url", ProblemCode.MENU_URL_INVALID);
        }
        assertOneError(check(url("Link", "   ")), "items[0].url", ProblemCode.FIELD_REQUIRED);
        assertOneError(check(url("Link", null)), "items[0].url", ProblemCode.FIELD_REQUIRED);

        String longest = "https://example.com/" + "a".repeat(MenuRules.MAX_URL - "https://example.com/".length());
        assertEquals(2048, longest.length());
        assertOneError(check(url("Link", longest + "a")), "items[0].url", ProblemCode.FIELD_TOO_LONG);
        assertEquals("2048", check(url("Link", longest + "a")).get(0).args().get(1));

        for (String fine : List.of("https://example.com/", "HTTPS://Example.com/shop?x=1#top", "http://example.com",
                "mailto:hello@example.com", "MAILTO:hello@example.com?subject=Hi", longest)) {
            assertEquals(List.of(), check(url("Link", fine)), fine);
        }
    }

    @Test
    void labelOver80CharsRefused() throws Exception {
        assertOneError(check(new Item("x".repeat(81), "POSTS", null, null, null)), "items[0].label",
                ProblemCode.FIELD_TOO_LONG);
        assertEquals(List.of("items[0].label", "80"),
                check(new Item("x".repeat(81), "POSTS", null, null, null)).get(0).args());
        assertEquals(List.of(), check(new Item("x".repeat(80), "POSTS", null, null, null)));
    }

    /** More than the cap is refused whole, before any target is looked up. */
    @Test
    void moreThan50ItemsRefused() throws Exception {
        List<Item> many = new ArrayList<>(Collections.nCopies(MenuRules.MAX_ITEMS, posts()));
        assertEquals(List.of(), MenuRules.check(blog, many, pages, List.of(travel)));

        many.add(new Item(null, "PAGE", "about", null, null));
        List<MenuRules.ItemError> errors = MenuRules.check(blog, many, pages, List.of(travel));

        assertOneError(errors, "items", ProblemCode.MENU_TOO_MANY);
        assertEquals(List.of("50"), errors.get(0).args());
        verify(pages, never()).getPage(any());
    }

    @Test
    void pageOfAnotherBlogRefused() throws Exception {
        assertOneError(check(new Item(null, "PAGE", "theirs", null, null)), "items[0].page",
                ProblemCode.MENU_PAGE_UNKNOWN);
        assertOneError(check(new Item(null, "PAGE", "nowhere", null, null)), "items[0].page",
                ProblemCode.MENU_PAGE_UNKNOWN);
        // Any status of this blog's own pages: the render skips what it cannot show.
        assertEquals(List.of(), check(new Item(null, "PAGE", "draft", null, null),
                new Item(null, "PAGE", "trashed", null, null)));
    }

    @Test
    void categoryOfAnotherBlogRefused() throws Exception {
        assertOneError(check(new Item(null, "CATEGORY", null, "their-category", null)),
                "items[0].category", ProblemCode.MENU_CATEGORY_UNKNOWN);
        assertEquals(List.of(), check(new Item(null, "CATEGORY", null, "travel", null)));
    }

    @Test
    void kindFieldsMustMatch() throws Exception {
        List<MenuRules.ItemError> pageWithUrl = check(new Item(null, "PAGE", "about", null, "https://example.com/"));
        assertOneError(pageWithUrl, "items[0].url", ProblemCode.MENU_FIELD_NOT_FOR_KIND);
        assertEquals(List.of("PAGE", "items[0].url"), pageWithUrl.get(0).args());

        assertOneError(check(new Item(null, "POSTS", "about", null, null)), "items[0].page",
                ProblemCode.MENU_FIELD_NOT_FOR_KIND);
        assertOneError(check(new Item("Shop", "URL", null, "travel", "https://example.com/")),
                "items[0].category", ProblemCode.MENU_FIELD_NOT_FOR_KIND);
        assertOneError(check(new Item(null, "CATEGORY", "about", "travel", null)), "items[0].page",
                ProblemCode.MENU_FIELD_NOT_FOR_KIND);

        assertOneError(check(new Item(null, "PAGE", null, null, null)), "items[0].page", ProblemCode.FIELD_REQUIRED);
        assertOneError(check(new Item(null, "CATEGORY", null, " ", null)), "items[0].category",
                ProblemCode.FIELD_REQUIRED);
        assertOneError(check(url(null, "https://example.com/")), "items[0].label", ProblemCode.FIELD_REQUIRED);
        assertOneError(check(url("  ", "https://example.com/")), "items[0].label", ProblemCode.FIELD_REQUIRED);
        assertOneError(check(new Item(null, null, null, null, null)), "items[0].kind", ProblemCode.FIELD_REQUIRED);
        assertOneError(check(new Item(null, "SHOP", null, null, null)), "items[0].kind",
                ProblemCode.MENU_KIND_UNKNOWN);

        assertOneError(MenuRules.check(blog, Collections.singletonList((Item) null), pages, List.of(travel)),
                "items[0].kind", ProblemCode.FIELD_REQUIRED);

        // A blank target field is no target: a screen that sends "" for the fields it does not use passes.
        assertEquals(List.of(), check(new Item("", "posts", "", "", "")));
    }

    @Test
    void everyItemErrorIsReportedByIndex() throws Exception {
        List<MenuRules.ItemError> errors = check(posts(), url("Bad", "javascript:alert(1)"),
                new Item("y".repeat(81), "PAGE", "theirs", null, null));

        assertEquals(List.of("items[1].url", "items[2].label", "items[2].page"),
                errors.stream().map(MenuRules.ItemError::path).toList());
        assertEquals(List.of(1, 2, 2), errors.stream().map(MenuRules.ItemError::index).toList());
    }

    /** A page lookup that fails is not a page that passed: the failure propagates. */
    @Test
    void aPageLookupThatFailsIsNotAPass() throws Exception {
        when(pages.getPage("broken")).thenThrow(new WebloggerException("database down"));

        assertThrows(WebloggerException.class, () -> check(new Item(null, "PAGE", "broken", null, null)));
    }

    @Test
    void validMenuAcceptedWithPostsItem() throws Exception {
        Item about = new Item(" About us ", "page", "about", "", null);
        Item allPosts = new Item("", "POSTS", null, null, null);
        Item category = new Item(null, "Category", null, "travel", null);
        Item shop = url("<b>Shop</b>", " https://shop.example.com/ ");

        assertEquals(List.of(), check(about, allPosts, category, shop));

        List<WeblogMenuItem> rows = MenuRules.rows(List.of(about, allPosts, category, shop));
        assertEquals(List.of(MenuKind.PAGE, MenuKind.POSTS, MenuKind.CATEGORY, MenuKind.URL),
                rows.stream().map(WeblogMenuItem::getKind).toList());
        assertEquals("About us", rows.get(0).getLabel());
        assertEquals("about", rows.get(0).getPageId());
        assertNull(rows.get(0).getCategoryId(), "a blank field it does not use is not stored");
        assertNull(rows.get(1).getLabel(), "a blank label shows the target's own title");
        assertEquals("travel", rows.get(2).getCategoryId());
        assertEquals("<b>Shop</b>", rows.get(3).getLabel(), "markup is kept as written; the render escapes it");
        assertEquals("https://shop.example.com/", rows.get(3).getOutsideUrl());
        assertTrue(rows.stream().allMatch(row -> row.getWeblog() == null), "the manager sets the weblog");
    }

    @Test
    void childrenIsStoredOnAPageItemAndRefusedOnAnyOtherKind() throws Exception {
        Item parent = new Item(null, "PAGE", "about", null, null, true);
        assertEquals(List.of(), check(parent));
        assertTrue(MenuRules.rows(List.of(parent)).get(0).isShowChildren());
        assertFalse(MenuRules.rows(List.of(new Item(null, "PAGE", "about", null, null, false))).get(0)
                .isShowChildren());
        assertFalse(MenuRules.rows(List.of(new Item(null, "PAGE", "about", null, null))).get(0).isShowChildren());

        assertOneError(check(new Item(null, "POSTS", null, null, null, true)), "items[0].children",
                ProblemCode.MENU_CHILDREN_NOT_PAGE);
        assertOneError(check(new Item(null, "CATEGORY", null, "travel", null, true)), "items[0].children",
                ProblemCode.MENU_CHILDREN_NOT_PAGE);
        assertOneError(check(url("Link", "https://example.com/", true)), "items[0].children",
                ProblemCode.MENU_CHILDREN_NOT_PAGE);
        assertEquals(List.of(), check(new Item(null, "POSTS", null, null, null, false)));
    }

    private static Item url(String label, String url, Boolean children) {
        return new Item(label, "URL", null, null, url, children);
    }
}
