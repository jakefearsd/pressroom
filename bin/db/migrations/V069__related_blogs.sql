-- Related blogs (docs/superpowers/specs/2026-12-17-related-blogs-design.md,
-- "Data").
--
-- pressroom_weblog_related: the blogs a blog names as related (one-way: a row
-- puts links on weblogid's pages only). Never itself.
--
-- pressroom_entry_match: the posts chosen to follow each post, best first
-- (position 0, 1, ...), with the score and the scorer that chose them. Written
-- only by the background match (RelatedPostsManager), which replaces every row
-- in one transaction, so a reader sees the old set or the new one.
--
-- pressroom_entry_match_run: one row, the last match: how it went, when, with
-- which scorer, over how many posts, how many links it stored, and why it failed.
--
-- Every row goes with the blog or post it names, on either side (ON DELETE
-- CASCADE). The primary keys serve lookups and cascades from the first column;
-- the indexes below serve cascades from the second. Idempotent.
--
-- Prerequisites: V002__baseline_schema (weblog, weblogentry).

CREATE TABLE IF NOT EXISTS pressroom_weblog_related (
    weblogid    varchar(48) NOT NULL
                CONSTRAINT pwr_weblog_fk REFERENCES weblog(id) ON DELETE CASCADE,
    relatedid   varchar(48) NOT NULL
                CONSTRAINT pwr_related_fk REFERENCES weblog(id) ON DELETE CASCADE,
    CONSTRAINT pwr_pk PRIMARY KEY (weblogid, relatedid),
    CONSTRAINT pwr_not_self CHECK (weblogid <> relatedid)
);
CREATE INDEX IF NOT EXISTS pwr_related_idx ON pressroom_weblog_related (relatedid);

CREATE TABLE IF NOT EXISTS pressroom_entry_match (
    entryid     varchar(48) NOT NULL
                CONSTRAINT pem_entry_fk REFERENCES weblogentry(id) ON DELETE CASCADE,
    matchid     varchar(48) NOT NULL
                CONSTRAINT pem_match_fk REFERENCES weblogentry(id) ON DELETE CASCADE,
    position    integer NOT NULL,
    score       double precision NOT NULL,
    scorer      varchar(64) NOT NULL,
    CONSTRAINT pem_pk PRIMARY KEY (entryid, matchid),
    CONSTRAINT pem_not_self CHECK (entryid <> matchid)
);
CREATE INDEX IF NOT EXISTS pem_match_idx ON pressroom_entry_match (matchid);

CREATE TABLE IF NOT EXISTS pressroom_entry_match_run (
    id          integer NOT NULL PRIMARY KEY CONSTRAINT pemr_one_row CHECK (id = 1),
    state       varchar(16) NOT NULL,
    finished    timestamp(3) with time zone,
    scorer      varchar(64),
    posts       integer NOT NULL DEFAULT 0,
    links       integer NOT NULL DEFAULT 0,
    error       text
);

GRANT SELECT, INSERT, UPDATE, DELETE ON pressroom_weblog_related TO :app_user;
GRANT SELECT, INSERT, UPDATE, DELETE ON pressroom_entry_match TO :app_user;
GRANT SELECT, INSERT, UPDATE, DELETE ON pressroom_entry_match_run TO :app_user;
