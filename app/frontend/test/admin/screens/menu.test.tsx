import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { appRoutes } from '../../../src/admin/router';
import { editorBoot, renderRoutes } from '../support';
import { leavePromptTests } from './leavePrompt';
import { API, makeServer, me, problem, writes, writing } from './pagesSupport';

const { server, start } = makeServer();
start();

const SAVED = [
  { kind: 'PAGE', page: 'p2', label: 'Who we are' },
  { kind: 'POSTS' },
  { kind: 'CATEGORY', category: 'c1' },
  { kind: 'URL', label: 'Booking', url: 'https://book.example.com/' }
];

/** What GET .../menu answers now: a test changes it to play someone else saving first. */
let served: { items: object[]; version?: string } = { items: SAVED };

const serve = (items: object[] = SAVED) => {
  served = { ...served, items };
  server.use(
    http.get(`${API}/me`, () => HttpResponse.json({ ...me, weblogs: [{ handle: 'alpha', name: 'Alpha Blog', permission: 'ADMIN' }] })),
    http.get(`${API}/weblogs/:handle/menu`, () => HttpResponse.json(served)),
    http.get(`${API}/weblogs/:handle/categories`, () => HttpResponse.json([
      { id: 'c1', name: 'Hotels', description: '' }, { id: 'c2', name: 'Trails', description: '' }])),
    writing('put', '/weblogs/alpha/menu', async (request) => HttpResponse.json(await request.json()))
  );
};

const open = async (items?: object[]) => {
  serve(items);
  const view = renderRoutes(appRoutes, '/weblogs/alpha/menu', { boot: editorBoot });
  await screen.findByRole('heading', { level: 1, name: 'Menu' });
  return { ...view, user: userEvent.setup() };
};
const rows = () => [...document.querySelectorAll<HTMLElement>('#menu-screen li.menu-row')];
const row = (index: number) => rows()[index] as HTMLElement;
const sentBody = () => writes.filter((w) => w.method === 'PUT').map((w) => w.body as { items: object[] });

describe('Menu', () => {
  it('shows the saved items in order, each with its kind and target', async () => {
    await open();
    await waitFor(() => { expect(rows()).toHaveLength(4); });
    expect(document.querySelector('p.subtitle b')).toHaveTextContent('alpha');
    expect(within(row(0)).getByLabelText('Kind')).toHaveValue('PAGE');
    expect(within(row(0)).getByLabelText('Page')).toHaveValue('p2');
    expect(within(row(0)).getByLabelText('Label')).toHaveValue('Who we are');
    expect(within(row(1)).getByLabelText('Kind')).toHaveValue('POSTS');
    expect(within(row(1)).queryByLabelText('Page')).toBeNull();
    expect(within(row(2)).getByLabelText('Category')).toHaveValue('c1');
    expect(within(row(3)).getByLabelText('Address')).toHaveValue('https://book.example.com/');
    expect(document.getElementById('menuSave')).toHaveAttribute('hidden');
  });

  it('offers the published pages and the blogs categories as targets, and a saved draft page keeps its place', async () => {
    await open([{ kind: 'PAGE', page: 'p3' }]);
    const choose = await screen.findByLabelText('Page');
    const options = within(choose).getAllByRole('option').map((o) => o.textContent);
    expect(options).toEqual(['Choose…', 'Welcome', 'About us', 'Draft <b>one</b> (not published)']);
    expect(choose).toHaveValue('p3');
  });

  it('invites the first item when the menu is empty', async () => {
    await open([]);
    expect(await screen.findByText('No menu yet.')).toHaveClass('empty-state-title');
    expect(document.getElementById('menu-screen')?.querySelector('.empty-state')).not.toBeNull();
  });

  it('adds a page, posts, category and outside item and sends them', async () => {
    const { user } = await open([]);
    const add = await screen.findByRole('button', { name: 'Add an item' });
    for (let i = 0; i < 4; i++) {
      await user.click(add);
    }
    expect(rows()).toHaveLength(4);
    await user.selectOptions(within(row(0)).getByLabelText('Kind'), 'PAGE');
    await user.selectOptions(within(row(0)).getByLabelText('Page'), 'p2');
    await user.selectOptions(within(row(1)).getByLabelText('Kind'), 'POSTS');
    await user.selectOptions(within(row(2)).getByLabelText('Kind'), 'CATEGORY');
    await user.selectOptions(within(row(2)).getByLabelText('Category'), 'c2');
    await user.selectOptions(within(row(3)).getByLabelText('Kind'), 'URL');
    await user.type(within(row(3)).getByLabelText('Label'), 'Elsewhere');
    await user.type(within(row(3)).getByLabelText('Address'), 'mailto:hi@example.com');
    await user.click(screen.getByRole('button', { name: 'Save menu' }));
    await waitFor(() => { expect(sentBody()).toHaveLength(1); });
    expect(sentBody()[0]).toEqual({ items: [
      { kind: 'PAGE', page: 'p2' }, { kind: 'POSTS' }, { kind: 'CATEGORY', category: 'c2' },
      { kind: 'URL', label: 'Elsewhere', url: 'mailto:hi@example.com' }] });
    expect(await screen.findByText('Menu saved.')).toBeInTheDocument();
  });

  it('moves an item up and down with the buttons and by dragging, and Save is offered only once the order changed', async () => {
    const { user } = await open();
    await waitFor(() => { expect(rows()).toHaveLength(4); });
    const order = () => rows().map((r) => within(r).getByLabelText<HTMLSelectElement>('Kind').value);
    await user.click(within(row(1)).getByRole('button', { name: /^Move up/ }));
    expect(order()).toEqual(['POSTS', 'PAGE', 'CATEGORY', 'URL']);
    expect(document.getElementById('menuSave')).not.toHaveAttribute('hidden');
    await user.click(within(row(0)).getByRole('button', { name: /^Move down/ }));
    expect(order()).toEqual(['PAGE', 'POSTS', 'CATEGORY', 'URL']);
    expect(document.getElementById('menuSave')).toHaveAttribute('hidden');
    expect(within(row(0)).getByRole('button', { name: /^Move up/ })).toBeDisabled();
    expect(within(row(3)).getByRole('button', { name: /^Move down/ })).toBeDisabled();
    const handle = row(3).querySelector('.menu-handle') as HTMLElement;
    fireEvent.dragStart(handle);
    expect(row(3)).toHaveClass('is-dragging');
    fireEvent.dragOver(row(0));
    fireEvent.drop(row(0));
    expect(order()).toEqual(['URL', 'PAGE', 'POSTS', 'CATEGORY']);
    expect(rows().some((r) => r.classList.contains('is-dragging'))).toBe(false);
  });

  it('drags only by the grip, so the text fields keep their caret and selection', async () => {
    await open();
    await waitFor(() => { expect(rows()).toHaveLength(4); });
    for (const r of rows()) {
      expect(r).not.toHaveAttribute('draggable', 'true');
      expect(r.querySelector('.menu-handle')).toHaveAttribute('draggable', 'true');
    }
  });

  it('keeps a row whose page is in the trash on its stored page, marked, rather than Choose', async () => {
    await open([{ kind: 'PAGE', page: 'binned', label: 'Old offer' }]);
    const choose = await screen.findByLabelText('Page');
    expect(choose).toHaveValue('binned');
    expect(within(choose).getByRole('option', { selected: true }))
      .toHaveTextContent('A page in the trash (left out of the menu until it is restored)');
  });

  it('removes an item only after the confirmation', async () => {
    const { user } = await open();
    await waitFor(() => { expect(rows()).toHaveLength(4); });
    await user.click(within(row(3)).getByRole('button', { name: /^Remove from the menu/ }));
    const dialog = screen.getByRole('dialog');
    expect(dialog).toHaveTextContent('Remove "Booking" from the menu?');
    await user.click(within(dialog).getByRole('button', { name: 'Cancel' }));
    expect(rows()).toHaveLength(4);
    await user.click(within(row(3)).getByRole('button', { name: /^Remove from the menu/ }));
    await user.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Remove from the menu' }));
    expect(rows()).toHaveLength(3);
    expect(document.getElementById('menuSave')).not.toHaveAttribute('hidden');
  });

  it('sends the whole list in the order shown', async () => {
    const { user } = await open();
    await waitFor(() => { expect(rows()).toHaveLength(4); });
    await user.click(within(row(3)).getByRole('button', { name: /^Move up/ }));
    await user.click(screen.getByRole('button', { name: 'Save menu' }));
    await waitFor(() => { expect(sentBody()).toHaveLength(1); });
    expect(sentBody()[0]).toEqual({ items: [
      { kind: 'PAGE', page: 'p2', label: 'Who we are' }, { kind: 'POSTS' },
      { kind: 'URL', label: 'Booking', url: 'https://book.example.com/' }, { kind: 'CATEGORY', category: 'c1' }] });
  });

  it('refuses an outside address that is not http, https or mailto before sending', async () => {
    const { user } = await open();
    await waitFor(() => { expect(rows()).toHaveLength(4); });
    const address = within(row(3)).getByLabelText('Address');
    await user.clear(address);
    await user.type(address, 'javascript:alert(1)');
    await user.click(screen.getByRole('button', { name: 'Save menu' }));
    expect(sentBody()).toHaveLength(0);
    expect(within(row(3)).getByRole('alert')).toHaveTextContent('The address must start with http://, https:// or mailto:.');
    expect(address).toHaveAttribute('aria-invalid', 'true');
    expect(within(row(0)).queryByRole('alert')).toBeNull();
  });

  it('refuses labels over 80 characters, a URL item without a label, and an unchosen target', async () => {
    const { user } = await open([{ kind: 'PAGE' }, { kind: 'URL', url: 'https://a.example.com/' }, { kind: 'POSTS' }]);
    await waitFor(() => { expect(rows()).toHaveLength(3); });
    fireEvent.change(within(row(2)).getByLabelText('Label'), { target: { value: 'x'.repeat(81) } });
    await user.click(screen.getByRole('button', { name: 'Save menu' }));
    expect(sentBody()).toHaveLength(0);
    expect(within(row(0)).getByRole('alert')).toHaveTextContent('Choose what this item points at.');
    expect(within(row(1)).getByRole('alert')).toHaveTextContent('An outside link needs a label.');
    expect(within(row(2)).getByRole('alert')).toHaveTextContent('The label is at most 80 characters.');
  });

  it('shows the servers per-item error on the right row', async () => {
    const { user } = await open();
    await waitFor(() => { expect(rows()).toHaveLength(4); });
    server.use(writing('put', '/weblogs/alpha/menu', () => problem(400, 'request.invalidFields', 'Some fields are invalid.', [
      { field: 'items[3].url', code: 'menuItem.urlInvalid', message: 'That address is not allowed.' },
      { field: 'items[1].label', code: 'field.tooLong', message: 'Too long.' }])));
    await user.click(within(row(0)).getByRole('button', { name: /^Move down/ }));
    await user.click(screen.getByRole('button', { name: 'Save menu' }));
    await waitFor(() => { expect(within(row(3)).getByRole('alert')).toHaveTextContent('That address is not allowed.'); });
    // The index is the position sent: row 1 after the move is the former first item (a page).
    expect(within(row(1)).getByRole('alert')).toHaveTextContent('Too long.');
    expect(within(row(0)).queryByRole('alert')).toBeNull();
    expect(within(row(2)).queryByRole('alert')).toBeNull();
    // The edits are kept for a retry.
    expect(within(row(0)).getByLabelText('Kind')).toHaveValue('POSTS');
  });

  it('puts a refusal of the whole list in the banner, and stops adding at 50 items', async () => {
    const many = Array.from({ length: 50 }, () => ({ kind: 'POSTS' }));
    await open(many);
    await waitFor(() => { expect(rows()).toHaveLength(50); });
    expect(screen.getByRole('button', { name: 'Add an item' })).toBeDisabled();
    server.use(writing('put', '/weblogs/alpha/menu', () => problem(400, 'menu.tooMany', 'A menu holds at most 50 items.')));
    fireEvent.change(within(row(0)).getByLabelText('Label'), { target: { value: 'x' } });
    await userEvent.click(screen.getByRole('button', { name: 'Save menu' }));
    expect(await screen.findByText('A menu holds at most 50 items.')).toBeInTheDocument();
  });

  it('warns on leaving with unsaved changes, and not otherwise', async () => {
    const { user } = await open();
    await waitFor(() => { expect(rows()).toHaveLength(4); });
    const leave = () => { const event = new Event('beforeunload', { cancelable: true }); window.dispatchEvent(event); return event.defaultPrevented; };
    expect(leave()).toBe(false);
    await user.click(within(row(1)).getByRole('button', { name: /^Move up/ }));
    expect(leave()).toBe(true);
  });

  it('keeps the screen marker for the route sweep while loading', async () => {
    serve();
    renderRoutes(appRoutes, '/weblogs/alpha/menu', { boot: editorBoot });
    expect(await screen.findByRole('heading', { level: 1, name: 'Menu' })).toBeInTheDocument();
    expect(document.getElementById('menu-screen')).not.toBeNull();
  });
});

describe('Menu: a save refused because the menu changed elsewhere', () => {
  let refused: boolean;
  beforeEach(() => { served = { items: SAVED, version: 'v1' }; refused = false; });
  const stale = () => server.use(writing('put', '/weblogs/alpha/menu', async (request) => {
    if (!refused) {
      refused = true;
      return HttpResponse.json({ status: 409, code: 'menu.changed', detail: 'The menu changed.', currentVersion: 'v2' },
        { status: 409, headers: { 'Content-Type': 'application/problem+json' } });
    }
    return HttpResponse.json({ ...(await request.json() as object), version: 'v3' });
  }));
  const conflict = async () => {
    const { user } = await open();
    stale();
    await waitFor(() => { expect(rows()).toHaveLength(4); });
    await user.type(within(row(3)).getByLabelText('Label'), 'x');
    await user.click(document.getElementById('menuSave') as HTMLElement);
    await screen.findByText('This menu was changed elsewhere since you opened it.');
    return user;
  };

  it('sends the version the menu was read with', async () => {
    const { user } = await open();
    await waitFor(() => { expect(rows()).toHaveLength(4); });
    await user.type(within(row(3)).getByLabelText('Label'), 'x');
    await user.click(document.getElementById('menuSave') as HTMLElement);
    await screen.findByText('Menu saved.');
    expect(sentBody()[0]).toMatchObject({ expectedVersion: 'v1' });
  });

  it('shows the conflict panel in place of the banner and keeps the edit', async () => {
    await conflict();
    expect(within(row(3)).getByLabelText('Label')).toHaveValue('Bookingx');
    expect(screen.getByRole('button', { name: 'Save mine anyway' })).toBeInTheDocument();
  });

  it('Load theirs reads the menu again and drops my edit', async () => {
    const user = await conflict();
    served = { items: [{ kind: 'POSTS' }], version: 'v2' };
    await user.click(screen.getByRole('button', { name: 'Load theirs' }));
    await waitFor(() => { expect(rows()).toHaveLength(1); });
    expect(screen.queryByText('This menu was changed elsewhere since you opened it.')).toBeNull();
    expect(document.getElementById('menuSave')).toHaveAttribute('hidden');
    expect(sentBody()).toHaveLength(1);
  });

  it('Save mine anyway sends the same items against the version now stored', async () => {
    const user = await conflict();
    await user.click(screen.getByRole('button', { name: 'Save mine anyway' }));
    await screen.findByText('Menu saved.');
    expect(sentBody()[1]).toEqual({ items: sentBody()[0]?.items, expectedVersion: 'v2' });
    expect(screen.queryByText('This menu was changed elsewhere since you opened it.')).toBeNull();
  });
});

leavePromptTests('Menu', {
  open: async () => { const { router } = await open(); await waitFor(() => { expect(rows()).toHaveLength(4); }); return router; },
  edit: async (user) => { await user.type(within(row(3)).getByLabelText('Label'), 'x'); },
  save: async (user) => {
    await user.click(document.getElementById('menuSave') as HTMLElement);
    await waitFor(() => { expect(document.getElementById('menuSave')).toHaveAttribute('hidden'); });
  }
});
