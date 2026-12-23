import type { QueryClient } from '@tanstack/react-query';

/**
 * Every cache invalidation in the admin, by what changed. A write calls the helper for the
 * data it touched; no screen or hook names a query key to `invalidateQueries` itself, so a
 * list cannot be left stale by a key one screen forgot (the entries list after an editor save,
 * the page picker after a page write). Each helper returns the promise of its refetches.
 */

/** The weblog switcher's and the rail's counts (drafts, trash, pending comments, unread inbox). */
export const invalidateCounts = (qc: QueryClient) => qc.invalidateQueries({ queryKey: ['me', 'weblogs'] });

/** The entries lists and the trash of a weblog, and the counts that follow them. */
export function invalidateEntries(qc: QueryClient, handle: string) {
  return Promise.all([
    qc.invalidateQueries({ queryKey: ['entries', handle] }),
    // A save can add a tag the suggestions should now offer.
    qc.invalidateQueries({ queryKey: ['tags', handle] }),
    invalidateCounts(qc)
  ]);
}

/** Revisions of one entry. */
export const invalidateEntryRevisions = (qc: QueryClient, handle: string, id: string) =>
  qc.invalidateQueries({ queryKey: ['entry-revisions', handle, id] });

/** The page list and trash, and the page pickers (menu, front page). */
export function invalidatePages(qc: QueryClient, handle: string) {
  return Promise.all([
    qc.invalidateQueries({ queryKey: ['pages', handle] }),
    qc.invalidateQueries({ queryKey: ['weblogPages', handle] }),
    // Unpublishing or trashing the front or privacy page clears it on the weblog, and its settings version moves.
    invalidateWeblog(qc, handle),
    // Deleting a page for good removes the menu rows that pointed at it.
    invalidateMenu(qc, handle)
  ]);
}

/** The single pages a weblog's editors have open (a restore or purge from the trash changes them). */
export const invalidatePage = (qc: QueryClient, handle: string) => qc.invalidateQueries({ queryKey: ['page', handle] });

/** Revisions of one page. */
export const invalidatePageRevisions = (qc: QueryClient, handle: string, pageId: string) =>
  qc.invalidateQueries({ queryKey: ['page-revisions', handle, pageId] });

/** Media lists, folders and files of a weblog. */
export const invalidateMedia = (qc: QueryClient, handle: string) => Promise.all([
  qc.invalidateQueries({ queryKey: ['media', handle] }),
  // A deleted file used as the logo or favicon is cleared on the weblog, and its settings version moves.
  invalidateWeblog(qc, handle)
]);

/** Reader comments: the moderation queue, the weblog's comments and the counts. */
export function invalidateComments(qc: QueryClient, handle: string) {
  return Promise.all([
    qc.invalidateQueries({ queryKey: ['commentQueue'] }),
    qc.invalidateQueries({ queryKey: ['comments', handle] }),
    invalidateCounts(qc)
  ]);
}

/** A weblog's menu (the database drops the rows of a deleted page or category). */
export const invalidateMenu = (qc: QueryClient, handle: string) => qc.invalidateQueries({ queryKey: ['menu', handle] });
export const invalidateCategories = (qc: QueryClient, handle: string) => Promise.all([
  qc.invalidateQueries({ queryKey: ['categories', handle] }),
  invalidateMenu(qc, handle)
]);
export const invalidateTemplates = (qc: QueryClient, handle: string) => qc.invalidateQueries({ queryKey: ['templates', handle] });
export const invalidateStylesheet = (qc: QueryClient, handle: string) => qc.invalidateQueries({ queryKey: ['stylesheet', handle] });
/** A weblog's redirect rules. */
export const invalidateRedirects = (qc: QueryClient, handle: string) => qc.invalidateQueries({ queryKey: ['redirects', handle] });
export const invalidateMembers = (qc: QueryClient, handle: string) => qc.invalidateQueries({ queryKey: ['members', handle] });
export const invalidateSubmissions = (qc: QueryClient, handle: string) => qc.invalidateQueries({ queryKey: ['submissions', handle] });
export const invalidateThemes = (qc: QueryClient, handle: string) => qc.invalidateQueries({ queryKey: ['weblogThemes', handle] });

/** One weblog's own record; `refetch: false` marks it stale without asking again (a weblog just removed). */
export const invalidateWeblog = (qc: QueryClient, handle: string, refetch = true) =>
  qc.invalidateQueries({ queryKey: ['weblog', handle], ...(refetch ? {} : { refetchType: 'none' as const }) });

/** The signed-in account and its weblogs (a weblog created, removed or its settings saved). */
export const invalidateMe = (qc: QueryClient) => qc.invalidateQueries({ queryKey: ['me'] });
/**
 * Every weblog of the site, as the admin's pickers list them (site admin reads), and each blog's related-blog
 * choices, which a renamed, hidden, new or removed blog changes.
 */
export const invalidateWeblogList = (qc: QueryClient) => Promise.all([
  qc.invalidateQueries({ queryKey: ['admin', 'weblogs'] }),
  qc.invalidateQueries({ queryKey: ['relatedBlogCandidates'] })
]);

export const invalidateProfile = (qc: QueryClient) => qc.invalidateQueries({ queryKey: ['profile'] });
export const invalidateSignIns = (qc: QueryClient) => qc.invalidateQueries({ queryKey: ['signIns'] });
export const invalidateMyTokens = (qc: QueryClient) => qc.invalidateQueries({ queryKey: ['myTokens'] });
export const invalidateUsers = (qc: QueryClient) => Promise.all([
  qc.invalidateQueries({ queryKey: ['accounts'] }),
  // Setup's "create a user" step counts accounts.
  qc.invalidateQueries({ queryKey: ['admin', 'accountCount'] })
]);
export const invalidateUser = (qc: QueryClient, userName: string) => qc.invalidateQueries({ queryKey: ['user', userName] });
/** Who may do what on which weblog: every account's roles, since handing weblogs over changes several, and the caller's own. */
export const invalidateMemberships = (qc: QueryClient) => Promise.all([
  qc.invalidateQueries({ queryKey: ['userWeblogs'] }),
  qc.invalidateQueries({ queryKey: ['accounts'] }),
  qc.invalidateQueries({ queryKey: ['me'] })
]);
export const invalidateAgent = (qc: QueryClient, userName: string) => Promise.all([
  qc.invalidateQueries({ queryKey: ['agent', userName] }),
  qc.invalidateQueries({ queryKey: ['accounts'] })
]);
export const invalidateSiteTokens = (qc: QueryClient) => Promise.all([
  qc.invalidateQueries({ queryKey: ['siteTokens'] }),
  qc.invalidateQueries({ queryKey: ['accounts'] })
]);
export const invalidateBusinesses = (qc: QueryClient) => Promise.all([
  qc.invalidateQueries({ queryKey: ['admin', 'businesses'] }),
  // The weblog settings' business picker.
  qc.invalidateQueries({ queryKey: ['weblogBusinesses'] })
]);
export const invalidateAdminRevisions = (qc: QueryClient) => qc.invalidateQueries({ queryKey: ['admin', 'revisions'] });

/** The site configuration and the meta the chrome reads from it. */
export function invalidateSiteConfig(qc: QueryClient) {
  return Promise.all([qc.invalidateQueries({ queryKey: ['admin', 'config'] }), qc.invalidateQueries({ queryKey: ['meta'] })]);
}
/** The configuration alone (a revert or an import that leaves the meta as it was). */
export const invalidateAdminConfig = (qc: QueryClient) => qc.invalidateQueries({ queryKey: ['admin', 'config'] });
