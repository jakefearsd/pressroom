import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { Redirects } from '../../../src/admin/screens/Redirects';
import { BLOG, meHandler, problem, renderScreen, server, useMockApi } from './harness';

const RULES = [
  { id: 'r1', source: '/old-trip', target: '/new-trip', origin: 'MANUAL', hitCount: 12, lastHitAt: '2026-12-01T10:30:00Z' },
  { id: 'r2', source: '/renamed', target: '/page-now', origin: 'SLUG_HISTORY', hitCount: 0 }
];

const list = (items: unknown[] = RULES) => http.get(`${BLOG}/redirects`, () => HttpResponse.json(items));
const show = () => renderScreen('/weblogs/:handle/redirects', <Redirects />, '/weblogs/blog/redirects');
const rowOf = async (source: string) => (await screen.findByText(source)).closest('tr') as HTMLElement;

describe('Redirects', () => {
  useMockApi();
  beforeEach(() => { server.use(meHandler('ADMIN'), list()); });

  it('lists source, target, hits and last hit, and labels a rename-made rule', async () => {
    show();
    const manual = await rowOf('/old-trip');
    expect(screen.getByRole('heading', { level: 1 })).toHaveTextContent('Redirects');
    expect(within(manual).getByText('/new-trip')).toBeInTheDocument();
    expect(within(manual).getByText('12')).toBeInTheDocument();
    expect(within(manual).getByText('2026-12-01', { exact: false })).toBeInTheDocument();
    expect(within(manual).getByText('Added by hand')).toBeInTheDocument();
    const renamed = await rowOf('/renamed');
    expect(within(renamed).getByText('A rename')).toBeInTheDocument();
    expect(within(renamed).getByText('Never')).toBeInTheDocument();
    expect(document.querySelector('#redirects-screen')).not.toBeNull();
  });

  it('shows an invitation when there are no rules', async () => {
    server.use(list([]));
    show();
    expect(await screen.findByText('No redirects yet.')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Add a redirect' })).toBeInTheDocument();
  });

  it('says why a failed read failed, with Try again', async () => {
    server.use(http.get(`${BLOG}/redirects`, () => problem(409, 'test.refused', 'Something broke')));
    show();
    expect(await screen.findByText('Something broke')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Try again' })).toBeInTheDocument();
  });

  it('adds a rule and refreshes the list', async () => {
    const user = userEvent.setup();
    let sent: unknown;
    let added = false;
    server.use(
      http.get(`${BLOG}/redirects`, () => HttpResponse.json(added ? [...RULES, { id: 'r3', source: '/a', target: '/b', origin: 'MANUAL', hitCount: 0 }] : RULES)),
      http.post(`${BLOG}/redirects`, async ({ request }) => {
        sent = await request.json();
        added = true;
        return HttpResponse.json({ id: 'r3', source: '/a', target: '/b', origin: 'MANUAL', hitCount: 0 }, { status: 201 });
      })
    );
    show();
    await user.click(await screen.findByRole('button', { name: 'Add redirect' }));
    const dialog = screen.getByRole('dialog');
    await user.type(within(dialog).getByLabelText('Old path'), '/a');
    await user.type(within(dialog).getByLabelText('New path'), '/b');
    await user.click(within(dialog).getByRole('button', { name: 'Save' }));
    expect(await screen.findByText('Redirect from /a added')).toBeInTheDocument();
    expect(sent).toEqual({ source: '/a', target: '/b' });
    expect(await screen.findByText('/b')).toBeInTheDocument();
    expect(screen.queryByRole('dialog')).toBeNull();
  });

  it('marks the source field for a refused duplicate and keeps the dialog open', async () => {
    const user = userEvent.setup();
    server.use(http.post(`${BLOG}/redirects`, () => problem(409, 'redirect.sourceInUse', 'A redirect from /a already exists.', [{ field: 'source', message: 'A redirect from /a already exists.' }])));
    show();
    await user.click(await screen.findByRole('button', { name: 'Add redirect' }));
    const dialog = screen.getByRole('dialog');
    await user.type(within(dialog).getByLabelText('Old path'), '/a');
    await user.type(within(dialog).getByLabelText('New path'), '/b');
    await user.click(within(dialog).getByRole('button', { name: 'Save' }));
    expect(await within(dialog).findByText('There is already a redirect from that path.')).toBeInTheDocument();
    expect(within(dialog).getByLabelText('Old path')).toHaveAttribute('aria-invalid', 'true');
    expect(within(dialog).getByLabelText('New path')).not.toHaveAttribute('aria-invalid');
  });

  it('marks the field a path refusal names, as the server reports it', async () => {
    const user = userEvent.setup();
    const detail = 'The target must start with a /.';
    server.use(http.post(`${BLOG}/redirects`, () => problem(400, 'redirect.pathNotRelative', detail, [{ field: 'target', message: detail }])));
    show();
    await user.click(await screen.findByRole('button', { name: 'Add redirect' }));
    const dialog = screen.getByRole('dialog');
    await user.type(within(dialog).getByLabelText('Old path'), '/a');
    await user.type(within(dialog).getByLabelText('New path'), 'b');
    await user.click(within(dialog).getByRole('button', { name: 'Save' }));
    await waitFor(() => { expect(within(dialog).getByLabelText('New path')).toHaveAttribute('aria-invalid', 'true'); });
    expect(within(dialog).getByLabelText('Old path')).not.toHaveAttribute('aria-invalid');
    expect(within(dialog).getByText(/^A path starts with \//)).toHaveAttribute('id', 'redirect_target-error');
    expect(document.getElementById('feedback-area-add')).toBeNull();
  });

  it('says a missing path beside its field, in the form\'s words, without asking the server', async () => {
    const user = userEvent.setup();
    let asked = 0;
    server.use(http.post(`${BLOG}/redirects`, () => { asked++; return problem(400, 'field.required', 'target is required', [{ field: 'target', message: 'target is required' }]); }));
    show();
    await user.click(await screen.findByRole('button', { name: 'Add redirect' }));
    const dialog = screen.getByRole('dialog');
    await user.type(within(dialog).getByLabelText('Old path'), '/a');
    await user.click(within(dialog).getByRole('button', { name: 'Save' }));
    await waitFor(() => { expect(within(dialog).getByLabelText('New path')).toHaveAttribute('aria-invalid', 'true'); });
    expect(within(dialog).getByText('New path is a required field')).toBeInTheDocument();
    expect(asked).toBe(0);
  });

  it('removes a rule only after confirmation', async () => {
    const user = userEvent.setup();
    const deleted: string[] = [];
    server.use(http.delete(`${BLOG}/redirects/:id`, ({ params }) => { deleted.push(String(params['id'])); return new HttpResponse(null, { status: 204 }); }));
    show();
    const row = await rowOf('/old-trip');
    await user.click(within(row).getByRole('button', { name: 'Remove redirect: /old-trip' }));
    expect(deleted).toEqual([]);
    const dialog = screen.getByRole('dialog');
    expect(within(dialog).getByText(/Remove the redirect from \/old-trip\?/)).toBeInTheDocument();
    await user.click(within(dialog).getByRole('button', { name: 'Remove redirect' }));
    expect(await screen.findByText('Redirect from /old-trip removed')).toBeInTheDocument();
    expect(deleted).toEqual(['r1']);
    expect(screen.queryByRole('dialog')).toBeNull();
  });

  it('cancelling the confirmation deletes nothing', async () => {
    const user = userEvent.setup();
    let calls = 0;
    server.use(http.delete(`${BLOG}/redirects/:id`, () => { calls++; return new HttpResponse(null, { status: 204 }); }));
    show();
    const row = await rowOf('/old-trip');
    await user.click(within(row).getByRole('button', { name: 'Remove redirect: /old-trip' }));
    await user.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Cancel' }));
    expect(screen.queryByRole('dialog')).toBeNull();
    expect(calls).toBe(0);
  });

  it('shows a refused removal in the dialog', async () => {
    const user = userEvent.setup();
    server.use(http.delete(`${BLOG}/redirects/:id`, () => problem(404, 'redirect.notFound', 'No such redirect.')));
    show();
    const row = await rowOf('/old-trip');
    await user.click(within(row).getByRole('button', { name: 'Remove redirect: /old-trip' }));
    await user.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Remove redirect' }));
    expect(await within(screen.getByRole('dialog')).findByText('No such redirect.')).toBeInTheDocument();
  });
});
