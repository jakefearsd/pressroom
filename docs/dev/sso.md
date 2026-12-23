# Sign-in through a provider (SSO)

Two OpenID Connect providers can stand beside the password:

- **The public sign-in** (registration `oidc`): Google, or a Keycloak realm that brokers Google (`accounts`). It
  creates and signs in readers.
- **The staff sign-in** (registration `internal`): the Keycloak realm `internal`. It is the only provider that vouches
  for an administrator. Off unless configured, and it needs the public one.

Passwords go on working for every account that has one, whatever Keycloak does.

Code: `ui/core/security/sso/`, `business/sso/`, `boot/SsoConfig.java`, `boot/SecurityConfig.java`. Production setup:
`docker_deployment.md`, "Reader sign-in (Google)" and "Two-realm sign-in (Keycloak)". Specs:
`docs/superpowers/specs/2026-10-11-reader-sign-in-design.md` and `2026-12-22-two-realm-sign-in-design.md`.

## Configuration

| Property | Env var | Default |
|---|---|---|
| `sso.oidc.client.id` | `PRESSROOM_SSO_OIDC_CLIENT_ID` | empty |
| `sso.oidc.client.secret` | `PRESSROOM_SSO_OIDC_CLIENT_SECRET` | empty |
| `sso.oidc.discovery.uri` | `PRESSROOM_SSO_OIDC_DISCOVERY_URI` | Google's `/.well-known/openid-configuration` |
| `sso.provider.label` | `PRESSROOM_SSO_PROVIDER_LABEL` | `Google` |
| `sso.oidc.idp.hint` | `PRESSROOM_SSO_OIDC_IDP_HINT` | empty: no `kc_idp_hint` sent |
| `sso.internal.oidc.client.id` | `PRESSROOM_SSO_INTERNAL_OIDC_CLIENT_ID` | empty |
| `sso.internal.oidc.client.secret` | `PRESSROOM_SSO_INTERNAL_OIDC_CLIENT_SECRET` | empty |
| `sso.internal.oidc.discovery.uri` | `PRESSROOM_SSO_INTERNAL_OIDC_DISCOVERY_URI` | empty |

- **The public sign-in is on** when its id and secret are both non-blank (`SsoSettings.enabled`). With it off there is
  no `SsoLogin` bean, `SecurityConfig` adds nothing to the chain, and every sign-in path answers 404.
- **The staff sign-in is on** when all three of its values are set. A blank discovery value must not fall back to
  Google, or anyone with a Google account would be staff. Off, `start?via=staff` and its other paths answer 404.
- **It is off too, with one ERROR at startup, while its issuer is the public sign-in's or Google**
  (`SsoSettings.staffIssuerIsPublic`). Either vouches for the public. The comparison is of the configured text: the
  public realm under another name (a host alias, `http` for `https`) passes it. What stops that is Keycloak's fixed
  hostname: the issuer Keycloak then names in its discovery document is not the one configured, and discovery fails.
- A discovery value may be the issuer or the full discovery address. The scope is `openid profile email`, client
  authentication `client_secret_basic`.
- `SsoSettings`, `SsoConnections` and `ReaderAccounts` are always beans. Every OAuth2 bean lives in
  `SsoConfig.SsoEnabledConfig`.

**Discovery is lazy.** `LazyOidcClientRegistrationRepository` builds a registration on first use: three attempts, a
cached success, never blocking startup. Anybody can start a sign-in, on the threads that serve the blogs, so a provider
that is down or silent may not hold many: one request asks, the others wait a second at most, a failure that took over
2 seconds is not tried again at once, and after any failure every sign-in answers `unavailable` for 10 seconds without
asking. `OidcDiscoverySelfCheck` asks each configured provider once the application is up, on a thread of its own, and
only logs: INFO "OIDC discovery reachable" on success. The metadata must name the issuer that was asked
(`SsoHttp.discover`), or a provider could have another's tokens believed.

**Every call to a provider is given up after a few seconds** (`SsoHttp`; the keys and `LogoutTokens` 2 seconds): discovery,
the token, the user info and the keys. Spring's defaults wait for half a minute or for ever. `SsoTimeoutsTest` runs the
production wiring against a server that never answers. A new call belongs in `SsoHttp`.

**The log** is the logger `pressroom.sso`, in `pressroom.log` and on the console (`LogRoutingTest`), so `docker compose
logs app` shows it. One INFO per sign-in, one WARN per refusal or failure with its code and reason, both usernames of a
merge. Never an email address, a token or a secret; a cause is named by its classes (`CauseChain`), never by its message.

## The public sign-in

1. `/pressroom-ui/sso/start?return=<path>` (`SsoStartFilter`, GET only, inside the UI security chain) checks that the
   Absolute URL is set and the registration resolves, keeps the sanitised return path in the session, and redirects to
   `/pressroom-ui/sso/authorize/oidc`. When it cannot, it goes to `/pressroom-ui/login.rol?sso=unavailable`.
2. Spring's `oauth2Login()` sends the browser to the provider with `state`, `nonce` and PKCE.
   `PressroomAuthorizationRequestResolver` sets the redirect address, and `kc_idp_hint` when configured.
3. The provider returns to `/pressroom-ui/sso/callback`. Spring checks `state`, exchanges the code, checks the ID token.
4. `ReaderOidcUserService` hands the claims to `ReaderAccounts.signIn`. The principal (`PressroomOidcUser`) has the
   **Pressroom username** as its name and the account's stored roles as authorities. Nothing in a token grants a role.
5. `SsoSuccessHandler` redirects to the return path, or to `/`. `SsoFailureHandler` goes to the login page with
   `?sso=failed`, `?sso=refused` or `?sso=no_google_id`.
   An answer to a request that the session no longer holds (a second tab has made one since, or the Back button) is no
   failure of the person's: whoever is signed in goes on, and anybody else is sent to start again, but never twice in a
   row (`SsoFailureHandler.startOver`).

- **A sign-in starts on the Absolute URL's host.** On any other scheme, host or port, the start first redirects to
  itself there, before touching the session. The provider returns the browser to the Absolute URL's host, where a
  session begun on `http://blog-host.lan:8080` does not exist.
- **The callback is built from the Absolute URL** (`site.absoluteurl` in Configuration, else
  `PRESSROOM_SITE_ABSOLUTEURL`; `SsoConfig.configuredAbsoluteUrl`), never from the address the first request happened to
  use, which `InitFilter` keeps.
- **`ReturnPaths.sanitize`** accepts only a path under the context path, at most 2000 characters, not starting `//` or
  `/\`, with no control character.
- **The password form returns too.** `login.rol?return=` puts an acceptable path into the hidden field `return` and into
  the provider button. `ReturnPathLoginSuccessHandler` prefers it to the saved request, else `login-redirect.rol`.
- There is no remember-me for a provider's sign-in.
- **A refused sign-in leaves the browser signed in at the provider**, and the next click would bring the same person back.
  So the refusal carries the ID token (`RefusedAtHome`), which is kept for signing out, and marks the session
  (`PressroomAuthorizationRequestResolver.ASK_WHO`): the next public sign-in from it sends `prompt=login`, or
  `select_account` to Google itself. The mark is used up by that one request, and nothing retries by itself, so there is
  no loop. A sign-in that was cancelled or failed is no refusal and does neither.
- **Every public and password sign-in drops the unlock the session holds** (`SsoUnlock.forget`, beside
  `SsoSignOut.forget`): it may be another person's. A staff sign-in replaces it. A new way of signing in calls both.

## Which account an identity belongs to

An account may hold several identities. `pressroom_sso_identity` (V070; issuer and subject are its primary key, and rows
go with their account) says which account each belongs to. `business.sso.SsoIdentityStore` is its only reader and
writer, in native SQL. The columns `sso_issuer` and `sso_subject` of V030 stay: set, they mean that a sign-in made the
account and it has no password (`User.isSsoBound`). A password account may hold rows with both columns null.

- **The lookup is by identity only** (`UserManager.getUserBySsoIdentity`: the table, else the two columns), disabled
  accounts included. Never by username or email: an email claim is not an identity, and matching it would let a
  provider's account take over an author who shares the address.
- **First match wins** (`ReaderAccounts`): the token's issuer and subject; else the Google id under
  `https://accounts.google.com`; else a new reader. The Google id (`ReaderClaims.googleSubject`) is `sub` from Google
  itself and the claim `google_sub` from any other provider. Blank, not a string or over 255 characters counts as absent.
- **Where the hint is `google`, nobody new is made without a Google id** (`ReaderAccounts.NO_GOOGLE_ID`): it may be a
  reader who is known by it, and a new account would be their second. The realm copies the id only on the way from
  Google, so a session older than its mapper lacks it. The login page says so (`no_google_id`), and the next attempt asks
  the realm for a fresh sign-in, which fills it in. An account found by its own pair signs in without one.
- **The account found gains the rows it lacks**, in the same transaction and only when it was not refused: the token's
  pair, and Google's when it has none and no other account holds it. A new reader gets both, and **Google's pair in the
  columns**. So going back to Google as the provider, or to a release without the table, still finds every reader.
- **Refused**: a disabled account (no replacement is made), an agent, an email that is missing, blank or over 255
  characters, and an `email_verified` that is not exactly the boolean `true`.
- **`addReader`, not `addUser`.** `addUser` grants `editor` to everyone and `admin` to the first user under
  `users.firstUserAdmin`. `addReader` grants `reader` only. The username is `reader-` and 10 random characters, never
  from a claim. The password is a marker that no input matches (`User.SSO_PASSWORD_MARKER`).
- The display name follows the account page's rule (`business/comments/DisplayNames`, `docs/dev/comments.md`): the
  `name` claim, else the email's local part, else `Reader`, else the username.
- Two first sign-ins at once: the unique indexes decide. The loser's write fails, it releases the persistence session and
  looks again.
- Later sign-ins refresh the email of an `isSsoBound` account only: a password account's address receives its password
  reset. Behind Keycloak the claim is the realm's own copy, taken at the first sign-in (mapper sync mode `IMPORT`), so
  **an address changed at Google does not arrive** until it is changed in the realm. The account is the same either way.
- **`getUserByEmail` finds local accounts only.** Forgot-password uses it, so a reader who shares an author's address
  cannot capture the author's reset.

### Passwords and administration

An account that a sign-in made never gets a password: `PressroomUserDetailsService`, forgot-password, reset-password, the
Users screen and Profile all refuse (`User.isSsoBound`). The Users screen marks it "Signs in with Google", can disable it,
and can grant `editor` ("Can write"); granting `admin` is refused (`userAdmin.error.ssoAdmin`). An administrator who
wants both has a password account and connects a sign-in to it.

**A promoted reader must sign out and in again**: authorities are the roles read at sign-in, and promotion ends no
session. It writes in the UI only: it has no password, so it cannot mint an API token.

## The reader role

`role.action.reader=comment`: a reader holds the global `comment` action, and `comment` implies no other
(`GlobalPermission.implies` fails closed). It reaches the comment endpoints, the reader-state endpoint and the account
page. The interceptor's default (`login`) refuses a reader everywhere else (`ReaderRefusalSweepTest` sweeps every secured
UI controller). The API accepts a session only for `admin` or `editor` (`ApiSessionAuthFilter`), and Members -> Invite
refuses a reader-only account.

**A weblog permission ignores global roles**, and unticking "Can write" revokes `editor` only, so a demoted reader keeps
its memberships. Private media (`MediaResourceServlet.requesterMayEditWeblog`) therefore needs the global `login` action
as well as the permission. "Main Menu" and the admin top bar follow the same global check.

## What a session may do

An administrator who signs in through a provider has a reader's rights until the staff sign-in unlocks the session.
`SessionRights` holds the rule and is asked on every request, of the account's roles as stored now:

| Sign-in | Runs as |
|---|---|
| password, remember-me | itself |
| public or staff, account with a password that does not hold that identity (an administrator's staff sign-in goes by its unlock alone) | `LimitedAuthentication` |
| public or staff, account without the global `admin` action | itself, less any role revoked since the sign-in; a role granted since is not added |
| public or staff, administrator, `SsoUnlock` for that username under 10 hours old, and the account still has the connection that gave it | the account's current roles |
| public or staff, administrator, otherwise | `LimitedAuthentication`: same principal and details, authority `reader` |
| any other type, or roles or rows that cannot be read | `LimitedAuthentication` |

- **Two filters apply it**: `SessionRightsFilter` (UI chain, after `CredentialStampFilter`) and `ApiSessionAuthFilter`,
  whose 401 for a limited session is `session.limited`. The result is for the request only. **Never set it on the
  context in place**: that context is the object the session holds, so the change would be saved. Put a new one there.
- **A limited session reaches only a handler that asks for no weblog and for at most the global `comment` action.** The
  interceptor refuses it everything else, whatever the account may do.
- **Disconnecting the staff sign-in ends every unlock it gave**, at each session's next request, and connecting again
  brings none back, the same identity or another. `SsoUnlock` records the staff subject and the row's `created`, and the
  row must still have exactly that value. It is the database's clock, so it is **compared for equality only, never with a
  time from here**: a small skew cannot matter.
- **Disconnecting the public sign-in limits the sessions it signed in**, for an account with a password. One without
  cannot disconnect, and is not asked. Every public sign-in writes its row before it succeeds
  (`ReaderAccounts.recordIdentities`), an account found by the columns included, so nobody is limited for a missing row.
  Connecting the same public identity again gives such a session its rights back.
- **`checkPermission` answers for the account and ignores all this.** Code that *allows* something also asks
  `SessionRights.currentIsLimited()`: `PressroomHandlerInterceptor`, `WeblogEditors` (drafts, private media,
  `?skipCache`) and `CommentsController` (no badge, no reply, a reader's trust rule). `LimitedSessionSweepTest` sweeps
  what the interceptor refuses. **A gate inside a public handler, a servlet or a service is caught by
  `AccountRightsCallersTest`**: it pins every class that calls `checkPermission` or reads weblog membership, as a gate or
  as drawing only, and a new one fails until it is classified there.
- **Code that only draws stays account-based** (Main Menu, Edit links): pages are cached per username, so a limited and
  an unlocked session must get the same bytes.

## The staff sign-in and the unlock

`start?via=staff` leaves an `SsoCeremony` in the session and goes to the staff realm, always with `kc_idp_hint=google`.
It is an `UNLOCK` for a limited session, otherwise a `STAFF_SIGN_IN` (the login page's plain "Staff sign-in" link).
`SsoCeremonyFilter` answers the callback, `/pressroom-ui/sso/internal/callback`.

- **It is not a second `oauth2Login()`.** Spring's filter replaces the stored sign-in on success and drops it on
  failure, and an unlock may do neither. A failed ceremony leaves the session as it was, but for the ID token kept for
  signing out. `SsoLogin` knows the public registration only, or a staff code taken to the public callback by hand would
  create a reader.
- **An unlock needs two rows of the account**: the staff pair, and Google's pair with the token's `google_sub`. A staff
  sign-in needs the staff pair and never creates an account (`StaffSignIns`).
- **`UnlockRedirectHandler` turns a limited session's refused page GET into the unlock**, for the UI chain and for
  `PressroomHandlerInterceptor`. One that cannot succeed goes straight to `/pressroom-ui/admin-locked.rol`, and so does
  every failed one. That page stays where it is, and the filter refuses an unlock that would leave the session limited:
  otherwise either would be a loop.
- **One unlock at a time in a browser** (`UnlockTurn`). A browser that opens its tabs again asks for several admin pages
  at once; the session can finish only the last ceremony, and the realm answers the rest with a login form of its own. The
  first page has the turn; the others go to the locked page with the reason `waiting`, which asks for its page again every
  2 seconds (a `Refresh` header from `AdminLockedController`, for that reason only). The turn ends with the callback,
  whatever it answered, when the start finds the realm unavailable, or after three minutes. "Unlock it here" takes it over, and
  so does the page that has it when it is opened again after 2 seconds: whoever was stopped on the realm's own page is not
  told to wait for themselves.
- **`via=staff` starts nothing in a session that is unlocked or signed in by password**; it goes to the return path. It
  would replace the session's sign-in and change the CSRF token that its other tabs hold. For the same reason "Try
  again" on the locked page is the refused page itself.
- **The ceremony holds the `state` of the first request made for it** (`SsoCeremony.tiedTo`), and only that request can
  finish it. A callback that matches neither uses up nothing, so the Back button or a second tab cannot spoil the one
  under way.

### Where Keycloak keeps the person

Some stops happen on Keycloak's own error page, which does not lead back. Nothing changes in Pressroom. Seen with
26.8.4:

| Keycloak says | Why | What the person does |
|---|---|---|
| "User ... does not exist. Please contact your administrator." | The staff realm does not know that Google account | Opens Pressroom again and uses the right Google account, or asks for an account in `internal` |
| "You are already authenticated as different user", or "Unexpected error when authenticating with identity provider" | Another person's session is open in that realm in this browser (they signed out at Google alone, or share it) | Signs out of the realm itself, on its account page, and starts again. Otherwise it repeats until that session ends: after 30 idle minutes in `internal`, after 14 idle days in `accounts` |
| "Unexpected error", or a question whether to link to an existing account | Two first sign-ins of one person at the same moment | Starts again; the first one made the account |
| "Your login attempt timed out. Login will start from the beginning", with a form | Two tabs started a sign-in in the same moment in a browser new to the realm | Clicks "Sign in with Google" there, which goes on normally. Admin tabs take turns instead (`UnlockTurn`) |

**A refused person gets a way to another account**: "Sign out to use another account", on the login page
(`?sso=refused`) and on the locked page (`refused`), is `logout.rol`, which ends the realm's session too, also when nobody
is signed in here (the refused token is kept for it).

An unlock asks for no fresh sign-in, so in the second case the realm answers with the person it has, Pressroom refuses,
and "Try again" is refused until that session ends.

## Connecting a sign-in to a password account

From Profile (`ConnectedSignIn.tsx`), once: the staff sign-in for an administrator, the public one for any other account
with a password. `SsoConnections` holds the rules. `start?connect=1` asks it, and `SsoCeremonyFilter` asks again at the
callback, under a lock on the account.

- **It takes the account's password again.** A connection outlasts the session and every change of the password, so an
  open session alone must not be enough: `POST /api/v1/me/sign-ins` wants `currentPassword`, as changing it does. Wrong ones
  count for the session as at the login form (`CurrentPassword`, `login.throttle.*`), or it could be guessed here.
- **It starts from Profile's button only.** The session cookie is `SameSite=Lax`, so any page can send a signed-in
  browser to `start?connect=1`. The button first calls `POST /api/v1/me/sign-ins`, which needs the CSRF token and leaves
  an `SsoConnectPermit` in the session: for that username and kind, for 3 minutes, used up by the next start. A start
  without one goes to Profile, and so does one that had to move to the Absolute URL's host.
- **What is offered**: nothing to an account with no password, a disabled one or an agent. The public sign-in only once
  the staff sign-in or `sso.oidc.idp.hint` is configured, so with the new settings blank Profile is unchanged.
- **Only a session that signed in with the password**, and whose password has not changed since, may connect or
  disconnect. Not remember-me, not a provider's session, not a token. The start, the callback and the API each check.
- **It asks for a fresh sign-in** (`prompt=login`, `max_age=0`). An ID token whose `auth_time` is missing, over 5
  minutes old or more than 60 seconds ahead is refused, so **both `pressroom` clients must put `auth_time` in the ID
  token**, or every connect ends in `failed`. `auth_time` dates Keycloak's own sign-in, not one at Google.
- **Google itself as the public provider is the one exemption**: it supports neither parameter, gets
  `prompt=select_account`, and says no `auth_time`.
- **Keycloak 26.8.4 passes `prompt=login` on to the provider behind it**, unless that provider has a `prompt` setting of
  its own in Keycloak. Google does not document `prompt=login`, so both realms' Google provider has `select_account`
  (`keycloak-products.py` in the suite). Google then lets the person choose the account at every visit to the realm that
  needs Google.
- **The session does not change**: not who is signed in, its id or its CSRF token, and nothing is unlocked. A request made
  while connecting is marked (`PressroomAuthorizationRequestResolver.CONNECTING`), so Spring's `oauth2Login` never gets
  its callback, even when the ceremony is gone.
- **It stores the token's row and Google's**; the account's two columns stay null. A staff identity without a
  `google_sub` is refused, since it could never unlock.
- **Nothing is added beside an identity the account already has at a provider**, whether the token's own or one a merge
  would bring (`failed`): the person disconnects the first. The same one again is quiet. This compares with what the
  account had before. A reader account can itself hold two at one issuer (its Google id came back under a new subject),
  and a merge brings both when the main account had none there.
- The result is `profile?signin=connected|merged|taken|failed`; the screen reads it once and removes it.

### Merging a reader account

A reader account that holds the identity is merged (`business.sso.ReaderMerge`): comments, saves, follows, history and
identities move, and it is removed, in one transaction with the new rows.

- **Only an account that has done nothing but read.** One with a password, any other role, a membership, an API token,
  anything written, or that is disabled, is not merged, and the answer is `taken`. So it is when the identity and the
  Google id belong to two different accounts. Nothing has then changed.
- Both accounts are locked (`SsoIdentityStore.lockAccounts`, by id order), so a comment under way is waited for, and a
  later one fails on its foreign key.
- The history does not move to an account with `keep_history` off. A reader account with `notify_replies` off turns it off
  for the main account too, never the other way round.
- Expiring the pages that show a moved comment comes after the commit. If it fails it is logged, and the answer is still
  `merged`.
- **Roles and memberships are kept by username, with no foreign key.** `grantRole` and `grantWeblogPermission` hold the
  account's row and fail when it is gone, and `removeUser` holds it before it reads them, so none can outlive the account
  and pass to the next one of that name. **A new column that names an account must be decided on**: `ReaderMergeTest`
  lists them all and fails on a new one.
- An open session of the merged account is limited and can do nothing. Its next sign-in is the main account's.

### Disconnecting

It removes the provider's rows, and a pair in the columns that would still be found. Google's row is shared, so one
sign-in can take the other with it. Profile says so before the person confirms:

| Disconnected | Goes too | In the API |
|---|---|---|
| The public one | Google's row, and with it the staff sign-in: a public sign-in finds the account through Google's row, and an unlock needs it | `disconnectsStaff` |
| The staff one, public provider `accounts`, with a row there | Nothing | |
| The staff one, public provider Google itself | Google's row, which is the public sign-in, unless a sign-in at a third issuer is held | `disconnectsPublic` |
| The staff one, public provider `accounts`, no row there yet | Google's row, by which the public sign-in found the account; it stops working | `disconnectsPublic` |

## Signing out

`logout.rol` (`RedirectController`) ends the session here first (`LocalSignOut`), then sends the browser through the
`end_session_endpoint` of each realm the session visited, staff before public, and to the login page (`SsoSignOut`). A
session that visited none, or Google directly (which has no such endpoint), goes straight to the login page.

- **A visit counts, not what came of it.** `SsoCeremonyFilter.person` keeps every ID token that checked out, before
  anything can refuse the unlock, staff sign-in or connection, and `SsoFailureHandler` that of a refused public sign-in.
  Each signs the browser in at that realm, and left open
  there, the next person could click "Staff sign-in". So connecting from a password session counts too. After a refused
  staff sign-in the token stays in the anonymous session, for `logout.rol` or for whoever signs in there next.
- **One token for each realm, the latest** (`SsoSignOut.keep`), since a realm has one session with a browser. The
  stored sign-in's own (`StoredSignIn`, never the request's `LimitedAuthentication`) is used only when none is kept. They
  grant nothing.
- **"Delete my account" signs out there too** (`AccountController`). It asks for the addresses before the account and the
  session go. If they cannot be had, or the redirect fails, the account is deleted all the same.
- **The staff token is dropped when the realm says that its session is over** (`SsoSignOut.staffSessionOver`), so a later
  sign-out does not go there for nothing. Only when the `sid` is the same, and under the session's lock, so a newer one
  stays. The index below has no session that only connected, so such a one keeps its token and makes one needless visit.
- **It never waits for a provider.** Only a registration discovered already is used
  (`LazyOidcClientRegistrationRepository.known`); an unknown realm, or an address that cannot be built, is skipped with a
  WARN. With the realm down the browser ends at its error page, already signed out here.
- **The way back is `/pressroom-ui/sso/signed-out`** (`SsoSignedOutFilter`), an exact address each client must allow. The
  second address waits in the fresh anonymous session, used once and for 5 minutes at most. The path reads no parameter,
  so it is no open redirect. **Every way of signing in calls `SsoSignOut.forget`**, as signing in keeps a session's
  attributes.
- **An address carries `id_token_hint`**: never log one. Those redirects are `no-store` and `no-referrer`. With a
  Keycloak ID token of 1.2 to 1.5 KB the address is 1.4 to 1.7 KB; common proxies allow 8 KB.
- **Keycloak asks nothing on the way** when the hint belongs to the realm session the browser has, or that session is over
  already; an expired ID token is fine. It asks "Do you want to log out?" when the browser has signed in to that realm
  anew since, or when there is no hint.

### Sign-out calls from the provider

Each realm posts a logout token when a session ends there (OpenID Connect Back-Channel Logout).

| Path | What it ends |
|---|---|
| `/pressroom-ui/sso/backchannel/public` | Sessions whose stored sign-in is still the public one. One since taken over by a password or staff sign-in stays |
| `/pressroom-ui/sso/backchannel/staff` | Unlocks: the reader stays signed in. A session whose own sign-in was the staff one ends |

`BackChannelLogoutFilter` answers 200 for a valid token, matched or not, and 400 for anything else, with no reason. A
realm that is not configured answers 404. The log has the reason: WARN for a rightly signed token with wrong claims and
for keys that cannot be fetched; DEBUG for what anybody can post (junk, a wrong signature, an unknown key ID, a realm not
discovered yet).

- **The signed token is the whole credential**, so the two exact POST paths are exempt from CSRF
  (`SsoPaths.isBackChannelLogout`). `LogoutTokens` checks it: that realm's own keys, public-key algorithms only, `iss`,
  `aud`, `exp`, `iat` no more than 5 minutes ago, the logout event, a `sub` or `sid`, no `nonce`, and a `typ` that is
  absent, `JWT`, `logout+jwt` or `application/logout+jwt`. A replayed one can only end the same sessions again, so none is remembered.
- **The body is read by the filter alone, up to 16 KB.** `SpringFirewallExceptionFilter` reads every other form, which
  would buffer 10 MB and leave nothing to read; it skips these paths. A new filter ahead of security must not call
  `getParameter` on them either (`SsoSessionIndexContainerTest`).
- **A stranger cannot make Pressroom hammer the realm.** Keys are kept 5 minutes, an unknown key ID fetches them at most
  twice in 30 seconds, and discovery is never started from here. The self-check at startup asks both realms, so a realm
  that is not known yet is rare.
- **`SsoSessionIndex` finds the sessions**, by `sid`, or by `sub` when the token has none. The public sign-in, the staff
  sign-in and the unlock register. Connecting and a refused visit do not: a realm may not end a password session. It is
  in memory, as the sessions are, and holds the session object, so a changed id does not matter. **A second instance of
  Pressroom would need a shared index and shared sessions.**
- **A token with a `sid` ends only the sign-in or unlock with that `sid`**, so not one that has just replaced it.
  `SsoUnlock.keepIn` and `takeFrom` lock the session for that.
- **A sign-out can overtake its sign-in**, arriving while the code is still being exchanged. The index remembers each
  accepted one for a minute (the newest 1000). `register` returns true when one names the sign-in: a reader's or staff
  sign-in then ends its session and goes to the login page, and an unlock is refused.
- **A `sid` is final.** A token without one means all of the person's sessions, and then **`iat` decides which came
  first**: a sign-in stays if its ID token's `iat` is later than the logout token's, both by the provider's clock. In the
  same second, or without an `iat`, the sign-out wins. Not `auth_time`: the provider may issue a new ID token for a
  password typed hours ago.
- **The session is ended from another thread.** A request under way finishes, and the next has no session.
  `CredentialStampFilter` treats a session that ends while it looks up the account as over, not as an error.
- A call missed in an outage is not repeated. That session ends when it has been idle for 30 minutes.

## Sign-in on the pages

Everything here shows only when `SsoSettings.enabled()` (`LoginPageSsoOffCharacterisationTest`, `SiteBarRenderingTest`,
`FrontpageHeaderRenderingTest`, `DiscoveryFrontPageRenderingTest`, `CommentsSectionRenderingTest` run with SSO off).

- **The provider's name is `sso.provider.label`**, escaped once. The multicolour G is only for Google:
  `SsoSettings.isGoogle()` goes by the issuer, or by the hint `google`, never by the label. `SignInMark.forProvider` gives
  the G or a neutral arrow; it is Java so no hex colour reaches a Velocity template, and one line with no `'` so it can sit
  in a JS string. The browser suite's Keycloak has the hint, so its pages say Keycloak and show the G.
- **The sign-in page.** `Login.jsp` shows `#ssoSignIn` first, then the password form inside `details#authorSignIn`, open
  after an error, with `?author`, or when `localStorage["pressroom.authorSignIn"]` is `"1"`. The staff link is under it
  when the staff sign-in is on. The layout prints `pageTitle` as a message code with itself as the fallback, and
  does not escape it, so **the site's name in it must be escaped first**.
  `LoginPageReaderFirstTest` reads the JSP's source through `LoginJsp`; `LoginPageIT` drives it.
- **Blog pages.** The showGoogleSignIn macro (`weblog.vm`) emits one link, `a.g-signin[data-sign-in-return]`. One script in
  the head (the showGoogleSignInAssets macro) adds the page's path to every such link once the page has parsed, only on
  the link's own host, so anonymous HTML stays the same for everyone. The showAccountLinks macro, the frontpage theme's
  top bar and Places you've been use it. The colophon's Sign in stays the authors' plain link to `login.rol`.
- **`window.pressroomGoogleSignIn(via, label)`** returns the same element built in the browser. Save and Follow use it and
  the macro; the names and signatures are a contract. Defined only with SSO on.
- **Comments.** `signInUrl` returns to `<entry>#comments`, where the composer takes the focus. Before that the script shows
  a disabled text area and the helper's button, or a plain link if the helper is missing.

## Reader state (saves, follows, reading history)

0.18.0, spec `docs/superpowers/specs/2026-11-26-reader-and-admin-experience-design.md`
Part E. Every signed-in account with the global `comment` action has it,
authors included.

- **Schema** `V056__reader_state.sql`: `pressroom_reader_save(user_id,
  entry_id, created)`, `pressroom_reader_follow(user_id, weblog_id, created)`,
  `pressroom_reader_read(user_id, entry_id, read_at)`, each keyed by the pair,
  each FK `ON DELETE CASCADE` to `pressroom_user`, `weblogentry` or `weblog`.
  Deleting an account, entry or weblog removes its rows. No JPA entity maps
  them: `business.reader.ReaderStore` writes native SQL in the request's unit
  of work, so the shared cache never holds a row a cascade removed.
- **`ReaderStateService`** (`business.reader`, inside the security-boundary
  coverage rule) holds every rule and is the only writer. `ReaderVisibility`
  is the one visibility rule: published, `pubTime <= now`, not trashed, on a
  visible weblog (listed or not). Save, follow and read refuse anything else
  (`ReaderStateRefusal.NOT_VISIBLE`, a 404 on the wire). Every list repeats
  the rule in SQL, so its limit counts only visible rows, and checks each row
  again. A row whose entry or blog is hidden later stays, and shows again
  once visible; `isSaved`/`isFollowing` answer false for it meanwhile. Saves
  and follows are idempotent; a read is an upsert, and the history keeps the
  newest 500 (trimmed on each write). `mayUse` re-reads the account (enabled,
  holds `comment`).
- **Lists** (`ReaderList`): `SAVED`, `FOLLOWING`, `HISTORY` take the caller's
  limit (at least 1); `PLACES` (last 5 distinct blogs read), `CONTINUE` (3
  most recent reads), `FOLLOWED_POSTS` (6 newest across followed blogs) and
  `READ_IDS` (the whole history) are fixed. `lists(user, wanted)` without a
  limit serves only the fixed ones and refuses the others
  (`IllegalArgumentException`), so a new include name cannot come back
  silently empty.
- **`reader.rol`** (`ReaderStateController`, beside `CommentsController`):
  GET `?entry=<id>&weblog=<handle>&include=places,continue,followed,readIds`
  answers `{signedIn:false}` or `{signedIn, name, initials, author, csrf}`
  plus only what was asked for (`saved` with `entry`; `following` and
  `newsletter:{available}` with `weblog`). POST JSON `{action, entry?,
  weblog?}`: `save`/`unsave`/`read` take an entry id, `follow`/`unfollow`/
  `subscribe` a weblog handle. 401 signed out, 403 without CSRF (the UI
  chain's filter) or without `comment`, 400 malformed or unreadable, 415 not
  JSON, 404 invisible, 429 over the write limit. **`unfollow` answers
  `200 {following:false}` for any handle**, known, hidden, inactive or
  unknown: a 404 for unknown only would reveal that a hidden blog's handle
  exists, and a follow made before a blog went hidden must stay removable.
  Both verbs are `no-store`, including the 400/415 Spring raises while
  reading the body (the mapping has no `consumes`, so they arise inside the
  handler's call and its `@ExceptionHandler` answers them). Titles go out as plain
  text (`EntryListView.plainTitle`) for `textContent`.
- **Write limit**: per account, `reader.throttle.window.limit` (default 120)
  per `reader.throttle.window.seconds` (default 600), counted on every POST
  before anything else is checked, under a per-account lock stripe (as
  `CommentService`'s), so concurrent writes cannot overshoot it. Reads are unlimited, as the comment session
  is. The browser suite lifts it (`pressroom-it.properties`).
- **Subscribe** is `ReaderStateService.subscribe` (with `newsletterOffered`,
  for the account page to reuse). It forwards the account's own email with
  `ListmonkClient.subscribe` and records `NEWSLETTER_SUBSCRIBED` through
  `business.NewsletterEvents.recordSubscribed` (the form's recorder too) on 200
  only: 200 `confirm`, 409 `already`, any other status or an `IOException`
  503 `{outcome:"unavailable"}` with nothing recorded. No list, a blank email
  or listmonk unconfigured is a 404. Pressroom keeps no subscription state.
- **Handles**: `Weblog.hasHandleCharacters` is the one character rule
  (letters, digits, underscore) for the store, `TokenPins` and `reader.rol`.
- **History switch**: `recordRead` records nothing for an account with
  `keep_history` off (V057), after the visibility check, so the switch cannot
  be used to probe a draft. The account page's switch also clears the history.
- **Where it shows**: the account page's Saved, Following and Reading history
  (`docs/dev/comments.md`, "The reader's account page") and the blog pages'
  Save, Follow, rows, read marks, signed-in Places and "You" menu
  (`docs/dev/audience-and-analytics.md`, "Reader state").

## Hazards

- **`SecurityConfig` sets `http.authenticationManager(...)` on the UI chain, which hides the providers `oauth2Login()`
  would register.** Every callback failed with `ProviderNotFoundException` until `SsoLogin` gave its filter a
  `ProviderManager` holding only the OIDC provider. Whoever touches the UI chain's authentication manager must keep that.
  The wrapper also turns any other `RuntimeException` into a failure the handler answers, instead of a 500.
- **Release the persistence session exactly once.** The security chain runs before `PersistenceSessionFilter`, so whatever
  ends a request inside the chain releases it itself (`PersistenceSession.release`), or an EntityManager stays bound to
  the worker thread. A second release is not free: it opens a fresh one to close it. That is why the filters that answer
  the request ask `SessionRights.effectiveUnreleased`. `CredentialStampFilter`, `SessionRightsFilter` and
  `LastLoginRecorder` cannot know who ends the request and each release after their own lookup; that is harmless.
- **The resolver runs on every UI request**, so it matches the authorize path before it reads the Absolute URL from the
  database. It releases only when it returns a request; on a throw `SsoFailureHandler` does. Its customizer is set once,
  in the constructor, as all threads share the delegate.
- **A proxy that sends no `X-Forwarded-Proto` makes the public host look like another host**, and the start redirects to
  itself until the browser gives up. The request's scheme and host are what Tomcat's RemoteIpValve makes of that header
  and of `Host` (`server.forward-headers-strategy=native`). Caddy and cloudflared both send it.
- **The session cookie must stay `SameSite=Lax`** (`SessionCookiePolicyTest`). `Strict` drops the session on the return
  from the provider. A public or staff sign-in and an unlock change the session id; connecting does not.
- **Never log a registration, or anything whose `toString` carries one**: older Spring Security versions print the client
  secret. `LazyOidcClientRegistrationRepositoryTest` trips if a library brings that back, and `SsoLoginWiringTest`
  captures every logger across a failed and a successful sign-in and fails on the secret anywhere.
- **Every SSO filter bean has a disabled `FilterRegistrationBean`**, or Boot also registers it container-wide on `/*`.
- **remember-me is off on the OAuth2 login filter** (`NullRememberMeServices`), so a hand-edited callback cannot set a
  cookie. The authorized-client repository discards the access token; the default would keep every reader's in memory.
- **The principal is a `PressroomOidcUser`, not a `UserDetails`.** Whatever reads the signed-in user off the security
  context must accept it; its `getName()` is the Pressroom username. A bare `OidcUser`'s is the provider's subject, never
  trusted. The unit sweeps sign in with a `UserDetails`, so only `SsoSignInIT` sees a mistake here.

## Tests

Unit tests sit beside each class. `SsoLoginWiringTest` drives the whole round trip with a signed ID token,
`StaffSignInWiringTest` the staff sign-in and the unlock, `SsoConnectWiringTest` connecting and the merge. Browser ITs run
against Keycloak at both context paths (`browser-its.md`, "Keycloak"): `SsoSignInIT` for the reader sign-in,
`TwoRealmSignInIT` for the unlock, connecting, signing out and the realms' sign-out calls.
