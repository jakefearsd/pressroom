import { screen, waitFor, within } from '@testing-library/react';
import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { appRoutes } from '../../../src/admin/router';
import { adminBoot, editorBoot, renderRoutes } from '../support';

const API = 'http://pressroom.test/pressroom/api/v1';

let home: object;
let features: object;
const base = { about: 'Notes', theme: 'journal', absoluteUrl: 'https://blog.example.com/x', canModerate: false, entryCount: 0, pendingComments: 0, newInquiries: 0, drafts: 0, scheduled: 0 };
const limited = { ...base, handle: 'lim', name: 'Limited Blog', permission: 'EDIT_DRAFT', actions: ['edit_draft'], entryCount: 2 };
const author = { ...base, handle: 'auth', name: 'Author Blog', permission: 'POST', actions: ['post'], canModerate: true, entryCount: 12, pendingComments: 3 };
const owner = { ...base, handle: 'own', name: 'Owner Blog', permission: 'ADMIN', actions: ['admin', 'post', 'edit_draft'], canModerate: true, entryCount: 5, about: undefined };

const server = setupServer(
  http.get(`${API}/me`, () => HttpResponse.json({ userName: 'jake', screenName: 'Jake', kind: 'PERSON', globalAdmin: false, tokenScope: {}, weblogs: [] })),
  http.get(`${API}/meta`, () => HttpResponse.json({ version: '1', features, limits: {} })),
  http.get(`${API}/me/weblogs`, () => HttpResponse.json(home))
);
beforeAll(() => { server.listen({ onUnhandledFrame: 'error' }); });
afterEach(() => { server.resetHandlers(); });
afterAll(() => { server.close(); });
beforeEach(() => {
  home = { weblogs: [limited, author, owner] };
  features = { customThemes: true, groupBlogging: true, userWeblogCreation: true, uploads: true, readerSignIn: false, analytics: true };
});

const row = (name: string) => screen.getByRole('heading', { level: 2, name: new RegExp(name) }).closest('.weblog-row') as HTMLElement;

describe('Home (the main menu)', () => {
  it('lists each weblog as a row: name linked to the site, handle, about, role sentence', async () => {
    renderRoutes(appRoutes, '/', { boot: editorBoot });
    expect(await screen.findByText('Access your weblogs here or create a new one.')).toHaveClass('subtitle');
    const heading = screen.getByRole('heading', { level: 2, name: /Author Blog/ });
    expect(heading).toHaveClass('mm_weblog_name', 'section-head');
    expect(within(heading).getByRole('link', { name: 'Author Blog' })).toHaveAttribute('href', 'https://blog.example.com/x');
    expect(heading.querySelector('.data')).toHaveTextContent('auth');
    expect(heading.querySelector('.bi-folder2-open')).not.toBeNull();
    expect(within(row('Author Blog')).getByText('Notes')).toBeInTheDocument();
    expect(within(row('Limited Blog')).getByText('Limited')).toHaveClass('role-label');
    expect(within(row('Author Blog')).getByText('Author')).toHaveClass('role-label');
    expect(screen.queryByText(/permission on this weblog/)).toBeNull();
    expect(row('Owner Blog').querySelector('.role-label')).toBeNull();
    expect(within(row('Owner Blog')).getByRole('group', { name: 'Owner Blog' })).toHaveClass('weblog-actions');
  });

  it('gives a limited member only New entry, with no entries list, comments, theme or settings', async () => {
    renderRoutes(appRoutes, '/', { boot: editorBoot });
    await screen.findByText('Limited Blog');
    const actions = row('Limited Blog');
    expect(within(actions).getByRole('link', { name: 'New entry' }))
      .toHaveAttribute('href', '/weblogs/lim/entries/new');
    expect(within(actions).getAllByRole('link').map((a) => a.textContent))
      .toEqual(['Limited Blog', 'New entry', 'View blog']);
  });

  it('gives a blog\'s own administrator the entries list: the owner holds every permission, limited included', async () => {
    renderRoutes(appRoutes, '/', { boot: editorBoot });
    await screen.findByText('Owner Blog');
    expect(within(row('Owner Blog')).getByRole('link', { name: /^Entries/ })).toHaveAttribute('href', '/weblogs/own/entries');
  });

  it('gives an author the entries list with its count and, when comments wait, the moderation pill', async () => {
    renderRoutes(appRoutes, '/', { boot: editorBoot });
    await screen.findByText('Author Blog');
    const actions = row('Author Blog');
    const entries = within(actions).getByRole('link', { name: /^Entries/ });
    expect(entries).toHaveAttribute('href', '/weblogs/auth/entries');
    expect(entries.querySelector('.data')).toHaveTextContent('12');
    const pill = within(actions).getByRole('link', { name: '3 awaiting approval' });
    expect(pill).toHaveClass('status-pill', 'status-pending');
    expect(pill).toHaveAttribute('href', '/weblogs/auth/comments?status=PENDING');
    expect(within(actions).queryByRole('link', { name: 'Settings' })).toBeNull();
    expect(within(actions).queryByRole('link', { name: 'Theme' })).toBeNull();
  });

  it('counts what waits as links: inquiries, drafts and scheduled posts, with when it last published', async () => {
    const now = Date.now();
    home = { weblogs: [{ ...author, pendingComments: 0, newInquiries: 2, drafts: 4, scheduled: 1,
      lastPublished: new Date(now - 3 * 86_400_000).toISOString() }] };
    renderRoutes(appRoutes, '/', { boot: editorBoot });
    await screen.findByText('Author Blog');
    const r = row('Author Blog');
    expect(within(r).getByRole('link', { name: '2 new inquiries' })).toHaveAttribute('href', '/weblogs/auth/inbox');
    expect(within(r).getByRole('link', { name: '4 drafts' })).toHaveAttribute('href', '/weblogs/auth/entries?status=DRAFT');
    expect(within(r).getByRole('link', { name: '1 scheduled' })).toHaveAttribute('href', '/weblogs/auth/entries?status=SCHEDULED');
    expect(within(r).getByText('Last published 3 days ago')).toBeInTheDocument();
    expect(within(r).getByRole('link', { name: 'View blog' })).toHaveAttribute('href', 'https://blog.example.com/x');
    expect(within(r).queryByRole('link', { name: /awaiting approval/ })).toBeNull();
  });

  it('says nothing is published for a blog that has not published, and one inquiry in the singular', async () => {
    home = { weblogs: [{ ...author, pendingComments: 0, newInquiries: 1 }] };
    renderRoutes(appRoutes, '/', { boot: editorBoot });
    await screen.findByText('Author Blog');
    expect(within(row('Author Blog')).getByText('Nothing published yet.')).toBeInTheDocument();
    expect(within(row('Author Blog')).getByRole('link', { name: '1 new inquiry' })).toBeInTheDocument();
    expect(within(row('Author Blog')).queryByRole('link', { name: /draft|scheduled/ })).toBeNull();
  });

  it('gives a limited member no count links, since the lists they open are not theirs', async () => {
    home = { weblogs: [{ ...limited, drafts: 3, scheduled: 1 }] };
    renderRoutes(appRoutes, '/', { boot: editorBoot });
    await screen.findByText('Limited Blog');
    expect(within(row('Limited Blog')).queryByRole('link', { name: /drafts|scheduled/ })).toBeNull();
  });

  it('lists blogs with waiting comments or inquiries first', async () => {
    home = { weblogs: [{ ...owner, name: 'Aaa Quiet', handle: 'aaa' }, { ...author, name: 'Zzz Busy', handle: 'zzz', pendingComments: 2 }] };
    renderRoutes(appRoutes, '/', { boot: editorBoot });
    await screen.findByText('Zzz Busy');
    const names = screen.getAllByRole('heading', { level: 2 }).map((h) => h.textContent);
    expect(names[0]).toMatch(/Zzz Busy/);
    expect(names[1]).toMatch(/Aaa Quiet/);
  });

  it('shows the cross-blog summary only when comments wait, linking to the queue', async () => {
    home = { weblogs: [{ ...author, pendingComments: 3 }, { ...owner, pendingComments: 2 }, { ...owner, handle: 'x', name: 'X', pendingComments: 0 }] };
    const first = renderRoutes(appRoutes, '/', { boot: editorBoot });
    const summary = await screen.findByText(/5 comments awaiting approval across 2 blogs/);
    expect(summary.closest('p')).toHaveClass('attention-summary');
    expect(within(summary.closest('p') as HTMLElement).getByRole('link', { name: 'Review all' })).toHaveAttribute('href', '/comments');
    first.unmount();
    home = { weblogs: [{ ...author, pendingComments: 1 }] };
    renderRoutes(appRoutes, '/', { boot: editorBoot });
    expect(await screen.findByText(/1 comment awaiting approval across 1 blog/)).toBeInTheDocument();
  });

  it('shows no summary when nothing waits', async () => {
    home = { weblogs: [{ ...author, pendingComments: 0, newInquiries: 4 }] };
    renderRoutes(appRoutes, '/', { boot: editorBoot });
    await screen.findByText('Author Blog');
    expect(document.querySelector('.attention-summary')).toBeNull();
  });

  it('shows no pill for nothing waiting, nor for a member who may not moderate', async () => {
    home = { weblogs: [{ ...author, pendingComments: 0 }, { ...limited, pendingComments: 4 }] };
    renderRoutes(appRoutes, '/', { boot: editorBoot });
    await screen.findByText('Author Blog');
    expect(document.querySelector('.status-pill')).toBeNull();
  });

  it('gives an owner Theme and Settings, and a custom theme goes to its templates only while custom themes are allowed', async () => {
    home = { weblogs: [owner, { ...owner, handle: 'cus', name: 'Custom Blog', theme: 'custom' }] };
    renderRoutes(appRoutes, '/', { boot: editorBoot });
    await screen.findByText('Custom Blog');
    expect(within(row('Owner Blog')).getByRole('link', { name: 'Theme' })).toHaveAttribute('href', '/weblogs/own/theme');
    expect(within(row('Owner Blog')).getByRole('link', { name: 'Settings' })).toHaveAttribute('href', '/weblogs/own/settings');
    expect(within(row('Custom Blog')).getByRole('link', { name: 'Theme' })).toHaveAttribute('href', '/weblogs/cus/templates');
  });

  it('leaves out the Theme link of a custom-theme weblog when custom themes are switched off', async () => {
    features = { ...features, customThemes: false };
    home = { weblogs: [{ ...owner, theme: 'custom' }] };
    renderRoutes(appRoutes, '/', { boot: editorBoot });
    await screen.findByText('Owner Blog');
    await waitFor(() => { expect(within(row('Owner Blog')).queryByRole('link', { name: 'Theme' })).toBeNull(); });
    expect(within(row('Owner Blog')).getByRole('link', { name: 'Settings' })).toBeInTheDocument();
  });

  it('shows a weblog with no address as plain text', async () => {
    home = { weblogs: [{ ...author, absoluteUrl: undefined }] };
    renderRoutes(appRoutes, '/', { boot: editorBoot });
    const heading = await screen.findByRole('heading', { level: 2, name: /Author Blog/ });
    expect(within(heading).queryByRole('link')).toBeNull();
  });

  it('invites a user with no weblog to create one, in place of the list', async () => {
    home = { weblogs: [] };
    renderRoutes(appRoutes, '/', { boot: editorBoot });
    await screen.findByText('No weblog yet.');
    expect(document.querySelector('.empty-state-title')).toHaveTextContent('No weblog yet.');
    expect(document.querySelector('.empty-state-body')).toHaveTextContent('A weblog is where your writing lives.');
    expect(document.getElementById('createWeblogLink')).toHaveAttribute('href', '/weblogs/new');
    expect(document.getElementById('createWeblogLink')).toHaveClass('btn', 'btn-primary');
    expect(document.querySelector('.subtitle')).toBeNull();
  });

  it('shows a site admin the Site section with its three screens, on the site space', async () => {
    home = { weblogs: [owner], siteSpace: 'site-space' };
    renderRoutes(appRoutes, '/', { boot: adminBoot });
    const site = (await screen.findByRole('heading', { level: 2, name: 'Site' })).closest('.weblog-row') as HTMLElement;
    expect(site).toHaveClass('site-row');
    expect(within(site).getByRole('link', { name: 'Pages' })).toHaveAttribute('href', '/weblogs/site-space/pages');
    expect(within(site).getByRole('link', { name: 'Media' })).toHaveAttribute('href', '/weblogs/site-space/media');
    expect(within(site).getByRole('link', { name: 'Theme' })).toHaveAttribute('href', '/weblogs/site-space/theme');
  });

  it('shows no Site section without a site space', async () => {
    renderRoutes(appRoutes, '/', { boot: editorBoot });
    await screen.findByText('Author Blog');
    expect(document.querySelector('.site-row')).toBeNull();
  });

  it('answers a failed read in place', async () => {
    server.use(http.get(`${API}/me/weblogs`, () => HttpResponse.json({ code: 'server.internalError', detail: 'Menu is down.' }, { status: 403 })));
    renderRoutes(appRoutes, '/', { boot: editorBoot });
    expect(await screen.findByText('Menu is down.')).toBeInTheDocument();
    expect(document.querySelector('.empty-state')).toBeNull();
  });
});

describe('Home sidebar', () => {
  const sidebar = () => document.getElementById('adminSidebar') as HTMLElement;

  it('offers a plain editor their profile, and the comment queue when they may moderate a blog', async () => {
    features = { ...features, groupBlogging: false };
    renderRoutes(appRoutes, '/', { boot: editorBoot });
    const profile = await screen.findByRole('link', { name: 'Your profile' });
    expect(profile).toHaveAttribute('href', '/profile');
    await screen.findByText('Author Blog');
    expect(sidebar().querySelectorAll('.sidebar-group')).toHaveLength(2);
    expect(sidebar().querySelector('.bi-person')).not.toBeNull();
    expect(within(sidebar()).getByRole('link', { name: 'Comments' })).toHaveAttribute('href', '/comments');
  });

  it('offers a limited member their profile only: no comment queue without a blog to moderate', async () => {
    features = { ...features, groupBlogging: false };
    home = { weblogs: [limited] };
    renderRoutes(appRoutes, '/', { boot: editorBoot });
    await screen.findByRole('link', { name: 'Your profile' });
    await screen.findByText('Limited Blog');
    expect(sidebar().querySelectorAll('.sidebar-group')).toHaveLength(1);
    expect(within(sidebar()).queryByRole('link', { name: 'Comments' })).toBeNull();
  });

  it('offers weblog creation when users may create them and group blogging is on, even with weblogs', async () => {
    renderRoutes(appRoutes, '/', { boot: editorBoot });
    const create = await screen.findByRole('link', { name: 'Create a weblog' });
    expect(create).toHaveAttribute('href', '/weblogs/new');
  });

  it('offers creation to a user with no weblog without group blogging, but not to one with a weblog', async () => {
    features = { ...features, groupBlogging: false };
    home = { weblogs: [] };
    const first = renderRoutes(appRoutes, '/', { boot: editorBoot });
    await waitFor(() => { expect(within(sidebar()).getByRole('link', { name: 'Create a weblog' })).toBeInTheDocument(); });
    first.unmount();
    home = { weblogs: [owner] };
    renderRoutes(appRoutes, '/', { boot: editorBoot });
    await screen.findByText('Owner Blog');
    expect(within(sidebar()).queryByRole('link', { name: 'Create a weblog' })).toBeNull();
  });

  it('does not offer creation when users may not create weblogs', async () => {
    features = { ...features, userWeblogCreation: false, groupBlogging: true };
    home = { weblogs: [] };
    renderRoutes(appRoutes, '/', { boot: editorBoot });
    await screen.findByText('No weblog yet.');
    expect(within(sidebar()).queryByRole('link', { name: 'Create a weblog' })).toBeNull();
  });

  it('gives a site admin the server administration group, and nobody else', async () => {
    renderRoutes(appRoutes, '/', { boot: adminBoot });
    expect(await screen.findByRole('link', { name: 'Server administration' }))
      .toHaveAttribute('href', '/admin/config');
    expect(sidebar().querySelector('.bi-wrench')).not.toBeNull();
  });

  it('gives an editor no server administration', async () => {
    renderRoutes(appRoutes, '/', { boot: editorBoot });
    await screen.findByText('Author Blog');
    expect(screen.queryByRole('link', { name: 'Server administration' })).toBeNull();
  });
});
