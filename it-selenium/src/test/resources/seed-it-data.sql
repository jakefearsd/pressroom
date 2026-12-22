-- Licensed to the Apache Software Foundation (ASF) under one or more
-- contributor license agreements.  The ASF licenses this file to You
-- under the Apache License, Version 2.0 (the "License"); you may not
-- use this file except in compliance with the License.
-- You may obtain a copy of the License at
--
--     http://www.apache.org/licenses/LICENSE-2.0
--
-- Unless required by applicable law or agreed to in writing, software
-- distributed under the License is distributed on an "AS IS" BASIS,
-- WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
-- See the License for the specific language governing permissions and
-- limitations under the License.

-- Seed data for the browser integration tests.
--
-- Runs after bin/db/migrate.sh and before Tomcat starts, because Pressroom reads
-- much of this at bootstrap and caches it in-process. Creating it afterwards
-- would leave the running app with a stale view.
--
-- Integration tests never delete: each test creates its own uniquely-named
-- it_<test>_<n> entities on top of this baseline. The database is disposable,
-- recreated from scratch on every run.
--
-- Idempotent so a re-run against a surviving container is harmless.

-- The password hash is bcrypt with Spring Security's DelegatingPasswordEncoder
-- {id} prefix, matching passwds.encryption.algorithm=bcrypt in pressroom.properties.
-- Plaintext is 'it-admin-password'. Deliberately a real bcrypt hash rather than
-- {noop}, so the tests exercise the same login path production uses.
INSERT INTO pressroom_user (id, username, passphrase, screenname, fullname,
                         emailaddress, datecreated, locale, timezone, isenabled)
VALUES ('it-admin-0000-0000-0000-000000000001',
        'it_admin',
        '{bcrypt}$2a$10$hZG/myoZ4z70o1csg5pw7eGtSiViWPsKRz05QD0Qqz41vE5dFFrfO',
        'IT Admin', 'Integration Test Admin', 'it-admin@example.invalid',
        NOW(), 'en_US', 'UTC', true)
ON CONFLICT (username) DO NOTHING;

-- Pressroom's authorities come from userrole; 'admin' also implies editor access.
INSERT INTO userrole (id, rolename, username)
VALUES ('it-role-0000-0000-0000-000000000001', 'admin', 'it_admin')
ON CONFLICT (id) DO NOTHING;

INSERT INTO userrole (id, rolename, username)
VALUES ('it-role-0000-0000-0000-000000000002', 'editor', 'it_admin')
ON CONFLICT (id) DO NOTHING;

-- An agent account (V033), so the route sweep can open an agent's page. An
-- agent has no password and never signs in (spec 2026-10-13).
INSERT INTO pressroom_user (id, username, passphrase, screenname, fullname,
                         emailaddress, datecreated, locale, timezone, isenabled, kind, notes)
VALUES ('it-agent-0000-0000-0000-000000000001',
        'it_agent', NULL, 'IT Agent', 'IT Agent', 'it_agent@agents.invalid',
        NOW(), 'en_US', 'UTC', true, 'AGENT', 'Seeded for the route sweep.')
ON CONFLICT (username) DO NOTHING;

INSERT INTO userrole (id, rolename, username)
VALUES ('it-role-0000-0000-0000-000000000003', 'editor', 'it_agent')
ON CONFLICT (id) DO NOTHING;

-- One weblog: the ~20 /pressroom-ui/authoring/ routes all require a resolvable
-- weblog= request parameter (see PressroomHandlerInterceptor), so without this the
-- reachability sweep could only reach the handful of global pages.
INSERT INTO weblog (id, name, handle, tagline, creator,
                    emailaddress, editortheme,
                    locale, timezone, visible, isactive, datecreated,
                    displaycnt)
VALUES ('it-weblog-0000-0000-0000-00000000001',
        'IT Weblog', 'it_weblog', 'Integration test weblog', 'it_admin',
        'it-admin@example.invalid', 'journal',
        'en_US', 'UTC', true, true, NOW(),
        15)
ON CONFLICT (handle) DO NOTHING;

-- Weblog ADMIN permission: the authoring routes check WeblogPermission, and
-- several (templates, theme, config, members) require ADMIN specifically.
--
-- objectid holds the weblog HANDLE, not its id: WeblogPermission sets
-- objectId = weblog.getHandle() and resolves it with getWeblogByHandle().
-- Seeding the uuid here makes the main menu throw
-- "WebloggerException: Invalid handle".
INSERT INTO pressroom_permission (id, username, actions, objectid, objecttype,
                               datecreated)
VALUES ('it-perm-0000-0000-0000-000000000001',
        'it_admin', 'admin,post,edit_draft',
        'it_weblog', 'Weblog',
        NOW())
ON CONFLICT (id) DO NOTHING;

-- Entries require a category, and the weblog needs at least one for the
-- entry-add page to render its category selector.
INSERT INTO weblogcategory (id, name, description, websiteid, position)
VALUES ('it-cat-0000-0000-0000-000000000001',
        'General', 'Integration test category',
        'it-weblog-0000-0000-0000-00000000001', 0)
ON CONFLICT (id) DO NOTHING;

-- A published entry so anonymous-surface tests have real content to render.
INSERT INTO weblogentry (id, anchor, creator, title, text, pubtime, updatetime,
                         websiteid, categoryid, publishentry, link,
                         righttoleft, pinnedtomain,
                         locale, status, summary, search_description)
VALUES ('it-entry-0000-0000-0000-000000000001', 'it-seeded-entry', 'it_admin',
        'IT Seeded Entry', 'Seeded entry body for public rendering checks.',
        now() - interval '1 hour', now() - interval '1 hour',
        'it-weblog-0000-0000-0000-00000000001',
        'it-cat-0000-0000-0000-000000000001',
        true, NULL, false, false,
        'en_US', 'PUBLISHED', NULL, NULL)
ON CONFLICT (id) DO NOTHING;

-- TwoRealmSignInIT's people (it alone uses them). The subjects are the user ids in
-- src/test/resources/keycloak: a... at google-it, the stand-in for Google, and b... at internal-it, whose
-- issuer comes from it-selenium/pom.xml (staff_issuer). tr_before is a reader who signed in with Google itself
-- before the realms: Google's pair in the columns, no password, an address Google has changed since. The
-- others are administrators with it_admin's password: tr_owner, tr_leaver and tr_signout have connected
-- their staff sign-in, tr_unconnected has only Google's identity, tr_merge connects during the test. Two have one
-- half right for other-it: tr_othergoogle other-it's staff identity but stranger-it's Google one, tr_otherstaff
-- other-it's Google identity but a staff one that is nobody's.
INSERT INTO pressroom_user (id, username, passphrase, screenname, fullname,
                         emailaddress, datecreated, locale, timezone, isenabled, sso_issuer, sso_subject)
VALUES ('it-two-realm-before', 'tr_before', '{bcrypt}!sso-bound', 'Bea of old', 'Bea of old',
        'bea-of-old@example.com', NOW(), 'en_US', 'UTC', true,
        'https://accounts.google.com', 'a0000000-0000-4000-8000-000000000001')
ON CONFLICT (username) DO NOTHING;

INSERT INTO pressroom_user (id, username, passphrase, screenname, fullname,
                         emailaddress, datecreated, locale, timezone, isenabled)
SELECT 'it-two-realm-' || who, 'tr_' || who, a.passphrase, 'Two realms ' || who, 'Two realms ' || who,
       'tr-' || who || '@example.invalid', NOW(), 'en_US', 'UTC', true
FROM unnest(ARRAY['owner', 'leaver', 'signout', 'unconnected', 'merge', 'othergoogle', 'otherstaff']) AS who,
     (SELECT passphrase FROM pressroom_user WHERE username = 'it_admin') AS a
ON CONFLICT (username) DO NOTHING;

INSERT INTO userrole (id, rolename, username)
SELECT 'it-role-two-realm-' || rolename || '-' || who, rolename, 'tr_' || who
FROM (VALUES ('before', 'reader'), ('owner', 'admin'), ('owner', 'editor'), ('leaver', 'admin'), ('leaver', 'editor'),
             ('signout', 'admin'), ('signout', 'editor'), ('unconnected', 'admin'), ('unconnected', 'editor'),
             ('merge', 'admin'), ('merge', 'editor'), ('othergoogle', 'admin'), ('othergoogle', 'editor'),
             ('otherstaff', 'admin'), ('otherstaff', 'editor')) AS held(who, rolename)
ON CONFLICT (id) DO NOTHING;

INSERT INTO pressroom_sso_identity (issuer, subject, user_id)
SELECT 'https://accounts.google.com', 'a0000000-0000-4000-8000-00000000000' || n, 'it-two-realm-' || who
FROM (VALUES ('before', 1), ('owner', 3), ('unconnected', 6), ('leaver', 7), ('signout', 8),
             ('othergoogle', 5), ('otherstaff', 4)) AS google(who, n)
UNION ALL
SELECT :'staff_issuer', 'b0000000-0000-4000-8000-00000000000' || n, 'it-two-realm-' || who
FROM (VALUES ('owner', 3), ('leaver', 7), ('signout', 8), ('othergoogle', 4), ('otherstaff', 9)) AS staff(who, n)
ON CONFLICT DO NOTHING;

-- tr_owner's own weblog, which no other class writes to, so that its page can be compared byte for byte.
INSERT INTO weblog (id, name, handle, tagline, creator,
                    emailaddress, editortheme,
                    locale, timezone, visible, isactive, datecreated,
                    displaycnt)
VALUES ('it-weblog-two-realm', 'Two Realm Weblog', 'tr_weblog', 'TwoRealmSignInIT', 'tr_owner',
        'tr-owner@example.invalid', 'journal', 'en_US', 'UTC', true, true, NOW(), 15)
ON CONFLICT (handle) DO NOTHING;
INSERT INTO pressroom_permission (id, username, actions, objectid, objecttype, datecreated)
VALUES ('it-perm-two-realm', 'tr_owner', 'admin,post,edit_draft', 'tr_weblog', 'Weblog', NOW())
ON CONFLICT (id) DO NOTHING;
INSERT INTO weblogcategory (id, name, description, websiteid, position)
VALUES ('it-cat-two-realm', 'General', 'TwoRealmSignInIT', 'it-weblog-two-realm', 0)
ON CONFLICT (id) DO NOTHING;

-- The Absolute URL, set as production always has it. The reader sign-in
-- callback is built from it (blank, every sign-in answers sso=unavailable),
-- so seeding it lets the classes that sign readers in hold GLOBAL_CONFIG for
-- read instead of each setting it under the exclusive lock. site_url comes
-- from it-selenium/pom.xml, the same string as it.base.url; the trailing
-- slash is stripped so the value equals PressroomIT.baseUrl() exactly (the
-- root context: no slash; /pressroom: ending in /pressroom). The app only
-- adds missing runtime properties at startup, never overwrites one
-- (JPAPropertiesManagerImpl.initializeMissingProps). An upsert, so a re-run
-- on a new port takes the new URL.
INSERT INTO pressroom_properties (name, value)
VALUES ('site.absoluteurl', rtrim(:'site_url', '/'))
ON CONFLICT (name) DO UPDATE SET value = EXCLUDED.value;
