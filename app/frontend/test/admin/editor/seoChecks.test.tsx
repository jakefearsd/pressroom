import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { API, open, problem, resetState, server } from './harness';

beforeAll(() => { server.listen({ onUnhandledFrame: 'error' }); });
afterEach(() => { server.resetHandlers(); });
afterAll(() => { server.close(); });
beforeEach(() => { resetState(); window.localStorage.clear(); });

const FINDINGS = {
  id: 'e1', anchor: 'rome-trip', title: 'Rome trip',
  findings: [
    { code: 'search_description_short', severity: 'info', message: 'The description is 12 characters; 50 to 160 reads best.', value: 12, limit: 50 },
    { code: 'image_alt_missing', severity: 'warning', message: 'An image has no alt text: /m/a.jpg' }
  ]
};

describe('SEO checks in the entry editor rail', () => {
  it('runs the checks on demand for a saved entry and lists each finding with its severity', async () => {
    let calls = 0;
    server.use(http.get(`${API}/weblogs/alpha/audit/seo/entries/e1`, () => { calls++; return HttpResponse.json(FINDINGS); }));
    open('/weblogs/alpha/entries/e1');
    await screen.findByDisplayValue('Rome trip');
    const card = await screen.findByRole('region', { name: 'SEO checks' });
    expect(calls).toBe(0);
    await userEvent.click(within(card).getByRole('button', { name: 'Run checks' }));
    expect(await within(card).findByText('The description is 12 characters; 50 to 160 reads best.')).toBeInTheDocument();
    expect(within(card).getByText('An image has no alt text: /m/a.jpg')).toBeInTheDocument();
    expect(within(card).getByText('Warning')).toBeInTheDocument();
    expect(within(card).getByText('Note')).toBeInTheDocument();
    expect(calls).toBe(1);
    expect(within(card).getByRole('button', { name: 'Run again' })).toBeInTheDocument();
  });

  it('drops the findings once the entry is saved: they described the text as it was', async () => {
    server.use(http.get(`${API}/weblogs/alpha/audit/seo/entries/e1`, () => HttpResponse.json(FINDINGS)));
    open('/weblogs/alpha/entries/e1');
    await screen.findByDisplayValue('Rome trip');
    const card = await screen.findByRole('region', { name: 'SEO checks' });
    await userEvent.click(within(card).getByRole('button', { name: 'Run checks' }));
    expect(await within(card).findByText('An image has no alt text: /m/a.jpg')).toBeInTheDocument();
    await userEvent.type(screen.getByRole('textbox', { name: 'Title' }), ' again');
    await userEvent.click(screen.getByRole('button', { name: 'Save draft' }));
    expect(await screen.findByText('Draft saved')).toBeInTheDocument();
    const after = screen.getByRole('region', { name: 'SEO checks' });
    expect(within(after).queryByText('An image has no alt text: /m/a.jpg')).toBeNull();
    expect(within(after).getByRole('button', { name: 'Run checks' })).toBeInTheDocument();
  });

  it('says there is nothing to fix when the entry is clean', async () => {
    server.use(http.get(`${API}/weblogs/alpha/audit/seo/entries/e1`, () => HttpResponse.json({ ...FINDINGS, findings: [] })));
    open('/weblogs/alpha/entries/e1');
    await screen.findByDisplayValue('Rome trip');
    const card = await screen.findByRole('region', { name: 'SEO checks' });
    await userEvent.click(within(card).getByRole('button', { name: 'Run checks' }));
    expect(await within(card).findByText('No findings.')).toBeInTheDocument();
  });

  it('shows a refused check in the card', async () => {
    server.use(http.get(`${API}/weblogs/alpha/audit/seo/entries/e1`, () => problem(409, 'entry.trashed', 'The entry is in the trash.')));
    open('/weblogs/alpha/entries/e1');
    await screen.findByDisplayValue('Rome trip');
    const card = await screen.findByRole('region', { name: 'SEO checks' });
    await userEvent.click(within(card).getByRole('button', { name: 'Run checks' }));
    expect(await within(card).findByText('The entry is in the trash.')).toBeInTheDocument();
  });

  it('has no card on a new entry', async () => {
    open('/weblogs/alpha/entries/new');
    await screen.findByRole('textbox', { name: 'Title' });
    await waitFor(() => { expect(screen.queryByRole('region', { name: 'SEO checks' })).toBeNull(); });
  });
});
