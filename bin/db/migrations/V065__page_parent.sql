-- Page hierarchy (docs/superpowers/specs/2026-11-28-sites-phase6-page-hierarchy-design.md,
-- "Data", "Menu" and "Migration").
--
-- parent_id names a page's parent: another page of the same weblog (the
-- application checks the weblog, the depth of two levels and cycles; see
-- PageRules.parentProblem). Null is a top-level page, so no existing page moves
-- and no address changes until an owner picks a parent. A page's address is its
-- ancestors' slugs and its own, computed when needed; slugs stay unique per
-- weblog, so the existing (weblogid, slug) index is unchanged. Deleting a page
-- re-parents its children in the application (removePage); ON DELETE SET NULL
-- is the backstop, and what keeps a weblog's bulk page delete legal.
--
-- show_children on a PAGE menu item renders that page's published, show-in-nav
-- children as one dropdown under it. False for every existing row, so no menu
-- changes. Idempotent: a second run adds neither column, index nor constraint.
--
-- Prerequisites: V041__pressroom_rename (pressroom_weblogpage),
-- V059__weblog_menu_item (weblog_menu_item).

ALTER TABLE pressroom_weblogpage ADD COLUMN IF NOT EXISTS parent_id varchar(48) NULL
    REFERENCES pressroom_weblogpage(id) ON DELETE SET NULL;
CREATE INDEX IF NOT EXISTS pwp_parent_idx ON pressroom_weblogpage (parent_id);
ALTER TABLE weblog_menu_item ADD COLUMN IF NOT EXISTS show_children boolean NOT NULL DEFAULT false;
