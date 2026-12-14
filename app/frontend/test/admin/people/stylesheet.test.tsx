import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { API, calls, open, problem, recordCalls, resetWorld, server, world, writes } from './harness';
import { leavePromptTests } from '../screens/leavePrompt';
import { APP_DRAFT_PREFIX } from '../../../src/admin/session/drafts';

let view: Record<string, unknown>;
const own = { exists: true, customTheme: false, sharedThemeStylesheet: true, contents: 'body{}', lastModified: '2026-01-01T00:00:00Z' };

beforeAll(() => { recordCalls(); server.listen({ onUnhandledFrame: 'error' }); });
afterEach(() => { server.resetHandlers(); });
afterAll(() => { server.close(); });
beforeEach(() => {
  resetWorld();
  window.localStorage.clear();
  view = own;
  server.use(http.get(`${API}/weblogs/alpha/stylesheet`, () => HttpResponse.json(view)));
});

describe('Stylesheet screen', () => {
  it('saves the edited CSS and says so', async () => {
    const user = userEvent.setup();
    server.use(http.put(`${API}/weblogs/alpha/stylesheet`, async ({ request }) => {
      const body = await request.json() as { contents: string };
      return HttpResponse.json({ ...own, contents: body.contents, lastModified: '2026-02-02T00:00:00Z' });
    }));
    open('/weblogs/alpha/stylesheet');
    const source = await screen.findByLabelText('Stylesheet source');
    expect(source).toHaveValue('body{}');
    expect(screen.getByText('You can customize!')).toBeInTheDocument();
    await user.clear(source);
    await user.type(source, 'p{{}');
    await user.click(screen.getByRole('button', { name: 'Save' }));
    expect(await screen.findByText('Stylesheet saved.')).toBeInTheDocument();
    expect(writes()).toMatchObject([{ method: 'PUT', path: '/weblogs/alpha/stylesheet', body: { contents: 'p{}' }, csrf: 'tok' }]);
    expect(screen.getByLabelText('Stylesheet source')).toHaveValue('p{}');
  });

  it('reverts only after confirmation, and shows the reverted CSS', async () => {
    const user = userEvent.setup();
    server.use(http.post(`${API}/weblogs/alpha/stylesheet/revert`, () =>
      HttpResponse.json({ ...own, contents: 'default{}', lastModified: '2026-03-03T00:00:00Z' })));
    open('/weblogs/alpha/stylesheet');
    await user.click(await screen.findByRole('button', { name: 'Revert' }));
    const dialog = screen.getByRole('dialog');
    expect(within(dialog).getByText("Revert your stylesheet to the theme's default?")).toBeInTheDocument();
    await user.click(within(dialog).getByRole('button', { name: 'Cancel' }));
    expect(writes()).toEqual([]);
    await user.click(screen.getByRole('button', { name: 'Revert' }));
    await user.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Revert' }));
    expect(await screen.findByText('Stylesheet reverted.')).toBeInTheDocument();
    expect(writes()).toMatchObject([{ method: 'POST', path: '/weblogs/alpha/stylesheet/revert' }]);
    expect(screen.getByLabelText('Stylesheet source')).toHaveValue('default{}');
  });

  it('deletes after confirmation and falls back to the copy step', async () => {
    const user = userEvent.setup();
    server.use(http.delete(`${API}/weblogs/alpha/stylesheet`, () => {
      view = { exists: false, customTheme: false, sharedThemeStylesheet: true };
      return new HttpResponse(null, { status: 204 });
    }));
    open('/weblogs/alpha/stylesheet');
    await user.click(await screen.findByRole('button', { name: 'Delete' }));
    expect(screen.getByText("Delete your stylesheet and use the theme's default?")).toBeInTheDocument();
    await user.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Delete' }));
    expect(await screen.findByText("Stylesheet deleted. The theme's default stylesheet is back in use.")).toBeInTheDocument();
    expect(await screen.findByRole('button', { name: 'Copy stylesheet' })).toBeInTheDocument();
    expect(writes()).toMatchObject([{ method: 'DELETE', path: '/weblogs/alpha/stylesheet' }]);
  });

  it('offers the copy step on a shared theme with a stylesheet of its own, then the editor', async () => {
    const user = userEvent.setup();
    view = { exists: false, customTheme: false, sharedThemeStylesheet: true };
    server.use(http.post(`${API}/weblogs/alpha/stylesheet/copy-from-shared`, () => HttpResponse.json(own)));
    open('/weblogs/alpha/stylesheet');
    expect(await screen.findByText(/Would you like to copy that stylesheet/)).toBeInTheDocument();
    expect(screen.queryByLabelText('Stylesheet source')).toBeNull();
    await user.click(screen.getByRole('button', { name: 'Copy stylesheet' }));
    expect(await screen.findByText('Custom stylesheet created.')).toBeInTheDocument();
    expect(await screen.findByLabelText('Stylesheet source')).toHaveValue('body{}');
    expect(writes()).toMatchObject([{ method: 'POST', path: '/weblogs/alpha/stylesheet/copy-from-shared' }]);
  });

  it('says a shared theme without a stylesheet cannot be customised', async () => {
    view = { exists: false, customTheme: false, sharedThemeStylesheet: false };
    open('/weblogs/alpha/stylesheet');
    expect(await screen.findByText(/does not provide a customizable stylesheet\./)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Copy stylesheet' })).toBeNull();
  });

  it('on a custom theme offers neither revert nor delete, and without a stylesheet says why', async () => {
    view = { exists: true, customTheme: true, sharedThemeStylesheet: false, contents: 'x{}', lastModified: 'a' };
    const first = open('/weblogs/alpha/stylesheet');
    await screen.findByLabelText('Stylesheet source');
    expect(screen.queryByRole('button', { name: 'Revert' })).toBeNull();
    expect(screen.queryByRole('button', { name: 'Delete' })).toBeNull();
    first.unmount();
    view = { exists: false, customTheme: true, sharedThemeStylesheet: false };
    open('/weblogs/alpha/stylesheet');
    expect(await screen.findByText(/since you are using a Custom Theme/)).toBeInTheDocument();
  });

  it('shows refusals in place: a save with no stylesheet, a revert on a custom theme, an empty-CSS field error', async () => {
    const user = userEvent.setup();
    server.use(
      http.put(`${API}/weblogs/alpha/stylesheet`, () =>
        problem(400, 'request.invalidFields', 'contents is required.', [{ field: 'contents', message: 'contents is required.' }])),
      http.post(`${API}/weblogs/alpha/stylesheet/revert`, () =>
        problem(409, 'stylesheet.customTheme', 'Only a shared theme can be reverted.'))
    );
    open('/weblogs/alpha/stylesheet');
    await user.click(await screen.findByRole('button', { name: 'Save' }));
    const source = screen.getByLabelText('Stylesheet source');
    expect(await screen.findByText('contents is required.')).toBeInTheDocument();
    expect(source).toHaveAttribute('aria-invalid', 'true');
    expect(source).toHaveFocus();
    expect(source).toHaveValue('body{}');
    await user.click(screen.getByRole('button', { name: 'Revert' }));
    await user.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Revert' }));
    expect(await screen.findByText('Only a shared theme can be reverted.')).toBeInTheDocument();
  });

  it('shows a save that lost its stylesheet (404) in the banner', async () => {
    const user = userEvent.setup();
    server.use(http.put(`${API}/weblogs/alpha/stylesheet`, () => problem(404, 'stylesheet.notFound', 'This weblog has no stylesheet of its own yet.')));
    open('/weblogs/alpha/stylesheet');
    await user.click(await screen.findByRole('button', { name: 'Save' }));
    expect(await screen.findByText('This weblog has no stylesheet of its own yet.')).toBeInTheDocument();
  });

  it('is not there for an author', async () => {
    world.permission = 'POST';
    open('/weblogs/alpha/stylesheet');
    expect(await screen.findByText('That page does not exist.')).toBeInTheDocument();
  });
});

describe('Stylesheet: a save refused because the stylesheet changed elsewhere', () => {
  let refused: boolean;
  const conflict = async () => {
    const user = userEvent.setup();
    view = { ...own, version: 'v1' };
    refused = false;
    server.use(http.put(`${API}/weblogs/alpha/stylesheet`, async ({ request }) => {
      const body = await request.json() as Record<string, unknown>;
      if (!refused) {
        refused = true;
        return HttpResponse.json({ status: 409, code: 'stylesheet.changed', detail: 'The stylesheet changed.', currentVersion: 'v2' },
          { status: 409, headers: { 'Content-Type': 'application/problem+json' } });
      }
      return HttpResponse.json({ ...own, contents: body['contents'], version: 'v3', lastModified: '2026-04-04T00:00:00Z' });
    }));
    open('/weblogs/alpha/stylesheet');
    const source = await screen.findByLabelText('Stylesheet source');
    await user.clear(source);
    await user.type(source, 'p{{}');
    await user.click(screen.getByRole('button', { name: 'Save' }));
    await screen.findByText('This stylesheet was changed elsewhere since you opened it.');
    return user;
  };
  const puts = () => calls.filter((c) => c.method === 'PUT').map((c) => c.body as Record<string, unknown>);

  it('sends the version the stylesheet was read with', async () => {
    const user = userEvent.setup();
    view = { ...own, version: 'v1' };
    server.use(http.put(`${API}/weblogs/alpha/stylesheet`, () => HttpResponse.json({ ...own, version: 'v2' })));
    open('/weblogs/alpha/stylesheet');
    await user.click(await screen.findByRole('button', { name: 'Save' }));
    await screen.findByText('Stylesheet saved.');
    expect(writes()[0]?.body).toEqual({ contents: 'body{}', expectedVersion: 'v1' });
  });

  it('shows the conflict panel in place of the banner and keeps what was typed', async () => {
    await conflict();
    expect(screen.getByLabelText('Stylesheet source')).toHaveValue('p{}');
    expect(screen.queryByText('The stylesheet changed.')).toBeNull();
  });

  it('Compare sets the stored CSS against mine', async () => {
    const user = await conflict();
    view = { ...own, contents: 'theirs{}', version: 'v2' };
    await user.click(screen.getByRole('button', { name: 'Compare' }));
    expect(await screen.findByText('-theirs{}', { selector: '.diff-removed' })).toBeInTheDocument();
    expect(screen.getByText('+p{}', { selector: '.diff-added' })).toBeInTheDocument();
  });

  it('Load theirs shows the stored CSS, dropping my edit and the local draft', async () => {
    const user = await conflict();
    view = { ...own, contents: 'theirs{}', version: 'v2', lastModified: '2026-05-05T00:00:00Z' };
    await user.click(screen.getByRole('button', { name: 'Load theirs' }));
    await waitFor(() => { expect(screen.getByLabelText('Stylesheet source')).toHaveValue('theirs{}'); });
    expect(screen.queryByText('This stylesheet was changed elsewhere since you opened it.')).toBeNull();
    expect(Object.keys(window.localStorage).filter((k) => k.startsWith(APP_DRAFT_PREFIX))).toEqual([]);
    expect(puts()).toHaveLength(1);
  });

  it('Save mine anyway sends my CSS again against the version now stored', async () => {
    const user = await conflict();
    await user.click(screen.getByRole('button', { name: 'Save mine anyway' }));
    await screen.findByText('Stylesheet saved.');
    expect(puts()[1]).toEqual({ contents: 'p{}', expectedVersion: 'v2' });
    expect(screen.queryByText('This stylesheet was changed elsewhere since you opened it.')).toBeNull();
  });
});

leavePromptTests('Stylesheet', {
  open: async () => {
    server.use(http.put(`${API}/weblogs/alpha/stylesheet`, async ({ request }) => {
      const body = await request.json() as { contents: string };
      return HttpResponse.json({ ...own, contents: body.contents });
    }));
    const { router } = open('/weblogs/alpha/stylesheet');
    await screen.findByLabelText('Stylesheet source');
    return router;
  },
  edit: async (user) => { await user.type(screen.getByLabelText('Stylesheet source'), 'x'); },
  save: async (user) => { await user.click(screen.getByRole('button', { name: 'Save' })); await screen.findByText('Stylesheet saved.'); }
});
