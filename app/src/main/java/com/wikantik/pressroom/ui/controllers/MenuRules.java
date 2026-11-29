package com.wikantik.pressroom.ui.controllers;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.apache.commons.lang3.StringUtils;
import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.WeblogPageManager;
import com.wikantik.pressroom.pojos.MenuKind;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogCategory;
import com.wikantik.pressroom.pojos.WeblogMenuItem;
import com.wikantik.pressroom.pojos.WeblogPage;
import com.wikantik.pressroom.ui.restapi.ProblemCode;

/**
 * What a weblog's menu must satisfy before {@code WeblogMenuManager.replaceMenu}
 * stores it (spec 2026-11-28-sites-from-pages-design, Phase 1, "The menu"),
 * the one home of the rules for every surface that saves a menu: the API's
 * {@code PUT /v1/weblogs/{handle}/menu}, so MCP's {@code weblogs set_menu}, and
 * the React Menu screen through them.
 *
 * <ul>
 *   <li>at most {@value #MAX_ITEMS} items, judged before any item, so an
 *       over-long list costs no lookups;</li>
 *   <li>a label of at most {@value #MAX_LABEL} characters, required on an
 *       {@code URL} item and optional elsewhere. It is stored as written:
 *       markup in it is escaped where it is rendered;</li>
 *   <li>{@code kind} is {@code PAGE}, {@code POSTS}, {@code CATEGORY} or
 *       {@code URL} (any case), and the item carries its kind's one target
 *       ({@code page}, nothing, {@code category}, {@code url}) and no other.
 *       A blank field counts as absent;</li>
 *   <li>{@code page} is the id of a page of this weblog, in any status (the
 *       render skips one it cannot show); {@code category} the id of one of
 *       its categories;</li>
 *   <li>{@code children} (show the page's subpages) is for a {@code PAGE} item only; {@code true} on any
 *       other kind is refused, {@code false} or absent is fine anywhere;</li>
 *   <li>{@code url} is at most {@value #MAX_URL} characters and an absolute
 *       {@code http}, {@code https} or {@code mailto} address (scheme in any
 *       case); an http(s) one has a host and no user name or password, so
 *       {@code javascript:}, {@code data:}, a protocol-relative
 *       {@code //host} and {@code https://user:pass@host} are all refused.</li>
 * </ul>
 *
 * <p>Every broken rule is reported, each with its item's index, so a screen
 * can mark every bad row at once. The rules touch no screen: an
 * {@link ItemError} names the field in the API's vocabulary
 * ({@code items[2].url}).
 */
public final class MenuRules {

    public static final int MAX_ITEMS = 50;
    public static final int MAX_LABEL = 80;
    public static final int MAX_URL = 2048;

    /** The API's names for the menu's fields. */
    public static final String ITEMS = "items";
    public static final String LABEL = "label";
    public static final String KIND = "kind";
    public static final String PAGE = "page";
    public static final String CATEGORY = "category";
    public static final String URL = "url";
    public static final String CHILDREN = "children";

    /** The schemes an outside address may use, each with whether it must name a host (and so may name a user). */
    private static final Map<String, Boolean> SCHEMES = Map.of("http", true, "https", true, "mailto", false);

    /** One menu item as a surface sends it, before any rule has run. */
    public interface Candidate {
        String label();

        String kind();

        String page();

        String category();

        String url();

        /** A PAGE item's "show its children" flag; null (absent) is false. */
        Boolean children();
    }

    /**
     * One broken rule: the item's index (-1 for the list as a whole), the
     * field, the code and the code's arguments.
     */
    public record ItemError(int index, String field, ProblemCode code, List<String> args) {

        public ItemError {
            args = List.copyOf(args);
        }

        /** The field as the API names it: {@code items[2].url}, or {@code items} for the whole list. */
        public String path() {
            return index < 0 ? field : path(index, field);
        }

        static String path(int index, String field) {
            return ITEMS + "[" + index + "]." + field;
        }
    }

    private MenuRules() {
    }

    /**
     * Every rule {@code items} breaks as {@code weblog}'s menu, in item order;
     * empty when it may be stored.
     *
     * @param categories the weblog's categories
     * @throws WebloggerException when a page could not be looked up: a check
     *         that could not run has not passed
     */
    public static List<ItemError> check(Weblog weblog, List<? extends Candidate> items, WeblogPageManager pages,
            List<WeblogCategory> categories) throws WebloggerException {
        List<ItemError> errors = new ArrayList<>();
        if (items.size() > MAX_ITEMS) {
            errors.add(new ItemError(-1, ITEMS, ProblemCode.MENU_TOO_MANY, List.of(Integer.toString(MAX_ITEMS))));
            return errors;
        }
        Set<String> categoryIds = categories.stream().map(WeblogCategory::getId).collect(Collectors.toSet());
        for (int i = 0; i < items.size(); i++) {
            checkItem(weblog, i, items.get(i), pages, categoryIds, errors);
        }
        return errors;
    }

    /**
     * The rows to store for {@code items}, which {@link #check} passed: the
     * kind parsed, label and target trimmed (a blank label is none), and only
     * the kind's own target kept. Neither weblog nor position is set; the
     * manager sets both.
     */
    public static List<WeblogMenuItem> rows(List<? extends Candidate> items) {
        List<WeblogMenuItem> rows = new ArrayList<>(items.size());
        for (Candidate item : items) {
            MenuKind kind = MenuKind.parse(item.kind());
            WeblogMenuItem row = new WeblogMenuItem();
            row.setKind(kind);
            row.setLabel(clean(item.label()));
            switch (kind) {
                case PAGE -> {
                    row.setPageId(clean(item.page()));
                    row.setShowChildren(Boolean.TRUE.equals(item.children()));
                }
                case CATEGORY -> row.setCategoryId(clean(item.category()));
                case URL -> row.setOutsideUrl(clean(item.url()));
                case POSTS -> { }
            }
            rows.add(row);
        }
        return rows;
    }

    private static void checkItem(Weblog weblog, int index, Candidate item, WeblogPageManager pages,
            Set<String> categoryIds, List<ItemError> errors) throws WebloggerException {
        if (item == null) {
            required(errors, index, KIND);
            return;
        }
        String label = clean(item.label());
        if (label != null && label.length() > MAX_LABEL) {
            tooLong(errors, index, LABEL, MAX_LABEL);
        }
        if (StringUtils.isBlank(item.kind())) {
            required(errors, index, KIND);
            return;
        }
        MenuKind kind = MenuKind.parse(item.kind());
        if (kind == null) {
            errors.add(new ItemError(index, KIND, ProblemCode.MENU_KIND_UNKNOWN, List.of()));
            return;
        }
        refuseOtherTargets(errors, index, kind, item);
        if (kind != MenuKind.PAGE && Boolean.TRUE.equals(item.children())) {
            errors.add(new ItemError(index, CHILDREN, ProblemCode.MENU_CHILDREN_NOT_PAGE, List.of(kind.name())));
        }
        switch (kind) {
            case PAGE -> checkPage(weblog, index, clean(item.page()), pages, errors);
            case CATEGORY -> checkCategory(index, clean(item.category()), categoryIds, errors);
            case URL -> checkUrl(index, label, clean(item.url()), errors);
            case POSTS -> { }
        }
    }

    /** Each target field the kind does not use must be absent. */
    private static void refuseOtherTargets(List<ItemError> errors, int index, MenuKind kind, Candidate item) {
        if (kind != MenuKind.PAGE && StringUtils.isNotBlank(item.page())) {
            notForKind(errors, index, kind, PAGE);
        }
        if (kind != MenuKind.CATEGORY && StringUtils.isNotBlank(item.category())) {
            notForKind(errors, index, kind, CATEGORY);
        }
        if (kind != MenuKind.URL && StringUtils.isNotBlank(item.url())) {
            notForKind(errors, index, kind, URL);
        }
    }

    /** A page of this weblog, any status; another weblog's page and an unknown id are one refusal. */
    private static void checkPage(Weblog weblog, int index, String pageId, WeblogPageManager pages,
            List<ItemError> errors) throws WebloggerException {
        if (pageId == null) {
            required(errors, index, PAGE);
            return;
        }
        WeblogPage page = pages.getPage(pageId);
        if (page == null || page.getWeblog() == null || !page.getWeblog().equals(weblog)) {
            errors.add(new ItemError(index, PAGE, ProblemCode.MENU_PAGE_UNKNOWN, List.of()));
        }
    }

    private static void checkCategory(int index, String categoryId, Set<String> categoryIds,
            List<ItemError> errors) {
        if (categoryId == null) {
            required(errors, index, CATEGORY);
        } else if (!categoryIds.contains(categoryId)) {
            errors.add(new ItemError(index, CATEGORY, ProblemCode.MENU_CATEGORY_UNKNOWN, List.of()));
        }
    }

    private static void checkUrl(int index, String label, String url, List<ItemError> errors) {
        if (label == null) {
            required(errors, index, LABEL);
        }
        if (url == null) {
            required(errors, index, URL);
        } else if (url.length() > MAX_URL) {
            tooLong(errors, index, URL, MAX_URL);
        } else if (!isAllowedUrl(url)) {
            errors.add(new ItemError(index, URL, ProblemCode.MENU_URL_INVALID, List.of()));
        }
    }

    /**
     * An absolute {@code http}/{@code https} address with a host and no user
     * information, or a {@code mailto} address; the scheme in any case. What
     * {@link URI} will not parse (a space, a backslash, a control character)
     * is refused, so nothing reaches the page that a browser could read
     * another way.
     */
    static boolean isAllowedUrl(String url) {
        URI uri;
        try {
            uri = new URI(url);
        } catch (URISyntaxException e) {
            return false;
        }
        String scheme = uri.getScheme();
        Boolean hostRequired = scheme == null ? null : SCHEMES.get(scheme.toLowerCase(Locale.ROOT));
        if (hostRequired == null) {
            return false;
        }
        // mailto:addr is opaque, and URI refuses an empty one.
        return !hostRequired || uri.getHost() != null && uri.getRawUserInfo() == null;
    }

    /** Trimmed, and null when nothing is left. */
    private static String clean(String value) {
        return StringUtils.isBlank(value) ? null : value.strip();
    }

    private static void required(List<ItemError> errors, int index, String field) {
        errors.add(new ItemError(index, field, ProblemCode.FIELD_REQUIRED, List.of(ItemError.path(index, field))));
    }

    private static void tooLong(List<ItemError> errors, int index, String field, int max) {
        errors.add(new ItemError(index, field, ProblemCode.FIELD_TOO_LONG,
                List.of(ItemError.path(index, field), Integer.toString(max))));
    }

    private static void notForKind(List<ItemError> errors, int index, MenuKind kind, String field) {
        errors.add(new ItemError(index, field, ProblemCode.MENU_FIELD_NOT_FOR_KIND,
                List.of(kind.name(), ItemError.path(index, field))));
    }
}
