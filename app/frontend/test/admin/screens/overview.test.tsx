import { screen, within } from '@testing-library/react';
import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { appRoutes } from '../../../src/admin/router';
import { adminBoot, editorBoot, renderRoutes } from '../support';

const API = 'http://pressroom.test/pressroom/api/v1';
let permission: string;
let globalAdmin: boolean;
let features: Record<string, boolean>;
let row: Record<string, unknown> | undefined;
let revisionsFail = false;
let discovery: object;
let analytics: object;

const server = setupServer(
  http.get(`${API}/me`, () => HttpResponse.json({
    userName: 'jake', screenName: 'Jake', kind: 'PERSON', globalAdmin, tokenScope: {},
    weblogs: [{ handle: 'blog', name: 'The Blog', permission }]
  })),
  http.get(`${API}/meta`, () => HttpResponse.json({ version: '1', features, limits: {}, trashRetentionDays: 30 })),
  http.get(`${API}/me/weblogs`, () => HttpResponse.json({ weblogs: row === undefined ? [] : [row], siteSpace: 'site-space' })),
  http.get(`${API}/weblogs/blog`, () => HttpResponse.json({ handle: 'blog', name: 'The Blog', active: true, timeZone: 'UTC',
    absoluteUrl: 'https://blog.example.com/blog/' })),
  http.get(`${API}/admin/revisions`, () => revisionsFail ? HttpResponse.json({ status: 500, code: 'x', detail: 'no' }, { status: 500 })
    : HttpResponse.json({ entryRevisions: 120, pageRevisions: 8, kept: 3, approximateBytes: 2_500_000, total: 131, nextSweep: { total: 7 } })),
  http.get(`${API}/admin/discovery`, () => HttpResponse.json(discovery)),
  http.get(`${API}/admin/analytics`, () => HttpResponse.json(analytics))
);
beforeAll(() => { server.listen({ onUnhandledFrame: 'error' }); });
afterEach(() => { server.resetHandlers(); });
afterAll(() => { server.close(); });
beforeEach(() => {
  permission = 'ADMIN';
  globalAdmin = false;
  revisionsFail = false;
  features = { customThemes: true, groupBlogging: true, userWeblogCreation: false, uploads: true, readerSignIn: true,
    analytics: true, searchEnabled: true, mailConfigured: true };
  row = { handle: 'blog', name: 'The Blog', permission: 'ADMIN', actions: ['admin', 'post', 'edit_draft'], canModerate: true,
    entryCount: 5, pendingComments: 3, newInquiries: 1, drafts: 2, scheduled: 4, absoluteUrl: 'https://blog.example.com/blog/' };
  discovery = { state: 'OK', lastAttempt: '2026-11-25T10:00:00Z', scoredEntries: 120, candidates: 30 };
  analytics = { configured: false, registered: 0, total: 0, failures: [] };
});

const hrefs = (root: HTMLElement) => within(root).getAllByRole('link').map((a) => a.getAttribute('href'));

describe('the blog overview (/weblogs/:handle)', () => {
  it('shows the address, what is waiting, and a link to every screen the rail offers', async () => {
    renderRoutes(appRoutes, '/weblogs/blog', { boot: editorBoot });
    const page = await screen.findByRole('heading', { level: 1, name: 'The Blog' });
    expect(page).toBeInTheDocument();
    const overview = document.getElementById('weblog-overview') as HTMLElement;
    expect(overview).not.toBeNull();
    expect(within(overview).getByRole('link', { name: 'https://blog.example.com/blog/' })).toHaveAttribute('href', 'https://blog.example.com/blog/');
    expect(await within(overview).findByRole('link', { name: '3 awaiting approval' })).toHaveAttribute('href', '/weblogs/blog/comments?status=PENDING');
    expect(within(overview).getByRole('link', { name: '1 new inquiry' })).toHaveAttribute('href', '/weblogs/blog/inbox');
    expect(within(overview).getByRole('link', { name: '2 drafts' })).toHaveAttribute('href', '/weblogs/blog/entries?status=DRAFT');
    expect(within(overview).getByRole('link', { name: '4 scheduled' })).toHaveAttribute('href', '/weblogs/blog/entries?status=SCHEDULED');
    // Never disagrees with the rail: the same links, in the same order.
    const rail = document.getElementById('adminRail') as HTMLElement;
    const railLinks = hrefs(rail).filter((h) => h !== null && h.startsWith('/weblogs/blog/'));
    const screens = within(overview).getByRole('region', { name: 'Screens' });
    expect(hrefs(screens)).toEqual(railLinks);
    expect(railLinks.length).toBeGreaterThan(10);
  });

  it('says nothing is waiting when every count is zero', async () => {
    row = { ...row, pendingComments: 0, newInquiries: 0, drafts: 0, scheduled: 0 };
    renderRoutes(appRoutes, '/weblogs/blog', { boot: editorBoot });
    expect(await screen.findByText('Nothing is waiting.')).toBeInTheDocument();
  });

  it('gives a limited member New entry alone and no draft or moderation counts', async () => {
    permission = 'EDIT_DRAFT';
    row = { ...row, permission: 'EDIT_DRAFT', actions: ['edit_draft'], canModerate: false, pendingComments: 0, newInquiries: 0 };
    renderRoutes(appRoutes, '/weblogs/blog', { boot: editorBoot });
    const overview = await screen.findByRole('region', { name: 'Screens' });
    expect(hrefs(overview)).toEqual(['/weblogs/blog/entries/new']);
    expect(screen.queryByText('2 drafts')).toBeNull();
  });

  it('leaves out a custom-theme screen when the site does not offer it', async () => {
    features = { ...features, customThemes: false };
    renderRoutes(appRoutes, '/weblogs/blog', { boot: editorBoot });
    const screens = await screen.findByRole('region', { name: 'Screens' });
    expect(hrefs(screens)).not.toContain('/weblogs/blog/stylesheet');
    expect(hrefs(screens)).toContain('/weblogs/blog/theme');
  });

  it('shows the site space its three screens only, and no address or counts', async () => {
    globalAdmin = true;
    renderRoutes(appRoutes, '/weblogs/site-space', { boot: adminBoot });
    const screens = await screen.findByRole('region', { name: 'Screens' });
    expect(hrefs(screens)).toEqual(['/weblogs/site-space/pages', '/weblogs/site-space/media', '/weblogs/site-space/theme']);
    expect(document.getElementById('weblog-overview')).not.toBeNull();
    expect(screen.queryByText('Nothing is waiting.')).toBeNull();
  });
});

describe('the site admin overview (/admin)', () => {
  const open = () => renderRoutes(appRoutes, '/admin', { boot: adminBoot });
  beforeEach(() => { globalAdmin = true; });

  it('shows discovery, analytics and revision status from the Maintenance reads', async () => {
    analytics = { configured: true, reachable: true, registered: 3, total: 4, failures: [] };
    open();
    const overview = await screen.findByRole('heading', { level: 1, name: 'Server admin' }).then(() => document.getElementById('admin-overview') as HTMLElement);
    expect(overview).not.toBeNull();
    expect(await within(overview).findByText('Front page discovery')).toBeInTheDocument();
    expect(await within(overview).findByText('120 posts with traffic out of 30 eligible')).toBeInTheDocument();
    expect(await within(overview).findByText('3 of 4 blogs are registered with Umami.')).toBeInTheDocument();
    expect(await within(overview).findByText('120')).toBeInTheDocument();
    expect(within(overview).getByText('Revisions')).toBeInTheDocument();
  });

  it('names a feature that is off, with a sentence that it is set in the server configuration', async () => {
    features = { ...features, mailConfigured: false, readerSignIn: false };
    open();
    const list = await screen.findByRole('list', { name: 'Features' });
    const mail = within(list).getByText('Email').closest('li') as HTMLElement;
    expect(within(mail).getByText('Off')).toBeInTheDocument();
    expect(within(mail).getByText(/set in the server's configuration/)).toBeInTheDocument();
    const search = within(list).getByText('Search').closest('li') as HTMLElement;
    expect(within(search).getByText('On')).toBeInTheDocument();
    expect(within(search).queryByText(/server's configuration/)).toBeNull();
    expect(within(list).getAllByText(/set in the server's configuration/)).toHaveLength(2);
  });

  it('links to every admin rail screen', async () => {
    open();
    const screens = await screen.findByRole('region', { name: 'Screens' });
    const rail = document.getElementById('adminRail') as HTMLElement;
    await within(rail).findByRole('link', { name: 'Users' });
    const railLinks = hrefs(rail).filter((h) => h !== null && h.startsWith('/admin/'));
    expect(railLinks.length).toBeGreaterThanOrEqual(6);
    expect(hrefs(screens)).toEqual(railLinks);
  });

  it('shows a failed status read in place and keeps the rest', async () => {
    revisionsFail = true;
    open();
    expect(await screen.findByText('The revision figures could not be read. See the log.')).toBeInTheDocument();
    expect(await screen.findByText('Front page discovery')).toBeInTheDocument();
  });
});
