import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { account, API, handlers, overview, problem, recording, renderPeople, seen, server, fakeServer } from './harness';

const { http, HttpResponse } = handlers;

const on = (handle: string, permission = 'ADMIN') => ({ handle, name: handle, permission });
const before = [
  account('admin', { siteAdmin: true, weblogs: [on('beta'), on('gamma')] }),
  account('bot', { kind: 'AGENT', weblogs: [on('delta'), on('alpha', 'POST')] }),
  account('jake', { siteAdmin: true, weblogs: [on('alpha')] }),
  account('off', { enabled: false, weblogs: [on('delta')] }),
  account('rae', { writer: false })
];
let accounts = before;

fakeServer();
beforeEach(() => {
  accounts = before;
  server.use(
    http.get(`${API}/admin/accounts`, () => HttpResponse.json(overview(accounts))),
    http.get(`${API}/weblogs`, () => HttpResponse.json({ offset: 0, limit: 200, hasMore: false,
      items: ['gamma', 'beta', 'alpha', 'delta'].map((handle) => ({ handle, name: `${handle.charAt(0).toUpperCase()}${handle.slice(1)}` })) }))
  );
});

const row = async (name: string) => (await screen.findByRole('link', { name })).closest('tr') as HTMLElement;
const takeOver = (answer: Parameters<typeof recording>[0]) => { server.use(http.post(`${API}/admin/users/:userName/weblogs/take-over`, recording(answer))); };
const sent = () => seen.filter((s) => s.method === 'POST');
const apply = () => screen.getByRole('button', { name: 'Hand over' });
const confirm = (user: ReturnType<typeof userEvent.setup>) => user.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Hand over' }));

describe('Users, the Weblogs tab', () => {
  it('lists every weblog by name with who runs it and who else is on it', async () => {
    renderPeople('/admin/users?view=weblogs');
    const alpha = await row('Alpha');
    expect(within(alpha).getAllByRole('cell').slice(2).map((c) => c.textContent)).toEqual(['jake', 'bot']);
    expect(within(alpha).getByRole('link', { name: 'jake' })).toHaveAttribute('href', '/admin/users/jake');
    expect(within(alpha).getByRole('link', { name: 'bot' })).toHaveAttribute('href', '/admin/agents/bot');
    expect(within(screen.getByRole('table')).getAllByRole('row').slice(1).map((r) => r.getAttribute('data-weblog')))
      .toEqual(['alpha', 'beta', 'delta', 'gamma']);
    expect(screen.getByRole('link', { name: 'Weblogs' })).toHaveAttribute('aria-current', 'page');
  });

  it('says which weblog has no administrator who can sign in: an agent and a disabled account do not count', async () => {
    renderPeople('/admin/users?view=weblogs');
    expect(within(await row('Delta')).getByText('No administrator who can sign in')).toHaveClass('account-note');
    expect(screen.getAllByText('No administrator who can sign in')).toHaveLength(1);
  });

  it('offers the people who can run a weblog, starting from the signed-in one or the one the link names', async () => {
    const { unmount } = renderPeople('/admin/users?view=weblogs');
    const select = await screen.findByLabelText('New administrator');
    expect(within(select).getAllByRole('option').map((o) => o.textContent)).toEqual(['admin', 'jake']);
    expect(await screen.findByDisplayValue('jake')).toBe(select);
    unmount();
    renderPeople('/admin/users?view=weblogs&account=admin');
    expect(await screen.findByLabelText('New administrator')).toHaveValue('admin');
  });

  it('hands every weblog to one person in one step, after naming who gains and who loses what', async () => {
    const user = userEvent.setup();
    takeOver(() => {
      accounts = [account('admin', { siteAdmin: true }), account('jake', { siteAdmin: true, weblogs: ['alpha', 'beta', 'delta', 'gamma'].map((h) => on(h)) })];
      return HttpResponse.json({ items: [] });
    });
    renderPeople('/admin/users?view=weblogs&account=jake');
    await row('Alpha');
    expect(apply()).toBeDisabled();
    await user.click(screen.getByRole('checkbox', { name: 'Select every weblog' }));
    expect(screen.getByText('4 selected')).toBeInTheDocument();
    await user.selectOptions(screen.getByLabelText('The other administrators'), 'REMOVE');
    await user.click(apply());
    const dialog = screen.getByRole('dialog');
    expect(within(dialog).getAllByRole('listitem').map((li) => li.textContent)).toEqual([
      'jake becomes an administrator of: beta, delta, gamma', 'admin is taken off: beta, gamma', 'bot is taken off: delta', 'off is taken off: delta']);
    expect(sent()).toEqual([]);
    await confirm(user);
    expect(await screen.findByRole('status')).toHaveTextContent('The selected weblogs are handed over to jake.');
    expect(sent()).toEqual([{ method: 'POST', path: '/admin/users/jake/weblogs/take-over',
      body: { handles: ['alpha', 'beta', 'delta', 'gamma'], others: 'REMOVE' } }]);
    expect(within(await row('Beta')).getAllByRole('cell')[2]).toHaveTextContent(/^jake$/);
    expect(apply()).toBeDisabled();
  });

  it('keeps the other administrators unless told otherwise, and can make them authors', async () => {
    const user = userEvent.setup();
    takeOver(() => HttpResponse.json({ items: [] }));
    renderPeople('/admin/users?view=weblogs&account=jake');
    await user.click(within(await row('Beta')).getByRole('checkbox', { name: 'Select Beta' }));
    await user.click(apply());
    expect(within(screen.getByRole('dialog')).getAllByRole('listitem').map((li) => li.textContent)).toEqual(['jake becomes an administrator of: beta']);
    await user.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Cancel' }));
    expect(sent()).toEqual([]);
    await user.selectOptions(screen.getByLabelText('The other administrators'), 'AUTHOR');
    await user.click(apply());
    expect(screen.getByRole('dialog')).toHaveTextContent('admin becomes an author on: beta');
    await confirm(user);
    await screen.findByRole('status');
    expect(sent().map((s) => s.body)).toEqual([{ handles: ['beta'], others: 'AUTHOR' }]);
  });

  it('asks nothing and sends nothing when the weblogs are like that already', async () => {
    const user = userEvent.setup();
    renderPeople('/admin/users?view=weblogs&account=jake');
    const box = within(await row('Alpha')).getByRole('checkbox');
    await user.click(box);
    await user.click(apply());
    expect(await screen.findByRole('status')).toHaveTextContent('Nothing to change');
    expect(screen.queryByRole('dialog')).toBeNull();
    await user.click(box);
    expect(apply()).toBeDisabled();
  });

  it('shows a refusal in place and keeps the selection', async () => {
    const user = userEvent.setup();
    takeOver(() => problem(409, 'member.groupBloggingOff', 'Group blogging is off.'));
    renderPeople('/admin/users?view=weblogs&account=jake');
    await user.click(within(await row('Beta')).getByRole('checkbox'));
    await user.click(apply());
    await confirm(user);
    expect(await screen.findByRole('alert')).toHaveTextContent('Group blogging is off.');
    expect(screen.queryByRole('dialog')).toBeNull();
    expect(within(await row('Beta')).getByRole('checkbox')).toBeChecked();
  });

  it('says when the weblogs cannot be read', async () => {
    server.use(http.get(`${API}/weblogs`, () => problem(403, 'forbidden', 'No weblogs for you.')));
    renderPeople('/admin/users?view=weblogs');
    expect(await screen.findByRole('alert')).toHaveTextContent('No weblogs for you.');
    expect(screen.queryByRole('table')).toBeNull();
  });
});
