# Pressroom (next release): one sign-in for readers, a separate one for staff

Draft. Rename this file to the version when it is released.

Pressroom can now sign people in through two Keycloak realms: one for readers and one for staff. Both are off until they
are configured. With today's settings the sign-in works as before.

## Administrators

- A staff sign-in, once it is set up. An administrator can connect it to their account in Profile, with the password.
- An administrator can then sign in as a reader does. The session has a reader's rights until an admin page is opened.
  That page goes through the staff sign-in and comes back. The admin area then stays open for up to 10 hours.
- The password goes on working for everyone who has one, also while Keycloak is down.
- Taking the administrator role from an account, or giving it, affects sessions opened through a provider at once.
- After a save, the message is brought into view, wherever the page was scrolled.
- A form names each missing or refused field by its label, once, beside the field. Creating a user, Profile, a new entry
  or page and the Add redirect dialog check for missing fields before anything is sent.
- A new screen opens at its top, and Back returns to where the list was. Changing a filter does not move the page.
- An address of a blog that does not exist shows one "Page not found" page with a link to the main menu.
- Members: adding someone says "added as Author", and doing it for someone already on the list says their new level.
  Leaving with unsaved changes asks first, removing lists the names, and the Username box says which name it wants.
- A new user starts with the language of the page you are on, not the first language of the list.
- Create weblog refuses an email address that is not valid.

## Authors

- An author with a password can connect the reader sign-in in Profile, once Keycloak is set up. A reader account that
  already uses that sign-in is merged: its comments, saves, follows and reading history move to the author's account.
- Ctrl+S no longer takes a scheduled post off the schedule, or a post out of review. A scheduled post has the buttons
  Update and Unschedule.
- Unpublish says that readers can no longer see the post.
- Publishing several entries says how many were published and how many are only scheduled.
- The main menu links to Entries on the blogs you own too.
- The box that pins a post across the site is now called "Pin to the top of the site-wide list".
- Before a sign-in is disconnected, Profile says whether another one goes with it.
- Disconnecting a sign-in ends what it opened: other sessions signed in through it have a reader's rights from then on.

## Readers

- Signing out of Pressroom also signs out at Keycloak, and ending the sign-in at Keycloak ends the session here.
- "Delete my account" signs out at Keycloak too.
- After a sign-in that Pressroom refused, the next attempt asks at the provider who is there, so the next person at a
  shared computer is not taken for the last one.
- A sign-in no longer depends on the provider staying the same: an account is found by its Google ID after a move from
  Google to Keycloak and back.

## API

- `GET` and `POST /api/v1/me/sign-ins` and `DELETE /api/v1/me/sign-ins/{kind}`, for a session signed in with a password.
- A session limited to a reader's rights gets a 401 with the code `session.limited`.
- `POST /api/v1/weblogs` refuses an `emailAddress` that is not valid with a 400, code `email.invalid`, as `PATCH` does.

## Operations

- Eight sign-in settings, four of them new: `PRESSROOM_SSO_OIDC_IDP_HINT` and three `PRESSROOM_SSO_INTERNAL_OIDC_*`.
- Two addresses that Keycloak posts sign-outs to, under `/pressroom-ui/sso/backchannel/`. They must be reachable from the
  Keycloak host.

- A call to a sign-in provider is given up after a few seconds.

## Upgrading

- One migration, `V070`, runs by itself. It copies each reader's Google identity to a new table and changes nothing else,
  so while the sign-in settings are unchanged, going back to 0.23.2 is a redeploy.
- **Once the staff sign-in is on, go back by settings, not by release**: undo the move to `accounts` first, then the staff
  sign-in, and only then start an older release. On it, anyone who connected a sign-in or merged a reader account signs in
  with the password, because Google would give them a new reader account.
- **Before deploying, check that no administrator is without a password.** They would be locked out. The query is in
  `docker_deployment.md`, "Step 1".
- Change no sign-in setting with this release. Turn on the staff sign-in, and later move the readers, in the order that
  `docker_deployment.md` gives in "Two-realm sign-in (Keycloak)".
- Publish the new text of `docs/legal/blog-privacy-policy.md` only when readers move to the realm `accounts`, and set its
  effective date then.
