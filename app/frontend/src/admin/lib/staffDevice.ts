/**
 * A signed-in browser stops counting itself in Umami (SA-42).
 *
 * Umami's tracker, served same-origin at /analytics/script.js, sends nothing
 * (pageviews and events alike) while localStorage['umami.disabled'] is set.
 * The admin shares the blog's origin, so setting it here covers every blog on
 * the site's own host. It has to happen in the browser: rendered pages are
 * cached and shared, so the server cannot leave the tag out for staff.
 *
 * The key stays set on sign-out (a staff device stays a staff device). A user
 * who wants their visits counted says so on Your profile, which stores
 * COUNT_MY_VISITS so the next sign-in does not set the key again.
 *
 * Storage that is blocked or absent is skipped quietly: this is a display
 * nicety, and the admin must still load.
 */
export const UMAMI_DISABLED = 'umami.disabled';
export const COUNT_MY_VISITS = 'pressroom.countMyVisits';

type Store = Pick<Storage, 'getItem' | 'setItem' | 'removeItem'> | null | undefined;

/** The window's localStorage, or null where reading it throws (storage blocked). */
export function browserStorage(win: { readonly localStorage: Storage } | null | undefined): Store {
  try {
    return win?.localStorage ?? null;
  } catch {
    return null;
  }
}

/** Whether the user chose to have this browser's visits counted. */
export function countsMyVisits(store: Store): boolean {
  try {
    return store?.getItem(COUNT_MY_VISITS) === '1';
  } catch {
    return false;
  }
}

/** Called once a signed-in admin page loads: stop the tracker unless the user chose to be counted. */
export function markStaffDevice(store: Store): void {
  if (countsMyVisits(store)) {
    return;
  }
  try {
    store?.setItem(UMAMI_DISABLED, '1');
  } catch {
    // Storage blocked: nothing to remember the choice in.
  }
}

/** The profile's switch: count this browser's visits, or stop counting them again. False when the choice could not be stored. */
export function setCountMyVisits(store: Store, count: boolean): boolean {
  if (store === null || store === undefined) {
    return false;
  }
  try {
    if (count) {
      store.setItem(COUNT_MY_VISITS, '1');
      store.removeItem(UMAMI_DISABLED);
    } else {
      store.removeItem(COUNT_MY_VISITS);
      store.setItem(UMAMI_DISABLED, '1');
    }
    return true;
  } catch {
    // Storage blocked: the caller tells the person their choice was not kept.
    return false;
  }
}
