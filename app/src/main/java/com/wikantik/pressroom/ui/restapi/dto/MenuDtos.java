package com.wikantik.pressroom.ui.restapi.dto;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;
import com.wikantik.pressroom.pojos.WeblogMenuItem;
import com.wikantik.pressroom.ui.controllers.MenuRules;

/**
 * A weblog's menu over the API: {@code GET} and {@code PUT
 * /v1/weblogs/{handle}/menu} read and write one {@link Menu}. The rules are
 * {@link MenuRules}'; the items have no ids, their order is the menu's.
 */
public final class MenuDtos {

    private MenuDtos() {
    }

    @Schema(description = "One item of a weblog's menu: a page of the blog, the posts list, a category of the blog "
            + "or an outside address. Only the field its kind uses is set.")
    public record MenuItem(
            @Schema(description = "Text shown instead of the target's own title, at most 80 characters, as plain "
                    + "text. Required on a URL item; without one a PAGE item shows the page's title, POSTS the "
                    + "blog's word for its posts and CATEGORY the category's name.")
            String label,
            @Schema(description = "What the item points at: PAGE (a page of this blog, named by page), POSTS (the "
                    + "blog's posts list), CATEGORY (a category of this blog, named by category) or URL (an outside "
                    + "address, url).", allowableValues = {"PAGE", "POSTS", "CATEGORY", "URL"},
                    requiredMode = Schema.RequiredMode.REQUIRED)
            String kind,
            @Schema(description = "A PAGE item's page: the id of a page of this blog. A page that is not published "
                    + "is kept, and left out of the menu until it is.")
            String page,
            @Schema(description = "A CATEGORY item's category: the id of a category of this blog, so a rename "
                    + "keeps it.")
            String category,
            @Schema(description = "A URL item's address: absolute http, https or mailto, with no user name or "
                    + "password, at most 2048 characters.")
            String url,
            @Schema(description = "A PAGE item only: true shows the page's published, show-in-nav subpages as a "
                    + "dropdown under it. Omitted means false, so a menu written without it is unchanged. "
                    + "True on any other kind is a 400 on items[i].children.")
            Boolean children) implements MenuRules.Candidate {
    }

    @Schema(description = "A weblog's menu, in order. No items means no menu: the blog shows its default nav.")
    public record Menu(
            @Schema(description = "The items in menu order, at most 50. A PUT replaces the whole menu with them; "
                    + "an empty list removes it.", requiredMode = Schema.RequiredMode.REQUIRED)
            List<MenuItem> items) {
    }

    public static MenuItem toView(WeblogMenuItem row) {
        return new MenuItem(row.getLabel(), row.getKind().name(), row.getPageId(), row.getCategoryId(),
                row.getOutsideUrl(), row.isShowChildren());
    }

    public static Menu toView(List<WeblogMenuItem> rows) {
        return new Menu(rows.stream().map(MenuDtos::toView).toList());
    }
}
