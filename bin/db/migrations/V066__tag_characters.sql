-- Tag characters: a tag holds only letters, digits, underscore and hyphen
-- (Utilities.normalizeTag). Rewrites the names already stored to that rule.
--
-- The application strips everything else on save, so a tag such as "s&p",
-- "2.0" or "konnopke's" can no longer be written; the ones already stored
-- (and "+" and "%" in particular, which a tag URL cannot carry) are cleaned
-- here, so the same name is what a reader types and what the database holds.
--
-- Locale independent on purpose: only an explicit set of ASCII punctuation,
-- symbols, controls and space is stripped, so which non-ASCII characters
-- count as letters never depends on the server's collation. (Stored names
-- were already limited by the old rule to printable ASCII plus Unicode
-- identifier characters, so no other non-ASCII punctuation exists.)
--
-- Steps, for entry tags (pressroom_weblogentrytag) and media tags
-- (pressroom_mediafiletag):
--   1. delete rows whose cleaned name is empty,
--   2. rewrite the name,
--   3. delete the extra row where two names collapsed to one on the same
--      entry (or media file); the oldest id stays,
--   4. recompute pressroom_weblogentrytagagg (as V034 does): rows for names
--      that no longer exist go, totals are corrected, missing rows added.
--
-- Idempotent: a second run finds every name clean, no duplicate, every total true.
-- The search index holds tag names (Lucene field "tags"): reindex after this.
-- Prerequisites: V034, V041.

DELETE FROM pressroom_weblogentrytag
 WHERE regexp_replace(name, '[\x01-\x2c\x2e\x2f\x3a-\x40\x5b-\x5e\x60\x7b-\x7f]', '', 'g') = '';

UPDATE pressroom_weblogentrytag
   SET name = regexp_replace(name, '[\x01-\x2c\x2e\x2f\x3a-\x40\x5b-\x5e\x60\x7b-\x7f]', '', 'g')
 WHERE name ~ '[\x01-\x2c\x2e\x2f\x3a-\x40\x5b-\x5e\x60\x7b-\x7f]';

DELETE FROM pressroom_weblogentrytag later
 USING pressroom_weblogentrytag earlier
 WHERE later.entryid = earlier.entryid
   AND later.name = earlier.name
   AND later.id > earlier.id;

DELETE FROM pressroom_mediafiletag
 WHERE regexp_replace(name, '[\x01-\x2c\x2e\x2f\x3a-\x40\x5b-\x5e\x60\x7b-\x7f]', '', 'g') = '';

UPDATE pressroom_mediafiletag
   SET name = regexp_replace(name, '[\x01-\x2c\x2e\x2f\x3a-\x40\x5b-\x5e\x60\x7b-\x7f]', '', 'g')
 WHERE name ~ '[\x01-\x2c\x2e\x2f\x3a-\x40\x5b-\x5e\x60\x7b-\x7f]';

DELETE FROM pressroom_mediafiletag later
 USING pressroom_mediafiletag earlier
 WHERE later.mediafile_id = earlier.mediafile_id
   AND later.name = earlier.name
   AND later.id > earlier.id;

WITH truth AS (
    SELECT e.websiteid, t.name, count(DISTINCT t.entryid) AS total
      FROM pressroom_weblogentrytag t
      JOIN weblogentry e ON e.id = t.entryid
     WHERE e.status = 'PUBLISHED'
     GROUP BY GROUPING SETS ((e.websiteid, t.name), (t.name))
)
DELETE FROM pressroom_weblogentrytagagg a
 WHERE NOT EXISTS (
        SELECT 1 FROM truth
         WHERE truth.websiteid IS NOT DISTINCT FROM a.websiteid
           AND truth.name = a.name);

WITH truth AS (
    SELECT e.websiteid, t.name, count(DISTINCT t.entryid) AS total
      FROM pressroom_weblogentrytag t
      JOIN weblogentry e ON e.id = t.entryid
     WHERE e.status = 'PUBLISHED'
     GROUP BY GROUPING SETS ((e.websiteid, t.name), (t.name))
)
UPDATE pressroom_weblogentrytagagg a
   SET total = truth.total
  FROM truth
 WHERE truth.websiteid IS NOT DISTINCT FROM a.websiteid
   AND truth.name = a.name
   AND a.total <> truth.total;

WITH truth AS (
    SELECT e.websiteid, t.name, count(DISTINCT t.entryid) AS total, max(t.time) AS lastused
      FROM pressroom_weblogentrytag t
      JOIN weblogentry e ON e.id = t.entryid
     WHERE e.status = 'PUBLISHED'
     GROUP BY GROUPING SETS ((e.websiteid, t.name), (t.name))
)
INSERT INTO pressroom_weblogentrytagagg (id, websiteid, name, total, lastused)
SELECT gen_random_uuid()::text, truth.websiteid, truth.name, truth.total, truth.lastused
  FROM truth
    ON CONFLICT ON CONSTRAINT weta_weblog_tag_uq DO NOTHING;
