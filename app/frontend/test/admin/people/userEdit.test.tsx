import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { delay } from 'msw';
import { account, API, handlers, heading, overview, problem, recording, renderPeople, seen, server, fakeServer, adminBoot } from './harness';
import { leavePromptTests } from '../screens/leavePrompt';

const { http, HttpResponse } = handlers;

const ada = { userName: 'ada', screenName: 'Ada L', fullName: 'Ada Lovelace', emailAddress: 'ada@example.com', enabled: true,
  globalRoles: ['editor'], sso: false, kind: 'PERSON', locale: 'en_US', timeZone: 'Europe/London', writer: true };
const rae = { ...ada, userName: 'rae', screenName: 'Rae', emailAddress: 'rae@example.com', sso: true, writer: false, globalRoles: ['reader'] };
const bot = { userName: 'bot', screenName: 'Bot', emailAddress: 'bot@agents.invalid', enabled: true, globalRoles: ['editor'], sso: false, kind: 'AGENT' };
const options = { themes: [], locales: [{ id: 'en_US', name: 'English (United States)' }, { id: 'de', name: 'German' }],
  timeZones: ['Europe/London', 'UTC'] };
let features = { groupBlogging: true, mailConfigured: true };
const memberships = [{ handle: 'alpha', name: 'Alpha', permission: 'ADMIN' }, { handle: 'beta', name: 'Beta', permission: 'POST' }];
let held = memberships;

fakeServer();
beforeEach(() => {
  features = { groupBlogging: true, mailConfigured: true };
  held = memberships;
  server.use(
    http.get(`${API}/meta/weblog-options`, () => HttpResponse.json(options)),
    http.get(`${API}/meta`, () => HttpResponse.json({ features, limits: {} })),
    http.get(`${API}/admin/users/:userName`, recording(({ params }) => {
      const found = [ada, rae, bot].find((u) => u.userName === params['userName']);
      return found === undefined ? problem(404, 'user.notFound', 'No such account.') : HttpResponse.json(found);
    })),
    http.get(`${API}/admin/users/:userName/weblogs`, () => HttpResponse.json({ items: held })),
    http.get(`${API}/weblogs`, () => HttpResponse.json({
      items: [{ handle: 'alpha', name: 'Alpha' }, { handle: 'beta', name: 'Beta' }, { handle: 'gamma', name: 'Gamma' }],
      offset: 0, limit: 200, hasMore: false }))
  );
});

const label = (name: string) => screen.findByLabelText(name);
/** Fills in what a new account must have besides its user name. */
const nameAndEmail = async (user: ReturnType<typeof userEvent.setup>) => {
  await user.type(screen.getByLabelText('Full name'), 'New Bie');
  await user.type(screen.getByLabelText('Email'), 'n@example.com');
};

describe('New person', () => {
  it('creates a person with an emailed link by default, sending no password', async () => {
    const user = userEvent.setup();
    server.use(http.post(`${API}/admin/users`, recording(() => HttpResponse.json(ada, { status: 201 }))));
    const { router } = renderPeople('/admin/users/new');
    expect(await heading()).toHaveTextContent('New user');
    expect(await screen.findByText('All fields are required.')).toHaveClass('pagetip');
    await user.type(await label('Username'), 'newbie');
    await user.type(screen.getByLabelText('Screen name'), 'Newbie');
    await user.type(screen.getByLabelText('Full name'), 'New Bie');
    await user.type(screen.getByLabelText('Email'), 'n@example.com');
    expect(screen.getByRole('radio', { name: 'Email a set-password link' })).toBeChecked();
    expect(screen.getByRole('radio', { name: 'Author' })).toBeChecked();
    expect(screen.getByLabelText('Enabled')).toBeChecked();
    await user.click(screen.getByRole('button', { name: 'Save' }));
    await waitFor(() => { expect(router.state.location.pathname).toBe('/admin/users'); });
    expect(seen.find((s) => s.method === 'POST')?.body).toEqual({
      userName: 'newbie', screenName: 'Newbie', fullName: 'New Bie', emailAddress: 'n@example.com',
      locale: 'en_US', timeZone: expect.any(String) as string, administrator: false, enabled: true });
    expect(router.state.location.state).toEqual({ message: 'User created. A set-password link has been emailed.' });
  });

  it('sets a password now and makes a site admin when asked', async () => {
    const user = userEvent.setup();
    server.use(http.post(`${API}/admin/users`, recording(() => HttpResponse.json(ada, { status: 201 }))));
    const { router } = renderPeople('/admin/users/new');
    await user.type(await label('Username'), 'newbie');
    await nameAndEmail(user);
    await user.click(screen.getByRole('radio', { name: 'Set a password now' }));
    await user.click(screen.getByRole('radio', { name: 'Site admin' }));
    await user.type(screen.getByLabelText('Password'), 'longenough1');
    await user.click(screen.getByRole('button', { name: 'Save' }));
    await waitFor(() => { expect(router.state.location.pathname).toBe('/admin/users'); });
    expect(seen.find((s) => s.method === 'POST')?.body).toMatchObject({ password: 'longenough1', administrator: true });
    expect(router.state.location.state).toEqual({ message: 'User "newbie" created' });
  });

  it('sends the Enabled box as cleared, as the JSP posted it', async () => {
    const user = userEvent.setup();
    server.use(http.post(`${API}/admin/users`, recording(() => HttpResponse.json(ada, { status: 201 }))));
    const { router } = renderPeople('/admin/users/new');
    await user.type(await label('Username'), 'newbie');
    await nameAndEmail(user);
    await user.click(screen.getByLabelText('Enabled'));
    await user.click(screen.getByRole('button', { name: 'Save' }));
    await waitFor(() => { expect(router.state.location.pathname).toBe('/admin/users'); });
    expect(seen.find((s) => s.method === 'POST')?.body).toMatchObject({ enabled: false });
  });

  it('offers the emailed link only when the server can mail one; otherwise a password is set now', async () => {
    const user = userEvent.setup();
    features = { groupBlogging: true, mailConfigured: false };
    server.use(http.post(`${API}/admin/users`, recording(() => HttpResponse.json(ada, { status: 201 }))));
    const { router } = renderPeople('/admin/users/new');
    await user.type(await label('Username'), 'newbie');
    await nameAndEmail(user);
    expect(screen.queryByRole('radio', { name: 'Email a set-password link' })).toBeNull();
    expect(screen.queryByRole('radio', { name: 'Set a password now' })).toBeNull();
    await user.type(screen.getByLabelText('Password'), 'longenough1');
    await user.click(screen.getByRole('button', { name: 'Save' }));
    await waitFor(() => { expect(router.state.location.pathname).toBe('/admin/users'); });
    expect(seen.find((s) => s.method === 'POST')?.body).toMatchObject({ password: 'longenough1' });
    expect(router.state.location.state).toEqual({ message: 'User "newbie" created' });
  });

  it('puts a refused field on its control and the problem in place', async () => {
    const user = userEvent.setup();
    server.use(http.post(`${API}/admin/users`, () => problem(409, 'user.nameInUse', 'Username already in use.',
      [{ field: 'userName', message: 'Username already in use.' }])));
    const { router } = renderPeople('/admin/users/new');
    await user.type(await label('Username'), 'ada');
    await nameAndEmail(user);
    await user.click(screen.getByRole('button', { name: 'Save' }));
    const field = await screen.findByLabelText('Username');
    await waitFor(() => { expect(field).toHaveClass('is-invalid'); });
    expect(field).toHaveAttribute('aria-invalid', 'true');
    // focus moves in an effect after the commit that marks the field: wait for it too
    await waitFor(() => { expect(field).toHaveFocus(); });
    // Said once, beside the field.
    expect(screen.getByText('Username already in use.')).toHaveAttribute('id', 'bean_userName-error');
    expect(field).toHaveAttribute('aria-describedby', 'bean_userName_help bean_userName-error');
    expect(screen.queryByRole('alert')).toBeNull();
    expect(router.state.location.pathname).toBe('/admin/users/new');
  });

  it('names every missing field by its label, beside it, before asking the server', async () => {
    const user = userEvent.setup();
    renderPeople('/admin/users/new');
    await user.click(await screen.findByRole('radio', { name: 'Set a password now' }));
    await user.click(screen.getByRole('button', { name: 'Save' }));
    for (const [text, id] of [['Username', 'bean_userName'], ['Full name', 'bean_fullName'], ['Email', 'bean_email'], ['Password', 'bean_password']] as const) {
      expect(await screen.findByText(`${text} is a required field`)).toHaveAttribute('id', `${id}-error`);
    }
    expect(screen.queryByText('Screen name is a required field')).toBeNull();
    await waitFor(() => { expect(screen.getByLabelText('Username')).toHaveFocus(); });
    expect(screen.queryByRole('alert')).toBeNull();
    expect(seen.filter((s) => s.method === 'POST')).toEqual([]);
  });

  it('starts with the language of the page, not the first of the list', async () => {
    server.use(http.get(`${API}/meta/weblog-options`, () => HttpResponse.json({ ...options,
      locales: [{ id: '', name: '' }, { id: 'de', name: 'German' }, { id: 'en_US', name: 'English (United States)' }] })));
    const { unmount } = renderPeople('/admin/users/new', { ...adminBoot, uiLocale: 'en-US' });
    expect(await screen.findByLabelText('Locale')).toHaveValue('en_US');
    expect(within(screen.getByLabelText('Locale')).queryByRole('option', { name: '' })).toBeNull();
    unmount();
    // The page's language without a country still beats the first of the list, and an unknown one takes the first real choice.
    const second = renderPeople('/admin/users/new', { ...adminBoot, uiLocale: 'en' });
    expect(await screen.findByLabelText('Locale')).toHaveValue('en_US');
    second.unmount();
    renderPeople('/admin/users/new', { ...adminBoot, uiLocale: 'fi' });
    expect(await screen.findByLabelText('Locale')).toHaveValue('de');
  });

  it('shows the JSP wording when the mail cannot be sent', async () => {
    const user = userEvent.setup();
    server.use(http.post(`${API}/admin/users`, () => problem(400, 'user.mailNotConfigured', 'Mail is off.')));
    renderPeople('/admin/users/new');
    await user.type(await label('Username'), 'newbie');
    await nameAndEmail(user);
    await user.click(screen.getByRole('button', { name: 'Save' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('No outgoing mail is configured; set a password directly instead.');
  });
});

describe('Edit person', () => {
  it('loads the account, keeps the user name read-only and saves the changes', async () => {
    const user = userEvent.setup();
    server.use(http.patch(`${API}/admin/users/ada`, recording(() => HttpResponse.json(ada))));
    const { router } = renderPeople('/admin/users/ada');
    expect(await heading()).toHaveTextContent('Edit user');
    expect(await screen.findByText('Editing user ada')).toHaveClass('subtitle');
    const name = await label('Username');
    expect(name).toHaveValue('ada');
    expect(name).toHaveAttribute('readonly');
    expect(await screen.findByLabelText('Screen name')).toHaveValue('Ada L');
    expect(screen.getByLabelText('Locale')).toHaveValue('en_US');
    expect(screen.getByLabelText('Time zone')).toHaveValue('Europe/London');
    expect(screen.getByLabelText('Enabled')).toBeChecked();
    expect(screen.getByLabelText('Administrator')).not.toBeChecked();
    expect(screen.queryByLabelText('Can write (editor)')).toBeNull();
    await user.clear(screen.getByLabelText('Screen name'));
    await user.type(screen.getByLabelText('Screen name'), 'Countess');
    await user.click(screen.getByLabelText('Administrator'));
    await user.click(screen.getByRole('button', { name: 'Save' }));
    await waitFor(() => { expect(router.state.location.pathname).toBe('/admin/users'); });
    expect(seen.find((s) => s.method === 'PATCH')?.body).toEqual({
      screenName: 'Countess', fullName: 'Ada Lovelace', emailAddress: 'ada@example.com', locale: 'en_US',
      timeZone: 'Europe/London', enabled: true, administrator: true });
    expect(router.state.location.state).toEqual({ message: 'User saved.' });
  });

  it('sends a typed password only when one is entered', async () => {
    const user = userEvent.setup();
    server.use(http.patch(`${API}/admin/users/ada`, recording(() => HttpResponse.json(ada))));
    renderPeople('/admin/users/ada');
    await user.type(await label('Password'), 'brandnewpass');
    await user.click(screen.getByRole('button', { name: 'Save' }));
    await waitFor(() => { expect(seen.some((s) => s.method === 'PATCH')).toBe(true); });
    expect(seen.find((s) => s.method === 'PATCH')?.body).toMatchObject({ password: 'brandnewpass' });
  });

  it('refuses an admin disabling or demoting themselves, in the JSP wording, and stays on the page', async () => {
    const user = userEvent.setup();
    server.use(http.patch(`${API}/admin/users/ada`, () => problem(409, 'user.cantChangeOwnRole', 'You cannot remove your own administrator role.')));
    const { router } = renderPeople('/admin/users/ada');
    await user.click(await label('Enabled'));
    await user.click(screen.getByRole('button', { name: 'Save' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('You cannot change your own role.');
    expect(router.state.location.pathname).toBe('/admin/users/ada');
    server.use(http.patch(`${API}/admin/users/ada`, () => problem(409, 'user.cantDisableSelf', 'x')));
    await user.click(screen.getByRole('button', { name: 'Save' }));
    expect(await screen.findByText('You cannot disable your own account.')).toBeInTheDocument();
  });

  it('shows a refused email on the email field', async () => {
    const user = userEvent.setup();
    server.use(http.patch(`${API}/admin/users/ada`, () => problem(400, 'user.emailInvalid', 'Enter a valid email address.',
      [{ field: 'emailAddress', message: 'Enter a valid email address.' }])));
    renderPeople('/admin/users/ada');
    await user.click(await screen.findByRole('button', { name: 'Save' }));
    const email = await screen.findByLabelText('Email');
    await waitFor(() => { expect(email).toHaveAttribute('aria-invalid', 'true'); });
    // focus moves in an effect after the commit that marks the field: wait for it too
    await waitFor(() => { expect(email).toHaveFocus(); });
  });

  it('shows a single-sign-on account without password or administrator, with the writer box', async () => {
    const user = userEvent.setup();
    server.use(http.patch(`${API}/admin/users/rae`, recording(() => HttpResponse.json(rae))));
    renderPeople('/admin/users/rae');
    expect(await screen.findByText('Signs in with Google (single sign-on). This account has no password.')).toHaveAttribute('id', 'ssoBoundMarker');
    expect(screen.queryByLabelText('Password')).toBeNull();
    expect(screen.queryByLabelText('Administrator')).toBeNull();
    expect(screen.queryByRole('button', { name: 'Send set-password link' })).toBeNull();
    await user.click(screen.getByLabelText('Can write (editor)'));
    await user.click(screen.getByRole('button', { name: 'Save' }));
    await waitFor(() => { expect(seen.some((s) => s.method === 'PATCH')).toBe(true); });
    const body = seen.find((s) => s.method === 'PATCH')?.body as Record<string, unknown>;
    expect(body['writer']).toBe(true);
    expect(body).not.toHaveProperty('administrator');
    expect(body).not.toHaveProperty('password');
  });

  it('sends the password link only after confirming, and says where it went', async () => {
    const user = userEvent.setup();
    server.use(http.post(`${API}/admin/users/ada/password-link`, recording(() => new HttpResponse(null, { status: 204 }))));
    renderPeople('/admin/users/ada');
    await user.click(await screen.findByRole('button', { name: 'Send set-password link' }));
    const dialog = screen.getByRole('dialog');
    expect(dialog).toHaveTextContent('Email a set-password link to ada at ada@example.com?');
    await user.click(within(dialog).getByRole('button', { name: 'Cancel' }));
    expect(screen.queryByRole('dialog')).toBeNull();
    expect(seen.some((s) => s.path.includes('password-link'))).toBe(false);
    await user.click(screen.getByRole('button', { name: 'Send set-password link' }));
    await user.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Send set-password link' }));
    expect(await screen.findByRole('status')).toHaveTextContent('A set-password link has been emailed to ada@example.com.');
    expect(seen.filter((s) => s.path.includes('password-link'))).toHaveLength(1);
  });

  it('shows a refused password link in the JSP wording', async () => {
    const user = userEvent.setup();
    server.use(http.post(`${API}/admin/users/ada/password-link`, () => problem(400, 'user.mailNotConfigured', 'Mail is off.')));
    renderPeople('/admin/users/ada');
    await user.click(await screen.findByRole('button', { name: 'Send set-password link' }));
    await user.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Send set-password link' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('No outgoing mail is configured; set a password directly instead.');
  });

  it('says so when there is no such account', async () => {
    renderPeople('/admin/users/ghost');
    expect(await screen.findByText('No such user.')).toBeInTheDocument();
    expect(seen.map((s) => s.path)).toContain('/admin/users/ghost');
    expect(screen.queryByRole('button', { name: 'Save' })).toBeNull();
  });

  it('sends an agent to its own page, as the JSP did', async () => {
    const { router } = renderPeople('/admin/users/bot');
    await waitFor(() => { expect(router.state.location.pathname).toBe('/admin/agents/bot'); });
  });
});

describe('The account\'s weblogs', () => {
  const levels = (...userNames: Parameters<typeof account>[]) => {
    server.use(http.get(`${API}/admin/accounts`, () => HttpResponse.json(overview(userNames.map((args) => account(...args))))));
  };
  const level = (name: string) => screen.findByLabelText(`Level on ${name}`);
  const changes = () => seen.filter((s) => s.method === 'PATCH' && s.path === '/admin/users/ada/weblogs').map((s) => s.body);
  const saveWeblogs = () => screen.getByRole('button', { name: 'Save weblogs' });

  it('lists every weblog with the account\'s level on it', async () => {
    renderPeople('/admin/users/ada');
    const section = (await screen.findByRole('heading', { name: 'Weblogs' })).closest('section') as HTMLElement;
    expect(section.id).toBe('userWeblogsSection');
    expect((await within(section).findByRole('table')).id).toBe('userWeblogsTable');
    expect(await level('Alpha')).toHaveValue('ADMIN');
    expect(await level('Beta')).toHaveValue('POST');
    expect(await level('Gamma')).toHaveValue('NONE');
    expect(within(await level('Gamma')).getAllByRole('option').map((o) => o.textContent)).toEqual(['Admin', 'Author', 'Limited', 'No role']);
    expect(saveWeblogs()).toBeDisabled();
  });

  it('saves several changes in one call, and only the changes', async () => {
    const user = userEvent.setup();
    server.use(http.patch(`${API}/admin/users/ada/weblogs`, recording(() => {
      held = [memberships[0] as (typeof memberships)[number], { handle: 'gamma', name: 'Gamma', permission: 'EDIT_DRAFT' }];
      return HttpResponse.json({ items: held });
    })));
    renderPeople('/admin/users/ada');
    await user.selectOptions(await level('Beta'), 'NONE');
    await user.selectOptions(await level('Gamma'), 'EDIT_DRAFT');
    await user.click(saveWeblogs());
    expect(await screen.findByRole('status')).toHaveTextContent('Weblogs saved.');
    expect(changes()).toEqual([{ changes: [{ handle: 'beta', permission: 'NONE' }, { handle: 'gamma', permission: 'EDIT_DRAFT' }] }]);
    expect(await level('Beta')).toHaveValue('NONE');
    expect(await level('Gamma')).toHaveValue('EDIT_DRAFT');
    expect(saveWeblogs()).toBeDisabled();
  });

  it('sets every weblog to one level at once, to be saved like any change', async () => {
    const user = userEvent.setup();
    server.use(http.patch(`${API}/admin/users/ada/weblogs`, recording(() => HttpResponse.json({ items: held }))));
    renderPeople('/admin/users/ada');
    await level('Alpha');
    expect(screen.getByLabelText('Set every weblog to')).toHaveValue('ADMIN');
    await user.click(screen.getByRole('button', { name: 'Set' }));
    expect(await level('Gamma')).toHaveValue('ADMIN');
    expect(changes()).toEqual([]);
    await user.click(saveWeblogs());
    await screen.findByRole('status');
    expect(changes()).toEqual([{ changes: [{ handle: 'beta', permission: 'ADMIN' }, { handle: 'gamma', permission: 'ADMIN' }] }]);
  });

  it('sends one save for two clicks', async () => {
    const user = userEvent.setup({ delay: null });
    server.use(http.patch(`${API}/admin/users/ada/weblogs`, recording(async () => { await delay(120); return HttpResponse.json({ items: held }); })));
    renderPeople('/admin/users/ada');
    await user.selectOptions(await level('Beta'), 'ADMIN');
    await user.click(saveWeblogs());
    expect(saveWeblogs()).toBeDisabled();
    await user.click(saveWeblogs());
    await screen.findByRole('status');
    expect(changes()).toHaveLength(1);
  });

  it('shows a refused save in place and keeps what was chosen', async () => {
    const user = userEvent.setup();
    server.use(http.patch(`${API}/admin/users/ada/weblogs`, () => problem(409, 'member.lastAdminOf', 'Alpha would have no administrator.')));
    renderPeople('/admin/users/ada');
    await user.selectOptions(await level('Alpha'), 'NONE');
    await user.click(saveWeblogs());
    expect(await screen.findByRole('alert')).toHaveTextContent('Alpha would have no administrator.');
    expect(await level('Alpha')).toHaveValue('NONE');
  });

  it('asks before leaving with unsaved levels, also when the person was saved', async () => {
    const user = userEvent.setup();
    server.use(http.patch(`${API}/admin/users/ada`, recording(() => HttpResponse.json(ada))));
    const { router } = renderPeople('/admin/users/ada');
    await user.selectOptions(await level('Beta'), 'ADMIN');
    await user.click(screen.getByRole('button', { name: 'Save' }));
    expect(await screen.findByRole('dialog')).toBeInTheDocument();
    expect(router.state.location.pathname).toBe('/admin/users/ada');
  });

  it('opens no new weblog while group blogging is off, but still lowers what is there', async () => {
    features = { groupBlogging: false, mailConfigured: true };
    const user = userEvent.setup();
    renderPeople('/admin/users/ada');
    expect(await level('Gamma')).toBeDisabled();
    expect(await level('Beta')).toBeEnabled();
    expect(screen.getByText('Group blogging is turned off, so an account cannot be added to a weblog here.')).toHaveAttribute('id', 'userWeblogsGroupBloggingOff');
    await user.click(screen.getByRole('button', { name: 'Set' }));
    expect(await level('Gamma')).toHaveValue('NONE');
    expect(await level('Beta')).toHaveValue('ADMIN');
  });

  it('tells a site administrator what a role still adds, and leads to handing weblogs over', async () => {
    levels(['ada', { siteAdmin: true }]);
    renderPeople('/admin/users/ada');
    expect(await screen.findByText(/A site administrator can manage every weblog without a role/)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Hand weblogs over from other administrators' }))
      .toHaveAttribute('href', '/admin/users?view=weblogs&account=ada');
  });

  it('offers a reader no level', async () => {
    held = [];
    levels(['rae', { writer: false }]);
    renderPeople('/admin/users/rae');
    expect(await screen.findByText('A reader cannot hold a role on a weblog.')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Save weblogs' })).toBeNull();
  });

  it('opens with what the account is, how it signs in, what it can manage and its live tokens', async () => {
    levels(['ada', { siteAdmin: true, publicSignIn: true, lastActive: '2026-12-22T10:00:00Z',
      tokens: [{ id: 't1', label: 'cli', scopeRole: 'ADMIN' }, { id: 't2', label: 'feed', scopeRole: 'READ', scopeWeblog: 'alpha', expiresAt: '2027-01-01T00:00:00Z' }] }]);
    renderPeople('/admin/users/ada');
    expect(await screen.findByText('Site admin. Signs in with: Password \u00B7 Google \u00B7 API tokens: 2. Can manage: Every weblog.')).toBeInTheDocument();
    const summary = document.getElementById('accountSummary') as HTMLElement;
    expect(summary).toHaveTextContent('Created 2026-01-02 03:04 UTC. Last active: 2026-12-22 10:00 UTC.');
    expect(within(summary).getAllByRole('listitem').map((li) => li.textContent)).toEqual([
      'cli (Admin, All its weblogs). Expires: Never', 'feed (Read, alpha). Expires: 2027-01-01 00:00 UTC']);
    expect(within(summary).getByRole('link', { name: 'Manage API tokens' })).toHaveAttribute('href', '/admin/tokens');
    expect(within(summary).getByText(/never expires/)).toHaveClass('account-note');
  });

  it('keeps a non-admin out of the account page', async () => {
    const { editorBoot } = await import('../support');
    renderPeople('/admin/users/ada', editorBoot);
    expect(await screen.findByText('That page does not exist.')).toBeInTheDocument();
    expect(seen).toEqual([]);
  });
});

leavePromptTests('UserEdit', {
  savedPath: '/admin/users',
  open: async () => {
    server.use(http.patch(`${API}/admin/users/ada`, recording(() => HttpResponse.json(ada))));
    const { router } = renderPeople('/admin/users/ada');
    await screen.findByDisplayValue('Ada L');
    return router;
  },
  edit: async (user) => { await user.type(screen.getByLabelText('Screen name'), 'x'); },
  save: async (user, router) => {
    await user.click(screen.getByRole('button', { name: 'Save' }));
    await waitFor(() => { expect(router.state.location.pathname).toBe('/admin/users'); });
  }
});
