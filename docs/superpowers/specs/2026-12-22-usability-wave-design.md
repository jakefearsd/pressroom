# Usability wave: admin and reader fixes found by using the product

Status: started 2026-12-22 on Jake's instruction to find and fix what needs no decision of theirs.
Every item was reproduced in a browser on a throwaway site before it was listed. Nothing here is a new feature.

Bounds: the design system stays (emphasis by weight, never size); the API's English stays, scripts read it; sign-in
behaviour stays as `2026-12-22-two-realm-sign-in-design.md` has it.

## Admin: behaviour

| Id | Done when |
|---|---|
| A1 | Ctrl+S and the save button keep a scheduled post scheduled and a contributor's pending post pending. The scheduled post's buttons read Update and Unschedule |
| A2 | After a save, the message (success or refusal) is inside the window, wherever the page was scrolled |
| A4 | A refusal says each problem once. New user, profile, new entry, new page and new redirect show it beside the control, in the form's own words; a missing text puts focus in the editor |
| A7 | A new screen opens at its top; Back returns to where the list was; a filter change does not jump |
| A8 | Adding a person who is already a member sets the level chosen, up or down, and the message names the level |
| A9 | Home shows the Entries link to everyone who may publish, however their role is stored |
| A10 | Bulk publish counts scheduled posts as scheduled |
| A11 | Create a weblog shows no raw code, and refuses an address that is no email address, as Settings does |
| A16 | Leaving Members with unsaved picks asks first; the remove dialog names the people |
| A17 | A new user starts with the server's language, never a blank one |
| A18 | Unpublishing says that readers can no longer see the post |
| A19, A20, A23 | The member box says what to type; the Templates empty state points to the form that is there; the two pin choices say how they differ |
| A24 | An unknown blog address shows one not-found page with a way back, to admins too |

## Admin: layout

| Id | Done when |
|---|---|
| A3 | The selected tab has at least 4.5:1 contrast in dark mode |
| A5 | At 390 px a comment's text and its buttons are visible without scrolling sideways |
| A6 | The footer covers nothing, on the React screens and the remaining JSPs |
| A12 | At 1024 px Entries shows status and actions; at 390 px it shows the status; a long unbroken title widens nothing |
| A13 | Media files shows files first: Add is the primary button, search and new folder open on demand, and an active search is shown open |
| A14 | A media tile never overlaps the next, whatever the name |
| A15 | Text boxes, selects and checkboxes show the same focus ring as buttons |
| A21, A22 | No raw browser buttons in Settings or Upload; upload fits 390 px |

## Reader pages

All in journal, travel, portfolio and site, and on the front page where it has the same part.

| Id | Done when |
|---|---|
| R1 | Any text a person types finds what its words find: `ferry!`, `coast/harbour`, `6" pipe`, `rent (weekly`, `where to eat?`, `AND`. The outage sentence appears only when search really failed. Valid query syntax still works |
| R2 | At 390 px a title of one long word does not make any page wider than the window |
| R3 | At 390 px a wide table scrolls inside itself and breaks no word into letters |
| R4 | Portfolio: the share row, Keep reading and what follows line up with the post's text |
| R6 | The contact and subscribe forms cannot be sent twice while sending, and empty themselves after success |
| R7 | The search button is visible while it has keyboard focus, and nothing moves |
| R8 | After a comment is deleted the count is right; after a delete, a held or a failed post, focus is in the comments section |
| R9 | At 390 px the account page shows each comment's post, date and Delete without scrolling; each Delete names its post |
| R10 | A printed post is the post: no bars, menus, forms or lists; code wraps; portfolio prints dark on white |
| R14 | With JavaScript off, a page with a contact form says that the form needs it |
| R15 | A field of only spaces is refused at the field, on contact and comments |
| R16 | An empty search claims no failed match |
| R17 | Search results mark no nav item as the current page |
| R18 | A wrong date or feed address of a real blog links back to that blog; a hidden or unknown blog gets the plain page |
| R19 | The search hint ends in an ellipsis, not in half a word |
| R20 | Later pages of a list carry their page number in the title |
| R21 | A code block that scrolls can be reached by keyboard in every browser |
| R22 | Front-page blog names and the portfolio search hint reach 4.5:1 |
| R23 | Two search regions on one page have different names |
| R25 | A French count of one is singular |

## Left for Jake

- R5: portfolio titles never show on touch screens; showing them changes how the grid looks there.
- R9's neighbour in the admin (contributors have no Entries link on Home): deliberate today.
- R11: a reader who signs in from the sign-in page itself lands on a 403. Where should they land?
- R12: no page links to the feed.
- R24: categories with no posts are linked in the nav.
- R13, a project of its own: Markdown pictures send the full original to phones.
