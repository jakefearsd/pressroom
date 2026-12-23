import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { editorBoot } from '../support';
import { READERS_SHOWN } from '../../../src/admin/screens/people/UserList';
import { account, API, handlers, heading, overview, problem, recording, renderPeople, seen, server, fakeServer } from './harness';

const { http, HttpResponse } = handlers;

const accounts = [
  account('ada', { screenName: 'Ada L', siteAdmin: true, publicSignIn: true, lastActive: '2026-11-25T08:30:00Z',
    weblogs: [{ handle: 'alpha', name: 'Alpha', permission: 'ADMIN' }, { handle: 'beta', name: 'Beta', permission: 'POST' }],
    tokens: [{ id: 't1', label: 'SuperAdmin', scopeRole: 'ADMIN' }] }),
  account('bot', { screenName: 'Bot', kind: 'AGENT', enabled: false, password: false }),
  account('rae', { screenName: 'Rae', writer: false, password: false, publicSignIn: true }),
  account('wim', { screenName: 'Wim', staffSignIn: true,
    weblogs: ['a', 'b', 'c', 'd', 'e', 'f'].map((handle) => ({ handle, name: handle, permission: 'POST' })) }),
  account('zoe', { screenName: 'Zoe', password: false })
];

fakeServer();
beforeEach(() => { server.use(http.get(`${API}/admin/accounts`, recording(() => HttpResponse.json(overview(accounts))))); });

const row = async (name: string) => (await screen.findByRole('link', { name })).closest('tr') as HTMLElement;
const cells = async (name: string) => within(await row(name)).getAllByRole('cell').map((c) => c.textContent);

describe('Users list', () => {
  it('groups the accounts by what they can do, administrators first', async () => {
    const { container } = renderPeople('/admin/users');
    expect(await heading()).toBeInTheDocument();
    expect(container.querySelector('#userListPage')).not.toBeNull();
    const table = await screen.findByRole('table');
    expect(table.id).toBe('userListTable');
    expect(within(table).getAllByRole('columnheader').map((h) => h.textContent)).toEqual(['Account', 'Signs in with', 'Can manage', 'Last active']);
    expect(within(table).getAllByRole('rowheader').map((h) => h.textContent)).toEqual(['Site administrators 1', 'Authors 2', 'Agents 1', 'Readers 1']);
    expect(within(table).getAllByRole('link').map((a) => a.getAttribute('data-username'))).toEqual(['ada', 'wim', 'zoe', 'bot', 'rae']);
    expect(screen.getByRole('link', { name: 'New person' })).toHaveAttribute('href', '/admin/users/new');
    expect(screen.getByRole('link', { name: 'New agent' })).toHaveAttribute('href', '/admin/agents/new');
    expect(screen.getByRole('link', { name: 'All' })).toHaveAttribute('aria-current', 'page');
    expect(seen).toHaveLength(1);
  });

  it('says how each account signs in, what it can manage and when it was last active', async () => {
    renderPeople('/admin/users');
    expect((await cells('Ada L')).slice(1)).toEqual(['Password \u00B7 Google \u00B7 API tokens: 1', 'Every weblogMemberships: 2', '2026-11-25 08:30 UTC']);
    expect((await cells('Wim')).slice(1)).toEqual(['Password \u00B7 Staff sign-in', 'a, b, c, d, and 2 more', 'Never']);
    expect((await cells('Zoe')).slice(1)).toEqual(['No sign-in', 'No weblog', 'Never']);
    expect((await cells('Bot')).slice(1)).toEqual(['No live API token', 'Nothing while disabled', 'Never']);
    expect((await cells('Rae')).slice(1)).toEqual(['Google', 'Comments only', 'Never']);
  });

  it('opens a person and an agent on their own pages, and marks the disabled one only', async () => {
    renderPeople('/admin/users');
    expect(await screen.findByRole('link', { name: 'Ada L' })).toHaveAttribute('href', '/admin/users/ada');
    expect(screen.getByRole('link', { name: 'Bot' })).toHaveAttribute('href', '/admin/agents/bot');
    expect(screen.getAllByText('Disabled')).toHaveLength(1);
    expect(within(await row('Bot')).getByText('Disabled')).toHaveClass('status-pill', 'status-disabled');
  });

  it('puts what needs a look beside the account it is about', async () => {
    renderPeople('/admin/users');
    const ada = await row('Ada L');
    expect(ada).toHaveClass('account-noted');
    expect(within(ada.nextElementSibling as HTMLElement).getByText('The API token \u201cSuperAdmin\u201d may do everything on the whole site and never expires.'))
      .toHaveClass('account-note');
    expect(await row('Wim')).not.toHaveClass('account-noted');
    expect(document.querySelectorAll('[data-notes-on]')).toHaveLength(1);
  });

  it('takes the tab and the text filter from the URL, and the tabs carry the filter', async () => {
    renderPeople('/admin/users?kind=agents&q=bo');
    expect(await screen.findByRole('link', { name: 'Bot' })).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Ada L' })).toBeNull();
    expect(screen.getByRole('link', { name: 'Agents' })).toHaveAttribute('aria-current', 'page');
    expect(screen.getByRole('link', { name: 'People' })).toHaveAttribute('href', '/admin/users?kind=people&q=bo');
    expect(screen.getByRole('link', { name: 'All' })).toHaveAttribute('href', '/admin/users?q=bo');
    expect(screen.getByRole('link', { name: 'Weblogs' })).toHaveAttribute('href', '/admin/users?view=weblogs');
  });

  it('applies the filter form to the URL', async () => {
    const user = userEvent.setup();
    const { router } = renderPeople('/admin/users');
    await screen.findByRole('link', { name: 'Ada L' });
    await user.type(screen.getByRole('searchbox', { name: 'Username, name or email' }), 'rae');
    await user.click(screen.getByRole('button', { name: 'Filter' }));
    await waitFor(() => { expect(router.state.location.search).toBe('?q=rae'); });
    expect(screen.queryByRole('link', { name: 'Ada L' })).toBeNull();
    expect(screen.getByRole('link', { name: 'Rae' })).toBeInTheDocument();
  });

  it('keeps a crowd of readers behind a button, and never the other groups', async () => {
    const many = (prefix: string, change: object) => Array.from({ length: READERS_SHOWN + 2 }, (_, i) => account(`${prefix}${String(i)}`, change));
    server.use(http.get(`${API}/admin/accounts`, () => HttpResponse.json(overview([...many('r', { writer: false }), ...many('w', {})]))));
    const user = userEvent.setup();
    renderPeople('/admin/users');
    const table = await screen.findByRole('table');
    expect(within(table).getAllByRole('link')).toHaveLength(2 * READERS_SHOWN + 2);
    await user.click(screen.getByRole('button', { name: `Show all readers (${String(READERS_SHOWN + 2)})` }));
    expect(within(table).getAllByRole('link')).toHaveLength(2 * READERS_SHOWN + 4);
    expect(screen.queryByRole('button', { name: /Show all readers/ })).toBeNull();
  });

  it('shows the empty state when nothing matches', async () => {
    renderPeople('/admin/users?q=zzz');
    expect(await screen.findByText('No accounts match.')).toHaveClass('empty-state-title');
    expect(screen.getByText('Clear the filter or pick another tab to see more accounts.')).toBeInTheDocument();
  });

  it('shows a refused list in place', async () => {
    server.use(http.get(`${API}/admin/accounts`, () => problem(403, 'forbidden', 'The list could not be read.')));
    renderPeople('/admin/users');
    expect(await screen.findByRole('alert')).toHaveTextContent('The list could not be read.');
  });

  it('keeps a non-admin out: no screen, and the API is never asked', async () => {
    renderPeople('/admin/users', editorBoot);
    expect(await screen.findByText('That page does not exist.')).toBeInTheDocument();
    expect(screen.queryByRole('table')).toBeNull();
    expect(seen).toEqual([]);
  });
});
