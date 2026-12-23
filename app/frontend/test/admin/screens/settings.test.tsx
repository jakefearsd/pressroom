import '@testing-library/jest-dom/vitest';
import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { appRoutes } from '../../../src/admin/router';
import { buildPatch, valuesOf } from '../../../src/admin/screens/WeblogSettings';
import { adminBoot, editorBoot, renderRoutes } from '../support';
import { API, alpha, me, meta, options, problem, record, type Seen } from './weblogFixtures';
import { leavePromptTests } from './leavePrompt';

let seen: Seen[];
let current: Record<string, unknown>;
let who: object;
let businessesOk: boolean;
let pagesOk: boolean;
const server = setupServer(
  http.get(`${API}/me`, () => HttpResponse.json(who)),
  http.get(`${API}/meta`, () => HttpResponse.json(meta())),
  http.get(`${API}/meta/weblog-options`, () => HttpResponse.json(options)),
  http.get(`${API}/weblogs/alpha`, () => HttpResponse.json(current)),
  http.get(`${API}/weblogs/alpha/businesses`, () => businessesOk
    ? HttpResponse.json({ items: [{ id: 'b1', name: 'Hotel Co', businessType: 'LocalBusiness' }, { id: 'b2', name: 'Cafe', businessType: 'Organization' }],
      offset: 0, limit: 200, hasMore: false, total: 2 })
    : problem('auth.forbidden', 'nope', undefined, 403)),
  http.get(`${API}/weblogs/alpha/related-blogs/candidates`, () => HttpResponse.json([])),
  http.get(`${API}/weblogs/alpha/pages`, () => pagesOk
    ? HttpResponse.json([{ id: 'p1', title: 'Welcome', status: 'PUBLISHED' }, { id: 'p2', title: 'Draft one', status: 'DRAFT' }])
    : problem('auth.forbidden', 'nope', undefined, 403)),
  http.patch(`${API}/weblogs/alpha`, async ({ request }) => {
    await record(seen, request);
    const body = seen[seen.length - 1]?.body as Record<string, unknown>;
    if (body['entryDisplayCount'] === 999) {
      return problem('entryDisplayCount.outOfRange', 'Check the form.', [{ field: 'entryDisplayCount', message: 'More than the site allows.' },
        { field: 'somethingElse', message: 'Unplaced field message.' }]);
    }
    const { clear, ...rest } = body;
    const removed = new Set((clear as string[] | undefined) ?? []);
    current = Object.fromEntries(Object.entries({ ...current, ...rest }).filter(([key]) => !removed.has(key)));
    return HttpResponse.json(current);
  })
);
beforeAll(() => { server.listen({ onUnhandledFrame: 'error' }); });
afterEach(() => { server.resetHandlers(); });
afterAll(() => { server.close(); });
beforeEach(() => {
  seen = [];
  current = { ...alpha };
  who = me();
  businessesOk = true;
  pagesOk = true;
});

const open = async (boot = editorBoot) => {
  renderRoutes(appRoutes, '/weblogs/alpha/settings', { boot });
  return screen.findByLabelText('Title');
};

describe('WeblogSettings', () => {
  it('shows every group and field of the JSP form with the stored values', async () => {
    const title = await open();
    expect(title).toHaveValue('Alpha Blog');
    expect(screen.getByRole('heading', { level: 1, name: 'Settings' })).toBeInTheDocument();
    expect(screen.getByText('alpha', { selector: '.subtitle span' })).toBeInTheDocument();
    for (const heading of ['General', 'Language and time zone', 'Newsletter', 'Business', 'Custom domain']) {
      expect(screen.getByRole('heading', { level: 2, name: heading })).toBeInTheDocument();
    }
    expect(screen.getByLabelText('Tagline')).toHaveValue('Hello');
    expect(screen.getByLabelText('Copyright notice')).toHaveValue('(c) me');
    expect(screen.getByLabelText('Icon')).toHaveValue('/i.png');
    expect(screen.getByLabelText('About this weblog')).toHaveValue('About text');
    expect(screen.getByLabelText('Email address of weblog owner')).toHaveValue('a@example.com');
    expect(screen.getByLabelText('Entries shown per page')).toHaveValue(10);
    expect(screen.getByLabelText(/Weblog is active/)).toBeChecked();
    expect(screen.getByLabelText('Allow comments')).toBeChecked();
    expect(screen.getByLabelText('Email me when a comment needs approval')).not.toBeChecked();
    expect(screen.getByLabelText('Show the share row under posts')).not.toBeChecked();
    expect(screen.getByLabelText('Order posts')).toHaveValue('OLDEST');
    expect(screen.getByLabelText('Page width')).toHaveValue('STANDARD');
    // the page list feeds two selects: the home page and the privacy page
    expect(await screen.findAllByRole('option', { name: 'Welcome' })).toHaveLength(2);
    expect(screen.queryByRole('option', { name: 'Draft one' })).toBeNull();
    expect(screen.getByLabelText('Home page')).toHaveValue('p1');
    expect(screen.getByLabelText('Privacy page')).toHaveValue('');
    expect(screen.getByLabelText('Locale')).toHaveValue('en_US');
    expect(screen.getByLabelText('Time zone')).toHaveValue('Europe/Berlin');
    expect(await screen.findByRole('option', { name: 'Hotel Co' })).toBeInTheDocument();
    expect(screen.getByLabelText('Business')).toHaveValue('b1');
    expect(screen.getByLabelText('Place type')).toHaveValue('LodgingBusiness');
    expect(screen.getByLabelText('Town or city')).toHaveValue('Lisbon');
    expect(screen.getByLabelText('Region')).toHaveValue('LX');
    expect(screen.getByLabelText('Country code')).toHaveValue('PT');
    expect(screen.getByLabelText('Latitude')).toHaveValue('38.72');
    expect(screen.getByLabelText('Longitude')).toHaveValue('-9.14');
    expect(screen.getByLabelText('Booking link')).toHaveValue('https://book.example/');
    expect(screen.getByLabelText('Custom domain')).toHaveValue('blog.alpha.example');
    expect(screen.getAllByRole('link', { name: 'https://blog.alpha.example/' })).toHaveLength(2);
    expect(screen.getByLabelText('Newsletter list UUID')).toHaveValue('');
    expect(document.getElementById('subscribe-form-status')).toHaveTextContent('No newsletter list is set');
    expect(document.getElementById('weblogAbsoluteUrl')).toHaveAttribute('href', 'https://blog.alpha.example/');
    expect(document.querySelector('form')).toHaveClass('settings-grid', 'form-stacked');
    expect(screen.getByRole('link', { name: 'Remove weblog' })).toHaveAttribute('href', '/weblogs/alpha/remove');
  });

  it('shows the weblog address the server built (WeblogView.absoluteUrl), and copies it', async () => {
    current = { ...alpha, customDomain: undefined, absoluteUrl: 'https://blog.example.com/alpha' };
    const writeText = vi.fn(() => Promise.resolve());
    Object.defineProperty(navigator, 'clipboard', { value: { writeText }, configurable: true });
    await open();
    expect(document.getElementById('weblogAbsoluteUrl')).toHaveAttribute('href', 'https://blog.example.com/alpha');
    expect(screen.queryByRole('link', { name: /^https:\/\/blog\.alpha/ })).toBeNull();
    const copy = screen.getByRole('button', { name: 'Copy to clipboard' });
    expect(copy).toHaveClass('btn', 'btn-secondary', 'btn-sm');
    await userEvent.click(copy);
    expect(writeText).toHaveBeenCalledWith('https://blog.example.com/alpha');
    await waitFor(() => { expect(document.querySelector('.clipbutton')).toHaveClass('copied'); });
  });

  it('takes the address from the server, not from the site url and the handle, even when they differ', async () => {
    current = { ...alpha, customDomain: undefined, absoluteUrl: 'https://elsewhere.example/blogs/alpha/' };
    await open();
    expect(document.getElementById('weblogAbsoluteUrl')).toHaveAttribute('href', 'https://elsewhere.example/blogs/alpha/');
  });

  it('gives the entries field the site maximum and says it: "At most N per page"', async () => {
    server.use(http.get(`${API}/meta`, () => HttpResponse.json({ ...meta(), maxEntriesPerPage: 25 })));
    await open();
    const count = screen.getByLabelText('Entries shown per page');
    await waitFor(() => { expect(count).toHaveAttribute('max', '25'); });
    expect(count).toHaveAttribute('min', '1');
    expect(screen.getByText('At most 25 per page.')).toBeInTheDocument();
  });

  it.each([
    ['on', 'Subscribe form: on'],
    ['offNotConfigured', 'newsletter service'],
    ['offNoList', 'No newsletter list is set']
  ])('says in words whether readers get the subscribe form: %s', async (status, words) => {
    current = { ...alpha, subscribeForm: status, newsletterListUuid: status === 'offNoList' ? '' : 'list-1' };
    await open();
    expect(document.getElementById('subscribe-form-status')).toHaveTextContent(words);
  });

  it('turns emailing new posts on and off, saying what that does', async () => {
    current = { ...alpha, newsletterListUuid: 'list-1', newsletterAuto: false };
    await open();
    const box = screen.getByRole('checkbox', { name: 'Email new posts automatically' });
    expect(box).not.toBeChecked();
    expect(screen.getByText(/about an hour after it is published/)).toHaveClass('form-text');
    await userEvent.click(box);
    await userEvent.click(screen.getByRole('button', { name: 'Save' }));
    expect(await screen.findByText('Settings saved.')).toBeInTheDocument();
    expect(seen[0]?.body).toEqual({ newsletterAuto: true });
    expect(screen.getByRole('checkbox', { name: 'Email new posts automatically' })).toBeChecked();
  });

  it.each([
    ['newsletterAuto', 'newsletterAuto.noPostalAddress', 'an administrator must first set the postal address'],
    ['newsletterAuto', 'newsletterAuto.notConfigured', 'it has no Listmonk API credentials'],
    ['newsletterListUuid', 'newsletterAuto.noList', 'first set the newsletter list UUID']
  ])('says once, beside %s and in its own words, why new posts cannot be emailed: %s', async (field, code, words) => {
    server.use(http.patch(`${API}/weblogs/alpha`, () => problem(code, 'API words.', [{ field, message: 'API words.' }])));
    await open();
    const box = screen.getByRole('checkbox', { name: 'Email new posts automatically' });
    await userEvent.click(box);
    await userEvent.click(screen.getByRole('button', { name: 'Save' }));
    expect(await screen.findAllByText(new RegExp(words))).toHaveLength(1);
    expect(screen.queryByText(/API words/)).toBeNull();
    const control = field === 'newsletterAuto' ? box : screen.getByLabelText('Newsletter list UUID');
    expect(control).toHaveFocus();
    expect(control).toHaveAttribute('aria-invalid', 'true');
  });

  it('warns, as the JSP did, when the saved custom domain is outside the wildcard certificate zones', async () => {
    current = { ...alpha, customDomainOutsideCertZone: true };
    await open();
    expect(await screen.findByText(/no wildcard certificate covering that hostname/)).toHaveClass('form-text', 'text-warning');
  });

  it('shows no certificate warning for a domain inside the zones', async () => {
    await open();
    expect(screen.queryByText(/no wildcard certificate/)).toBeNull();
  });

  it('offers no home-page row on the site space, which has no front door', async () => {
    const boot = { ...editorBoot, site: { ...editorBoot.site, siteSpaceHandle: 'alpha' } };
    await open(boot);
    expect(screen.queryByLabelText('Home page')).toBeNull();
    expect(screen.queryByText(/The page list could not be loaded/)).toBeNull();
  });

  it('offers the privacy page as a select of the published pages plus none, and saves the choice', async () => {
    const user = userEvent.setup();
    await open();
    const select = await screen.findByLabelText('Privacy page');
    expect(select).toHaveValue('');
    expect(within(select).getAllByRole('option').map((o) => o.textContent))
      .toEqual(['None (use the site privacy page)', 'Welcome']);
    await user.selectOptions(select, 'p1');
    await user.click(screen.getByRole('button', { name: 'Save' }));

    expect(await screen.findByText('Settings saved.')).toBeInTheDocument();
    expect(seen).toHaveLength(1);
    expect(seen[0]?.body).toEqual({ privacyPage: 'p1' });
    expect(screen.getByLabelText('Privacy page')).toHaveValue('p1');
    // choosing none again removes it
    await user.selectOptions(screen.getByLabelText('Privacy page'), '');
    await user.click(screen.getByRole('button', { name: 'Save' }));
    await waitFor(() => { expect(seen).toHaveLength(2); });
    expect(seen[1]?.body).toEqual({ clear: ['privacyPage'] });
  });

  it('keeps a chosen page that is no longer published in the select, marked, and sends nothing for it', async () => {
    current = { ...alpha, privacyPage: 'p2' };
    await open();
    const select = await screen.findByLabelText('Privacy page');
    expect(select).toHaveValue('p2');
    expect(within(select).getByRole('option', { name: /Draft one \(not published/ })).toBeInTheDocument();
    await userEvent.setup().click(screen.getByRole('button', { name: 'Save' }));
    expect(seen).toHaveLength(0);
  });

  it('marks a chosen page that is in the trash (not in the page list) without showing its raw id', async () => {
    current = { ...alpha, privacyPage: 'trashed-id' };
    await open();
    const select = await screen.findByLabelText('Privacy page');
    expect(select).toHaveValue('trashed-id');
    const options = within(select).getAllByRole('option').map((o) => o.textContent ?? '');
    expect(options).toContain('A page in the trash (the footer links the site privacy page until it is restored)');
    expect(options.some((o) => o.includes('trashed-id'))).toBe(false);
  });

  it('shows a refused privacy page on its own control', async () => {
    const user = userEvent.setup();
    server.use(http.patch(`${API}/weblogs/alpha`, () => problem('privacyPage.invalid', 'Check the form.',
      [{ field: 'privacyPage', message: 'Choose none or one of this blog\'s published pages.' }])));
    await open();
    await user.selectOptions(await screen.findByLabelText('Privacy page'), 'p1');
    await user.click(screen.getByRole('button', { name: 'Save' }));
    expect(await screen.findByText(/Choose none or one of this blog/)).toBeInTheDocument();
    expect(screen.getByLabelText('Privacy page')).toHaveAttribute('aria-invalid', 'true');
  });

  it('offers no privacy page row on the site space either', async () => {
    const boot = { ...editorBoot, site: { ...editorBoot.site, siteSpaceHandle: 'alpha' } };
    await open(boot);
    expect(screen.queryByLabelText('Privacy page')).toBeNull();
  });

  it('saves only what changed, blanks become clear, and says so; the PATCH carries the CSRF header', async () => {
    const user = userEvent.setup();
    await open();
    await screen.findByRole('option', { name: 'Hotel Co' });
    await user.clear(screen.getByLabelText('Title'));
    await user.type(screen.getByLabelText('Title'), 'Renamed');
    await user.clear(screen.getByLabelText('Tagline'));
    await user.click(screen.getByLabelText('Email me when a comment needs approval'));
    await user.selectOptions(screen.getByLabelText('Order posts'), 'NEWEST');
    await user.selectOptions(screen.getByLabelText('Home page'), '');
    await user.selectOptions(screen.getByLabelText('Business'), 'b2');
    await user.clear(screen.getByLabelText('Entries shown per page'));
    await user.type(screen.getByLabelText('Entries shown per page'), '12');
    await user.click(screen.getByRole('button', { name: 'Save' }));

    expect(await screen.findByText('Settings saved.')).toBeInTheDocument();
    expect(seen).toHaveLength(1);
    expect(seen[0]).toEqual({ method: 'PATCH', path: '/weblogs/alpha', csrf: 'tok', body: {
      name: 'Renamed', entryOrder: 'NEWEST', commentNotify: true, businessId: 'b2',
      entryDisplayCount: 12, clear: ['tagline', 'frontPage']
    } });
    expect(screen.getByLabelText('Tagline')).toHaveValue('');
    // a second save with nothing changed sends nothing and still confirms
    await user.click(screen.getByRole('button', { name: 'Save' }));
    expect(seen).toHaveLength(1);
  });

  it('clears latitude and longitude together, and refuses a non-number before it leaves the page', async () => {
    const user = userEvent.setup();
    await open();
    await user.clear(screen.getByLabelText('Latitude'));
    await user.type(screen.getByLabelText('Latitude'), 'north');
    await user.click(screen.getByRole('button', { name: 'Save' }));
    expect(screen.getByLabelText('Latitude')).toHaveAttribute('aria-invalid', 'true');
    expect(screen.getByLabelText('Latitude')).toHaveFocus();
    expect(screen.getByText(/Latitude must be a number/, { selector: '.invalid-feedback' })).toBeInTheDocument();
    expect(seen).toHaveLength(0);

    await user.clear(screen.getByLabelText('Latitude'));
    await user.clear(screen.getByLabelText('Longitude'));
    await user.click(screen.getByRole('button', { name: 'Save' }));
    await screen.findByText('Settings saved.');
    expect(seen[0]?.body).toEqual({ clear: ['placeLat', 'placeLng'] });

    await user.type(screen.getByLabelText('Latitude'), '41.5');
    await user.type(screen.getByLabelText('Longitude'), '-8.4');
    await user.click(screen.getByRole('button', { name: 'Save' }));
    await waitFor(() => { expect(seen).toHaveLength(2); });
    expect(seen[1]?.body).toEqual({ placeLat: 41.5, placeLng: -8.4 });
  });

  it('shows a refusal in place: the field marked and focused with its message, the rest in the banner', async () => {
    const user = userEvent.setup();
    await open();
    await user.clear(screen.getByLabelText('Entries shown per page'));
    await user.type(screen.getByLabelText('Entries shown per page'), '999');
    await user.click(screen.getByRole('button', { name: 'Save' }));

    const count = screen.getByLabelText('Entries shown per page');
    await waitFor(() => { expect(count).toHaveAttribute('aria-invalid', 'true'); });
    expect(count).toHaveClass('form-control', 'is-invalid');
    // focus moves in an effect after the commit that marks the field: wait for it too
    await waitFor(() => { expect(count).toHaveFocus(); });
    expect(screen.getByText('More than the site allows.', { selector: '.invalid-feedback' })).toBeInTheDocument();
    const banner = document.getElementById('errors') as HTMLElement;
    expect(banner).toHaveTextContent('Check the form.');
    expect(banner).toHaveTextContent('Unplaced field message.');
    expect(banner).not.toHaveTextContent('More than the site allows.');
    expect(screen.queryByText('Settings saved.')).toBeNull();
    // what was typed stays
    expect(count).toHaveValue(999);
  });

  it('says a refused address in the form\'s words, once, beside it, and drops the "saved" of the save before', async () => {
    const user = userEvent.setup();
    await open();
    await user.click(screen.getByRole('button', { name: 'Save' }));
    expect(await screen.findByText('Settings saved.')).toBeInTheDocument();
    server.use(http.patch(`${API}/weblogs/alpha`, () => {
      const detail = 'emailAddress must be an email address, for example owner@example.com.';
      return problem('request.invalidFields', detail, [{ field: 'emailAddress', message: detail, code: 'email.invalid' }]);
    }));
    await user.type(screen.getByLabelText('Email address of weblog owner'), 'x');
    await user.click(screen.getByRole('button', { name: 'Save' }));
    expect(await screen.findByText('Enter a valid email address.')).toHaveAttribute('id', 'weblog_bean_emailAddress-error');
    expect(screen.getByLabelText('Email address of weblog owner')).toHaveAttribute('aria-describedby', 'weblog_bean_emailAddress-error');
    expect(document.getElementById('errors')).toBeNull();
    expect(screen.queryByText('Settings saved.')).toBeNull();
  });

  it('a clean save after a refusal clears the refusal: no error, no marked field, and says saved', async () => {
    const user = userEvent.setup();
    await open();
    await user.clear(screen.getByLabelText('Entries shown per page'));
    await user.type(screen.getByLabelText('Entries shown per page'), '999');
    await user.click(screen.getByRole('button', { name: 'Save' }));
    await waitFor(() => { expect(screen.getByLabelText('Entries shown per page')).toHaveAttribute('aria-invalid', 'true'); });

    await user.clear(screen.getByLabelText('Entries shown per page'));
    await user.type(screen.getByLabelText('Entries shown per page'), '10');
    await user.click(screen.getByRole('button', { name: 'Save' }));

    expect(await screen.findByText('Settings saved.')).toBeInTheDocument();
    expect(document.getElementById('errors')).toBeNull();
    expect(screen.getByLabelText('Entries shown per page')).not.toHaveAttribute('aria-invalid');
  });

  it('keeps the current business and front page when their lists cannot load, and says so', async () => {
    businessesOk = false;
    pagesOk = false;
    const user = userEvent.setup();
    await open();
    expect(await screen.findByText(/The list of businesses could not be loaded/)).toBeInTheDocument();
    expect(await screen.findByText(/The page list could not be loaded/)).toBeInTheDocument();
    expect(screen.getByLabelText('Business')).toBeDisabled();
    expect(screen.getByLabelText('Business')).toHaveDisplayValue('Current business (kept)');
    expect(screen.queryByLabelText('Home page')).toBeNull();
    await user.clear(screen.getByLabelText('Title'));
    await user.type(screen.getByLabelText('Title'), 'X');
    await user.click(screen.getByRole('button', { name: 'Save' }));
    await screen.findByText('Settings saved.');
    expect(seen[0]?.body).toEqual({ name: 'X' });
  });

  it('says None for an unavailable business list when the weblog has no business', async () => {
    businessesOk = false;
    current = { ...alpha, businessId: undefined };
    await open();
    await waitFor(() => { expect(screen.getByLabelText('Business')).toHaveDisplayValue('None'); });
  });

  it('shows a member who is not a weblog admin not-found, not the form; a site admin gets the form', async () => {
    who = me('POST');
    renderRoutes(appRoutes, '/weblogs/alpha/settings', { boot: editorBoot });
    expect(await screen.findByText('That page does not exist.')).toBeInTheDocument();
    expect(screen.queryByLabelText('Title')).toBeNull();
  });

  it('lets a site admin who is no member edit any weblog', async () => {
    who = { ...me('POST', true), weblogs: [] };
    await open(adminBoot);
    expect(screen.getByLabelText('Title')).toHaveValue('Alpha Blog');
  });

  it('reports a weblog that cannot be read', async () => {
    server.use(http.get(`${API}/weblogs/alpha`, () => problem('weblog.notFound', 'No such weblog.', undefined, 404)));
    renderRoutes(appRoutes, '/weblogs/alpha/settings', { boot: editorBoot });
    expect(await screen.findByText('That page does not exist.')).toBeInTheDocument();
    expect(screen.queryByText('No such weblog.')).toBeNull();
  });

  it('marks the section whose heading scrolls into the band, with an IntersectionObserver', async () => {
    let callback: IntersectionObserverCallback = () => undefined;
    const observed: string[] = [];
    class FakeObserver {
      constructor(cb: IntersectionObserverCallback) { callback = cb; }
      observe(el: Element) { observed.push(el.id); }
      disconnect() { observed.length = 0; }
    }
    vi.stubGlobal('IntersectionObserver', FakeObserver);
    try {
      await open();
      expect(observed).toContain('settings-business');
      const link = (name: string) => screen.getByRole('link', { name });
      expect(link('General')).toHaveClass('is-current');
      act(() => {
        callback([{ target: document.getElementById('settings-business'), isIntersecting: true } as unknown as IntersectionObserverEntry],
          {} as IntersectionObserver);
      });
      expect(link('Business')).toHaveClass('is-current');
      expect(link('General')).not.toHaveClass('is-current');
      act(() => {
        callback([{ target: document.getElementById('settings-business'), isIntersecting: false } as unknown as IntersectionObserverEntry],
          {} as IntersectionObserver);
      });
      expect(link('Business')).toHaveClass('is-current');
    } finally {
      vi.unstubAllGlobals();
    }
  });

  it('shows the site look as the API returns it, and saves a changed choice alone', async () => {
    const user = userEvent.setup();
    current = { ...current, sitePalette: 'HARBOR', siteTypePair: 'PLEX', siteHeader: 'MINIMAL', siteDensity: 'COMPACT', siteImages: 'SQUARE' };
    await open();
    expect(screen.getByRole('heading', { level: 2, name: 'Site look' })).toBeInTheDocument();
    expect(screen.getByLabelText('Palette')).toHaveValue('HARBOR');
    expect(screen.getByLabelText('Typefaces')).toHaveValue('PLEX');
    expect(screen.getByLabelText('Header')).toHaveValue('MINIMAL');
    expect(screen.getByLabelText('Spacing')).toHaveValue('COMPACT');
    expect(screen.getByLabelText('Image corners')).toHaveValue('SQUARE');
    expect(within(screen.getByRole('navigation', { name: 'Sections' })).getByRole('link', { name: 'Site look' })).toBeInTheDocument();
    await user.selectOptions(screen.getByLabelText('Palette'), 'EMBER');
    await user.click(screen.getByRole('button', { name: 'Save' }));
    await waitFor(() => { expect(seen).toHaveLength(1); });
    expect(seen[0]?.body).toEqual({ sitePalette: 'EMBER' });
  });

  it('aServerErrorOnSitePaletteShowsOnThatField', async () => {
    const user = userEvent.setup();
    server.use(http.patch(`${API}/weblogs/alpha`, () => problem('sitePalette.invalid', 'Check the form.',
      [{ field: 'sitePalette', message: 'Choose one of the listed palettes.' }])));
    await open();
    await user.selectOptions(screen.getByLabelText('Palette'), 'PLUM');
    await user.click(screen.getByRole('button', { name: 'Save' }));
    expect(await screen.findByText('Choose one of the listed palettes.')).toBeInTheDocument();
    expect(screen.getByLabelText('Palette')).toHaveAttribute('aria-invalid', 'true');
  });

  it('removing the saved logo sends clear, never a blank', async () => {
    const user = userEvent.setup();
    current = { ...current, siteLogo: 'm1' };
    server.use(http.get(`${API}/weblogs/alpha/media/m1`, () => HttpResponse.json({ id: 'm1', name: 'l.png', url: '/l.png' })));
    await open();
    await user.click(await screen.findByRole('button', { name: 'Remove logo' }));
    await user.click(screen.getByRole('button', { name: 'Save' }));
    await waitFor(() => { expect(seen).toHaveLength(1); });
    expect(seen[0]?.body).toEqual({ clear: ['siteLogo'] });
  });
});

describe('favicon on the settings screen', () => {
  it('removing the saved favicon sends clear, never a blank', async () => {
    const user = userEvent.setup();
    current = { ...current, favicon: 'm1' };
    server.use(http.get(`${API}/weblogs/alpha/media/m1`, () => HttpResponse.json({ id: 'm1', name: 'f.png', url: '/f.png' })));
    await open();
    await user.click(await screen.findByRole('button', { name: 'Remove favicon' }));
    await user.click(screen.getByRole('button', { name: 'Save' }));
    await waitFor(() => { expect(seen).toHaveLength(1); });
    expect(seen[0]?.body).toEqual({ clear: ['favicon'] });
  });

  it('aServerErrorOnFaviconShowsOnThatField', async () => {
    const user = userEvent.setup();
    current = { ...current, favicon: 'm1' };
    server.use(http.get(`${API}/weblogs/alpha/media/m1`, () => HttpResponse.json({ id: 'm1', name: 'f.png', url: '/f.png' })),
      http.patch(`${API}/weblogs/alpha`, () => problem('favicon.invalid', 'Check the form.',
        [{ field: 'favicon', message: 'Choose an image.' }])));
    await open();
    await user.click(await screen.findByRole('button', { name: 'Remove favicon' }));
    await user.click(screen.getByRole('button', { name: 'Save' }));
    expect(await screen.findByText('Choose an image.')).toBeInTheDocument();
  });
});

describe('buildPatch', () => {
  const before = valuesOf(alpha);
  it('is null when nothing changed, and defaults a sparse weblog to the JSP form defaults', () => {
    expect(buildPatch(before, { ...before })).toBeNull();
    const sparse = valuesOf({});
    expect(sparse).toMatchObject({ name: '', active: false, showMoreFromSite: true, shareRowEnabled: true,
      entryOrder: 'NEWEST', pageWidth: 'WIDE', entryDisplayCount: '', placeLat: '' });
  });

  it('sends a lone latitude as it stands, for the API to refuse', () => {
    expect(buildPatch(before, { ...before, placeLng: '' })).toEqual({ placeLat: 38.72, placeLng: 0 });
  });

  it('puts a new value in the patch and a removed one in clear', () => {
    expect(buildPatch(before, { ...before, icon: '/new.png', about: ' ', customDomain: '' }))
      .toEqual({ icon: '/new.png', clear: ['about', 'customDomain'] });
  });

  it('unchangedSiteFieldsSendNothing', () => {
    expect(buildPatch(valuesOf({ ...alpha, sitePalette: 'SAGE', siteLogo: 'm1' } as never), valuesOf({ ...alpha, sitePalette: 'SAGE', siteLogo: 'm1' } as never))).toBeNull();
    expect(before).toMatchObject({ sitePalette: 'CHALK', siteTypePair: 'SYSTEM', siteHeader: 'INLINE',
      siteDensity: 'COMFORTABLE', siteImages: 'ROUNDED', siteLogo: '', favicon: '' });
  });

  // Characterisation tests for the related-blogs list: written after valuesOf and the field's tick and untick,
  // they passed when first run, and pin that a list differing only in order is no change.
  it('buildPatchTakesAnUnsortedRelatedListFromTheServerAsUnchanged', () => {
    const unsorted = valuesOf({ ...alpha, relatedBlogs: ['zulu', 'beta', 'mike'] } as never);
    expect(unsorted.relatedBlogs).toEqual(['beta', 'mike', 'zulu']);
    expect(buildPatch(unsorted, valuesOf({ ...alpha, relatedBlogs: ['mike', 'zulu', 'beta'] } as never))).toBeNull();
  });

  it('buildPatchSeesNoChangeWhenARelatedBlogIsTickedAndUntickedAgain', () => {
    const listed = valuesOf({ ...alpha, relatedBlogs: ['zulu', 'beta'] } as never);
    // as RelatedBlogsField ticks (appends and sorts) and unticks (filters)
    const ticked = { ...listed, relatedBlogs: [...listed.relatedBlogs, 'mike'].sort() };
    expect(buildPatch(listed, ticked)).toEqual({ relatedBlogs: ['beta', 'mike', 'zulu'] });
    const unticked = { ...ticked, relatedBlogs: ticked.relatedBlogs.filter((h) => h !== 'mike') };
    expect(buildPatch(listed, unticked)).toBeNull();
  });

  it('buildPatchSendsOnlyChangedSiteFields', () => {
    expect(buildPatch(before, { ...before, siteHeader: 'CENTRED', siteImages: 'SQUARE', siteLogo: 'm2' }))
      .toEqual({ siteHeader: 'CENTRED', siteImages: 'SQUARE', siteLogo: 'm2' });
  });

  it('faviconIsSentWhenChosenAndClearedWhenRemoved', () => {
    expect(buildPatch(before, { ...before, favicon: 'm3' })).toEqual({ favicon: 'm3' });
    const had = { ...before, favicon: 'm3' };
    expect(buildPatch(had, { ...had, favicon: '' })).toEqual({ clear: ['favicon'] });
    expect(buildPatch(had, { ...had })).toBeNull();
  });

  it('aClearedLogoGoesInClearNotAsABlank', () => {
    const had = { ...before, siteLogo: 'm1' };
    expect(buildPatch(had, { ...had, siteLogo: '' })).toEqual({ clear: ['siteLogo'] });
  });

  it('shows an unknown stored value as the default, never an unlabelled option', () => {
    expect(valuesOf({ sitePalette: 'MAUVE' } as never).sitePalette).toBe('CHALK');
  });
});

describe('a save refused because the settings changed elsewhere', () => {
  const stale = () => {
    let refused = false;
    server.use(http.patch(`${API}/weblogs/alpha`, async ({ request }) => {
      await record(seen, request);
      if (!refused) {
        refused = true;
        return HttpResponse.json({ status: 409, code: 'weblog.changed', detail: 'The weblog changed.', currentVersion: 'v2' },
          { status: 409, headers: { 'Content-Type': 'application/problem+json' } });
      }
      return HttpResponse.json({ ...current, version: 'v3' });
    }));
  };
  const conflict = async () => {
    current = { ...alpha, version: 'v1' };
    stale();
    const title = await open();
    await userEvent.type(screen.getByLabelText('Tagline'), ' mine');
    await userEvent.click(screen.getByRole('button', { name: 'Save' }));
    await screen.findByText('These settings were changed elsewhere since you opened them.');
    return title;
  };

  it('sends the version it was read with, and only the fields that changed', async () => {
    current = { ...alpha, version: 'v1' };
    await open();
    await userEvent.type(screen.getByLabelText('Tagline'), ' mine');
    await userEvent.click(screen.getByRole('button', { name: 'Save' }));
    await screen.findByText('Settings saved.');
    expect(seen[0]?.body).toEqual({ tagline: 'Hello mine', expectedVersion: 'v1' });
  });

  it('shows the conflict panel in place of the banner, keeping what was typed', async () => {
    await conflict();
    expect(screen.getByLabelText('Tagline')).toHaveValue('Hello mine');
    expect(screen.queryByRole('button', { name: 'Compare' })).toBeNull();
  });

  it('Load theirs reads the weblog again and shows it, dropping my edits', async () => {
    await conflict();
    current = { ...alpha, tagline: 'Theirs', version: 'v2' };
    await userEvent.click(screen.getByRole('button', { name: 'Load theirs' }));
    await waitFor(() => { expect(screen.getByLabelText('Tagline')).toHaveValue('Theirs'); });
    expect(screen.queryByText('These settings were changed elsewhere since you opened them.')).toBeNull();
    expect(seen).toHaveLength(1);
    // Nothing is dirty now: the next save sends the new version and only a new change.
    await userEvent.type(screen.getByLabelText('Copyright notice'), '!');
    await userEvent.click(screen.getByRole('button', { name: 'Save' }));
    await screen.findByText('Settings saved.');
    expect(seen[1]?.body).toEqual({ copyright: '(c) me!', expectedVersion: 'v2' });
  });

  it('Save mine anyway sends my change again against the version now stored', async () => {
    await conflict();
    await userEvent.click(screen.getByRole('button', { name: 'Save mine anyway' }));
    await screen.findByText('Settings saved.');
    expect(seen[1]?.body).toEqual({ tagline: 'Hello mine', expectedVersion: 'v2' });
    expect(screen.queryByText('These settings were changed elsewhere since you opened them.')).toBeNull();
  });
});

describe('Save mine anyway with nothing left to save', () => {
  it('clears the conflict when my edits were put back to the stored values, and sends nothing', async () => {
    const seen2: unknown[] = [];
    current = { ...alpha, version: 'v1' };
    server.use(http.patch(`${API}/weblogs/alpha`, () => {
      seen2.push(1);
      return HttpResponse.json({ status: 409, code: 'weblog.changed', detail: 'The weblog changed.', currentVersion: 'v2' },
        { status: 409, headers: { 'Content-Type': 'application/problem+json' } });
    }));
    await open();
    const tagline = screen.getByLabelText('Tagline');
    await userEvent.type(tagline, ' mine');
    await userEvent.click(screen.getByRole('button', { name: 'Save' }));
    await screen.findByText('These settings were changed elsewhere since you opened them.');
    await userEvent.clear(tagline);
    await userEvent.type(tagline, 'Hello');
    await userEvent.click(screen.getByRole('button', { name: 'Save mine anyway' }));
    await waitFor(() => { expect(screen.queryByText('These settings were changed elsewhere since you opened them.')).toBeNull(); });
    expect(screen.queryByRole('button', { name: 'Save mine anyway' })).toBeNull();
    expect(seen2).toHaveLength(1);
  });
});

leavePromptTests('WeblogSettings', {
  open: async () => {
    server.use(http.get(`${API}/me/weblogs`, () => HttpResponse.json({ weblogs: [] })));
    const { router } = renderRoutes(appRoutes, '/weblogs/alpha/settings', { boot: editorBoot });
    await screen.findByLabelText('Title');
    return router;
  },
  edit: async (user) => { await user.type(screen.getByLabelText('Tagline'), ' more'); },
  save: async (user) => {
    await user.click(screen.getByRole('button', { name: 'Save' }));
    await waitFor(() => { expect(seen).toHaveLength(1); });
    await screen.findByText('Settings saved.');
  }
});
