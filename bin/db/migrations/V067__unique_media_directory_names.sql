-- Migration: a media folder's name is unique within its weblog, and the
-- database says so.
--
-- createMediaFileDirectory checked the weblog's folders and the INSERT
-- followed at commit, with nothing enforcing the answer, so two creates of
-- one name sent at once stored two rows. Lookups by name then found either.
-- The application now checks under a per-weblog lock; this migration
--   1. renames duplicate folders (websiteid, name) rather than merging them,
--      because each may hold files: the one holding the most files (then the
--      lowest id) keeps the name, and every other takes the first free
--      "<name> N", N = 2, 3, ..., cut to fit varchar(255). No file moves.
--      Case counts, as the application's comparison does: "Trips" and
--      "trips" are two names.
--   2. adds the unique index pmfd_weblog_name_uq.
--
-- Production held no duplicate when this was written (14 folders, 2026-12-11).
-- Idempotent: a second run finds no duplicate, and the index exists.

DO $$
DECLARE
    dup       record;
    n         integer;
    candidate text;
BEGIN
    FOR dup IN
        SELECT id, websiteid, name
          FROM (SELECT d.id, d.websiteid, d.name,
                       row_number() OVER (PARTITION BY d.websiteid, d.name
                                          ORDER BY (SELECT count(*) FROM pressroom_mediafile f
                                                     WHERE f.directoryid = d.id) DESC,
                                                   d.id) AS rank
                  FROM pressroom_mediafiledir d) ranked
         WHERE rank > 1
         ORDER BY websiteid, name, rank
    LOOP
        n := 2;
        LOOP
            candidate := left(dup.name, 255 - length(n::text) - 1) || ' ' || n;
            EXIT WHEN NOT EXISTS (
                SELECT 1 FROM pressroom_mediafiledir
                 WHERE websiteid = dup.websiteid AND name = candidate);
            n := n + 1;
        END LOOP;
        UPDATE pressroom_mediafiledir SET name = candidate WHERE id = dup.id;
    END LOOP;
END
$$;

CREATE UNIQUE INDEX IF NOT EXISTS pmfd_weblog_name_uq ON pressroom_mediafiledir (websiteid, name);
