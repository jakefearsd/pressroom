# Reader sign-in (SSO)

A reader signs in with Google (or any OIDC provider) and gets a `reader`
account. Authors and admins keep password sign-in. Spec:
`docs/superpowers/specs/2026-10-11-reader-sign-in-design.md`. Production
setup: `docker_deployment.md`, "Reader sign-in (Google)". Code:
`ui/core/security/sso/`, `boot/SsoConfig.java`, `boot/SecurityConfig.java`.

## The flow

1. A link to `/pressroom-ui/sso/start?return=<path>` (the login page carries it).
   `SsoStartFilter` (GET only, inside the UI security chain) checks that the
   Absolute URL is set and the registration resolves, stores
   `ReturnPaths.sanitize(return)` in the session attribute `pressroom.sso.return`,
   and redirects to `/pressroom-ui/sso/authorize/oidc`. Otherwise it redirects to
   `/pressroom-ui/login.rol?sso=unavailable`. **A start on any host but the
   Absolute URL's** (scheme, host or port differ; a default port equals none)
   first redirects to `<Absolute URL>/pressroom-ui/sso/start?return=<sanitised
   return>`, before touching the session, and starts again there: the
   provider returns the browser to the Absolute URL's host, and a session on
   `http://blog-host.lan:8080` is not that host's session, so the callback would
   find neither the return path nor Spring's authorization request
   (`authorization_request_not_found`, `sso=failed`). An Absolute URL with no
   scheme or host answers `unavailable`.
2. Spring's `oauth2Login()` redirects to the provider with `state`, `nonce`
   and PKCE. `PressroomAuthorizationRequestResolver` sets the redirect URI.
3. The provider returns to `/pressroom-ui/sso/callback`. Spring validates `state`,
   exchanges the code and checks the ID token.
4. `ReaderOidcUserService` hands the claims to `ReaderAccounts.signIn`. The
   principal (`PressroomOidcUser`) has the **Pressroom username** as its name and the
   account's Pressroom roles, read from the database, as authorities. Nothing in
   the token grants a role.
5. `SsoSuccessHandler` redirects to the stored return path (re-sanitised;
   fallback is the context path plus `/`). `SsoFailureHandler` redirects to
   the login page with `?sso=failed` or `?sso=refused`.

`ReturnPaths.sanitize` accepts only a path under `<context>/`, at most 2000
characters, not starting `//` or `/\`, with no control character.

**The callback comes from the Absolute URL**, `site.absoluteurl` (the Configuration
screen) or `PRESSROOM_SITE_ABSOLUTEURL` (`SsoConfig.configuredAbsoluteUrl`, via
`getPropertyWithConfigFallback`), with the trailing `/` stripped. It is never
the value `InitFilter` latches from the first request: a visitor on
`http://blog-host.lan:8080` would produce a callback the provider refuses.

Sign-out is `logout.rol` ("Signing out", below). There is no remember-me for
SSO sign-ins.

**Return path for both kinds of sign-in** (2026-11-24). `login.rol?return=`
(added by the page's Sign in link, `docs/dev/discovery.md`) puts a path that
`ReturnPaths.sanitize` leaves unchanged in the model as `returnPath`;
`Login.jsp` posts it as the hidden `return` field and adds it to the Google
button's `sso/start?return=` (both kept by the 0.18.0 reader-first layout below). Password sign-in uses
`ReturnPathLoginSuccessHandler` (it replaces `defaultSuccessUrl`): a valid
`return` wins and spends any saved request; otherwise the saved request,
else `login-redirect.rol` as before.

## Google-first sign-in surfaces (0.18.0)

Everything here renders only when `SsoSettings.enabled()`; with SSO off every
surface is as in 0.17.1 (`LoginPageSsoOffCharacterisationTest` for the
sign-in page; `SiteBarRenderingTest`, `FrontpageHeaderRenderingTest`,
`DiscoveryFrontPageRenderingTest`, `CommentsSectionRenderingTest` for the
blogs, which run with the suite's SSO-off config).

- **Provider-correct, never "Google" by default.** The label is
  `sso.provider.label` ("Continue with {0}" on the sign-in page, "Sign in with
  {0}" elsewhere, escaped once). The multicolour G is only for Google:
  `SsoSettings.isGoogle()` compares the **issuer** with
  `https://accounts.google.com`, never the label (an operator could label
  Keycloak "Google"). `SignInMark.forProvider` gives the G or a neutral arrow
  in `currentColor`; it is Java so no hex colour reaches a Velocity template,
  and one line with no `'` so it can sit in a JS string. The browser suite's
  provider is Keycloak with the hint `google`, so its pages say Keycloak and show the G.
- **Sign-in page.** `LoginController` adds `ssoMark` and
  `authorSignInOpen` (`?error` or `?author`), and sets `pageTitle` to
  `getText("login.reader.title", <site.name, escaped; "Pressroom" when blank>)`: the layout prints `pageTitle` as a
  code with itself as the fallback text, so "Sign in to {site}" prints as is.
  `Login.jsp` then shows the tagline, the full-width `#ssoSignIn` (white,
  Google's branding when Google; `data-umami-event="sign-in"`,
  `-via="login-page"`; `return` carried as before) as the first control, and
  the password form inside `details#authorSignIn` with the lost-password link.
  An inline script opens it when `localStorage["pressroom.authorSignIn"]` is
  `"1"` (set on the password form's submit) and only then focuses a field.
  No JSP unit render is possible, so `LoginPageReaderFirstTest` and the
  characterisation test read the source through `LoginJsp`, which keeps or
  drops each `ssoEnabled` block; `LoginPageIT` drives it.
- **Blog pages.** `$utils.ssoEnabled`, `ssoStartUrl` (the Absolute URL plus
  `/pressroom-ui/sso/start`, as the header's old Sign in), `ssoProviderLabel`,
  `signInMark`. The showGoogleSignIn macro (`weblog.vm`, `$gsVia`,
  `$gsLabelKey`) emits `a.g-signin[data-umami-event=sign-in][data-umami-event-via][data-sign-in-return]`
  and nothing else: one script in the head (the showGoogleSignInAssets macro)
  adds the page's path and query to every such link once the page has
  parsed, only on the link's own host, so anonymous HTML stays byte-identical
  and no script repeats per button. It replaces Sign in in the
  showAccountLinks macro (blog site bar, site masthead) and the frontpage
  theme's top bar (via `header`), and sits under Places you've been for a
  signed-out reader (via `places`; the places script inserts the list above
  it). The colophon's Sign in stays the authors' plain link, now to
  `login.rol` with the return script (SSO off it is still `$url.login`).
- **`window.pressroomGoogleSignIn(via, label)`** (the showGoogleSignInAssets
  macro, from `showContentAssets` and the site pages' heads, with the
  `.g-signin` rules) returns the same element built in the browser; `label` is
  the finished text (`textContent`), and `return` is the page's path, query
  and hash, on the link's host only. Defined only with SSO on. Part E's Save
  and Follow use it and the macro; their names and signatures are a contract.
- **Comments.** The session's `signInUrl` returns to `<entry>#comments`; the
  script shows a greyed `textarea.comments-locked[disabled]` and the helper's
  button (via `comments`, class `comments-sign-in` kept), or a plain link if
  the helper is missing; back at `#comments`, the composer takes the focus.
  `comments.signIn` is "Sign in with {0} to comment".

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

SSO is on when the id and the secret are both non-blank (`SsoSettings.enabled`).
The scope is fixed at `openid profile email`; client authentication is
`client_secret_basic`. `SsoSettings.issuer()` accepts either the issuer URL or
the full discovery URI. The registration id is `oidc`.

The three `sso.internal.oidc.*` turn on the staff sign-in (registration id
`internal`, callback `/pressroom-ui/sso/internal/callback`), and only together:
a blank discovery value must not fall back to Google, or anyone with a Google
account would be staff. With any blank, `start?via=staff` and the staff
authorize and callback paths answer 404. It also needs the public sign-in on.
It is off too, with one ERROR at startup, while its issuer is the public
sign-in's or Google (`SsoSettings.staffIssuerIsPublic`): either vouches for the
public, so it would unlock administrators for anyone.

`SsoSettings` and `ReaderAccounts` are always beans (the login page reads the
settings; `ReaderAccounts` is component-scanned). Every OAuth2 bean lives in
`SsoConfig.SsoEnabledConfig`, under `@Conditional(SsoEnabledCondition)`. With
SSO off there is no `SsoLogin`, `SecurityConfig` adds nothing to the chain
(`ObjectProvider<SsoLogin>`), and the start, authorize and callback paths
answer 404.

**Discovery is lazy.** `LazyOidcClientRegistrationRepository` builds the
registration on first use: three attempts, a cached success, never blocking startup.
Each failed attempt logs one WARN naming the cause chain's classes
(`IllegalArgumentException<-...<-UnknownHostException`, no message; the same
`CauseChain` helper and guard as `SsoFailureHandler`), so a failed
resolution logs three, and the start filter then logs its own
`unavailable (registration_unresolved)` line; the sign-in answers
`sso=unavailable`, and the next sign-in retries. No failure is cached. `OidcDiscoverySelfCheck` (daemon
thread `pressroom-sso-selfcheck`, started on `ApplicationReadyEvent`, three
attempts, 2 s then 4 s apart; a second one for the staff realm when it is on) probes once and only logs: INFO "OIDC discovery
reachable" on success. It never fails startup.

Logger `pressroom.sso` goes to `asyncPressroom` (`additivity="false"` in
`log4j2.xml`), which writes both `pressroom.log` and the console, so `docker
compose logs app` shows it (`LogRoutingTest`). In the container the file is
`/app/logs/pressroom.log` (the working directory's `logs/`, not the `/data`
volume, so a recreated container starts a fresh one). One INFO per sign-in (username,
new or existing), one WARN per refusal or failure (code and reason). No
email, token or secret is ever logged; `WebloggerConfig` masks `secret` keys.

## Account binding

An account may hold several identities. `pressroom_sso_identity` (V070:
issuer, subject, account, created; (issuer, subject) is the primary key, rows
go with their account) says which account each belongs to, and
`business.sso.SsoIdentityStore` is its only reader and writer, in native SQL.
The `sso_issuer`/`sso_subject` columns of V030 stay: set, they mean a sign-in
made the account and it has no password (`User.isSsoBound`), so a password
account may hold identity rows with both columns null. V070 copied every pair
into the table.

- **The lookup is by identity only** (`UserManager.getUserBySsoIdentity`:
  the table, else an account whose two columns are exactly that pair),
  including disabled accounts. Never by username or email: an email claim is not an identity, and matching it would let a
  provider account take over a local author who shares the address.
- **First match wins** (`ReaderAccounts`): the token's `(iss, sub)`, table
  then columns; else the Google id under `https://accounts.google.com`, table
  then columns; else a new reader. The account found then gains, in the same
  transaction and only once it has not been refused, the rows it lacks: the
  token's pair, and Google's when it holds no Google row and no other account
  holds that pair (if one does, neither account changes and the sign-in
  succeeds). So going back to Google as the provider finds every reader, and
  an account a release before V070 made (rollback then re-upgrade, or the old
  app still serving during an upgrade) is not locked out. The Google id (`ReaderClaims.googleSubject`) is
  `sub` from Google itself and the claim `google_sub` from any other
  configured provider; blank, not a string or over 255 characters counts as
  absent. A new reader gets a row for the token's pair and one for Google, and
  **Google's pair in the columns**, so a release without the table finds it.
- A disabled bound account is refused (`sso=refused`); no replacement is made.
- **`addReader`, not `addUser`.** `addUser` grants `editor` to everyone and
  `admin` to the first user under `users.firstUserAdmin`. `addReader` gives the
  role `reader` only. The username is `reader-` plus 10 characters of
  `[a-z0-9]` from `SecureRandom` (redrawn on collision, 5 tries), never from a
  claim. The passphrase is the unusable marker `User.SSO_PASSWORD_MARKER`
  (`{bcrypt}!sso-bound`).
- Refused (`sso_refused`): email missing, blank or over 255 characters;
  `email_verified` not exactly boolean `true` (a string is not `true`).
- Claims go through `ReaderClaims.firstScalar` (first value of a list). The
  new reader's display name follows the account page's rule
  (`business/comments/DisplayNames`, 1 to 50 code points, not a weblog
  member's screen name; `docs/dev/comments.md`): the `name` claim, else the
  email's local part, else `Reader`, else the generated username. A
  candidate the rule refuses is skipped for the next.
- Two first sign-ins at once: the unique indexes decide. The loser's write
  fails, it releases the persistence session and repeats the whole lookup.
- Later sign-ins refresh `email`, on an `isSsoBound` account only (a password
  account's address receives its password reset), and leave the name alone.
  Behind Keycloak the claim is the realm's own copy, taken at the first
  sign-in (mapper sync mode `IMPORT`): an address changed at Google does not
  arrive until it is changed in the realm too. The account is the same either way.
- **`getUserByEmail` is local-accounts-only.** Forgot-password uses it, so a
  reader sharing an author's email cannot capture the author's reset.

## The reader role

`role.action.reader=comment`: a reader holds the global `comment` action and
nothing else, and `comment` implies no other action (`GlobalPermission.implies`
fails closed; `docs/dev/comments.md`). It reaches the comment endpoints, the
reader-state endpoint (`/pressroom-ui/rendering/reader.rol`, below) and the
account page (`/pressroom-ui/account.rol`) only. The interceptor's default
(`login`) refuses a reader on every other secured UI controller
(`ReaderRefusalSweepTest` sweeps all of them reflectively). The
API chains accept a session only for `admin`/`editor` (`ApiSessionAuthFilter`), so a reader's cookie is a 401 there; `TokensApi` refuses an account without the
`login` action. Members -> Invite refuses a reader-only account
(`inviteMember.error.readerAccount`). **A weblog permission ignores global
roles**, and unticking "Can write" revokes `editor` only, so a demoted reader
keeps the weblog memberships it was given; private media
(`MediaResourceServlet.requesterMayEditWeblog`) therefore needs the global
`login` action as well as the permission. The frontpage header shows "Main Menu"
only under `$utils.isUserAuthor()`, and the admin UI's top bar
(`tiles/bannerStatus.jsp`, on the login page and the site directory too)
only to an anonymous visitor or under `userIsAuthor`, which
`BaseController.populateCommonModel` sets from the same global `login` check. Page caches already key a signed-in
render by principal name, so a reader's render is never shared.

## What a session may do

An administrator who signs in through the public provider has a reader's rights
until the session is unlocked through the staff sign-in (spec
`2026-12-22-two-realm-sign-in-design.md`). `SessionRights` holds the rule and
is asked on every request, of the account's roles as stored now:

| Sign-in | Runs as |
|---|---|
| password, remember-me | itself |
| public, account without the global `admin` action | itself, less any role revoked since the sign-in; a role granted since is not added |
| public or staff, administrator, `SsoUnlock` for that username under 10 hours old, and the account still holds a row at the staff issuer | the account's current roles |
| public or staff, administrator, otherwise | `LimitedAuthentication`: same principal and details, authority `reader` |
| any other type, or roles or rows that cannot be read | `LimitedAuthentication` |

- **Two filters apply it**: `SessionRightsFilter` (UI chain, after
  `CredentialStampFilter`) and `ApiSessionAuthFilter`, whose 401 for a limited
  session is `session.limited`. The result is for the request only.
  **Never set it on the context in place**: that context is the object the
  session holds, so the change would be saved. Put a new context there.
- **Disconnecting the staff sign-in ends every unlock it gave**, at each session's next request. The row is read
  with the roles, in the same unit of work, and only for an administrator whose session holds an unlock.
- **`checkPermission` answers for the account and ignores all this.** Code that
  *allows* something also asks `SessionRights.currentIsLimited()`:
  `PressroomHandlerInterceptor` (a limited session reaches only handlers asking
  for no weblog and at most `comment`, and never the site space),
  `WeblogEditors` (drafts, private media, `?skipCache`) and `CommentsController`
  (`CommentService.postAsReader`: no badge, no reply, and a
  reader's trust rule that counts no comment published as the owner's).
  `LimitedSessionSweepTest` sweeps what the interceptor refuses. **A gate inside
  a public handler, a servlet or a service is caught by
  `AccountRightsCallersTest`**: it pins every class that calls `checkPermission`
  or reads weblog membership, as a gate or as drawing only, and a new one fails
  until it is classified there.
- **Code that only draws stays account-based** (Main Menu, Edit links): pages are
  cached per username, so a limited and an unlocked session must get the same
  bytes.

## The staff sign-in and the unlock

`start?via=staff` stores an `SsoCeremony` in the session (`UNLOCK` for a limited
session, otherwise `STAFF_SIGN_IN`) and goes to the staff realm, always with
`kc_idp_hint=google`. `SsoCeremonyFilter` answers its callback.

- **It is not a second `oauth2Login()`.** Spring's filter replaces the stored
  sign-in on success and drops it on failure; an unlock may do neither. A
  failed ceremony leaves the session as it was.
- **An unlock needs two rows of the account**: the staff pair and
  `(https://accounts.google.com, google_sub)`. A staff sign-in needs the staff
  pair and never creates an account (`StaffSignIns`).
- **`SsoLogin` knows the public registration only.** A staff code taken by hand
  to the public callback would otherwise create a reader account.
- **`UnlockRedirectHandler` turns a limited session's refused page GET into the
  unlock**, from the UI chain and from `PressroomHandlerInterceptor`. An unlock
  that cannot succeed goes straight to `/pressroom-ui/admin-locked.rol`, and so
  does every failed one. That page never redirects, and the filter refuses an
  unlock that would leave the session limited: either would be a loop.
- **`via=staff` starts nothing in a session that is unlocked or signed in by
  password**; it goes to the return path. A staff sign-in there would replace the
  session's own and change the CSRF token its other tabs hold. For the same
  reason "Try again" on the locked page is the page itself.
- **The ceremony holds the `state` of the first request made for it**
  (`SsoCeremony.tiedTo`), and only that request can finish it. One asked for by
  hand at the authorize path cannot. A callback that matches neither uses up
  nothing, so the Back button or a second tab cannot spoil the one under way.

### Where Keycloak keeps the person

Three refusals happen on Keycloak's own error page, which does not lead back. Nothing changes in Pressroom, and the
person has to open it again. Seen with 26.8.4:

- **A Google account the staff realm does not know**: "User ... does not exist. Please contact your administrator."
- **Connecting as another person than the one whose session is open in that realm** (they signed out at Google alone,
  or share the browser): "You are already authenticated as different user", or "Unexpected error when authenticating
  with identity provider" for one the realm has linked before. It repeats until that realm's session ends (30 idle
  minutes). An unlock asks for no fresh sign-in, so there the realm answers with the person it has, Pressroom refuses,
  and "Try again" is refused until the same moment. Signing out of the realm itself ends it at once.
- **Two first sign-ins of one person at the same moment**: one succeeds; the others get "Unexpected error" or are asked
  to link to the account just made.

## Connecting a sign-in to a password account

From Profile (`ConnectedSignIn.tsx`), once: the staff sign-in for an administrator, the public one for any other
account with a password. `SsoConnections` holds the rules; `start?connect=1` asks it at the start and
`SsoCeremonyFilter` again at the callback, under a lock on the account.

- **It starts from Profile's button only.** The session cookie is `SameSite=Lax`, so any page can send a signed-in
  browser to `start?connect=1`. The button first calls `POST /api/v1/me/sign-ins` (CSRF-protected), which leaves an
  `SsoConnectPermit` in the session: username, offered kind, 3 minutes, used up by the next start whatever comes of
  it, never in a URL or an answer. A start without one stores nothing and goes to Profile. So does one that had to move
  to the Absolute URL's host, where the session may be another; the person presses the button again there.

- **What is offered**: nothing to an account with no password, a disabled one or an agent. The public sign-in only
  once the staff sign-in or `sso.oidc.idp.hint` is configured, so with the new settings blank Profile is unchanged.
- **Only a session that signed in with the password** (`SsoConnections.isPasswordSession`, and the password must not
  have changed since: `CredentialStampFilter.isCurrent`) may connect or disconnect. Not remember-me, not a provider's
  session, not a token. The start, the callback and both API methods each check.
- **It asks for a fresh sign-in** (`prompt=login`, `max_age=0`), and an ID token whose `auth_time` is missing, over 5
  minutes old or more than 60 seconds ahead is refused. **Both `pressroom` clients, in `accounts` and in `internal`,
  must therefore put `auth_time` in the ID token**, or every connect ends in `failed`. With Google brokered by
  Keycloak, `auth_time` dates Keycloak's own login, not a fresh one at Google: Google may have signed the person in
  from its open session. Keycloak 26.8.4 passes `prompt=login` on to the provider behind it, but not `max_age`; a
  Keycloak standing in for Google then asks for the password again, and whether Google does is Google's choice.
  Google itself as the public provider supports neither parameter, gets
  `prompt=select_account`, and is the one exemption.
- **The session does not change**: not who is signed in, its id or its CSRF token, and nothing is unlocked. A request
  made while connecting is marked (`PressroomAuthorizationRequestResolver.CONNECTING`), so Spring's `oauth2Login`
  never gets its callback, even when the ceremony is gone.
- **It stores the token's row and Google's**; the account's two columns stay null. A staff identity without a
  `google_sub` is refused, since it could never unlock.
- **One identity at each provider.** An account that has one at the token's issuer, or another Google ID, is not given
  a second (`failed`); nor does a merge bring one. The person disconnects the first. The same one again is quiet.
- **A reader account that holds the identity is merged** (`business.sso.ReaderMerge`): comments, saves, follows,
  history and identities move, and it is removed. Same transaction as the rows. Both accounts are locked
  (`SsoIdentityStore.lockAccounts`, by id order), so a comment or save under way is waited for, and a later one fails
  on its foreign key. A holder that is more than a reader (a password, any other role, a membership, an API token,
  anything written, disabled) is not merged, and the answer is `taken`.
  The history does not move to an account with `keep_history` off; it goes with the reader account. A reader account
  with `notify_replies` off turns it off for the main account too, never the other way round. Expiring the pages that
  show a moved comment comes after the commit, so its failure is logged and the answer is still `merged`.
- **Roles and memberships are kept by username, with no foreign key.** `grantRole` and `grantWeblogPermission` hold the
  account's row (`FOR KEY SHARE`) and fail when it is gone, and `removeUser` holds it `FOR UPDATE` before it reads
  them, so none can outlive a merged or deleted account and pass to the next one of that name.
  **A new column that names an account must be decided on**: `ReaderMergeTest` lists them all and fails on a new one.
- **An open session of the merged account** is limited and can do nothing (`SessionRights` finds no account); its next
  sign-in is the main account's.
- **Disconnecting** removes the provider's rows, and with them a pair in the columns that `getUserBySsoIdentity` would
  still find. Disconnecting the staff sign-in leaves Google's row to a connected public one, and takes it otherwise.
  **Disconnecting the public one takes Google's row, and the staff sign-in too when both are there**: a public sign-in
  finds the account through Google's row, from Keycloak as from Google itself, and an unlock needs that row, so keeping
  it for one keeps it for both. `disconnectsStaff` in the API has Profile say so before the confirmation.
- **The log** (`pressroom.sso`) names the username of a connect and a disconnect, and both usernames of a merge.
- The result is `profile?signin=connected|merged|taken|failed`; the screen reads it once and removes it.

## Signing out

`logout.rol` (`RedirectController`) ends the session here first (`LocalSignOut`), then sends the browser through the
`end_session_endpoint` of each realm the session used, staff before public, and to the login page (`SsoSignOut`).
A password session that never visited a realm, or one on Google directly (Google has no such endpoint), goes
straight to the login page.

- **Keycloak 26.8.4 asks nothing on the way** when the `id_token_hint` belongs to the realm session the browser has, or
  that session is over already; an expired ID token is fine. It does ask "Do you want to log out?" when the browser has
  since signed in to that realm anew, so the hint names another session, or when there is no hint.
- **What is recorded decides, not what still counts.** The staff token is the latest one the session saw
  (`SsoSignOut.STAFF_ID_TOKEN`), never the unlock's holder's: the realm has one session with a browser. The public one is
  from the stored sign-in (`StoredSignIn`, never the request's `LimitedAuthentication`), or from
  `SsoSignOut.PUBLIC_ID_TOKEN` when a staff or password sign-in replaced it in the same session.
- **A refused visit counts too, and so does connecting.** Either signs the browser in at that realm, and left open
  there, the next person could click "Staff sign-in". So `SsoCeremonyFilter.person` keeps every ID token that checked
  out, before anything can refuse the connection, unlock or staff sign-in. It grants nothing, and `SsoSessionIndex` is
  not told of a refused or a connecting one: a realm may not end a password session. After a refused staff sign-in the
  token stays in the anonymous session, for `logout.rol` or for whoever signs in there next.
- **It never waits for a provider.** Only a registration discovered already is used
  (`LazyOidcClientRegistrationRepository.known`); a realm that is unknown, or an address that cannot be built, is
  skipped with a WARN naming the exception's class. With the realm down the browser ends at its error page, already
  signed out here.
- **The way back is `/pressroom-ui/sso/signed-out`** (`SsoSignedOutFilter`), an exact address each client must allow
  after sign-out. The second address waits in the fresh anonymous session, used once and for 5 minutes at most. The path
  reads no parameter, so it is no open redirect. A sign-out given up halfway leaves that session behind, and signing in
  keeps a session's attributes, so **every way of signing in calls `SsoSignOut.forget`** (public, staff, password).
- **An address carries `id_token_hint`**: never log one. Those redirects are `no-store` and `no-referrer`. With a
  Keycloak ID token of 1.2 to 1.5 KB the address is 1.4 to 1.7 KB, far below the 8 KB that common proxies allow; more
  claims in the ID token eat into that. Keycloak 26.8.4 itself took a request line of 32,000 bytes.

### Sign-out calls from the provider

Each realm posts a logout token when a session ends there (OpenID Connect Back-Channel Logout):
`/pressroom-ui/sso/backchannel/public` ends the sessions it names whose stored sign-in is still the public one (one since
taken over by a password or staff sign-in stays); `/pressroom-ui/sso/backchannel/staff` takes their `SsoUnlock` and
leaves the reader signed in, or ends a session whose own sign-in was the staff one. A token with a `sid` ends only the
sign-in or unlock with that `sid`, so not one that has just replaced it; `SsoUnlock.keepIn` and `takeFrom` lock the
session for that. `BackChannelLogoutFilter` answers 200 for a valid token, matched or not, and 400 for anything else,
with no reason. A realm that is not configured answers 404.

The reason is on `pressroom.sso`: WARN for a rightly signed token with wrong claims and for keys that cannot be fetched
(at most two in 30 seconds, as the fetches), DEBUG for what anybody can post: junk, a wrong signature, a key ID nobody
knows, a realm not discovered yet (the self-check has warned of that).

- **The signed token is the whole credential**, so the two exact POST paths are exempt from CSRF
  (`SsoPaths.isBackChannelLogout`). `LogoutTokens` checks it: that realm's own keys, public-key algorithms only, `iss`,
  `aud`, `exp`, `iat` no more than 5 minutes ago, the logout event, a `sub` or `sid`, no `nonce`, and a `typ` that is
  absent, `JWT` or `logout+jwt`. A replayed one can only end the same sessions again, so no `jti` is remembered.
- **The body is read by the filter alone, up to 16 KB.** `SpringFirewallExceptionFilter` runs earlier and reads every
  other form, which would buffer 10 MB and leave nothing to read; it skips these paths. A new filter ahead of security
  must not call `getParameter` on them either (`SsoSessionIndexContainerTest`).
- **An unauthenticated caller cannot make Pressroom hammer the realm.** Keys are kept 5 minutes, and an unknown key ID
  fetches them again at most twice in 30 seconds. Discovery is never started from here: a realm not known since the
  start is a 400. The self-check at startup asks both realms, so that is rare, and then nobody has signed in there.
- **`SsoSessionIndex` finds the sessions**, by `sid`, or by `sub` when the token has none. It is in memory because
  Pressroom is one instance and its sessions are in the same memory; Tomcat keeps none across a restart. It holds the
  session object, so a changed id does not matter, and is a session listener, so a session leaves it on any ending.
  The public sign-in, the staff sign-in and the unlock register; connecting does not. **A second instance would need
  a shared index and shared sessions.**
- **A sign-out can overtake its sign-in**, arriving while the code is still being exchanged. The index remembers each
  accepted one for a minute (the newest 1000), and `register` returns true when one names the sign-in: a reader's or
  staff sign-in then ends its session and goes to the login page, an unlock is refused.
- **A `sid` is final**: it names one session there, so a sign-in that carries it is over whatever its dates say. Only a
  logout token without a `sid` means all of the person's sessions, and then **`iat` decides which came first**: a sign-in
  stays if its ID token's `iat` is later than the logout token's, both by the provider's clock. In the same second, or
  without an `iat`, the sign-out wins. Not `auth_time`: the provider may issue a new ID token for a password typed hours
  ago, and what counts is that it did so after the sign-out.
- **The session is ended from another thread.** A request under way finishes, and the next has no session.
  `CredentialStampFilter` treats a session that ends while it looks up the account as over, not as an error.
- A call missed in an outage is not repeated; that session ends by its 30 idle minutes.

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

## Passwords and administration

A bound account never gets or uses a password: `PressroomUserDetailsService`
refuses it, forgot-password and reset-password skip it, the Users screen's
set-password link and password fields and Profile's password change are
hidden and refused server-side (`User.isSsoBound`). The Users screen marks it
"Signs in with Google", can disable it, and can grant `editor` ("Can write");
granting `admin` is refused (`userAdmin.error.ssoAdmin`). A promoted reader
keeps `reader`. **A promoted reader must sign out and in again**: the
principal's authorities are the roles read at sign-in, `SecurityConfig`
checks them on `menu.rol` and `/pressroom-ui/authoring/**`, and promotion
invalidates no session, so until then the menu answers 403. **It writes in
the UI only**: it has no password, so Basic sign-in, and with it minting an
API token (`POST /api/v1/tokens`), is refused, and a reader's session
cookie is no credential on the API (401). `GET /api/v1/admin/users` reports `"sso"`.

## Session and cookies

`server.servlet.session.cookie.same-site=lax`, pinned by
`SessionCookiePolicyTest`. `Strict` drops the session on the return from the
provider. Sign-in changes the session id.

## Hazards found while building it

- **`SecurityConfig` sets `http.authenticationManager(...)` on the UI chain,
  which hides the providers `oauth2Login()` would register.** Every callback
  failed with `ProviderNotFoundException` until `SsoLogin` gave the
  `OAuth2LoginAuthenticationFilter` its own `ProviderManager` holding only the
  OIDC provider. Anyone touching the UI chain's authentication manager must
  keep that. The wrapper also turns a non-authentication `RuntimeException`
  into a failure the handler answers, instead of a 500.
- **Persistence-session release.** The security chain (order 40) runs before
  `PersistenceSessionFilter` (order 60). Anything here that ends a request
  inside the chain releases the persistence session itself, as
  `ApiTokenAuthFilter` does (`PersistenceSession.release`): the start filter,
  both handlers, and the resolver. Skip it and every sign-in leaves an
  EntityManager bound to a worker thread.
- **The resolver runs on every UI request**, so it matches the authorize path
  first and reads the Absolute URL (a database read) only there. It releases
  only when it returns a request: on null the chain continues to order 60, and
  on a throw `SsoFailureHandler` releases. A second release is not free (it
  opens a fresh EntityManager to close it), so each of these filters and
  handlers releases exactly once. That is why the two filters that ask
  `SessionRights` for the answer use `effectiveUnreleased`.
- **A request can still see more than one release.** `CredentialStampFilter`,
  `SessionRightsFilter` and `LastLoginRecorder` (told of every sign-in, a staff
  one included) each look something up and release it themselves, since they
  cannot know who ends the request. That is harmless: each has finished with
  what it read and committed what it wrote, and the next user of the thread gets
  a fresh EntityManager. It costs one that may go unused.
- **The customizer is set once in the constructor**; the delegate is shared by
  all threads.
- **The start filter compares the request's own scheme, host and port** with
  the Absolute URL's. Behind a proxy those are what
  `server.forward-headers-strategy=native` (Tomcat's RemoteIpValve) makes of
  `X-Forwarded-Proto`, and the `Host` the proxy passes through; a proxy that sends no `X-Forwarded-Proto` makes the public host
  look like another host to itself, and the start redirects to itself until
  the browser gives up ("too many redirects"). Caddy and cloudflared both
  send it.
- **Never log a registration, or anything whose `toString` carries one.**
  Older Spring Security versions printed `clientSecret='...'` in
  `ClientRegistration.toString()`; 7.2.0 leaves it out, and
  `LazyOidcClientRegistrationRepositoryTest` trips if a library change
  brings it back. `SsoLoginWiringTest` captures every logger at every
  level (`SsoLogCapture.everyLogger()`) across a failed and a successful
  sign-in and fails on the secret, or its Basic credential, anywhere in a log
  line or a response (criterion 4).
- **remember-me is disabled on the OAuth2 login filter**
  (`NullRememberMeServices`), so a hand-edited callback cannot set a cookie.
- **`ssoStartFilter` has a disabled `FilterRegistrationBean`**, or Boot also
  registers it container-wide on `/*`. Same hazard as `ApiTokenAuthFilter`.
- The authorized-client repository discards the access token; the default
  in-memory one would hold every reader's token forever.
- **The principal is a `PressroomOidcUser`, not a `UserDetails`.** Anything that
  reads the signed-in user off the security context must accept it (its
  `getName()` is the Pressroom username; a bare `OidcUser`'s is the provider's
  subject, never trusted). `PressroomHandlerInterceptor.resolveAuthenticatedUser`
  handled only `UserDetails` and `String`, so a reader promoted to editor was
  sent back to log in from `menu.rol` and every other page requiring a user.
  The unit sweeps signed readers in with a `UserDetails`, so only
  `SsoSignInIT` (criterion 29) saw it.

## Tests

Unit tests sit beside each class; `SsoConnectWiringTest` does the same for connecting and the merge; `SsoLoginWiringTest` drives the whole
start-authorize-callback round trip with a signed ID token.
Browser ITs, at both context paths against Keycloak in `it-selenium` (`browser-its.md`, "Keycloak"): `SsoSignInIT` for
the reader sign-in; `TwoRealmSignInIT` for the unlock, connecting, signing out and the realms' sign-out calls.
