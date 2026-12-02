import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { appRoutes } from '../../../../src/admin/router';
import { APP_DRAFT_PREFIX } from '../../../../src/admin/session/drafts';
import { editorBoot, renderRoutes } from '../../support';
import { API, makeServer, page, writes, writing } from '../pagesSupport';

const { server, start } = makeServer();
start();

const withPage = (over: Record<string, unknown> = {}) =>
  server.use(http.get(`${API}/weblogs/:handle/pages/p2`, () => HttpResponse.json(page(over))));
const open = (at: string, over: Record<string, unknown> = {}) => { withPage(over); return { ...renderRoutes(appRoutes, at, { boot: editorBoot }), user: userEvent.setup() }; };
const withMenu = (items: object[]) =>
  server.use(http.get(`${API}/weblogs/:handle/menu`, () => HttpResponse.json({ items })));
const MENU = [{ id: 'i1', kind: 'URL', label: 'Elsewhere', url: 'https://elsewhere.test/' }];
const saveAnswer = () => writing('patch', '/weblogs/alpha/pages/p2', () => HttpResponse.json(page({ contentHash: 'h2' })));

describe('the page editor navigation fields', () => {
  it('the page editor has no nav order field', async () => {
    open('/weblogs/alpha/pages/p2');
    await screen.findByDisplayValue('About us');
    expect(document.getElementById('page_bean_navOrder')).toBeNull();
    expect(screen.queryByText('Nav order')).toBeNull();
  });

  it('a save sends no navOrder', async () => {
    server.use(saveAnswer());
    const { user } = open('/weblogs/alpha/pages/p2');
    await screen.findByDisplayValue('About us');
    await user.type(document.getElementById('page_bean_title') as HTMLInputElement, '!');
    await user.click(screen.getByRole('button', { name: 'Save' }));
    await screen.findByText('Page saved.');
    expect(writes[0]?.body).not.toHaveProperty('navOrder');
  });

  it('with a menu, the checkbox is replaced by a line linking to the Menu screen', async () => {
    withMenu(MENU);
    open('/weblogs/alpha/pages/p2');
    await screen.findByDisplayValue('About us');
    // Only "Edit the menu" is the link; the sentence before it is text.
    const link = await screen.findByRole('link', { name: 'Edit the menu' });
    expect(link).toHaveAttribute('href', '/weblogs/alpha/menu');
    expect(document.getElementById('pageNavMenuLine')).toHaveTextContent('The menu decides what appears in navigation. Edit the menu');
    expect(screen.queryByRole('link', { name: /menu decides/i })).toBeNull();
    expect(screen.queryByLabelText('Show in navigation')).toBeNull();
  });

  it('with a menu, the save sends showInNav as loaded', async () => {
    withMenu(MENU);
    server.use(saveAnswer());
    const { user } = open('/weblogs/alpha/pages/p2', { showInNav: false });
    await screen.findByDisplayValue('About us');
    await screen.findByRole('link', { name: 'Edit the menu' });
    await user.type(document.getElementById('page_bean_title') as HTMLInputElement, '!');
    await user.click(screen.getByRole('button', { name: 'Save' }));
    await screen.findByText('Page saved.');
    expect(writes[0]?.body).toHaveProperty('showInNav', false);
  });

  it('with no menu, the checkbox is there and saves', async () => {
    server.use(saveAnswer());
    const { user } = open('/weblogs/alpha/pages/p2');
    await screen.findByDisplayValue('About us');
    const box = await screen.findByLabelText('Show in navigation');
    expect(screen.queryByRole('link', { name: /menu decides/i })).toBeNull();
    await user.click(box);
    await user.click(screen.getByRole('button', { name: 'Save' }));
    await screen.findByText('Page saved.');
    expect(writes[0]?.body).toHaveProperty('showInNav', false);
  });

  it('a stored snapshot that still holds navOrder restores without it', async () => {
    const snapshot = { title: 'Lost title', slug: 'lost', text: 'lost body', status: 'PUBLISHED', navOrder: '4' };
    window.localStorage.setItem(`${APP_DRAFT_PREFIX}jake:alpha:pageEdit:new`,
      JSON.stringify({ text: JSON.stringify(snapshot), at: Date.parse('2026-11-25T10:15:00Z') }));
    server.use(writing('post', '/weblogs/alpha/pages', () => HttpResponse.json(page({ id: 'p9' }), { status: 201 })));
    const { user } = open('/weblogs/alpha/pages/new');
    await user.click(await screen.findByRole('button', { name: 'Restore' }));
    expect(document.getElementById('page_bean_title')).toHaveValue('Lost title');
    await user.click(screen.getByRole('button', { name: 'Save' }));
    await waitFor(() => { expect(writes).toHaveLength(1); });
    expect(writes[0]?.body).not.toHaveProperty('navOrder');
  });
});

describe('the Pages list navigation columns', () => {
  it('the Pages list has no nav order column', async () => {
    open('/weblogs/alpha/pages');
    await screen.findByText('About us');
    expect(screen.queryByRole('columnheader', { name: 'Nav order' })).toBeNull();
    expect(document.querySelector('.page-nav-order')).toBeNull();
    expect(screen.getByRole('columnheader', { name: 'Show in navigation' })).toBeInTheDocument();
  });

  it('with a menu, no Show in navigation column', async () => {
    withMenu(MENU);
    open('/weblogs/alpha/pages');
    await screen.findByText('About us');
    await waitFor(() => { expect(screen.queryByRole('columnheader', { name: 'Show in navigation' })).toBeNull(); });
  });
});
