import { configure, act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { appRoutes } from '../../../src/admin/router';
import { editorBoot, renderRoutes } from '../support';
import { API, makeServer, me, meta, page, writing } from './pagesSupport';

configure({ asyncUtilTimeout: 5000 });
const { server, start } = makeServer();
start();

/** Spec 2.3: a write refreshes every list that shows what it changed, with no reload. */
describe('cache freshness after a write', () => {
  it('a page created in the page editor appears in the Menu page picker without a reload', async () => {
    const pages = [page({ id: 'p1', slug: 'home', title: 'Welcome', showInNav: false })];
    server.use(
      http.get(`${API}/me`, () => HttpResponse.json({ ...me, weblogs: [{ handle: 'alpha', name: 'Alpha Blog', permission: 'ADMIN' }] })),
      http.get(`${API}/weblogs/:handle/pages`, () => HttpResponse.json(pages)),
      http.get(`${API}/weblogs/:handle/categories`, () => HttpResponse.json([])),
      http.get(`${API}/weblogs/:handle/menu`, () => HttpResponse.json({ items: [{ kind: 'PAGE', page: 'p1' }] })),
      http.get(`${API}/me/weblogs`, () => HttpResponse.json({ weblogs: [] })),
      writing('post', '/weblogs/alpha/pages', () => {
        const made = page({ id: 'p9', slug: 'contact', title: 'Contact', text: '', showInNav: true });
        pages.push(made);
        return HttpResponse.json(made, { status: 201 });
      }),
      http.get(`${API}/weblogs/:handle/pages/p9`, () => HttpResponse.json(page({ id: 'p9', slug: 'contact', title: 'Contact', text: '', showInNav: true }))));
    const { router } = renderRoutes(appRoutes, '/weblogs/alpha/menu', { boot: editorBoot });
    await screen.findByRole('heading', { level: 1, name: 'Menu' });
    expect(await screen.findByLabelText('Page')).not.toHaveTextContent('Contact');

    await act(async () => { await router.navigate('/weblogs/alpha/pages/new'); });
    await userEvent.type(await screen.findByLabelText('Title'), 'Contact');
    await userEvent.selectOptions(screen.getByLabelText('Status'), 'PUBLISHED');
    await userEvent.click(screen.getByRole('button', { name: 'Save' }));
    expect(await screen.findByText('Page saved.')).toBeInTheDocument();
    // Navigating away from a form still settling on the saved copy would meet the leave prompt.
    await waitFor(() => { expect(screen.queryByText('Unsaved changes')).toBeNull(); });

    await userEvent.click(within(screen.getByRole('navigation', { name: 'Tools' })).getByRole('link', { name: 'Menu' }));
    await waitFor(() => { expect(screen.getByLabelText('Page')).toHaveTextContent('Contact'); });
  }, 20_000);

  it('a page created in the page editor appears in the Settings front-page picker without a reload', async () => {
    const pages = [page({ id: 'p1', slug: 'home', title: 'Welcome', showInNav: false })];
    server.use(
      http.get(`${API}/me`, () => HttpResponse.json({ ...me, weblogs: [{ handle: 'alpha', name: 'Alpha Blog', permission: 'ADMIN' }] })),
      http.get(`${API}/meta`, () => HttpResponse.json({ ...meta, limits: {} })),
      http.get(`${API}/meta/weblog-options`, () => HttpResponse.json({ themes: [], locales: [], timeZones: [] })),
      http.get(`${API}/weblogs/:handle/businesses`, () => HttpResponse.json({ items: [], offset: 0, limit: 200, hasMore: false, total: 0 })),
      http.get(`${API}/weblogs/:handle/related-blogs/candidates`, () => HttpResponse.json([])),
      http.get(`${API}/weblogs/:handle/pages`, () => HttpResponse.json(pages)),
      http.get(`${API}/me/weblogs`, () => HttpResponse.json({ weblogs: [] })),
      writing('post', '/weblogs/alpha/pages', () => {
        const made = page({ id: 'p9', slug: 'contact', title: 'Contact', text: '', showInNav: true });
        pages.push(made);
        return HttpResponse.json(made, { status: 201 });
      }),
      http.get(`${API}/weblogs/:handle/pages/p9`, () => HttpResponse.json(page({ id: 'p9', slug: 'contact', title: 'Contact', text: '', showInNav: true }))));
    const { router } = renderRoutes(appRoutes, '/weblogs/alpha/settings', { boot: editorBoot });
    const picker = () => document.getElementById('weblog_bean_frontPageId') as HTMLElement;
    await waitFor(() => { expect(picker()).toHaveTextContent('Welcome'); });
    expect(picker()).not.toHaveTextContent('Contact');

    await act(async () => { await router.navigate('/weblogs/alpha/pages/new'); });
    await userEvent.type(await screen.findByLabelText('Title'), 'Contact');
    await userEvent.selectOptions(screen.getByLabelText('Status'), 'PUBLISHED');
    await userEvent.click(screen.getByRole('button', { name: 'Save' }));
    expect(await screen.findByText('Page saved.')).toBeInTheDocument();
    // Navigating away from a form still settling on the saved copy would meet the leave prompt.
    await waitFor(() => { expect(screen.queryByText('Unsaved changes')).toBeNull(); });

    await userEvent.click(within(screen.getByRole('navigation', { name: 'Tools' })).getByRole('link', { name: 'Settings' }));
    await waitFor(() => { expect(picker()).toHaveTextContent('Contact'); });
  }, 20_000);
});
