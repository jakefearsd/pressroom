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
