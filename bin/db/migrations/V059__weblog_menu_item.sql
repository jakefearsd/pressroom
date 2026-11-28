-- Migration: a weblog's menu, as ordered rows
-- (docs/superpowers/specs/2026-11-28-sites-from-pages-design.md, Phase 1,
-- "The menu").
--
-- Each row is one item of one weblog's menu, at its position (0, 1, ...).
-- kind is PAGE, POSTS, CATEGORY or URL, and names the one target column the
-- row uses: page_id, category_id or url (POSTS uses none). label overrides
-- the target's own title; an URL item always carries one.
--
-- The menu is chrome, not content, so it is the one deliberate exception to
-- content-in-content. A save replaces a weblog's rows whole
-- (WeblogMenuManager.replaceMenu); the unique (weblog_id, position) index is
-- what keeps two items from claiming one place.
--
-- Every row goes with its weblog, its page or its category (ON DELETE
-- CASCADE): an item whose target is deleted simply disappears, as the render
-- would skip it anyway. Category targets are stored by id, so a rename keeps
-- them. Idempotent.
--
-- Prerequisites: V002__baseline_schema (weblog, weblogcategory),
-- V041__pressroom_rename (pressroom_weblogpage).

CREATE TABLE IF NOT EXISTS weblog_menu_item (
    id          varchar(48)   NOT NULL PRIMARY KEY,
    weblog_id   varchar(48)   NOT NULL
                CONSTRAINT wmi_weblog_fk REFERENCES weblog(id) ON DELETE CASCADE,
    position    integer       NOT NULL,
    label       varchar(80),
    kind        varchar(16)   NOT NULL,
    page_id     varchar(48)
                CONSTRAINT wmi_page_fk REFERENCES pressroom_weblogpage(id) ON DELETE CASCADE,
    category_id varchar(48)
                CONSTRAINT wmi_category_fk REFERENCES weblogcategory(id) ON DELETE CASCADE,
    url         varchar(2048),
    CONSTRAINT wmi_weblog_position_uq UNIQUE (weblog_id, position)
);

-- The cascades look rows up by target: without these a page or category
-- delete scans the table.
CREATE INDEX IF NOT EXISTS wmi_page_idx ON weblog_menu_item (page_id);
CREATE INDEX IF NOT EXISTS wmi_category_idx ON weblog_menu_item (category_id);

GRANT SELECT, INSERT, UPDATE, DELETE ON weblog_menu_item TO :app_user;
