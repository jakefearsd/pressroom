import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { appRoutes } from '../../../../src/admin/router';
import { writeOf, type FormState } from '../../../../src/admin/screens/pages/PageEditor';
import { editorBoot, renderRoutes } from '../../support';
import { API, makeServer, page, problem, writes, writing } from '../pagesSupport';

const { server, start } = makeServer();
start();

const LIVE = [
  page({ id: 'a', slug: 'services', title: 'Services', navOrder: 0, path: 'services' }),
  page({ id: 'b', slug: 'soon', title: 'Soon', navOrder: 1, status: 'DRAFT', path: 'soon' }),
  page({ id: 'k', slug: 'kid', title: 'Kid', navOrder: 2, parent: 'a', path: 'services/kid' }),
  page({ id: 'e', slug: 'edit-me', title: 'Edit me', navOrder: 3, path: 'edit-me' })
];

const open = async (at: string, pages: object[] = LIVE, current: Record<string, unknown> = { id: 'e', slug: 'edit-me', title: 'Edit me' },
  trashed: object[] = []) => {
  server.use(
    http.get(`${API}/weblogs/:handle/pages`, ({ request }) =>
      HttpResponse.json(new URL(request.url).searchParams.get('status') === 'TRASHED' ? trashed : pages)),
    http.get(`${API}/weblogs/:handle/pages/:id`, ({ params }) =>
      HttpResponse.json(page({ ...current, id: String(params['id']) }))));
  renderRoutes(appRoutes, at, { boot: editorBoot });
  await screen.findByLabelText('Title');
  return userEvent.setup();
};
const parent = () => document.getElementById('page_bean_parent') as HTMLSelectElement;
const options = () => within(parent()).getAllByRole('option').map((o) => [(o as HTMLOptionElement).value, o.textContent]);

describe('PageEditor: parent page', () => {
  it('offers None and this blog\'s top-level live pages other than itself, drafts marked', async () => {
    await open('/weblogs/alpha/pages/e');
    await waitFor(() => { expect(options()).toHaveLength(3); });
    expect(options()).toEqual([['', 'None (top level)'], ['a', 'Services'], ['b', 'Soon (not published)']]);
    expect(screen.getByLabelText('Parent page')).toBe(parent());
    expect(parent()).toHaveValue('');
  });

  it('shows the resulting address from the parent path and the slug field', async () => {
    const user = await open('/weblogs/alpha/pages/e');
    await waitFor(() => { expect(options()).toHaveLength(3); });
    expect(document.getElementById('page_parent_address')).toHaveTextContent('Address: https://blog.example.com/alpha/edit-me');
    await user.selectOptions(parent(), 'a');
    expect(document.getElementById('page_parent_address')).toHaveTextContent('Address: https://blog.example.com/alpha/services/edit-me');
    fireEvent.change(document.getElementById('page_bean_slug') as HTMLInputElement, { target: { value: 'team' } });
    expect(document.getElementById('page_parent_address')).toHaveTextContent('https://blog.example.com/alpha/services/team');
  });

  it('sends only the parent when only the parent changed, and nothing for it when it did not', async () => {
    server.use(writing('patch', '/weblogs/alpha/pages/e', () => HttpResponse.json(page({ id: 'e', slug: 'edit-me', parent: 'a' }))));
    const user = await open('/weblogs/alpha/pages/e');
    await waitFor(() => { expect(options()).toHaveLength(3); });
    await user.selectOptions(parent(), 'a');
    await user.click(screen.getByRole('button', { name: 'Save' }));
    await screen.findByText('Page saved.');
    expect((writes[0]?.body as Record<string, unknown>)['parent']).toBe('a');
    expect(writes[0]?.body).not.toHaveProperty('clear');
  });

  it('clears the parent when None is chosen', async () => {
    server.use(writing('patch', '/weblogs/alpha/pages/k', () => HttpResponse.json(page({ id: 'k', slug: 'kid' }))));
    const user = await open('/weblogs/alpha/pages/k', LIVE, { slug: 'kid', title: 'Kid', parent: 'a', path: 'services/kid' });
    await waitFor(() => { expect(parent()).toHaveValue('a'); });
    await user.selectOptions(parent(), '');
    await user.click(screen.getByRole('button', { name: 'Save' }));
    await screen.findByText('Page saved.');
    const body = writes[0]?.body as Record<string, unknown>;
    expect(body['clear']).toEqual(['parent']);
    expect(body).not.toHaveProperty('parent');
  });

  it('is disabled, with a note, for a page that has children', async () => {
    await open('/weblogs/alpha/pages/a', LIVE, { slug: 'services', title: 'Services' });
    await waitFor(() => { expect(parent()).toBeDisabled(); });
    expect(screen.getByText('This page has subpages, so it stays at the top level.')).toBeInTheDocument();
  });

  it('counts a subpage in the trash, which would come back under it, but not as one that stays published', async () => {
    const user = await open('/weblogs/alpha/pages/e', LIVE, { slug: 'edit-me', title: 'Edit me' },
      [page({ id: 't', slug: 'binned', title: 'Binned', status: 'TRASHED', parent: 'e', path: 'edit-me/binned' })]);
    await waitFor(() => { expect(parent()).toBeDisabled(); });
    expect(screen.getByText('This page has subpages, so it stays at the top level.')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Move to the trash: Edit me' }));
    const dialog = await screen.findByRole('dialog');
    expect(within(dialog).queryByText(/stays published|stay published/)).toBeNull();
  });

  it('keeps a trashed parent as a labelled choice so the form is not dirty', async () => {
    await open('/weblogs/alpha/pages/k', LIVE.slice(0, 2), { slug: 'kid', title: 'Kid', parent: 'gone' });
    await waitFor(() => { expect(parent()).toHaveValue('gone'); });
    expect(within(parent()).getByRole('option', { name: 'A page in the trash' })).toBeInTheDocument();
  });

  it('puts parent.invalid and parent.tooDeep on the field', async () => {
    server.use(writing('patch', '/weblogs/alpha/pages/e', () => problem(400, 'parent.tooDeep', 'Pages nest two levels deep.', [
      { field: 'parent', message: 'Pages nest two levels deep.', code: 'parent.tooDeep' }])));
    const user = await open('/weblogs/alpha/pages/e');
    await waitFor(() => { expect(options()).toHaveLength(3); });
    await user.selectOptions(parent(), 'a');
    await user.click(screen.getByRole('button', { name: 'Save' }));
    await waitFor(() => { expect(parent()).toHaveAttribute('aria-invalid', 'true'); });
    expect(parent()).toHaveClass('is-invalid');
    expect(parent()).toHaveFocus();
    expect(document.getElementById('page_bean_parent-error')).toHaveTextContent('Pages nest two levels deep.');
  });

  it('works on the site space route and for a new page', async () => {
    server.use(writing('post', '/weblogs/site-space/pages', () => HttpResponse.json(page({ id: 'n' }), { status: 201 })),
      http.get(`${API}/weblogs/:handle/pages/n`, () => HttpResponse.json(page({ id: 'n' }))));
    const user = await open('/weblogs/site-space/pages/new');
    await waitFor(() => { expect(options()).toHaveLength(4); });
    await user.selectOptions(parent(), 'a');
    await user.type(document.getElementById('page_bean_title') as HTMLElement, 'New');
    expect(document.getElementById('page_parent_address')).toBeNull();
    await user.type(document.getElementById('page_bean_slug') as HTMLElement, 'team');
    expect(document.getElementById('page_parent_address')).toHaveTextContent('Address: https://blog.example.com/services/team');
    await user.click(screen.getByRole('button', { name: 'Save' }));
    await waitFor(() => { expect(writes).toHaveLength(1); });
    expect((writes[0]?.body as Record<string, unknown>)['parent']).toBe('a');
  });

  it('writeOf leaves a new top-level page without parent and clear', () => {
    const form = { title: 't', slug: '', status: 'DRAFT', text: '', showInNav: true, navOrder: '0', strand: false, parts: [],
      metaTitle: '', searchDescription: '', canonicalUrl: '', noindex: false, ogImageId: '', parent: '' } as FormState;
    expect(writeOf(form, undefined, false)).not.toHaveProperty('parent');
    expect(writeOf({ ...form, parent: 'a' }, undefined, false)).toHaveProperty('parent', 'a');
  });
});
