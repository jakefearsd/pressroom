import { readFileSync } from 'node:fs';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { Audit } from '../../../src/admin/screens/Audit';
import { GAP_LABEL_KEYS } from '../../../src/admin/screens/auditLabels';
import { realMessages } from '../support';
import { BLOG, meHandler, problem, renderScreen, server, useMockApi } from './harness';

const SEO = {
  total: 2,
  counts: { missing_search_description: 2, title_long: 1, noindex: 0 },
  entries: [
    { entryId: 'e1', anchor: 'trip', title: 'A trip', gaps: ['missing_search_description', 'title_long'] },
    { entryId: 'e2', anchor: 'other', title: 'Other', gaps: ['missing_search_description', 'brand_new_code'] }
  ],
  offset: 0, limit: 30, hasMore: false
};
const MEDIA = {
  missingAltText: 2,
  items: [
    { mediaId: 'm1', name: 'beach.jpg', directoryName: 'default' },
    { mediaId: 'm2', name: 'pier.jpg', directoryName: 'Trips' }
  ]
};

const show = (at = '/weblogs/blog/audit') => renderScreen('/weblogs/:handle/audit', <Audit />, at);

describe('Audit', () => {
  useMockApi();
  beforeEach(() => {
    server.use(meHandler('POST'),
      http.get(`${BLOG}/audit/seo`, () => HttpResponse.json(SEO)),
      http.get(`${BLOG}/audit/media`, () => HttpResponse.json(MEDIA)));
  });

  it('lists each entry with its gaps in words and a link to its editor, under a summary', async () => {
    show();
    expect(await screen.findByText('A trip')).toBeInTheDocument();
    expect(screen.getByRole('heading', { level: 1 })).toHaveTextContent('Audit');
    expect(screen.getByText('2 published entries have something to fix.')).toBeInTheDocument();
    const row = screen.getByText('A trip').closest('tr') as HTMLElement;
    expect(within(row).getByText('No search description')).toBeInTheDocument();
    expect(within(row).getByText('Page title is over 60 characters')).toBeInTheDocument();
    expect(within(row).getByRole('link', { name: 'A trip' })).toHaveAttribute('href', '/weblogs/blog/entries/e1');
    expect(document.querySelector('#audit-screen')).not.toBeNull();
  });

  it('summarises the counts by gap, leaving out the zeros', async () => {
    show();
    const counts = await screen.findByLabelText('By gap');
    expect(within(counts).getByText('No search description: 2')).toBeInTheDocument();
    expect(within(counts).queryByText(/Asks search engines/)).toBeNull();
  });

  it('shows a gap code it has no words for as the code itself', async () => {
    show();
    expect(await screen.findByText('Other: brand_new_code')).toBeInTheDocument();
  });

  it('pages the entries', async () => {
    server.use(http.get(`${BLOG}/audit/seo`, ({ request }) => {
      const offset = Number(new URL(request.url).searchParams.get('offset') ?? 0);
      return HttpResponse.json({ ...SEO, offset, hasMore: offset === 0 });
    }));
    const user = userEvent.setup();
    show();
    await user.click(await screen.findByRole('link', { name: /Older/ }));
    expect(await screen.findByRole('link', { name: /Newer/ })).toBeInTheDocument();
    expect(screen.getByTestId('where')).toHaveTextContent('offset=30');
  });

  it('says so when nothing needs fixing', async () => {
    server.use(http.get(`${BLOG}/audit/seo`, () => HttpResponse.json({ ...SEO, total: 0, entries: [], counts: {} })));
    show();
    expect(await screen.findByText('Nothing to fix.')).toBeInTheDocument();
  });

  it('says nothing needs fixing, not an empty table, when the page asked for is past the last entry', async () => {
    server.use(http.get(`${BLOG}/audit/seo`, () => HttpResponse.json({ ...SEO, total: 25, entries: [], counts: {}, offset: 30, hasMore: false })));
    show('/weblogs/blog/audit?offset=30');
    expect(await screen.findByText('Nothing to fix.')).toBeInTheDocument();
    expect(document.querySelector('#audit-seo-table')).toBeNull();
  });

  it('shows a refused read with Try again', async () => {
    server.use(http.get(`${BLOG}/audit/seo`, () => problem(409, 'test.refused', 'Refused read')));
    show();
    expect(await screen.findByText('Refused read')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Try again' })).toBeInTheDocument();
  });

  it('lists files missing alt text on the Images tab, each linking to its edit screen', async () => {
    const user = userEvent.setup();
    show();
    await user.click(await screen.findByRole('link', { name: 'Images' }));
    expect(await screen.findByText('2 files have no alt text.')).toBeInTheDocument();
    const row = screen.getByText('pier.jpg').closest('tr') as HTMLElement;
    expect(within(row).getByText('Trips')).toBeInTheDocument();
    expect(within(row).getByRole('link', { name: 'pier.jpg' })).toHaveAttribute('href', '/weblogs/blog/media/m2');
  });

  it('says so when every image is described', async () => {
    server.use(http.get(`${BLOG}/audit/media`, () => HttpResponse.json({ missingAltText: 0, items: [] })));
    show('/weblogs/blog/audit?tab=images');
    expect(await screen.findByText('Every image is described.')).toBeInTheDocument();
  });
});

describe('gap labels', () => {
  /** The codes the server can report: EntrySeoChecks (the list's) and SeoBody (the body checks'). A new server code is a failure here. */
  const serverCodes = ['../src/main/java/com/wikantik/pressroom/business/seo/EntrySeoChecks.java',
    '../src/main/java/com/wikantik/pressroom/business/seo/SeoBody.java']
    .flatMap((file) => [...readFileSync(file, 'utf8').matchAll(/public static final String ([A-Z0-9_]+) = "([a-z0-9_]+)";/g)])
    .filter((m) => m[1] !== 'WARNING' && m[1] !== 'INFO')
    .map((m) => m[2] as string);

  it('finds the server codes in the Java sources (so the check below is not vacuous)', () => {
    expect(serverCodes.length).toBeGreaterThanOrEqual(18);
  });

  it.each(serverCodes)('has words for %s', (code) => {
    const key = (GAP_LABEL_KEYS as Record<string, string>)[code];
    expect(key, `no label key for ${code}`).toBeDefined();
    expect(realMessages[key as string], `${key} is not in the bundle`).toBeDefined();
  });
});
