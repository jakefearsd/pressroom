-- Per-blog site-theme look (docs/superpowers/specs/2026-11-28-sites-from-pages-design.md,
-- Phase 2). Six columns on weblog, each one of a closed list the rules enforce:
-- site_palette, site_type_pair, site_header, site_density, site_images (the enum
-- names, defaults below) and site_logo_id (a pressroom_mediafile id of this blog,
-- optional). Only the site theme reads them, so no existing blog's render
-- changes and no lastmodified stamp is needed. Idempotent.
--
-- Prerequisites: V041__pressroom_rename (weblog, pressroom_mediafile).
ALTER TABLE weblog ADD COLUMN IF NOT EXISTS site_palette   varchar(12) DEFAULT 'CHALK' NOT NULL;
ALTER TABLE weblog ADD COLUMN IF NOT EXISTS site_type_pair varchar(12) DEFAULT 'SYSTEM' NOT NULL;
ALTER TABLE weblog ADD COLUMN IF NOT EXISTS site_header    varchar(12) DEFAULT 'INLINE' NOT NULL;
ALTER TABLE weblog ADD COLUMN IF NOT EXISTS site_density   varchar(12) DEFAULT 'COMFORTABLE' NOT NULL;
ALTER TABLE weblog ADD COLUMN IF NOT EXISTS site_images    varchar(12) DEFAULT 'ROUNDED' NOT NULL;
ALTER TABLE weblog ADD COLUMN IF NOT EXISTS site_logo_id   varchar(48) NULL;
