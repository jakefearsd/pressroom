import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { appRoutes } from '../../../src/admin/router';
import { adminBoot, renderRoutes } from '../support';

const API = 'http://pressroom.test/pressroom/api/v1';
let mode: 'pending' | 'failing' = 'pending';
const asked: string[] = [];

/** The account and meta always answer; every other read hangs (pending) or is refused (failing). */
const server = setupServer(
  http.get(`${API}/me`, () => HttpResponse.json({ userName: 'jake', screenName: 'Jake', kind: 'PERSON', globalAdmin: true, tokenScope: {},
    weblogs: [{ handle: 'alpha', name: 'Alpha Blog', permission: 'ADMIN' }] })),
  http.get(`${API}/meta`, () => HttpResponse.json({ version: '1', siteUrl: 'https://x.test', features: { customThemes: true, groupBlogging: true }, limits: {} })),
  http.all(`${API}/*`, ({ request }) => {
    asked.push(new URL(request.url).pathname);
    return mode === 'pending' ? new Promise<Response>(() => undefined)
      : HttpResponse.json({ status: 409, code: 'test.refused', detail: 'The read was refused.' },
        { status: 409, headers: { 'Content-Type': 'application/problem+json' } });
  })
);
beforeAll(() => { server.listen({ onUnhandledFrame: 'error' }); });
afterEach(() => { mode = 'pending'; asked.length = 0; window.localStorage.clear(); });
afterAll(() => { server.close(); });

/** Spec 2.2: every screen whose primary query is not there yet says so, and a failed read can be asked again. */
const SCREENS = [
  '/weblogs/alpha/entries', '/weblogs/alpha/trash', '/weblogs/alpha/comments', '/weblogs/alpha/categories', '/weblogs/alpha/entries/e1',
  '/weblogs/alpha/media/m1', '/weblogs/alpha/pages', '/weblogs/alpha/pages/trash', '/weblogs/alpha/pages/p1', '/weblogs/alpha/menu',
  '/weblogs/alpha/theme', '/weblogs/alpha/settings', '/weblogs/alpha/templates', '/weblogs/alpha/templates/t1',
  '/weblogs/alpha/stylesheet', '/weblogs/alpha/members', '/weblogs/alpha/inbox', '/weblogs/alpha/remove', '/weblogs/alpha/redirects', '/weblogs/alpha/audit',
  '/comments', '/admin/businesses', '/admin/businesses/b1', '/admin/users', '/admin/users/jake', '/admin/tokens',
  '/admin/config', '/admin/agents/helper', '/profile', '/', '/admin/setup', '/admin/maintenance', '/admin/traffic', '/weblogs/alpha/traffic'
];

describe.each(SCREENS)('%s', (path) => {
  it('shows the loading line while its data is on the way', async () => {
    renderRoutes(appRoutes, path, { boot: adminBoot });
    expect((await screen.findAllByText('Loading...'))[0]).toHaveClass('query-loading');
  });

  it('shows Try again when the read is refused, and it asks again', async () => {
    mode = 'failing';
    renderRoutes(appRoutes, path, { boot: adminBoot });
    const retry = await screen.findAllByRole('button', { name: 'Try again' });
    const before = asked.length;
    await userEvent.click(retry[0] as HTMLElement);
    await waitFor(() => { expect(asked.length).toBeGreaterThan(before); });
  });
});
