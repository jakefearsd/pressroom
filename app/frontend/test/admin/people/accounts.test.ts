import { groupOf, handover, holdersOf, matching, mayTakeOver, notesOn, reachOf } from '../../../src/admin/screens/people/accounts';
import { account } from './harness';

const NOW = Date.parse('2026-12-23T12:00:00Z');
const on = (handle: string, permission = 'ADMIN') => ({ handle, name: handle, permission });
const token = (change: object = {}) => ({ id: 't', label: 'cli', scopeRole: 'ADMIN', ...change });
const admin = (name: string, change: object = {}) => account(name, { siteAdmin: true, lastActive: '2026-12-22T12:00:00Z', ...change });

describe('groupOf', () => {
  it('goes by what the account can do; an agent is an agent, whatever it may do', () => {
    expect(groupOf(admin('jake'))).toBe('admins');
    expect(groupOf(account('ann'))).toBe('authors');
    expect(groupOf(account('rae', { writer: false }))).toBe('readers');
    expect(groupOf(admin('bot', { kind: 'AGENT' }))).toBe('agents');
  });
});

describe('reachOf', () => {
  it('is everything for a site administrator, the memberships for an author, comments for a reader', () => {
    expect(reachOf(admin('jake'))).toEqual({ kind: 'all' });
    expect(reachOf(account('ann', { weblogs: [on('alpha'), on('beta', 'POST')] }))).toEqual({ kind: 'weblogs', handles: ['alpha', 'beta'] });
    expect(reachOf(account('ann'))).toEqual({ kind: 'none' });
    expect(reachOf(account('rae', { writer: false }))).toEqual({ kind: 'comments' });
  });

  it('is nothing for a disabled account, administrator or not', () => {
    expect(reachOf(admin('old', { enabled: false }))).toEqual({ kind: 'disabled' });
  });

  it('is what the live tokens of an agent reach, not what the agent itself may do', () => {
    const bot = (change: object) => account('bot', { kind: 'AGENT', siteAdmin: true, weblogs: [on('beta')], ...change });
    expect(reachOf(bot({ tokens: [] }))).toEqual({ kind: 'noToken' });
    expect(reachOf(bot({ tokens: [token({ scopeWeblog: 'alpha' }), token({ scopeWeblog: 'alpha' })] }))).toEqual({ kind: 'weblogs', handles: ['alpha'] });
    expect(reachOf(bot({ tokens: [token({ scopeWeblog: 'alpha' }), token()] }))).toEqual({ kind: 'all' });
    expect(reachOf(bot({ siteAdmin: false, tokens: [token({ scopeWeblog: 'zed' }), token()] }))).toEqual({ kind: 'weblogs', handles: ['beta', 'zed'] });
  });
});

describe('notesOn', () => {
  it('names a token that may do everything everywhere for ever, and no lesser one', () => {
    expect(notesOn(admin('jake', { tokens: [token()] }), NOW)).toEqual([{ kind: 'tokenForever', label: 'cli' }]);
    expect(notesOn(admin('jake', { tokens: [token({ scopeRole: 'POST' }), token({ scopeWeblog: 'alpha' }),
      token({ expiresAt: '2027-01-01T00:00:00Z' })] }), NOW)).toEqual([]);
    expect(notesOn(account('ann', { tokens: [token()] }), NOW)).toEqual([]);
  });

  it('notes an agent that is a site administrator, and an administrator who cannot open the admin area', () => {
    expect(notesOn(admin('bot', { kind: 'AGENT', password: false }), NOW)).toEqual([{ kind: 'agentAdmin' }]);
    expect(notesOn(admin('jake', { password: false, publicSignIn: true }), NOW)).toEqual([{ kind: 'adminNoPassword' }]);
    expect(notesOn(admin('jake', { password: false, staffSignIn: true }), NOW)).toEqual([]);
  });

  it('notes an administrator nobody has used for ninety days, counted from its making when never used', () => {
    expect(notesOn(admin('old', { lastActive: '2026-09-24T12:00:00Z' }), NOW)).toEqual([{ kind: 'idle' }]);
    expect(notesOn(admin('old', { lastActive: '2026-09-24T12:00:01Z' }), NOW)).toEqual([]);
    expect(notesOn(admin('new', { lastActive: undefined, created: '2026-12-20T00:00:00Z' }), NOW)).toEqual([]);
    expect(notesOn(admin('new', { lastActive: undefined, created: '2026-01-01T00:00:00Z' }), NOW)).toEqual([{ kind: 'idle' }]);
  });

  it('says nothing about a disabled account', () => {
    expect(notesOn(admin('old', { enabled: false, tokens: [token()], lastActive: undefined }), NOW)).toEqual([]);
  });
});

describe('matching', () => {
  const all = [account('ada', { fullName: 'Ada Lovelace' }), account('bot', { kind: 'AGENT' }), account('rae', { emailAddress: 'R@Else.org' })];
  const names = (kind: 'people' | 'agents' | undefined, q: string) => matching(all, kind, q).map((a) => a.userName);
  it('filters by tab and by any part of the names or the email, in any case', () => {
    expect(names(undefined, '')).toEqual(['ada', 'bot', 'rae']);
    expect(names('people', '')).toEqual(['ada', 'rae']);
    expect(names('agents', '')).toEqual(['bot']);
    expect(names(undefined, ' LOVE ')).toEqual(['ada']);
    expect(names(undefined, 'else.org')).toEqual(['rae']);
    expect(names('agents', 'ada')).toEqual([]);
  });
});

describe('handing weblogs over', () => {
  const all = [admin('jake', { weblogs: [on('alpha')] }), admin('admin', { weblogs: [on('beta'), on('gamma')] }),
    account('ann', { weblogs: [on('beta'), on('alpha', 'POST')] })];

  it('is for people who can hold a role and sign in', () => {
    expect([account('ann'), admin('jake'), account('rae', { writer: false }), account('off', { enabled: false }), account('bot', { kind: 'AGENT' })]
      .map(mayTakeOver)).toEqual([true, true, false, false, false]);
  });

  it('finds who holds a role on a weblog', () => {
    expect(holdersOf(all, 'alpha').map((h) => [h.account.userName, h.permission])).toEqual([['jake', 'ADMIN'], ['ann', 'POST']]);
  });

  it('names what the person gains and, unless the others stay, who loses the role where', () => {
    expect(handover(all, ['alpha', 'beta', 'gamma'], 'jake', 'KEEP')).toEqual({ gains: ['beta', 'gamma'], loses: [] });
    expect(handover(all, ['alpha', 'beta', 'gamma'], 'jake', 'REMOVE')).toEqual({ gains: ['beta', 'gamma'],
      loses: [{ userName: 'admin', handles: ['beta', 'gamma'] }, { userName: 'ann', handles: ['beta'] }] });
    expect(handover(all, ['alpha'], 'jake', 'AUTHOR')).toEqual({ gains: [], loses: [] });
  });
});
