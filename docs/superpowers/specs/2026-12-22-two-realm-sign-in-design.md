# Two-realm sign-in: readers through `accounts`, admin through `internal`

Status: approved by Jake 2026-12-22. Built the same day; not yet released.

Builds on `2026-10-11-reader-sign-in-design.md`; how sign-in works today is in
`docs/dev/sso.md`. Suite decisions: SA-63, SA-65, SA-66, SA-69 on the wiki page
`SimpleAgilityDecisionLog`; the wiki's half of the move is `AccountsRealmSignInPlan`;
the server is `docs/keycloak.md` in the `backoffice` repository.

## Intent

One person, one sign-in across the wiki and the blogs, and the same Google sign-in
opens Pressroom's admin for the people Jake has put in Keycloak's `internal` realm.
The public realm never vouches for an administrator.

**Goals**

- Readers sign in through `accounts` and keep the account they have.
- An administrator browses as a reader. Opening the admin area unlocks it through
  `internal`, usually with no visible page.
- Signing out of the wiki or the blogs signs out of both.
- Every step can be undone by restoring settings.

**Non-goals:** Keycloak deciding Pressroom roles; other social providers; a second
factor inside Pressroom; moving agents or API tokens to Keycloak; signing visitors in
without a click (`prompt=none`, phase 3 of the wiki's plan).

**It has failed if** an existing reader ends up with a second account, a session
vouched for only by the public sign-in can do anything an administrator can, or an
outage at Keycloak locks Jake out of the admin.

## Decided by Jake

| Date | Decision |
|---|---|
| 2026-12-21 | The wiki goes first. Pressroom does not join `accounts` until signing out works in both directions (SA-69) |
| 2026-12-22 | Pressroom trusts both realms |
| 2026-12-22 | Admin unlocks when the admin area is opened, not at sign-in |
| 2026-12-22 | Google's sign-in protects that step. No fresh check by Keycloak each time |

Put to Jake in the same conversation and not objected to: authors need no `internal`
account; the reader account is merged into the main one; signing out ends both
realms' sessions; a password way in stays for emergencies.

## Approaches

1. **Pressroom talks to both realms (chosen).** `internal` itself vouches for every
   admin session, and disabling a person there stops their next unlock. Costs a second
   client and a rule applied wherever a session's rights are decided.
2. Unlock on the matching Google ID alone. Less to build, but a flaw in the public realm
   would hand out admin, and `internal` would never be asked. Rejected.
3. `accounts` offers `internal` as a provider. Pressroom would trust one issuer, but the
   public realm would then vouch for staff, and nothing escalates by itself. Rejected.

## Words

- **Public sign-in:** the provider in `sso.oidc.*`. Google directly today, `accounts`
  after the switch.
- **Staff sign-in:** the provider in the new `sso.internal.*`, the realm `internal`.
- **Google ID:** Google's `sub`. The token's `sub` when the provider is Google, the claim
  `google_sub` when it is either realm.
- **Unlocked:** a session that has also passed the staff sign-in.

## Design

### Identities

A new table, `pressroom_sso_identity`: issuer, subject, account (foreign key, deleted
with the account), created. Issuer and subject are unique together. An account may have
several rows: Google, `accounts`, `internal`.

- The migration copies every existing `sso_issuer`/`sso_subject` pair into it.
- **The two columns on `pressroom_user` stay and keep their meaning:** an account made by
  a sign-in, with no password (`User.isSsoBound`). A password account that connects a
  sign-in gets rows in the table only, so its password keeps working. A new reader gets
  the Google pair in the columns, so the previous release can still find them.

**Finding the account at a public sign-in,** first match wins:

1. The row for this issuer and `sub`.
2. The row for Google and this `google_sub`. Add a row for the issuer and `sub`.
3. Nobody: create a reader as today, with a row for the issuer and one for Google. But
   where the hint is `google` and the token has no `google_sub`, create nobody: say so, and
   make the next attempt ask for a fresh sign-in, which fills the claim in.

Never by username or email. A disabled or agent account is refused at every step. Two
first sign-ins at once: the unique index decides, as today. A token without `google_sub`
skips step 2. `google_sub` is believed only from the configured `accounts` and `internal`
issuers.

**The email address is refreshed from the token only on an account without a password**
(`User.isSsoBound`).
On a password account that address receives the password reset, so a provider must not
be able to move it.

### What a session may do

| Signed in by | Account holds `admin` | The session may |
|---|---|---|
| Password | either | everything the account may, as today |
| Public sign-in | no | everything the account may, as today (a promoted reader writes); what a reader may, when the account has a password and no longer holds that identity |
| Public sign-in, not unlocked | yes | what a reader may: the `comment` action only |
| Staff sign-in, or unlocked | yes | everything the account may |

- One class holds this rule, and it is evaluated **on each request** against the
  account's current roles. An account made admin while signed in publicly is limited at once.
- It binds every place that *allows* something: the UI security chain's authorities,
  `PressroomHandlerInterceptor`, `ApiSessionAuthFilter`, and `WeblogEditors` (drafts and
  private media). The builder sweeps every caller of `UserManager.checkPermission` and
  `WeblogPermission` and records which are gates and which only decide what to draw.
- Places that only *draw* (the Main Menu link, Edit links) keep asking about the account.
  The link has to be there to be clicked, and rendered pages are cached per username, so
  a page must not differ between a limited and an unlocked session.
- A check that cannot run means the session is limited. So does a session with no record of
  how it signed in.
- The session records how it signed in, and when it was unlocked. A session restored by the
  remember-me cookie counts as a password one: only a password sign-in sets that cookie, its
  signature covers the password, and it is off by default (`rememberme.enabled`).
- The rule only ever takes rights away. A reader promoted to author still signs out and in
  again to gain them, as today.
- API tokens, Basic on the token resource and MCP are not sessions and do not change.

### Unlocking

1. A limited session opens an admin page: a GET that the UI chain keeps for `admin` or
   `editor`, or that `PressroomHandlerInterceptor` would refuse for this reason. Instead of "access denied" it goes to
   the staff sign-in, carrying the return path through `ReturnPaths.sanitize`.
2. The request goes to `internal` with `kc_idp_hint=google`, PKCE, `state` and `nonce`,
   and returns to a callback path of its own.
3. It unlocks only if **both** hold: the row for `internal` and this `sub` belongs to the
   account already signed in, and the token's Google ID is one of that account's rows.
4. The session ID changes and the browser lands on the page that was asked for. The username
   stays the same throughout.

The unlock may have a filter and provider manager of its own; it need not share the public
sign-in's. A failure must not clear or replace the stored sign-in.

Anything else leaves the reader session exactly as it was and shows one page saying why,
with a "Try again" button. It never retries by itself, so there is no redirect loop:

- the account has no `internal` row: sign in with the password and connect it first;
- `internal` refused, or another person came back;
- Keycloak is not answering: use the password.

An API call from a limited session answers 401, as an expired session does. An admin tab left
open when the unlock ends must lead back through the unlock to the same screen, not to the
password form, and keep its local draft.

Unlocking ends with the session, when `internal` reports a sign-out, or after 10 hours,
`internal`'s own limit; the session is then a reader's again. The 10 hours are checked by
Pressroom on each request, not left to a call from Keycloak.

**Choosing it directly.** The author part of the login page gets a "Staff sign-in" link.
It goes straight to `internal`, finds the account by its `internal` row, and starts an
unlocked session. An unknown person is refused; it never creates an account.

### Connecting, once

On the Profile screen, for a session that signed in **with a password**:

- an administrator sees "Connect staff sign-in" (`internal`);
- any other password account sees "Connect Google sign-in" (the public sign-in).

Keycloak is asked for a fresh sign-in (`prompt=login`, `max_age=0`), so whoever was already
signed in there is not connected by accident. The rows for that issuer and for Google are
stored. The same place disconnects them. An API token can do neither.

**The reader account is merged** when the Google ID already belongs to one, as Jake's does.
The screen says so before it starts. Comments, saves, follows and reading history move to
the main account, duplicates collapse, the identity rows move, and the reader account is
deleted, all in one transaction. Moved comments then show the main account's name. It is
refused, and nothing changes, if the other account has a password, any role but `reader`,
a weblog membership or an entry. A Google ID therefore belongs to one account at a time: a
refused merge also refuses the connection, and says that the other account writes for a blog.

### Signing out

**From Pressroom:** end the session here first, whatever happens next. Then send the
browser through the sign-out address of each realm the session used, with its ID token,
`internal` before `accounts`, and back to the login page. A password session, or one on
Google directly, signs out as today.

**From Keycloak:** one back-channel address per realm. Keycloak posts a logout token when
a shared session ends.

- The token is checked in full: signature, issuer, audience, expiry, the logout event, a
  `sid` or `sub`, and no `nonce`. Anything else gets 400 and ends nothing.
- `accounts` ends the matching Pressroom session. `internal` removes the unlock, or ends
  a session that began at the staff sign-in.
- It is matched by `sid`, so the same person in another browser stays signed in. With
  only a `sub`, all of that person's sessions from that realm end.
- The two exact paths are exempt from CSRF: the caller is a server, and the signature is
  the credential. The body is size-limited.
- The ID tokens and `sid`s are kept with the session, in the app's memory only, and go when it
  does, by idling out too. A restart already ends every session.

A sign-out during an outage is missed; the session then ends by its 30 idle minutes.

### Settings

| Property | Meaning |
|---|---|
| `sso.oidc.*`, `sso.provider.label` | As today: the public sign-in |
| `sso.oidc.idp.hint` (new) | Sent as `kc_idp_hint`; `google` in production. Blank: not sent |
| `sso.internal.oidc.client.id`, `.client.secret`, `.discovery.uri` (new) | The staff sign-in. Off unless all three are set |

Each has its `PRESSROOM_...` variable. With the new ones blank, sign-in behaves as it does now,
**except that an administrator's account reached by a public sign-in is limited**.
Pressroom cannot make such an account before Connect exists; one made by hand in the database would be
locked out, so the runbook checks for it before the first deploy.

Google's mark shows when the issuer is Google **or** the hint is `google`. Without that the
button would lose it at the switch.

### Unchanged

Passwords, lockout, password reset, minting tokens with a password, and the rule that an
account made by a sign-in cannot be granted `admin`. Discovery stays lazy, so the blogs
start and serve while Keycloak is down.

## What the Keycloak server needs

In `backoffice`, as scripts with `--check` coverage. No upgrade, restart, Google Cloud or
edge-rule change.

1. `internal`: `google_sub` stored on the user at every Google sign-in; in the user profile,
   visible and editable by administrators only.
2. `internal`: client `pressroom`. Confidential, code flow only, PKCE `S256` required,
   `google_sub` in the ID token.
3. `accounts`: client `pressroom`, the same.
4. On both: the exact callback, the exact address after sign-out, and the back-channel
   logout address with the session ID included.
5. `accounts`: the back-channel address on the client `wikantik`, when the wiki has one.
6. The permanent Keycloak admin with two-factor replaces `bootstrap-admin`.
7. What was set by hand in `accounts` goes into a script.
8. jakemon: `BackofficeKeycloakDown` becomes critical.

Each connected person then signs in to `internal` with Google once, so that item 1 fills in.

To prove early: Keycloak on docker2 can reach the back-channel address through Cloudflare. If it
is challenged, use docker1's LAN address.

## Order of work

1. **Ship the code with today's settings.** Sign-in still goes to Google directly.
2. **Turn on the staff sign-in** (server items 1, 2, 4 and 6). It does not wait for the wiki: a
   direct Google sign-in already carries the Google ID. Jake connects and merges.
3. **Switch readers to `accounts`** (the remaining server items), once the wiki is live
   on it and signs out in both directions.

**Going back:** restore the earlier settings. The Google rows remain, so every account is
found, including those made or merged after the switch.

## Records and documents

- A new `SA-<n>` entry: a public product with an admin side may trust both realms; only
  `internal` may vouch for its administrators; people are matched by `google_sub`. It amends
  the "one realm per product" line in `backoffice/docs/onboarding-a-product.md`.
- The blogs' privacy policy: one sign-in account is used across the wiki and the blogs, and
  what it holds. "Delete my account" deletes the Pressroom account, **not** the
  Keycloak one, so the policy says how to ask for that.
- `docs/dev/sso.md` and `docker_deployment.md`.
- Log lines name the outcome and the Pressroom username. Never a claim, token, email or secret.

## Done when

Accounts

1. A reader from before the switch signs in through `accounts` and gets the same account,
   also after their email address changed at Google.
2. A new reader gets exactly one account, also with two sign-ins at once, and with no last name.
3. A sign-in whose email matches a password account does not touch that account.
4. A public or staff sign-in never changes the email address of a password account.
5. With the Google settings restored, readers from before and after the switch, and a
   merged account, all sign in to the same accounts.

Rights

6. An administrator signed in publicly gets reader rights only: a sweep over every secured
   controller, a session call to `/api/v1`, a draft and a private image are all refused.
7. Opening an admin page unlocks it and lands on that page. The same page's rendered blog
   HTML is byte-identical before and after.
8. A different Google account, an unconnected account, a disabled account and an unknown
   `internal` person do not unlock anything, and the reader session survives.
9. A refused unlock stops at the explanation page. No loop.
10. Granting `admin` to an account with an open public session limits that session at its next request.
11. After 10 hours an unlocked session is a reader's again, and an admin tab still open returns
    to its screen through the unlock.
12. A promoted reader who is not an administrator still writes, with no `internal` account.

Connecting

13. Only a password session can connect or disconnect; a token cannot. The password works afterwards.
14. The merge moves comments, saves, follows and history once each and removes the reader
    account. A refused or failed merge changes nothing.

Signing out

15. Signing out of Pressroom ends the session here even with Keycloak down; otherwise the next
    sign-in at each realm the session used goes to Google again.
16. A valid logout token ends the right session in every tab, and not the same person's other browser.
17. A forged, expired, wrongly addressed or `nonce`-carrying token ends nothing.
18. An `internal` logout removes the unlock and keeps the reader session.

Operation

19. With Keycloak down the blogs serve, password sign-in works, and both sign-in links say so.
20. With the new settings blank, today's sign-in tests pass unchanged.
21. No secret, token or email appears in any log line.

Criteria 1, 7, 8, 15, 16 and 18 also run in a browser against a real Keycloak with both realms and a
third realm standing in for Google, at both context paths. The test harness creates its own realms,
so the tests do not wait for the `backoffice` scripts.

## Left to the builder

Class names and paths; whether to use Spring Security's own back-channel support or a small
endpoint; how sessions are found by `sid`; how the second sign-out address is remembered
between redirects; the wording on screen, within the design system.
