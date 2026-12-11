# Passwords and the dev credential

Developer notes moved out of `CLAUDE.md` (which is sent with every
request) so they are read only when this area is being changed. Section
names are unchanged, so an older "see CLAUDE.md, <section>" pointer
resolves through the index at the end of `CLAUDE.md`.

## Passwords
- **Password encryption cannot be configured or turned off.** Gone, all
  four paths that put plaintext in `pressroom_user.passphrase`:
  `passwds.encryption.enabled=false` (`DelegatingPasswordEncoder` encoding
  id `noop`), the unconditional `noop` encoder (`{noop}` rows authenticated
  anyway), `lazyUpgradeFrom=plaintext` (null-prefix no-op encoder:
  unprefixed strings authenticated), and the `enabled=false` lines in
  `pressroom-boot-dev.properties` / `pressroom-custom.properties`. Only
  `passwds.encryption.algorithm` (bcrypt/pbkdf2/scrypt/argon2) remains. An
  explicit `passwds.encryption.enabled` — file or
  `PRESSROOM_PASSWDS_ENCRYPTION_ENABLED` — **throws at startup**, like an
  unsupported `authentication.method`. A `{noop}` row is refused outright.
  `PasswordEncodingTest` pins it.
- **`TestUtils.setupUser` stores a precomputed `{bcrypt}` constant**
  (`TestUtils.TEST_PASSWORD` / `TEST_PASSWORD_HASH`), not a live `encode()`
  — bcrypt is slow, ~106 call sites (the bare `"password"` it once stored
  never authenticated).
- **The dev admin credential is `.pressroom-dev-secret`** — git-ignored,
  generated (`umask 077`) on the first `./pressroom db|dev|reset`, printed once.
  `bin/db/seed-dev-data.sql` applies it via pgcrypto inside Postgres; **not**
  under `bin/db/migrations/`, so it never reaches production. Source of
  truth: the next seed reverts web-UI password changes.
- **The seed's `ON CONFLICT` guard must stay a `CASE`.** `crypt()` raises
  `ERROR: invalid salt` on an unusable salt and PostgreSQL does not
  short-circuit `OR`, so an `OR` chain aborts on exactly the
  `{noop}`/truncated row it repairs. `DevSeedTest` runs the *shipped file*
  over every row shape.
- **`./pressroom token`** mints an API token for that admin via
  `pressroom-api auth login --password-stdin`. In `./pressroom`, never generate
  the secret with `tr -dc … </dev/urandom | head -c N`: under
  `set -o pipefail` `head` exiting early SIGPIPEs `tr` and the script dies
  silently at 141.

## One password rule

- **`PasswordRules` (`ui/controllers`) is the only password floor** (8
  characters), applied by every path that sets a chosen password: create and
  edit in `AdminApi`, `MeProfileApi` and
  `PasswordResetController` (2026-11). The edit and profile paths used to
  enforce nothing, so a one-character password went through. The refusal
  keys still say "8" in their text (`personForm.error.passwordTooShort`,
  `resetPassword.tooShort`), so a change to the floor changes them too.
- **The profile page asks for the current password** before it changes the
  password (`yourProfile.error.currentPassword` on `#currentPassword`),
  checked with the configured encoder; a stored hash the encoder cannot read
  refuses rather than throws. Profile fields other than the password do not
  need it.

## A password change ends the account's other sessions

`CredentialStampFilter` (`ui/core/security`, in the admin UI's security chain
after remember-me and before the anonymous filter) stamps each signed-in
session with a SHA-256 digest of the stored password hash, and the account it
belongs to. A request whose account now has another hash has its session
invalidated and its security context cleared, and carries on as anonymous
(2026-11). It decides about the password only: a disabled or deleted account
keeps its session here, because the checks downstream refuse it, and the
comments endpoints answer it with "disabled" (`CommentsControllerTest`).

- **It compares against the database**, so every way a password changes is
  covered: profile, admin user editor, reset link, `AdminApi`, and the admin
  account tool, which writes the row directly.
- **The changing session stays signed in**: `PUT /v1/me/password` (the only way anyone, an admin included,
  changes their own password) calls `CredentialStampFilter.restamp` after the save commits.
- **A lookup that throws ends the session** (fail closed).
- **A sign-in as someone else** in a session that never signed out keeps
  the session's attributes (only its id changes); the stamp's owner differs,
  so it is stamped afresh rather than ended.
- **Remember-me cookies need nothing**: their signature covers the password
  hash (`PressroomRememberMeServices`), so a change voids them.
- **`PressroomLoginSessionManager.invalidate` signs no one out**; it drops a
  cached `PressroomSession`, which the next request rebuilds from the
  still-valid login. Before this filter, the "kick them out" calls in the
  reset and admin-edit paths did nothing for an enabled account.
- A session that signed in before this shipped is stamped on its first
  request afterwards, so a change made before that request does not end it.

## The admin account tool

`deploy/admin-account.sh` (`create`, `reset-password`, `status`; compose
service `admin`, profile `tools`) is how production gets its first admin and
recovers a lost password. Spec: `docs/superpowers/specs/2026-10-10-admin-bootstrap-and-recovery-design.md`.

- **Trust model.** Running it at all means controlling the host and its
  `.env`, which already holds every database credential, so it adds no
  authority. Nothing reachable over HTTP can do what it does, which is why
  there is no web bootstrap or recovery endpoint.
- **The password route (D4).** The password is never an argument and is never
  printed. It goes into the environment of one `psql`, which reads it with
  `\getenv`, then binds it as a parameter (`crypt($1, …)` + `\bind :pw \g`;
  UNQUOTED `:pw`, since `:'pw'` would bind the quoted literal). Never
  `:'pw'` in statement text: psql substitutes it client-side, so a failed
  statement is logged by the server with the password in it (log lesson;
  `AdminAccountScriptTest` forces a failure and greps the container log).
  The hash is `{bcrypt}` +
  pgcrypto `crypt(…, gen_salt('bf', 10))`. Every `psql` call reads its SQL
  from a heredoc and never `-c`: `-c` does not substitute `-v` variables, and
  a heredoc stops psql swallowing the script's own stdin, where the
  `--password-stdin` line is.
- **Locale lesson.** Bash bracket ranges follow `LC_ALL`/`LC_COLLATE`, and
  the image runs `en_US.UTF-8`, where `[A-Za-z]` matches `ä`. The username
  check scopes `LC_ALL=C` to itself; never export it globally (it would make
  `${#PASSWORD}` count bytes). Every `psql` call has `|| die`, so a SQL error
  exits 1 and `status` never reports "no admin" for a check that could not run.
- **`IFS= read -r`** reads the password, so leading/trailing spaces and
  backslashes survive.
- **Restart caveat.** The running app caches loaded accounts, so after
  `reset-password` it keeps accepting the old password until
  `docker compose restart app`. The script prints
  that command; `AdminAccountScriptTest.aRunningTierKeepsTheOldPasswordUntilRestart`
  pins the behaviour.
- **Tests.** `AdminAccountScriptTest` runs the shipped script inside the
  PostgreSQL container with a psql argv shim (so a password in argv fails the
  test). `AdminRunbookTest` pins that `docker_deployment.md` documents every
  subcommand in the usage block.

## Typed passwords over the session-only API (React admin migration, wave 4)

The admin app sets passwords through session-only routes (SA-18), by the same rules as the screens, in one place
each: `AccountRules.passwordViolation` (a typed password is at least `PasswordRules.MIN_LENGTH`, 8; a violation
carries both the screen's message key and the API's code `password.tooShort`), and
`PasswordRules.matchesCurrent` (the profile's current-password check; fails closed on no account, nothing typed, no
hash or an unreadable hash).

- `PUT /v1/me/password` (`MeProfileApi`): `{currentPassword, newPassword}`; a wrong or missing current password is
  `profile.currentPasswordWrong` on `currentPassword`; a single-sign-on account is `user.ssoBound` and an agent
  `user.notAPerson`, on `newPassword`. It restamps the request's session (`CredentialStampFilter.restamp`), so the
  caller stays signed in and every other session of the account ends on its next request, as the profile page does.
- `PATCH /v1/admin/users/{u}` `password` and `POST /v1/admin/users` `password`: session-only fields (a token that
  sends one is 403 `auth.sessionOnly`, even an empty one). On create a typed password makes the account enabled and
  needs no mail; without one the account is created disabled with a mailed set-password link, as before. On patch the
  account's login cache is dropped (`PressroomLoginSessionManager.invalidate`) and its sessions end through the stamp
  mismatch. An admin's own password is refused there (409 `user.ownPasswordUseProfile`): it goes through the
  profile route, which asks for the current one. A disabled account's sessions are refused by the enabled checks.
- Tests: `MeProfileApiTest`, `AdminUsersSessionOnlyApiTest`.

## Failed sign-in block

The password form (`/pressroom_j_security_check`) refuses a client address for 5 minutes after its 3rd
failed attempt (`LoginThrottle`, `LoginThrottleFilter`; `login.throttle.*` in `pressroom.properties`,
startup-scoped). Keyed on `request.getRemoteAddr()` (Tomcat's `RemoteIpValve` resolves `X-Forwarded-For`),
never on the account: a per-username block would let anyone lock the owner out. A blocked attempt is refused
before the password is checked (so the right password does not get in), is redirected to
`login.rol?error=blocked` with the `login.throttled` message, and is not counted, so hammering does not extend
the block. The 5 minutes run from the failure that reached the threshold. A success clears the address. The
table is a bounded LRU. SSO sign-in and the forgot-password form are not part of it. The browser ITs lift
`login.throttle.threshold` in `pressroom-it.properties` (one shared admin account and address); the proof at the
production defaults is `SecurityConfigTest` and `LoginThrottleTest`.
