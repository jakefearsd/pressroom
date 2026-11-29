package com.wikantik.pressroom.pojos;

import java.io.Serializable;

/**
 * One item of a weblog's menu, at its {@link #getPosition position}
 * (0, 1, ...). Its {@link #getKind kind} says which target it uses: a page id
 * ({@code PAGE}), nothing ({@code POSTS}), a category id ({@code CATEGORY}) or
 * an outside address ({@code URL}). The label, when set, overrides the
 * target's own title; an {@code URL} item always has one.
 *
 * <p>Rows are written only by {@code WeblogMenuManager.replaceMenu}, which
 * replaces a weblog's menu whole, so a stored row never changes: a save
 * removes the old rows and inserts new ones. The page and category are kept
 * as ids, not mapped entities: the database removes the row with its target
 * (V059's cascades), and the render resolves and skips what it cannot show.
 */
public class WeblogMenuItem implements Serializable {

    private static final long serialVersionUID = 1L;

    private String id = EntityIds.newId();
    private Weblog weblog;
    private int position;
    private String label;
    private MenuKind kind;
    private String pageId;
    private String categoryId;
    private String outsideUrl;
    private boolean showChildren;

    public WeblogMenuItem() {
    }

    /** Database surrogate key. */
    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    /** The weblog whose menu this item belongs to. */
    public Weblog getWeblog() {
        return weblog;
    }

    public void setWeblog(Weblog weblog) {
        this.weblog = weblog;
    }

    /** The item's place in the menu, 0 first; unique within the weblog. */
    public int getPosition() {
        return position;
    }

    public void setPosition(int position) {
        this.position = position;
    }

    /** The text shown instead of the target's own title, or null to show the title. Raw, escaped at render. */
    public String getLabel() {
        return label;
    }

    public void setLabel(String label) {
        this.label = label;
    }

    public MenuKind getKind() {
        return kind;
    }

    public void setKind(MenuKind kind) {
        this.kind = kind;
    }

    /** The page of this weblog a {@code PAGE} item points at; null for every other kind. */
    public String getPageId() {
        return pageId;
    }

    public void setPageId(String pageId) {
        this.pageId = pageId;
    }

    /** The category of this weblog a {@code CATEGORY} item points at; null for every other kind. */
    public String getCategoryId() {
        return categoryId;
    }

    public void setCategoryId(String categoryId) {
        this.categoryId = categoryId;
    }

    /**
     * The outside address of an {@code URL} item (http, https or mailto); null
     * for every other kind. Stored in the {@code url} column; not named
     * {@code getUrl}, which SpotBugs confuses with {@code WeblogWrapper.getURL}.
     */
    public String getOutsideUrl() {
        return outsideUrl;
    }

    public void setOutsideUrl(String outsideUrl) {
        this.outsideUrl = outsideUrl;
    }

    /**
     * On a {@code PAGE} item, whether the page's published, show-in-nav
     * children render as a dropdown under it (sites phase 6); false on every
     * other kind, which the menu rules refuse. Stored in {@code show_children}.
     */
    public boolean isShowChildren() {
        return showChildren;
    }

    public void setShowChildren(boolean showChildren) {
        this.showChildren = showChildren;
    }

    /** Rows are one item when they are one row: equal ids. */
    @Override
    public boolean equals(Object other) {
        return other == this || other instanceof WeblogMenuItem o && getId().equals(o.getId());
    }

    @Override
    public int hashCode() {
        return getId().hashCode();
    }
}
