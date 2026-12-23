# Two-Realm Sign-In Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Readers sign in through Keycloak's `accounts`; an administrator's session unlocks admin through `internal` when the admin area is opened.

**Architecture:** An identity table lets one account hold several provider identities. A filter replaces a limited session's `Authentication` with a reader-only one on each request, and every gate asks for that type. One extra filter handles the staff callback, unlock and connect; Spring's `oauth2Login` keeps the public sign-in.

**Tech Stack:** Java 25, Spring Boot 4.2 / Spring Security 7, EclipseLink + native SQL, PostgreSQL 19, React/TypeScript admin, Selenide ITs with Keycloak.

**Spec:** `docs/superpowers/specs/2026-12-22-two-realm-sign-in-design.md`. Read it first; "criterion N" below is its "Done when" list. Also read `docs/dev/sso.md`, "Hazards found while building it".

## Global Constraints

- Test first; see it fail for the expected reason. Zero compiler warnings, PMD, CPD, SpotBugs. Coverage floors only go up; about 90% on changed lines.
- One Maven build at a time: run the busy check in `CLAUDE.md` first. An agent may commit its own work on `master`; **no agent pushes, deploys, or contacts docker1, docker2 or auth.wikantik.com**.
- Never match an account by username or email. Never log a claim, token, email or secret. Decision paths fail closed.
- Anything ending a request inside the security chain releases the persistence session exactly once (`PersistenceSession.release`).
- Name every `@RequestParam`/`@PathVariable`. New message keys go in every bundle. No code assumes a context path.
- With every new setting blank, today's sign-in tests pass unchanged (criterion 20).
- Unlock lifetime: 10 hours. Scope stays `openid profile email`; PKCE on every request.

## Review Focus

1. A reader's second click on an old callback URL (Back button) after unlocking: no error page loop, session kept. Pinned in Task 3.
2. Two tabs opening admin at once, so two unlocks are in flight: at least one lands on its page and neither ends the session. Task 3.
3. Connecting a Google account that is already connected to this same account: succeeds quietly, no duplicate row. Task 4.
4. Merging when both accounts saved the same entry or follow the same blog: one row remains, no constraint error. Task 4.
5. Signing out after the session has already idled out: lands on the login page, no error. Task 5.

## Names used throughout

Package `com.wikantik.pressroom.ui.core.security.sso` unless stated.

| Name | What it is |
|---|---|
| `SsoSettings.PUBLIC_ID = "oidc"` (the existing `REGISTRATION_ID`), `SsoSettings.STAFF_ID = "internal"` | Registration ids |
| `business.sso.SsoIdentityStore` | Rows of `pressroom_sso_identity` |
| `SessionRights`, `LimitedAuthentication` | The rule, and the marker the gates test for |
| `SsoUnlock(String userName, Instant at, String idToken, String sid)` | Serializable session attribute `pressroom.sso.unlock` |
| `SsoCeremony(Kind kind, String userName, String returnPath)`, `Kind {STAFF_SIGN_IN, UNLOCK, CONNECT}` | What a non-ordinary round trip is for; session attribute `pressroom.sso.ceremony` |

---

### Task 1: Identities

**Files:**
- Create: `bin/db/migrations/V070__sso_identity.sql`, `app/src/main/java/com/wikantik/pressroom/business/sso/SsoIdentityStore.java` (native SQL, the pattern of `business/reader/ReaderStore`)
- Modify: `ReaderClaims`, `ReaderAccounts`, `UserManager`/`JPAUserManagerImpl` (`getUserBySsoIdentity`, `addReader`), `User.orm.xml`
- Test: `SsoIdentityStoreTest` (real PostgreSQL), `ReaderAccountsTest`, `ReaderClaimsTest`, a migration backfill test beside the existing migration tests

**Interfaces — Produces:**
- `SsoIdentityStore`: `Optional<String> findUserId(String issuer, String subject)`; `List<SsoIdentity> of(String userId)`; `void add(String userId, String issuer, String subject)` (no-op when that account already holds the row; throws `WebloggerException` when another does); `void remove(String userId, String issuer)`; `void moveAll(String fromUserId, String toUserId)`. `record SsoIdentity(String issuer, String subject)`.
- `ReaderClaims.googleSubject()`: the `sub` when the issuer is `https://accounts.google.com`, else the `google_sub` claim, else null.

Table: `issuer varchar(255)`, `subject varchar(255)`, `user_id varchar(48)` FK to `pressroom_user(id)` `ON DELETE CASCADE`, `created timestamptz default now()`; primary key (issuer, subject); index on `user_id`. Idempotent; backfills from `sso_issuer`/`sso_subject` with `ON CONFLICT DO NOTHING`.

- [ ] **Step 1: Failing tests**
  - `theMigrationCopiesEveryBoundAccountOnce`: a bound user gets one row; running the file twice still leaves one.
  - `aKnownIdentitySignsInItsAccount`.
  - `aReaderFromBeforeTheMoveIsFoundByGoogleSub`: stored `(https://accounts.google.com, g-1)`; claims from `https://auth.example/realms/accounts`, sub `k-1`, `google_sub` `g-1`, a **different email**: same user, `created` false, and both rows now exist.
  - `aNewReaderGetsBothRowsAndTheGooglePairInTheColumns`: `ssoIssuer`/`ssoSubject` equal the Google pair, so the previous release finds the account; with no `google_sub` they equal the token's own pair.
  - `anEmailMatchingAPasswordAccountTouchesNothing`: a new reader is made; the password account is unchanged.
  - `aPasswordAccountsEmailIsNeverRefreshed`: a password account holding a row signs in with a new email: address unchanged. A reader's still changes.
  - `aDisabledOrAgentAccountIsRefusedWhenFoundByGoogleSub`: refused, no row added.
  - `twoFirstSignInsAtOnceMakeOneAccount`; `aMissingNameStillSignsIn`.
- [ ] **Step 2:** `mvn -pl app test -Dtest='SsoIdentityStoreTest,ReaderAccountsTest,ReaderClaimsTest'`. Expected: compile failure, then assertion failures.
- [ ] **Step 3:** Implement. `getUserBySsoIdentity` reads the table. `User.isSsoBound` does not change.
- [ ] **Step 4:** The same command passes, then the whole `mvn -pl app test`.
- [ ] **Step 5:** Commit `feat(sso): an account may hold several provider identities`.

### Task 2: What a session may do

**Files:**
- Create: `SessionRights.java`, `LimitedAuthentication.java`, `SessionRightsFilter.java`, `SsoUnlock.java`
- Modify: `boot/SecurityConfig.java`, `ui/restapi/auth/ApiSessionAuthFilter.java`, `ui/controllers/PressroomHandlerInterceptor.java`, `ui/rendering/servlets/WeblogEditors.java`
- Test: `SessionRightsTest`, `SessionRightsFilterTest`, `LimitedSessionSweepTest` (modelled on `ReaderRefusalSweepTest`), `ApiSessionAccessTest`, `WeblogEditorsTest`

**Interfaces:**
- Produces: `Authentication SessionRights.effective(Authentication auth, HttpSession session)`; `static boolean SessionRights.isLimited(Authentication auth)` (`auth instanceof LimitedAuthentication`); `SessionRights.LIFETIME = Duration.ofHours(10)`; a `Clock` constructor parameter.
- `LimitedAuthentication` keeps the principal, name and details of the original (so `Caller` still says SESSION) and has the one authority `reader`.

The rule:

| Authentication | Result |
|---|---|
| `UsernamePasswordAuthenticationToken`, `RememberMeAuthenticationToken` | unchanged |
| `OAuth2AuthenticationToken`, account does not hold `admin` | unchanged |
| the same, account holds `admin`, valid `SsoUnlock` for that username younger than `LIFETIME` | the account's **current** roles as authorities |
| the same, no valid unlock | `LimitedAuthentication` |
| any other authenticated type; or the role lookup throws | `LimitedAuthentication` |

`SessionRightsFilter` runs directly after `CredentialStampFilter` in the UI chain; `ApiSessionAuthFilter` applies the same method before `mayUseApi`. The replacement is for the request only and is never saved to the session.

- [ ] **Step 1: Failing tests**
  - One test per row of the table, plus `anUnlockForAnotherUsernameDoesNotCount`, `anUnlockOfTenHoursIsOver` (at exactly `LIFETIME`), `grantingAdminLimitsAnOpenPublicSessionAtOnce` (criterion 10).
  - `theStoredSignInIsNotReplaced`: after the filter, the session's saved context still holds the original.
  - `aLimitedSessionReachesOnlyCommentHandlers`: sweep every `UISecurityEnforced` controller; only those asking for nothing beyond the global `comment` action and no weblog are allowed (criterion 6).
  - A limited session on `GET /api/v1/me` answers 401 with problem code `session.limited`; an anonymous one keeps today's code.
  - A limited session sees neither a draft preview nor a private image, though its account may edit the weblog.
  - `aPromotedReaderStillWrites` (criterion 12).
- [ ] **Step 2:** Run them. Expected: compile failure, then failures.
- [ ] **Step 3:** Implement. Sweep every caller of `checkPermission` and list each in the commit message as *gate* or *draws only*. Gates refuse a limited session; drawing code stays as it is, because pages are cached per username.
- [ ] **Step 4:** `mvn -pl app test` passes.
- [ ] **Step 5:** Commit `feat(sso): a public sign-in never carries admin rights`.

### Task 3: The staff sign-in and the unlock

**Files:**
- Create: `SsoCeremony.java`, `SsoCeremonyFilter.java`, `StaffSignIns.java`, `UnlockRedirectHandler.java`, `ui/controllers/core/AdminLockedController.java`, its JSP and tile
- Modify: `SsoSettings`, `LazyOidcClientRegistrationRepository` (takes its registration id), `PressroomAuthorizationRequestResolver`, `SsoStartFilter`, `SsoPaths`, `SsoConfig`, `SecurityConfig`, `SignInMark`, `Login.jsp`, `pressroom.properties`, message bundles
- Modify (admin app): `api/client.ts`, `session/store.ts`, `session/SessionExpiredBar.tsx`
- Test: `SsoCeremonyFilterTest`, `StaffSignInWiringTest` (a full round trip, as `SsoLoginWiringTest`), `AdminLockedControllerTest`, `SsoSettingsTest`, `SessionExpiredBar.test.tsx`

**Interfaces:**
- Consumes: Task 1's store and `googleSubject()`; Task 2's `SsoUnlock`, `SessionRights.isLimited`, problem code `session.limited`.
- Produces: settings `sso.oidc.idp.hint`, `sso.internal.oidc.client.id`, `sso.internal.oidc.client.secret`, `sso.internal.oidc.discovery.uri`; `SsoSettings.staffFromConfig()`, `idpHint()`; `SsoPaths.STAFF_CALLBACK = "/pressroom-ui/sso/internal/callback"`; `SsoPaths.LOCKED = "/pressroom-ui/admin-locked.rol"`; start parameters `via=staff` and `connect=1`.

Behaviour the signatures do not say:
- `SsoCeremonyFilter` sits before `OAuth2LoginAuthenticationFilter`. It handles `STAFF_CALLBACK` always, and `CALLBACK` only when the session holds a `CONNECT` ceremony. It has a provider manager of its own and never touches the stored sign-in except on `STAFF_SIGN_IN`.
- `via=staff` is `UNLOCK` for a limited session, otherwise `STAFF_SIGN_IN`. The staff request always sends `kc_idp_hint=google`; the public one sends `sso.oidc.idp.hint` when set.
- `UNLOCK` succeeds only when the row `(staff issuer, sub)` belongs to the signed-in account **and** `(https://accounts.google.com, google_sub)` is one of its rows. It then sets `SsoUnlock` and changes the session id.
- `STAFF_SIGN_IN` finds the account by its staff row only, never creates one, and sets `SsoUnlock`.
- `UnlockRedirectHandler`: a limited session's GET accepting `text/html`, refused by the UI chain or the interceptor, goes to `start?via=staff&return=<path and query>`; to `LOCKED` directly when the staff sign-in is off or the account has no staff row. Any other refusal behaves as today.
- `LOCKED` takes `reason` = `not_connected`, `refused`, `unavailable` (anything else shows as `refused`), shows "Try again" with the return path, and never redirects by itself.
- `isGoogle()` is also true when the hint is `google`.
- On `session.limited` the admin app's bar links to the current address itself, not the login page.

- [ ] **Step 1: Failing tests**
  - `openingAnAdminPageUnlocksItAndLandsThere` (criterion 7), with a query string in the path.
  - `aDifferentGoogleAccountDoesNotUnlock`, `anUnconnectedAccountDoesNotUnlock`, `aDisabledAccountDoesNotUnlock`, `anUnknownStaffPersonIsRefused`: each ends at `LOCKED` or the login page with its reason, and the same session still reads as the reader (criterion 8).
  - `aRefusedUnlockIsNotRetried` (criterion 9); `keycloakDownSaysUnavailable` (criterion 19).
  - `anOldCallbackAfterUnlockingKeepsTheSession` and `twoUnlocksAtOnceBothLeaveASession` (Review Focus 1, 2).
  - `theStaffRequestCarriesTheHintPkceStateAndNonce`; `theHintIsAbsentWhenBlank`; `eachRealmReturnsToItsOwnCallback`.
  - `staffSettingsNeedAllThree`; `withThemBlankTheStaffPathsAnswer404` (criterion 20).
  - `noSecretTokenOrEmailIsLogged`, through `SsoLogCapture.everyLogger()`, on success and refusal (criterion 21).
  - Admin app: a 401 with `session.limited` links to the current address; a plain 401 to the login page.
- [ ] **Step 2:** Run them. Expected: failures.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** `mvn -pl app test` and the frontend tests pass.
- [ ] **Step 5:** Commit `feat(sso): open admin through the staff realm`.

### Task 4: Connect and merge

**Files:**
- Create: `business/sso/ReaderMerge.java`, `ui/restapi/v1/MeSignInsApi.java`, a `ConnectedSignIn` part of the admin app's Profile screen
- Modify: `SsoCeremonyFilter`, `SsoStartFilter`, message bundles, `docs/api` and the OpenAPI expectations
- Test: `ReaderMergeTest` (real PostgreSQL), `MeSignInsApiTest`, `SsoConnectWiringTest`, `ConnectedSignIn.test.tsx`

**Interfaces — Produces:**
- `ReaderMerge.merge(User reader, User target)` throws `MergeRefused`; joins the caller's transaction.
- `GET /api/v1/me/sign-ins` → `{"offered":"staff"|"public"|null,"label":"…","connected":true|false}`; `DELETE /api/v1/me/sign-ins/{kind}` → 204.

Behaviour: an account holding `admin` is offered `staff`; another password account `public`; an account with no password nothing. Connecting and disconnecting need a `UsernamePasswordAuthenticationToken` session, not remember-me and not a token (403). The request adds `prompt=login` and `max_age=0`. The ceremony's username must still be the signed-in one at the callback. Disconnecting removes that issuer's row, and the Google row when no other row is left. Results return to the Profile screen as `?signin=connected|merged|taken|failed`.

Merge: refuse if the reader account has a password, any role but `reader`, a weblog membership or an entry. Otherwise move comments (`author_id`), saves, follows and reads (`ON CONFLICT` keep one; for reads the newest `read_at`, then the 500 limit), then the identity rows, then remove the account. Afterwards evict the shared cache and expire the weblogs whose comments moved.

- [ ] **Step 1: Failing tests**
  - `mergeMovesEverythingOnce`, with an entry saved, a blog followed and a post read by **both** (Review Focus 4); the reader account is gone and the main account's name shows on the comment.
  - `aReaderWhoWritesIsNotMerged`: one case each for role, membership, entry and password; every table is unchanged.
  - `aFailureHalfWayChangesNothing` (criterion 14).
  - `connectingStoresBothRowsAndThePasswordStillWorks`; `connectingTheSameIdentityAgainIsQuiet` (Review Focus 3); `anIdentityOfAnotherPasswordAccountIsTaken`.
  - `onlyAPasswordSessionMayConnect`: public, staff, remember-me and token are each refused (criterion 13).
  - `aConnectWhoseSessionChangedPersonFails`.
  - Profile: the staff offer for an administrator, the public one for an author, nothing for a reader-made account; the merge notice is shown before the link.
- [ ] **Step 2:** Run them. Expected: failures.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** `mvn -pl app test` and the frontend tests pass.
- [ ] **Step 5:** Commit `feat(sso): connect a sign-in to a password account`.

### Task 5: Signing out at the provider

**Files:**
- Create: `SsoSignOut.java`, `SsoSignedOutFilter.java`
- Modify: `ui/controllers/core/RedirectController.java`, `SsoPaths` (`SIGNED_OUT = "/pressroom-ui/sso/signed-out"`), `SecurityConfig`
- Test: `SsoSignOutTest`, `RedirectControllerTest`

**Interfaces — Produces:** `List<String> SsoSignOut.addresses(Authentication auth, HttpSession session)`: staff first, then public; empty for a password session or a provider with no `end_session_endpoint` (Google). Never throws. Each address carries `id_token_hint`, `client_id` and `post_logout_redirect_uri` = the Absolute URL plus `SIGNED_OUT`.

`logout.rol` collects the addresses, ends the session exactly as `logout-redirect.jsp` does now, then goes to the first. A second address waits in a fresh session attribute that `SIGNED_OUT` reads once; with none waiting it goes to the login page. The signed-in lookup uses the stored sign-in, not the limited copy.

- [ ] **Step 1: Failing tests:** `aPasswordSessionSignsOutAsToday`; `googleDirectlySignsOutAsToday`; `anUnlockedSessionEndsStaffThenPublic`; `aLimitedSessionEndsPublicOnly`; `theSessionEndsEvenWhenTheAddressCannotBeBuilt` (criterion 15); `signingOutTwiceLandsOnTheLoginPage` (Review Focus 5); `theWaitingAddressIsUsedOnce`.
- [ ] **Step 2:** Run them. Expected: failures.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** `mvn -pl app test` passes.
- [ ] **Step 5:** Commit `feat(sso): signing out ends the provider's session too`.

### Task 6: Sign-out calls from Keycloak

**Files:**
- Create: `SsoSessionIndex.java` (an `HttpSessionListener`), `BackChannelLogoutFilter.java`, `LogoutTokens.java`
- Modify: `SsoSuccessHandler`, `SsoCeremonyFilter`, `SecurityConfig` (CSRF exemption for the two exact POST paths), `SsoPaths` (`BACKCHANNEL_PUBLIC = "/pressroom-ui/sso/backchannel/public"`, `BACKCHANNEL_STAFF = "/pressroom-ui/sso/backchannel/staff"`)
- Test: `LogoutTokensTest`, `BackChannelLogoutFilterTest`, `SsoSessionIndexTest`

**Interfaces — Produces:** `SsoSessionIndex.register(HttpSession, String issuer, String sub, String sid)`; `Set<HttpSession> find(String issuer, String sub, String sid)` (by `sid` when present, else by `sub`); `record LogoutTokens.Logout(String issuer, String sub, String sid)`.

A valid token: signed by a key of that realm, exact issuer, audience contains that client id, not expired, `iat` present, the event `http://schemas.openid.net/event/backchannel-logout`, `sub` or `sid`, no `nonce`. Answers: 200 when valid, whether or not a session matched; 400 otherwise; both `no-store`. Body limit 16 KB. The public path invalidates the sessions. The staff path removes `SsoUnlock`, and invalidates a session whose own sign-in was the staff one.

- [ ] **Step 1: Failing tests**
  - One refusal each: wrong key, `alg: none`, wrong issuer, wrong audience, expired, no event, with `nonce`, neither `sub` nor `sid`, an ID token sent as a logout token. Each answers 400 and ends nothing (criterion 17).
  - `aLogoutEndsThatBrowserOnly`: two sessions, same `sub`, different `sid` (criterion 16); `withOnlyASubAllOfThemEnd`.
  - `aStaffLogoutKeepsTheReaderSession` (criterion 18); `aStaffLogoutEndsAStaffSignIn`.
  - `anEndedOrIdleSessionLeavesTheIndex`; `theSessionIsStillFoundAfterItsIdChanges`.
  - `otherPostsStillNeedCsrf`: a path one character longer is refused.
- [ ] **Step 2:** Run them. Expected: failures.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** `mvn -pl app test` passes.
- [ ] **Step 5:** Commit `feat(sso): end sessions when Keycloak reports a sign-out`.

### Task 7: Browser tests against two realms

**Files:**
- Create: realm files `google-it-realm.json`, `accounts-it-realm.json`, `internal-it-realm.json` beside `pressroom-it-realm.json`; `TwoRealmSignInIT.java`
- Modify: `it-selenium/pom.xml`, `pressroom-it.properties`, `support/PressroomIT.java`, `docs/dev/browser-its.md`

`google-it` stands in for Google: both realms broker to it under the alias `google`, store its `sub` as `google_sub`, and `internal-it` signs in existing accounts only. Pin the image to Keycloak 26.8.4, production's version. Keep `pressroom-it` for the existing ITs if the public provider can stay on it; otherwise move them and say so in the report. The harness builds everything itself.

- [ ] **Step 1:** Write `TwoRealmSignInIT` for criteria 1, 7, 8, 15, 16 and 18, one test each, plus connect-and-merge through the Profile screen.
- [ ] **Step 2:** `mvn verify -Pit -Dit.test=TwoRealmSignInIT`, then with `-Dit.context.path=pressroom`. Expected: both pass; fix what they find in the owning class, with a unit test.
- [ ] **Step 3:** The full `mvn verify -Pit` passes.
- [ ] **Step 4:** Commit `test(sso): two realms in a real browser`.

### Task 8: Documents and the final gate

**Files:** `docs/dev/sso.md`, `docs/dev/admin-ui.md`, `docker_deployment.md`, `docs/legal/blog-privacy-policy.md`, `CLAUDE.md` (the JSP list), `.env` example if there is one, release notes draft

- [ ] **Step 1:** Rewrite `sso.md` to describe what was built: the rights rule, ceremonies, sign-out and new hazards. Give `docker_deployment.md` the spec's three-step order, the settings, the exact addresses for each Keycloak client, and how to go back.
- [ ] **Step 2:** Privacy policy: one sign-in account across the wiki and the blogs, what it holds, and that deleting the blog account does not delete it, with how to ask.
- [ ] **Step 3:** `mvn clean verify` and the diff-coverage script pass, with `cwebp` off `PATH` for the floors.
- [ ] **Step 4:** Commit `docs(sso): two-realm sign-in`.

The top-level session then writes the `SA-<n>` decision entry and files the field report.

## Separate track: `backoffice`

Its own repository and rules; it shares no build with the tasks above. Scripts for the spec's
server items 1 to 4 and 7, `--check` coverage for them, and docs. Proven on that repository's
local test stack only. Applying them to docker2 is a separate step that needs Jake's go, as do
items 5, 6 and 8.
