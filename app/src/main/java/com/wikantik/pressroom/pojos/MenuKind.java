package com.wikantik.pressroom.pojos;

import java.util.Locale;

/**
 * What a weblog menu item points at, and so which of its target fields it
 * uses: a page of the blog ({@code page}), the posts list (none), a category
 * of the blog ({@code category}) or an outside address ({@code url}). Stored
 * by name in {@code weblog_menu_item.kind}.
 */
public enum MenuKind {
    PAGE, POSTS, CATEGORY, URL;

    /**
     * The kind this name spells, ignoring case and surrounding space; null for
     * null, blank or any other name, so a caller reports an unknown kind
     * instead of catching an exception.
     */
    public static MenuKind parse(String name) {
        if (name == null) {
            return null;
        }
        try {
            return valueOf(name.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException unknown) {
            return null;
        }
    }
}
