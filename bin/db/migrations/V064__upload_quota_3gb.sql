-- Migration: an existing install gets the new per-blog upload quota
-- (docs/superpowers/specs/2026-11-28-sites-phase5-video-audio-design.md,
-- "Upload size, the tunnel and the LAN path").
--
-- Video and audio fill a blog's folder faster than pictures do, so the
-- shipped default of uploads.dir.maxsize rises from 1024.00 MB to 3072.00 MB
-- (3 GB). Every install wrote the shipped default into pressroom_properties
-- at its first start (JPAPropertiesManagerImpl.initializeMissingProps), and a
-- stored value always beats runtimeConfigDefs.xml, so the new default there
-- reaches only a fresh database. This raises exactly the previous stored
-- default (see V061); any other value is one the site set, and is kept. An
-- install with no row yet seeds the new default at its first start, and
-- seeds uploads.av.maxsize (90.00) the same way.
--
-- Idempotent: a raised value no longer matches, so a second run changes
-- nothing.
--
-- Prerequisites: V002__baseline_schema and V041__pressroom_rename
-- (pressroom_properties).

UPDATE pressroom_properties SET value = '3072.00'
 WHERE name = 'uploads.dir.maxsize' AND value = '1024.00';
