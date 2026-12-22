-- Provider identities (docs/superpowers/specs/2026-12-22-two-realm-sign-in-design.md,
-- "Identities"): an account may hold several (issuer, subject) pairs, each of
-- which belongs to one account. Rows go with their account (ON DELETE CASCADE).
-- No JPA entity maps the table: business.sso reads and writes it in native SQL.
-- The sso_issuer/sso_subject columns of V030 stay and keep their meaning.
-- Idempotent.
--
-- Prerequisites: V030__user_sso_identity, V041__pressroom_rename.

CREATE TABLE IF NOT EXISTS pressroom_sso_identity (
    issuer  varchar(255) NOT NULL,
    subject varchar(255) NOT NULL,
    user_id varchar(48) NOT NULL
            CONSTRAINT psi_user_fk REFERENCES pressroom_user(id) ON DELETE CASCADE,
    created timestamp(3) with time zone NOT NULL DEFAULT now(),
    CONSTRAINT psi_pk PRIMARY KEY (issuer, subject)
);
CREATE INDEX IF NOT EXISTS psi_user_idx ON pressroom_sso_identity (user_id);

INSERT INTO pressroom_sso_identity (issuer, subject, user_id)
    SELECT sso_issuer, sso_subject, id FROM pressroom_user
    WHERE sso_issuer IS NOT NULL AND sso_subject IS NOT NULL
    ON CONFLICT DO NOTHING;

GRANT SELECT, INSERT, UPDATE, DELETE ON pressroom_sso_identity TO :app_user;
