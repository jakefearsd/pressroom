# Pressroom (next release): two sign-ins, and an easier admin and blog

Draft. Rename this file to the version when it is released.

Pressroom can now sign people in through two Keycloak realms: one for readers and one for staff. Both are off until they
are configured. With today's settings the sign-in works as before.

The rest is a pass over the screens and pages people use every day.

## Administrators

- A staff sign-in, once it is set up. An administrator can connect it to their account in Profile, after typing the
  password again.
- An administrator can then sign in as a reader does. The session has a reader's rights until an admin page is opened.
  That page goes through the staff sign-in and comes back. The admin area then stays open for up to 10 hours.
  Several admin tabs opened at once unlock together.
- The password goes on working for everyone who has one, also while Keycloak is down.
- Taking the administrator role from an account, or giving it, affects sessions opened through a provider at once.
- After a save, the message shows at the top of the window, wherever the page was scrolled, and the page does not move.
  A refusal brings you to the problem.
- A form names each missing or refused field by its label, once, beside the field. Creating a user, Profile, a new entry
  or page and the Add redirect dialog check for missing fields before anything is sent.
- A new screen opens at its top, and Back returns to where the list was. Changing a filter does not move the page.
- An address of a blog that does not exist shows one "Page not found" page with a link to the main menu.
- Members: adding someone says "added as Author", and doing it for someone already on the list says their new level.
  Leaving with unsaved changes asks first, removing lists the names, and the Username box says which name it wants.
- A new user starts with the language of the page you are on, not the first language of the list.
- Create weblog refuses an email address that is not valid.
- API tokens says when a token's owner is disabled: such a token is refused.
- Comments can be moderated on a phone: the text and its buttons fit the screen.
- The selected tab and the close button are readable in dark mode, text boxes, selects and checkboxes show the keyboard
  focus, and the footer no longer covers the end of a page.

## Authors

- An author with a password can connect the reader sign-in in Profile, once Keycloak is set up. A reader account that
  already uses that sign-in is merged: its comments, saves, follows and reading history move to the author's account.
- Ctrl+S no longer takes a scheduled post off the schedule, or a post out of review. A scheduled post has the buttons
  Update and Unschedule.
- "Save mine anyway" on a draft that someone else has published meanwhile no longer takes it down.
- The entry list shows status and actions at every width, and a long title no longer widens it. Where a column does not
  fit, its date or category is under the title.
- Media files opens on the files; "New folder" and "Search files" open on demand.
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
- "Sign out to use another account" is there after a refused sign-in.
- Two sign-ins at once in two tabs no longer end in an error.
- A session with a reader's rights only cannot delete an administrator's or author's account: that takes the password.
- A sign-in no longer depends on the provider staying the same: an account is found by its Google ID after a move from
  Google to Keycloak and back.
- Search takes what people type: a question mark, a quote or a bracket no longer answers that search is unavailable.
- On a phone, a long word in a title no longer makes the page scroll sideways, and a wide table scrolls inside itself.
- Contact and subscribe forms send once and empty themselves; a field of only spaces is refused at the field; without
  JavaScript the page says the form needs it.
- After deleting a comment the count is right, and the keyboard stays in the comments.
- Your account on a phone shows each comment's post, date and Delete.
- A printed post is just the post, with code wrapped and dark ink on white.
- Later list pages carry their number in the title, and an empty search no longer claims nothing matched.
- A wrong date or feed address leads back to the blog it was for.
- Keyboard: the search button shows when focused, and scrolling code blocks can be reached in every browser.
- Portfolio: the share row and Keep reading line up with the post.

## API

- `GET` and `POST /api/v1/me/sign-ins` and `DELETE /api/v1/me/sign-ins/{kind}`, for a session signed in with a password.
- A session limited to a reader's rights gets a 401 with the code `session.limited`.
- `POST /api/v1/weblogs` refuses an `emailAddress` that is not valid with a 400, code `email.invalid`, as `PATCH` does.
- `GET /api/v1/admin/tokens` says `ownerEnabled` for each token.

## Operations

- Eight sign-in settings, four of them new: `PRESSROOM_SSO_OIDC_IDP_HINT` and three `PRESSROOM_SSO_INTERNAL_OIDC_*`.
- Two addresses that Keycloak posts sign-outs to, under `/pressroom-ui/sso/backchannel/`. They must be reachable from the
  Keycloak host.

- A call to a sign-in provider is given up after a few seconds, and a provider that is down no longer holds the requests
  that serve the blogs.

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
