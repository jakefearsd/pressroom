-- New posts by email, automatically (docs/superpowers/specs/
-- 2026-12-23-automatic-newsletter-design.md, "Data").
--
-- weblog.newsletter_auto_since: when "Email new posts automatically" was
-- turned on; null is off. A time and not a flag, so that a post published
-- before it is never mailed.
--
-- pressroom_entry_mailing: how the mailing of one post stands. It is a table of
-- its own so that recording a send never writes the post's row. "Sent" stays
-- weblogentry.newsletter_sent_at.
--   state        WAITING (goes out at due_at), CANCELLED (a person said no),
--                FAILED (tried and given up), LIMITED (over the blog's daily
--                limit), or null (only ever sent by hand)
--   auto_since   weblog.newsletter_auto_since when it was queued: it goes out only
--                while that is unchanged, so turning the setting off drops it for
--                good, and moving the post's date does not
--   attempts     failed automatic tries so far
--   campaign_id  the listmonk campaign made for it, stored before it is
--                started, so a retry starts that one and not another
-- No JPA entity maps it: business.newsletter reads and writes it in native SQL.
-- Idempotent.
--
-- Prerequisites: V002__baseline_schema (weblog, weblogentry).

ALTER TABLE weblog ADD COLUMN IF NOT EXISTS newsletter_auto_since timestamp(3) with time zone;

CREATE TABLE IF NOT EXISTS pressroom_entry_mailing (
    entryid     varchar(48) NOT NULL
                CONSTRAINT pml_pk PRIMARY KEY
                CONSTRAINT pml_entry_fk REFERENCES weblogentry(id) ON DELETE CASCADE,
    state       varchar(16)
                CONSTRAINT pml_state CHECK (state IN ('WAITING', 'CANCELLED', 'FAILED', 'LIMITED')),
    due_at      timestamp(3) with time zone,
    auto_since  timestamp(3) with time zone,
    attempts    integer NOT NULL DEFAULT 0,
    campaign_id bigint
);
CREATE INDEX IF NOT EXISTS pml_due_idx ON pressroom_entry_mailing (due_at) WHERE state = 'WAITING';

GRANT SELECT, INSERT, UPDATE, DELETE ON pressroom_entry_mailing TO :app_user;
