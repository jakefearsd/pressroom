-- Migration: an existing install gets the new upload limits
-- (docs/superpowers/specs/2026-11-28-sites-from-pages-design.md, Phase 4,
-- "Upload limits").
--
-- Every install wrote the shipped defaults into pressroom_properties at its
-- first start (JPAPropertiesManagerImpl.initializeMissingProps), as the
-- strings '2.00' (MB per file) and '20.00' (MB per blog). A stored value
-- always beats runtimeConfigDefs.xml, so the new defaults there (25.00 and
-- 1024.00) reach only a fresh database. This raises exactly the old stored
-- defaults; any other value is one the site set, and is kept. An install
-- with no rows yet seeds the new defaults at its first start.
--
-- Idempotent: a raised value no longer matches, so a second run changes
-- nothing.
--
-- Prerequisites: V002__baseline_schema and V041__pressroom_rename
-- (pressroom_properties).

UPDATE pressroom_properties SET value = '25.00'
 WHERE name = 'uploads.file.maxsize' AND value = '2.00';

UPDATE pressroom_properties SET value = '1024.00'
 WHERE name = 'uploads.dir.maxsize' AND value = '20.00';
