-- Privacy page: a blog may name one of its own PUBLISHED pages as the page its
-- footer's privacy link points to (sites phase 1, standalone sites).
-- weblog.privacy_page_id is that page's id (null: the footer falls back to the
-- install's site.privacy.page, as before, so no existing blog changes). Unlike
-- front_page_id, the application never clears it when the page is unpublished
-- or trashed: the link is resolved at render time and comes back with its
-- page. Deleting the page row nulls it (ON DELETE SET NULL). Same-blog
-- membership is enforced in the application.
ALTER TABLE weblog ADD COLUMN IF NOT EXISTS privacy_page_id varchar(48) NULL REFERENCES pressroom_weblogpage(id) ON DELETE SET NULL;
