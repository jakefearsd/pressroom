import { configure, act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { API, open, resetState, server, state, titleField } from './harness';

configure({ asyncUtilTimeout: 5000 });
beforeAll(() => { server.listen({ onUnhandledFrame: 'error' }); });
afterEach(() => { server.resetHandlers(); });
afterAll(() => { server.close(); });
beforeEach(() => { resetState(); window.localStorage.clear(); });

describe('the entries list after an editor save (spec 2.3)', () => {
  it('shows the new title without a reload', async () => {
    const stored = { id: 'e1', anchor: 'rome-trip', title: 'Rome trip', status: 'DRAFT', category: 'Trips' };
    server.use(
      http.get(`${API}/weblogs/alpha/entries`, () => HttpResponse.json({ items: [stored], offset: 0, limit: 25, hasMore: false, total: 1 })),
      http.patch(`${API}/weblogs/alpha/entries/e1`, async ({ request }) => {
        const body = await request.json() as { title: string };
        stored.title = body.title;
        return HttpResponse.json({ ...state.entry, ...body, contentHash: 'h2' });
      }));
    const { router } = open('/weblogs/alpha/entries');
    expect(await screen.findByText('Rome trip')).toBeInTheDocument();

    await act(async () => { await router.navigate('/weblogs/alpha/entries/e1'); });
    await screen.findByDisplayValue('Rome trip');
    await userEvent.clear(titleField());
    await userEvent.type(titleField(), 'Rome, again');
    await userEvent.click(screen.getByRole('button', { name: 'Save draft' }));
    expect(await screen.findByText('Draft saved')).toBeInTheDocument();

    await userEvent.click(within(screen.getByRole('navigation', { name: 'Tools' })).getByRole('link', { name: 'Entries' }));
    await waitFor(() => { expect(screen.getByText('Rome, again')).toBeInTheDocument(); });
  }, 20_000);
});
