import type { AccountOverview } from '../../api/peopleQueries';

/** What the Users screen says about accounts, worked out from the one overview read. No text here, only what is true. */

export type Group = 'admins' | 'authors' | 'agents' | 'readers';
export const GROUPS: readonly Group[] = ['admins', 'authors', 'agents', 'readers'];

/** An account nobody has used for this long is worth a look when it is an administrator's. */
export const IDLE_DAYS = 90;
const DAY_MS = 86_400_000;

export function groupOf(account: AccountOverview): Group {
  if (account.kind === 'AGENT') {
    return 'agents';
  }
  return account.siteAdmin ? 'admins' : account.writer ? 'authors' : 'readers';
}

export type Reach =
  | { kind: 'all' | 'disabled' | 'comments' | 'noToken' | 'none' }
  | { kind: 'weblogs'; handles: string[] };

/**
 * What the account can manage. A person's rights are its role and memberships; an agent acts through its live tokens
 * only, so one that is limited to a weblog reaches that weblog, whatever the agent itself may do.
 */
export function reachOf(account: AccountOverview): Reach {
  if (!account.enabled) {
    return { kind: 'disabled' };
  }
  const member = account.weblogs.map((m) => m.handle);
  if (account.kind !== 'AGENT') {
    return account.siteAdmin ? { kind: 'all' } : !account.writer ? { kind: 'comments' } : weblogs(member);
  }
  if (account.tokens.length === 0) {
    return { kind: 'noToken' };
  }
  const unpinned = account.tokens.some((token) => !pinned(token));
  if (unpinned && account.siteAdmin) {
    return { kind: 'all' };
  }
  return weblogs([...new Set([...account.tokens.flatMap((token) => (pinned(token) ? [token.scopeWeblog ?? ''] : [])),
    ...(unpinned ? member : [])])].sort());
}

function weblogs(handles: string[]): Reach {
  return handles.length === 0 ? { kind: 'none' } : { kind: 'weblogs', handles };
}

function pinned(token: AccountOverview['tokens'][number]): boolean {
  return token.scopeWeblog !== undefined && token.scopeWeblog !== null && token.scopeWeblog !== '';
}

export type Note =
  | { kind: 'tokenForever'; label: string }
  | { kind: 'agentAdmin' | 'adminNoPassword' | 'idle' };

/** What an administrator should look at. A disabled account can do nothing, so there is nothing to say about it. */
export function notesOn(account: AccountOverview, now: number): Note[] {
  if (!account.enabled || !account.siteAdmin) {
    return [];
  }
  const notes: Note[] = account.tokens
    .filter((token) => token.scopeRole === 'ADMIN' && !pinned(token) && token.expiresAt === undefined)
    .map((token) => ({ kind: 'tokenForever', label: token.label ?? '' }));
  if (account.kind === 'AGENT') {
    return [...notes, { kind: 'agentAdmin' }];
  }
  if (!account.password && !account.staffSignIn) {
    notes.push({ kind: 'adminNoPassword' });
  }
  // One made last week that nobody has used yet is not idle.
  const since = account.lastActive ?? account.created;
  if (since !== undefined && now - Date.parse(since) >= IDLE_DAYS * DAY_MS) {
    notes.push({ kind: 'idle' });
  }
  return notes;
}

/** The accounts of a tab whose user name, names or email contain the text, ignoring case. */
export function matching(accounts: AccountOverview[], kind: 'people' | 'agents' | undefined, text: string): AccountOverview[] {
  const needle = text.trim().toLowerCase();
  return accounts.filter((a) => (kind === undefined || (a.kind === 'AGENT') === (kind === 'agents'))
    && (needle === '' || [a.userName, a.screenName, a.fullName, a.emailAddress].some((s) => s?.toLowerCase().includes(needle) === true)));
}

/** Who may be handed a weblog: a person who can sign in and may hold a role. An agent could not run one. */
export function mayTakeOver(account: AccountOverview): boolean {
  return account.enabled && account.kind === 'PERSON' && (account.writer || account.siteAdmin);
}

export interface Holder { account: AccountOverview; permission: string }

/** Who holds a role on the weblog, by user name. */
export function holdersOf(accounts: AccountOverview[], handle: string): Holder[] {
  return accounts.flatMap((account) => account.weblogs.filter((m) => m.handle === handle)
    .map((m) => ({ account, permission: m.permission })));
}

export type Others = 'KEEP' | 'AUTHOR' | 'REMOVE';

export interface Handover {
  /** The weblogs the account becomes an administrator of. */
  gains: string[];
  /** Whom it takes the administrator role from, and where. */
  loses: { userName: string; handles: string[] }[];
}

/** What handing the weblogs over will change, for the question asked first. */
export function handover(accounts: AccountOverview[], handles: string[], userName: string, others: Others): Handover {
  const admins = (handle: string) => holdersOf(accounts, handle).filter((h) => h.permission === 'ADMIN').map((h) => h.account.userName);
  const lost = new Map<string, string[]>();
  for (const handle of others === 'KEEP' ? [] : handles) {
    for (const other of admins(handle).filter((name) => name !== userName)) {
      lost.set(other, [...(lost.get(other) ?? []), handle]);
    }
  }
  return {
    gains: handles.filter((handle) => !admins(handle).includes(userName)),
    loses: [...lost].map(([name, where]) => ({ userName: name, handles: where }))
  };
}
