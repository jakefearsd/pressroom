import '@testing-library/jest-dom/vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { appRoutes } from '../../../src/admin/router';
import { editorBoot, renderRoutes } from '../support';
import { API, alpha, me, meta, options, problem, record, type Seen } from './weblogFixtures';

/*
 * Related blogs on the blog settings screen (spec 2026-12-17-related-blogs, "Declaring related blogs"):
 * the blogs the server offers, ticked when listed, sent as handles; the limit, a refusal in place, a listed
 * blog no longer offered, and the two settings that leave the list idle.
 */

let seen: Seen[];
let current: Record<string, unknown>;
let candidates: { handle: string; name: string }[] | null;
const server = setupServer(
  http.get(`${API}/me`, () => HttpResponse.json(me())),
  http.get(`${API}/meta`, () => HttpResponse.json(meta())),
  http.get(`${API}/meta/weblog-options`, () => HttpResponse.json(options)),
  http.get(`${API}/weblogs/alpha`, () => HttpResponse.json(current)),
  http.get(`${API}/weblogs/alpha/businesses`, () => HttpResponse.json({ items: [], offset: 0, limit: 200, hasMore: false, total: 0 })),
  http.get(`${API}/weblogs/alpha/pages`, () => HttpResponse.json([])),
  http.get(`${API}/weblogs/alpha/related-blogs/candidates`, () => candidates === null
    ? problem('auth.forbidden', 'nope', undefined, 403) : HttpResponse.json(candidates)),
  http.patch(`${API}/weblogs/alpha`, async ({ request }) => {
    await record(seen, request);
    const body = seen[seen.length - 1]?.body as Record<string, unknown>;
    current = { ...current, ...body };
    return HttpResponse.json(current);
  })
);
beforeAll(() => { server.listen(); });
afterEach(() => { server.resetHandlers(); });
afterAll(() => { server.close(); });
beforeEach(() => {
  seen = [];
  // No custom domain: a blog on its own domain shows no other blogs, so the list would be idle.
  current = { ...alpha, customDomain: undefined, relatedBlogs: ['gamma'] };
  candidates = [{ handle: 'beta', name: 'Beta Field Notes' }, { handle: 'gamma', name: 'Gamma Kitchen' },
    { handle: 'delta', name: '<b>Delta</b> & co' }];
});

const open = async () => {
  renderRoutes(appRoutes, '/weblogs/alpha/settings', { boot: editorBoot });
  await screen.findByLabelText('Title');
  return screen.findByRole('group', { name: 'Related blogs' });
};
const save = async (user: ReturnType<typeof userEvent.setup>) => {
  await user.click(screen.getByRole('button', { name: 'Save' }));
};

describe('Related blogs', () => {
  it('lists the blogs the server offers by name, ticks the listed ones, and says what the setting does', async () => {
    const group = await open();
    const boxes = await within(group).findAllByRole('checkbox');
    expect(boxes.map((b) => b.closest('.form-check')?.textContent)).toEqual(['Beta Field Notes', 'Gamma Kitchen', '<b>Delta</b> & co']);
    expect(within(group).getByLabelText('Gamma Kitchen')).toBeChecked();
    expect(within(group).getByLabelText('Beta Field Notes')).not.toBeChecked();
    // a name is the blog owner's text: shown as text, never as markup
    expect(group.querySelector('b')).toBeNull();
    expect(group).toHaveAccessibleDescription(
      'Posts here may link to fitting posts on these blogs. Chosen automatically, refreshed hourly. '
      + 'For links both ways, set this on the other blog too.');
    // placed after "Show more from the site", in General
    const moreFromSite = screen.getByLabelText(/Show popular posts from the site's other blogs/);
    expect(moreFromSite.compareDocumentPosition(group) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
  });

  it('sends the ticked blogs as handles, and only when the list changed', async () => {
    const user = userEvent.setup();
    const group = await open();
    await user.click(await within(group).findByLabelText('Beta Field Notes'));
    await save(user);
    expect(await screen.findByText('Settings saved.')).toBeInTheDocument();
    expect(seen.map((s) => s.body)).toEqual([{ relatedBlogs: ['beta', 'gamma'] }]);
    expect(within(group).getByLabelText('Beta Field Notes')).toBeChecked();

    await save(user);
    expect(seen).toHaveLength(1);
  });

  it('sends an empty list when the last one is unticked', async () => {
    const user = userEvent.setup();
    const group = await open();
    await user.click(await within(group).findByLabelText('Gamma Kitchen'));
    await save(user);
    await waitFor(() => { expect(seen).toHaveLength(1); });
    expect(seen[0]?.body).toEqual({ relatedBlogs: [] });
  });

  it('disables the unticked ones at ten, and says why', async () => {
    candidates = Array.from({ length: 12 }, (_, i) => ({ handle: `blog${String(i).padStart(2, '0')}`, name: `Blog ${String(i).padStart(2, '0')}` }));
    current = { ...current, relatedBlogs: candidates.slice(0, 9).map((c) => c.handle) };
    const user = userEvent.setup();
    const group = await open();
    await within(group).findByLabelText('Blog 11');
    expect(within(group).getAllByRole('checkbox').filter((b) => (b as HTMLInputElement).disabled)).toHaveLength(0);

    await user.click(within(group).getByLabelText('Blog 09'));
    const unticked = ['Blog 10', 'Blog 11'].map((name) => within(group).getByLabelText(name));
    unticked.forEach((box) => { expect(box).toBeDisabled(); });
    expect(within(group).getByLabelText('Blog 09')).toBeEnabled();
    expect(within(group).getByText('At most 10 blogs: untick one to choose another.')).toBeInTheDocument();
    expect(group).toHaveAccessibleDescription(/At most 10 blogs/);

    await user.click(within(group).getByLabelText('Blog 00'));
    unticked.forEach((box) => { expect(box).toBeEnabled(); });
    expect(within(group).queryByText(/At most 10 blogs/)).toBeNull();
  });

  it('shows the server\'s refusal on the field, marked, described and focused', async () => {
    server.use(http.patch(`${API}/weblogs/alpha`, () => problem('relatedBlogs.unknown', 'Check the form.',
      [{ field: 'relatedBlogs', message: 'beta is not a blog of this site that can be listed.' }])));
    const user = userEvent.setup();
    const group = await open();
    await user.click(await within(group).findByLabelText('Beta Field Notes'));
    await save(user);

    await waitFor(() => { expect(group).toHaveAttribute('aria-invalid', 'true'); });
    expect(within(group).getByText('beta is not a blog of this site that can be listed.')).toBeInTheDocument();
    expect(group).toHaveAccessibleDescription(/beta is not a blog of this site that can be listed\./);
    await waitFor(() => { expect(group).toHaveFocus(); });
    expect(document.getElementById('errors')).not.toHaveTextContent('beta is not a blog');
    expect(within(group).getByLabelText('Beta Field Notes')).toBeChecked();
  });

  it('still shows a listed blog the server no longer offers, ticked and marked, by its handle', async () => {
    current = { ...current, relatedBlogs: ['gamma', 'zulu'] };
    const user = userEvent.setup();
    const group = await open();
    const kept = await within(group).findByLabelText('zulu: not shown at present (hidden or unlisted)');
    expect(kept).toBeChecked();
    // saved unchanged, it sends nothing for the list
    await user.clear(screen.getByLabelText('Tagline'));
    await user.type(screen.getByLabelText('Tagline'), 'New');
    await save(user);
    await waitFor(() => { expect(seen).toHaveLength(1); });
    expect(seen[0]?.body).toEqual({ tagline: 'New' });
    // unticked, it is removed
    await user.click(kept);
    await save(user);
    await waitFor(() => { expect(seen).toHaveLength(2); });
    expect(seen[1]?.body).toEqual({ relatedBlogs: ['gamma'] });
  });

  it('says the list is idle while "more from the site" is off, and on a blog with its own domain; it keeps the list', async () => {
    const user = userEvent.setup();
    const group = await open();
    await within(group).findByLabelText('Gamma Kitchen');
    expect(within(group).queryByText(/the list is kept/)).toBeNull();

    await user.click(screen.getByLabelText(/Show popular posts from the site's other blogs/));
    const note = 'Off while posts from the site\'s other blogs are not shown here (the setting above); the list is kept.';
    expect(within(group).getByText(note)).toBeInTheDocument();
    expect(group).toHaveAccessibleDescription(/the setting above\); the list is kept\./);
    expect(within(group).getByLabelText('Gamma Kitchen')).toBeChecked();
    await user.click(screen.getByLabelText(/Show popular posts from the site's other blogs/));
    expect(within(group).queryByText(note)).toBeNull();

    await user.type(screen.getByLabelText('Custom domain'), 'blog.alpha.example');
    expect(within(group).getByText('Off on a blog with its own domain; the list is kept.')).toBeInTheDocument();
  });

  it('keeps the listed blogs, unchangeable, when the list of blogs cannot be loaded, and says so', async () => {
    candidates = null;
    const user = userEvent.setup();
    const group = await open();
    expect(await screen.findByText(/The list of blogs could not be loaded/)).toBeInTheDocument();
    const kept = within(group).getByLabelText('gamma');
    expect(kept).toBeChecked();
    expect(kept).toBeDisabled();
    await user.clear(screen.getByLabelText('Tagline'));
    await user.type(screen.getByLabelText('Tagline'), 'New');
    await save(user);
    await waitFor(() => { expect(seen).toHaveLength(1); });
    expect(seen[0]?.body).toEqual({ tagline: 'New' });
  });

  it('shows the listed blogs ticked and unchangeable while the blogs on offer load; a save meanwhile leaves the list alone', async () => {
    let answer: () => void = () => undefined;
    const answered = new Promise<void>((resolve) => { answer = resolve; });
    server.use(http.get(`${API}/weblogs/alpha/related-blogs/candidates`, async () => {
      await answered;
      return HttpResponse.json(candidates);
    }));
    const user = userEvent.setup();
    const group = await open();
    const waiting = within(group).getByLabelText('gamma');
    expect(waiting).toBeChecked();
    expect(waiting).toBeDisabled();
    expect(within(group).getAllByRole('checkbox')).toHaveLength(1);
    expect(within(group).queryByText(/could not be loaded/)).toBeNull();

    await user.clear(screen.getByLabelText('Tagline'));
    await user.type(screen.getByLabelText('Tagline'), 'New');
    await save(user);
    await waitFor(() => { expect(seen).toHaveLength(1); });
    expect(seen[0]?.body).toEqual({ tagline: 'New' });

    answer();
    const loaded = await within(group).findByLabelText('Gamma Kitchen');
    expect(loaded).toBeChecked();
    expect(loaded).toBeEnabled();
    expect(within(group).queryByLabelText('gamma')).toBeNull();
  });

  it('names each of two blogs that share a name with its handle too, so they can be told apart', async () => {
    candidates = [{ handle: 'beta', name: 'Field Notes' }, { handle: 'gamma', name: 'field notes' },
      { handle: 'delta', name: 'Delta Kitchen' }];
    const group = await open();
    const boxes = await within(group).findAllByRole('checkbox');
    expect(boxes.map((b) => b.closest('.form-check')?.textContent))
      .toEqual(['Field Notes (beta)', 'field notes (gamma)', 'Delta Kitchen']);
    expect(within(group).getByLabelText('field notes (gamma)')).toBeChecked();
    expect(within(group).getByLabelText('Field Notes (beta)')).not.toBeChecked();
  });

  it('says so when no other blog can be named', async () => {
    candidates = [];
    current = { ...current, relatedBlogs: [] };
    const group = await open();
    expect(await within(group).findByText('No other blog of this site can be named yet.')).toBeInTheDocument();
    expect(within(group).queryAllByRole('checkbox')).toHaveLength(0);
  });

  it('is not offered on the site space, which is not a blog', async () => {
    const boot = { ...editorBoot, site: { ...editorBoot.site, siteSpaceHandle: 'alpha' } };
    renderRoutes(appRoutes, '/weblogs/alpha/settings', { boot });
    await screen.findByLabelText('Title');
    expect(screen.queryByRole('group', { name: 'Related blogs' })).toBeNull();
  });
});
