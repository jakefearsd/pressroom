import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { appRoutes } from '../../../../src/admin/router';
import { editorBoot, renderRoutes } from '../../support';
import { API, makeServer, page, writes, writing } from '../pagesSupport';

const { server, start } = makeServer();
start();

/** services (top, two children), contact (top), a child of a draft, a child of a trashed parent. */
const TREE = [
  page({ id: 'a', slug: 'services', title: 'Services', navOrder: 0 }),
  page({ id: 'a1', slug: 'photography', title: 'Photography', navOrder: 1, parent: 'a', path: 'services/photography' }),
  page({ id: 'a2', slug: 'weddings', title: 'Weddings <i>x</i>', navOrder: 2, parent: 'a', path: 'services/weddings' }),
  page({ id: 'b', slug: 'contact', title: 'Contact', navOrder: 3 }),
  page({ id: 'd', slug: 'soon', title: 'Soon', navOrder: 4, status: 'DRAFT' }),
  page({ id: 'd1', slug: 'faq', title: 'FAQ', navOrder: 5, parent: 'd', path: 'soon/faq' }),
  page({ id: 'o', slug: 'orphan', title: 'Orphan', navOrder: 6, parent: 'gone' })
];

const serve = (pages: object[] = TREE) => server.use(
  http.get(`${API}/weblogs/:handle/pages`, ({ request }) =>
    HttpResponse.json(new URL(request.url).searchParams.get('status') === 'TRASHED' ? [] : pages)),
  writing('patch', '/weblogs/alpha/pages/:id', (request) => HttpResponse.json(page({ id: request.url.split('/').pop() }))),
  writing('delete', '/weblogs/alpha/pages/:id', () => new HttpResponse(null, { status: 204 })));

const open = async (pages?: object[]) => {
  serve(pages);
  renderRoutes(appRoutes, '/weblogs/alpha/pages', { boot: editorBoot });
  await screen.findByText('Services');
  return userEvent.setup();
};
const row = (slug: string) => document.querySelector(`tr[data-page-slug="${slug}"]`) as HTMLElement;
const order = () => [...document.querySelectorAll('#pagesList tr')].map((r) => r.getAttribute('data-page-slug'));

describe('PagesList as a tree', () => {
  it('lists children under their parent, indented, and keeps the marker', async () => {
    await open();
    expect(order()).toEqual(['services', 'photography', 'weddings', 'contact', 'soon', 'faq', 'orphan']);
    expect(row('photography')).toHaveAttribute('data-page-depth', '1');
    expect(row('photography')).toHaveClass('page-child');
    expect(row('services')).toHaveAttribute('data-page-depth', '0');
    expect(document.getElementById('pages-list-marker')).toContainElement(row('photography'));
  });

  it('marks a child of a draft parent and a child of a trashed parent, which is listed at the top level', async () => {
    await open();
    expect(within(row('faq')).getByText('Parent is not published')).toBeInTheDocument();
    expect(row('faq')).toHaveAttribute('data-page-depth', '1');
    expect(within(row('orphan')).getByText('Parent in trash')).toBeInTheDocument();
    expect(row('orphan')).toHaveAttribute('data-page-depth', '0');
    expect(within(row('photography')).queryByText(/Parent/)).toBeNull();
  });

  it('shows each row at its path, published or not', async () => {
    await open([...TREE,
      page({ id: 'a3', slug: 'pricing', title: 'Pricing', navOrder: 7, status: 'DRAFT', parent: 'a', path: 'services/pricing' })]);
    const address = (slug: string) => row(slug).querySelector('td.data')?.textContent;
    expect(address('pricing')).toBe('/services/pricing');
    expect(within(row('photography')).getByRole('link', { name: '/services/photography' })).toBeInTheDocument();
    expect(address('services')).toBe('/services');
  });

  it('renders a hostile title as text', async () => {
    await open();
    const link = within(row('weddings')).getByRole('link', { name: 'Weddings <i>x</i>' });
    expect(link).toHaveAttribute('href', '/weblogs/alpha/pages/a2');
    expect(row('weddings').querySelector('i')).toBeNull();
  });

  it('moves a child up and down among its siblings only, by button', async () => {
    const user = await open();
    expect(within(row('photography')).getByRole('button', { name: 'Move up: Photography' })).toBeDisabled();
    expect(within(row('weddings')).getByRole('button', { name: 'Move down: Weddings <i>x</i>' })).toBeDisabled();
    await user.click(within(row('weddings')).getByRole('button', { name: 'Move up: Weddings <i>x</i>' }));
    expect(order()).toEqual(['services', 'weddings', 'photography', 'contact', 'soon', 'faq', 'orphan']);
    expect([...document.querySelectorAll('.page-nav-order')].map((c) => c.textContent)).toEqual(['0', '1', '2', '3', '4', '5', '6']);
  });

  it('moves a top-level page together with its children', async () => {
    const user = await open();
    await user.click(within(row('contact')).getByRole('button', { name: 'Move up: Contact' }));
    expect(order()).toEqual(['contact', 'services', 'photography', 'weddings', 'soon', 'faq', 'orphan']);
  });

  it('saves one PATCH per page whose number changed, in pre-order numbering', async () => {
    const user = await open();
    await user.click(within(row('contact')).getByRole('button', { name: 'Move up: Contact' }));
    await user.click(screen.getByRole('button', { name: 'Save order' }));
    expect(await screen.findByText('Page order saved.')).toBeInTheDocument();
    expect([...writes].sort((x, y) => x.url.localeCompare(y.url))).toEqual([
      { method: 'PATCH', url: '/weblogs/alpha/pages/a', body: { navOrder: 1 } },
      { method: 'PATCH', url: '/weblogs/alpha/pages/a1', body: { navOrder: 2 } },
      { method: 'PATCH', url: '/weblogs/alpha/pages/a2', body: { navOrder: 3 } },
      { method: 'PATCH', url: '/weblogs/alpha/pages/b', body: { navOrder: 0 } }
    ]);
  });

  it('drags a child onto a sibling, and refuses a drop onto another group', async () => {
    await open();
    fireEvent.dragStart(row('weddings'));
    fireEvent.dragOver(row('contact'));
    expect(row('contact')).toHaveClass('page-drop-refused');
    fireEvent.drop(row('contact'));
    expect(order()).toEqual(['services', 'photography', 'weddings', 'contact', 'soon', 'faq', 'orphan']);
    expect(document.getElementById('pagesOrderSave')).toHaveAttribute('hidden');
    fireEvent.dragStart(row('weddings'));
    fireEvent.dragOver(row('photography'));
    expect(row('photography')).not.toHaveClass('page-drop-refused');
    fireEvent.drop(row('photography'));
    expect(order()).toEqual(['services', 'weddings', 'photography', 'contact', 'soon', 'faq', 'orphan']);
    expect(document.getElementById('pagesOrderSave')).not.toHaveAttribute('hidden');
  });

  it('clears the refusal mark when the drag ends', async () => {
    await open();
    fireEvent.dragStart(row('weddings'));
    fireEvent.dragOver(row('contact'));
    fireEvent.dragEnd(row('weddings'));
    expect(row('contact')).not.toHaveClass('page-drop-refused');
  });

  it('names the child count and their fate in the trash prompt, with ConfirmDialog', async () => {
    const user = await open();
    await user.click(within(row('services')).getByRole('button', { name: 'Move to the trash: Services' }));
    const dialog = screen.getByRole('dialog');
    expect(dialog).toHaveTextContent("Move this page to the trash: 'Services'?");
    expect(dialog).toHaveTextContent('2 subpages stay published at their addresses.');
    expect(dialog).toHaveTextContent('If this page is deleted for good, they move to the top level.');
    await user.click(within(dialog).getByRole('button', { name: 'Move to the trash' }));
    await waitFor(() => { expect(writes).toEqual([{ method: 'DELETE', url: '/weblogs/alpha/pages/a', body: null }]); });
  });

  it('says nothing about subpages for a page without any, and uses the singular for one', async () => {
    const user = await open();
    await user.click(within(row('contact')).getByRole('button', { name: 'Move to the trash: Contact' }));
    expect(screen.getByRole('dialog')).not.toHaveTextContent('subpage');
    await user.click(screen.getByRole('button', { name: 'Cancel' }));
    await user.click(within(row('soon')).getByRole('button', { name: 'Move to the trash: Soon' }));
    expect(screen.getByRole('dialog')).toHaveTextContent('1 subpage stays published at its address.');
    expect(screen.getByRole('dialog')).toHaveTextContent('it moves to the top level');
  });

  it('hints, on a page with more than ten subpages, that its dropdown is long', async () => {
    const many = [page({ id: 'a', slug: 'big', title: 'Big', navOrder: 0 }),
      ...Array.from({ length: 11 }, (_v, i) => page({ id: `k${String(i)}`, slug: `k${String(i)}`, title: `K${String(i)}`, navOrder: i + 1, parent: 'a' }))];
    serve(many);
    renderRoutes(appRoutes, '/weblogs/alpha/pages', { boot: editorBoot });
    await screen.findByText('Big');
    expect(within(row('big')).getByText(/11 subpages make a long dropdown/)).toBeInTheDocument();
    expect(within(row('k0')).queryByText(/long dropdown/)).toBeNull();
  });
});
