import { screen } from '@testing-library/react';
import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { appRoutes } from '../../../src/admin/router';
import { editorBoot, renderRoutes } from '../support';

const API = 'http://pressroom.test/pressroom/api/v1';
const asked: string[] = [];
let permission = 'EDIT_DRAFT';
const server = setupServer(
  http.get(`${API}/me`, () => HttpResponse.json({ userName: 'jake', screenName: 'Jake', kind: 'PERSON', globalAdmin: false, tokenScope: {},
    weblogs: [{ handle: 'alpha', name: 'Alpha Blog', permission }] })),
  http.get(`${API}/meta`, () => HttpResponse.json({ version: '1', siteUrl: 'https://x.test', features: { customThemes: true, groupBlogging: true }, limits: {} })),
  http.get(`${API}/me/weblogs`, () => HttpResponse.json({ weblogs: [] })),
  http.get(`${API}/weblogs/:handle`, () => HttpResponse.json({ handle: 'alpha', name: 'Alpha Blog', active: true, timeZone: 'UTC' })),
  // Anything else a gated screen asks for is a request the person should never have caused.
  http.all(`${API}/*`, ({ request }) => {
    const path = new URL(request.url).pathname;
    asked.push(path);
    return /\/pages(\/p1)?$/.test(path) && !path.endsWith('/p1')
      ? HttpResponse.json([])
      : HttpResponse.json({ items: [], offset: 0, limit: 30, hasMore: false, total: 0 });
  })
);
beforeAll(() => { server.listen({ onUnhandledFrame: 'error' }); });
afterEach(() => { server.resetHandlers(); asked.length = 0; permission = 'EDIT_DRAFT'; });
afterAll(() => { server.close(); });

/** The screens the rail offers from a level up, which the server answers 403 below it: deep links get the not-found treatment. */
describe('weblog screens that need more than EDIT_DRAFT', () => {
  const NEEDS_POST = ['pages', 'pages/new', 'pages/p1', 'pages/trash', 'comments', 'trash', 'categories', 'inbox'];
  // Open to a contributor on purpose: Entries (its "submit for review" wording), media upload and a media file (the API lets a
  // contributor write media), reached from the editor and the library. Trash stays POST: restore and delete-forever need publish rights.
  const OPEN_TO_CONTRIBUTORS = ['entries', 'media/upload', 'media/m1'];
  const NEEDS_ADMIN = ['menu', 'traffic', 'settings', 'theme', 'remove', 'templates', 'templates/t1', 'stylesheet', 'members'];

  it.each([...NEEDS_POST, ...NEEDS_ADMIN])('shows a Limited member /weblogs/alpha/%s as not found, asking the API for nothing', async (path) => {
    renderRoutes(appRoutes, `/weblogs/alpha/${path}`, { boot: editorBoot });
    expect(await screen.findByText('That page does not exist.')).toBeInTheDocument();
    expect(asked).toEqual([]);
  });

  it.each(OPEN_TO_CONTRIBUTORS)('lets a Limited member open /weblogs/alpha/%s', async (path) => {
    renderRoutes(appRoutes, `/weblogs/alpha/${path}`, { boot: editorBoot });
    await screen.findByRole('heading', { level: 1 });
    expect(screen.queryByText('That page does not exist.')).toBeNull();
  });

  it.each(NEEDS_ADMIN)('shows an author (POST) /weblogs/alpha/%s as not found', async (path) => {
    permission = 'POST';
    renderRoutes(appRoutes, `/weblogs/alpha/${path}`, { boot: editorBoot });
    expect(await screen.findByText('That page does not exist.')).toBeInTheDocument();
    expect(asked).toEqual([]);
  });

  it.each(NEEDS_POST.filter((path) => path !== 'pages/p1'))('lets an author (POST) open /weblogs/alpha/%s', async (path) => {
    permission = 'POST';
    renderRoutes(appRoutes, `/weblogs/alpha/${path}`, { boot: editorBoot });
    await screen.findByRole('heading', { level: 1 });
    expect(screen.queryByText('That page does not exist.')).toBeNull();
  });
});

describe('the Server admin landing page', () => {
  it('is not shown to someone who is not a site admin', async () => {
    renderRoutes(appRoutes, '/admin', { boot: editorBoot });
    expect(await screen.findByText('That page does not exist.')).toBeInTheDocument();
  });
});
