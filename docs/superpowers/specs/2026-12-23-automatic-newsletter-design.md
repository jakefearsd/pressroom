# New posts by email, automatically

Asked for by Jake on 2026-12-23, from the back-office session's proposal, once
listmonk could send (Brevo, `news.wikantik.com`) and Market Updates took
sign-ups. This is the short design; it supersedes "Not built" in
`docker_deployment.md`, "Newsletter".

## What it does

A weblog setting, **Email new posts automatically**, off by default. While it is
on, a post is emailed to the weblog's list about an hour after it is published,
whoever or whatever published it. The hour is for fixing a typo, unpublishing, or
choosing not to email that post.

## Approaches

- **A queue in Pressroom, sent by a scheduled task (chosen).** One hook covers
  the editor, the scheduler, the API and agents, and gives the delay.
- The blogger agent calls send after publishing: no delay, misses every other
  route, and a token may not send (SA-25).
- listmonk's own `send_at`: the content is fixed at publish time, so a typo
  corrected within the hour would still be mailed, and the narrow API user
  cannot read or cancel a campaign.

## What "done" means

**Which posts**

1. A post arriving at PUBLISHED (editor, scheduler, API) on a weblog with the
   setting on is queued for one hour later.
2. Never queued: a post already sent; one whose publication time is before the
   setting was turned on; one dated more than 24 hours back (an import).
3. Saving a published post again does not queue it or move its time. Unpublishing
   stops the email; publishing again starts a new hour.
4. Turning the setting off stops what is waiting, and turning it on again does
   not revive it.
5. What is mailed is the post as it stands when it is sent.

**Never twice**

6. The campaign's id is stored before the campaign is started, and a retry starts
   the same campaign, first updated to the post as it is then. listmonk refuses to
   change one that was started and says why, which means it has gone.
   Checked against 7.0.0-beta.3 with the narrow role.
7. A send by hand and the task follow the same steps, so they cannot both mail.

**When it fails**

8. A failed send is tried again after 5 minutes, 15 minutes, 1, 3 and 6 hours,
   then stops. The editor says so, and the post can still be sent by hand.
9. Once three posts of a weblog have been mailed within 24 hours, by hand or not,
   the next is not mailed automatically, and the editor says why. It bounds a runaway agent.

**Who decides**

10. Only a signed-in weblog administrator turns the setting on or off, or changes
    the list while it is on: a token gets 403 `auth.sessionOnly`, as for sending
    (SA-25). A token's published post is mailed, because a person chose that.
11. It cannot be turned on without a list, listmonk API credentials, and the
    site's postal address (which the law asks of such mail).

**The email**

12. Links and images are absolute; tables and images carry inline styles; markup
    that only works on the site is dropped. `{{` in a post is text to listmonk,
    not a template. There is a plain-text part.
13. The site settings hold a reply-to address (optional) and the postal address.
    The footer says why the reader gets it; listmonk adds Unsubscribe.

**The screens**

14. The editor says before publishing that subscribers will be emailed, and
    afterwards when, with "Don't email this post" and "Send now".

## Data

`weblog.newsletter_auto_since` (null is off). `pressroom_entry_mailing`, a row per
entry: `state` (WAITING, CANCELLED, FAILED, LIMITED, or null when only sent by
hand), `due_at`, `auto_since`, `attempts`, `campaign_id`. "Sent" stays
`weblogentry.newsletter_sent_at`. Stamping it does not count as an edit: the
post's update time and the feed do not change.

## Not in it

Digests, per-post subjects, choosing recipients, open and click counts.
