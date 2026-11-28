-- Per-site favicon (docs/superpowers/specs/2026-11-28-sites-from-pages-design.md,
-- "Site favicon"). One optional column on weblog: favicon_id, a pressroom_mediafile
-- id of this blog (a public image, re-checked at render). Unset keeps today's
-- platform favicon, so no existing blog's render changes. Idempotent.
--
-- Prerequisites: V041__pressroom_rename (weblog, pressroom_mediafile).
ALTER TABLE weblog ADD COLUMN IF NOT EXISTS favicon_id varchar(48) NULL;
