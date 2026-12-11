import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { appRoutes } from '../../../src/admin/router';
import { editorBoot, renderRoutes } from '../support';
import { API, makeServer, me, page, writes, writing } from './pagesSupport';

const { server, start } = makeServer();
start();

const kids = (n: number) => Array.from({ length: n }, (_v, i) =>
  page({ id: `k${String(i)}`, slug: `k${String(i)}`, title: `K${String(i)}`, navOrder: i + 10, parent: 'p2' }));

const open = async (items: object[], extra: object[] = kids(2)) => {
  server.use(
    http.get(`${API}/me`, () => HttpResponse.json({ ...me, weblogs: [{ handle: 'alpha', name: 'Alpha Blog', permission: 'ADMIN' }] })),
    http.get(`${API}/weblogs/:handle/menu`, () => HttpResponse.json({ items })),
    http.get(`${API}/weblogs/:handle/categories`, () => HttpResponse.json([])),
    http.get(`${API}/weblogs/:handle/pages`, ({ request }) => HttpResponse.json(
      new URL(request.url).searchParams.get('status') === 'TRASHED' ? [] : [
        page({ id: 'p1', slug: 'home', title: 'Welcome', navOrder: 0 }), page(), ...extra])),
    writing('put', '/weblogs/alpha/menu', async (request) => HttpResponse.json(await request.json())));
  renderRoutes(appRoutes, '/weblogs/alpha/menu', { boot: editorBoot });
  await screen.findByRole('heading', { level: 1, name: 'Menu' });
  return userEvent.setup();
};
const rows = () => [...document.querySelectorAll<HTMLElement>('#menu-screen li.menu-row')];
const box = (r: HTMLElement) => within(r).queryByLabelText('Show its subpages as a dropdown') as HTMLInputElement | null;

describe('Menu: show subpages', () => {
  it('shows the checkbox only on a PAGE row whose page has children, with the saved value', async () => {
    await open([{ kind: 'PAGE', page: 'p2', children: true }, { kind: 'PAGE', page: 'p1' }, { kind: 'POSTS' }]);
    await waitFor(() => { expect(box(rows()[0] as HTMLElement)).not.toBeNull(); });
    expect(box(rows()[0] as HTMLElement)).toBeChecked();
    expect(box(rows()[1] as HTMLElement)).toBeNull();
    expect(box(rows()[2] as HTMLElement)).toBeNull();
  });

  it('reads an omitted children as unchecked and sends nothing for it', async () => {
    const user = await open([{ kind: 'PAGE', page: 'p2' }]);
    await waitFor(() => { expect(box(rows()[0] as HTMLElement)).not.toBeNull(); });
    expect(box(rows()[0] as HTMLElement)).not.toBeChecked();
    await user.click(box(rows()[0] as HTMLElement) as HTMLElement);
    await user.click(document.getElementById('menuSave') as HTMLElement);
    await screen.findByText('Menu saved.');
    expect(writes[0]?.body).toEqual({ items: [{ kind: 'PAGE', page: 'p2', children: true }] });
  });

  it('checks the box by default for an added row, once a page with children is chosen', async () => {
    const user = await open([]);
    await user.click(await screen.findByRole('button', { name: 'Add an item' }));
    const r = rows()[0] as HTMLElement;
    expect(box(r)).toBeNull();
    await user.selectOptions(within(r).getByLabelText('Page'), 'p2');
    expect(box(r)).toBeChecked();
    await user.click(document.getElementById('menuSave') as HTMLElement);
    await screen.findByText('Menu saved.');
    expect(writes[0]?.body).toEqual({ items: [{ kind: 'PAGE', page: 'p2', children: true }] });
  });

  it('drops children when the kind changes away from PAGE', async () => {
    const user = await open([{ kind: 'PAGE', page: 'p2', children: true }]);
    await waitFor(() => { expect(box(rows()[0] as HTMLElement)).not.toBeNull(); });
    await user.selectOptions(within(rows()[0] as HTMLElement).getByLabelText('Kind'), 'POSTS');
    await user.click(document.getElementById('menuSave') as HTMLElement);
    await screen.findByText('Menu saved.');
    expect(writes[0]?.body).toEqual({ items: [{ kind: 'POSTS' }] });
  });

  it('shows the hint above ten children and not at ten', async () => {
    await open([{ kind: 'PAGE', page: 'p2', children: true }], kids(11));
    expect(await screen.findByText(/11 subpages make a long dropdown/)).toBeInTheDocument();
  });

  it('has no hint at ten children', async () => {
    await open([{ kind: 'PAGE', page: 'p2', children: true }], kids(10));
    await waitFor(() => { expect(box(rows()[0] as HTMLElement)).not.toBeNull(); });
    expect(screen.queryByText(/long dropdown/)).toBeNull();
  });

  it('shows a refused children flag on its row', async () => {
    const user = await open([{ kind: 'PAGE', page: 'p2', children: true }]);
    await waitFor(() => { expect(box(rows()[0] as HTMLElement)).not.toBeNull(); });
    server.use(writing('put', '/weblogs/alpha/menu', () => HttpResponse.json({ code: 'request.invalidFields', status: 400, detail: 'Some fields are invalid.',
      errors: [{ field: 'items[0].children', message: 'Only a page can show subpages.', code: 'menuItem.childrenNotPage' }] },
    { status: 400, headers: { 'content-type': 'application/problem+json' } })));
    await user.click(box(rows()[0] as HTMLElement) as HTMLElement);
    await user.click(box(rows()[0] as HTMLElement) as HTMLElement);
    await user.click(screen.getByLabelText('Label'));
    await user.type(screen.getByLabelText('Label'), 'x');
    await user.click(document.getElementById('menuSave') as HTMLElement);
    expect(await within(rows()[0] as HTMLElement).findByText('Only a page can show subpages.')).toBeInTheDocument();
  });
});
