import '@testing-library/jest-dom/vitest';
import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { MemoryRouter } from 'react-router';
import { SiteLook, type SiteValues } from '../../../src/admin/screens/SiteLook';
import { DENSITIES, HEADERS, IMAGES, PALETTES, TYPE_PAIRS } from '../../../src/admin/screens/siteLookLabels';
import { renderInApp } from '../support';
import { API } from './weblogFixtures';

const server = setupServer(
  http.get(`${API}/weblogs/alpha/media/m1`, () => HttpResponse.json({ id: 'm1', name: 'logo.png', url: '/m/logo.png', contentType: 'image/png' })),
  http.get(`${API}/weblogs/alpha/media/m2`, () => HttpResponse.json({ id: 'm2', name: 'new.png', url: '/m/new.png', contentType: 'image/png' })),
  http.get(`${API}/weblogs/alpha/media/directories`, () => HttpResponse.json([])),
  http.get(`${API}/weblogs/alpha/media`, () => HttpResponse.json({ items: [{ id: 'm2', name: 'new.png', url: '/m/new.png', contentType: 'image/png', directory: 'd0' }],
    offset: 0, limit: 50, hasMore: false, total: 1 }))
);
beforeAll(() => { server.listen({ onUnhandledFrame: 'warn' }); });
afterEach(() => { server.resetHandlers(); });
afterAll(() => { server.close(); });

const base: SiteValues = { sitePalette: 'CHALK', siteTypePair: 'SYSTEM', siteHeader: 'INLINE', siteDensity: 'COMFORTABLE',
  siteImages: 'ROUNDED', siteLogo: '', favicon: '' };

const show = (values: SiteValues, theme: string | undefined, onChange = vi.fn()) => {
  renderInApp(<MemoryRouter><SiteLook values={values} onChange={onChange} handle="alpha" theme={theme} /></MemoryRouter>);
  return onChange;
};
const optionValues = (label: string) => Array.from((screen.getByLabelText(label) as HTMLSelectElement).options).map((o) => o.value);

describe('SiteLook', () => {
  it('rendersAChoiceForEveryListedValue', () => {
    show(base, 'site');
    expect(optionValues('Palette')).toEqual([...PALETTES]);
    expect(optionValues('Typefaces')).toEqual([...TYPE_PAIRS]);
    expect(optionValues('Header')).toEqual([...HEADERS]);
    expect(optionValues('Spacing')).toEqual([...DENSITIES]);
    expect(optionValues('Image corners')).toEqual([...IMAGES]);
    expect(screen.getByRole('option', { name: 'Slate (dark)' })).toBeInTheDocument();
  });

  it('changingASelectCallsOnChangeWithThatField', async () => {
    const onChange = show(base, 'site');
    await userEvent.selectOptions(screen.getByLabelText('Palette'), 'PLUM');
    expect(onChange).toHaveBeenCalledWith('sitePalette', 'PLUM');
    await userEvent.selectOptions(screen.getByLabelText('Image corners'), 'SQUARE');
    expect(onChange).toHaveBeenCalledWith('siteImages', 'SQUARE');
  });

  it('choosingAnImageSetsTheLogoId', async () => {
    const onChange = show(base, 'site');
    expect(screen.queryByRole('button', { name: 'Remove logo' })).toBeNull();
    await userEvent.click(screen.getByRole('button', { name: 'Choose image' }));
    await userEvent.click(await screen.findByRole('button', { name: 'new.png' }));
    expect(onChange).toHaveBeenCalledWith('siteLogo', 'm2');
    await waitFor(() => { expect(screen.queryByRole('dialog')).toBeNull(); });
  });

  it('cancellingTheChooserChangesNothing', async () => {
    const onChange = show(base, 'site');
    await userEvent.click(screen.getByRole('button', { name: 'Choose image' }));
    await userEvent.click(await screen.findByRole('button', { name: 'Cancel' }));
    expect(onChange).not.toHaveBeenCalled();
  });

  it('removeClearsTheLogo', async () => {
    const onChange = show({ ...base, siteLogo: 'm1' }, 'site');
    await waitFor(() => { expect(document.getElementById('site_logo_preview')).toHaveAttribute('src', '/m/logo.png'); });
    await userEvent.click(screen.getByRole('button', { name: 'Remove logo' }));
    expect(onChange).toHaveBeenCalledWith('siteLogo', '');
  });

  it('showsTheChosenFaviconPreview', async () => {
    show({ ...base, favicon: 'm1' }, 'site');
    await waitFor(() => { expect(document.getElementById('site_favicon_preview')).toHaveAttribute('src', '/m/logo.png'); });
    expect(screen.getByRole('button', { name: 'Remove favicon' })).toBeInTheDocument();
  });

  it('chooseFaviconSetsValueFromTheMediaChooser', async () => {
    const onChange = show(base, 'site');
    expect(screen.queryByRole('button', { name: 'Remove favicon' })).toBeNull();
    await userEvent.click(screen.getByRole('button', { name: 'Choose favicon image' }));
    await userEvent.click(await screen.findByRole('button', { name: 'new.png' }));
    expect(onChange).toHaveBeenCalledWith('favicon', 'm2');
    expect(onChange).not.toHaveBeenCalledWith('siteLogo', expect.anything());
    await waitFor(() => { expect(screen.queryByRole('dialog')).toBeNull(); });
  });

  it('clearFaviconSendsEmptyString', async () => {
    const onChange = show({ ...base, favicon: 'm1' }, 'site');
    await userEvent.click(screen.getByRole('button', { name: 'Remove favicon' }));
    expect(onChange).toHaveBeenCalledWith('favicon', '');
  });

  it('faviconFieldErrorRendersUnderTheControl', () => {
    renderInApp(<MemoryRouter><SiteLook values={base} onChange={vi.fn()} handle="alpha" theme="site"
      fieldProps={(k) => ({ id: `f_${k}`, ...(k === 'favicon' ? { 'aria-invalid': true as const } : {}) })}
      feedback={(k) => (k === 'favicon' ? <span>Not an image.</span> : null)} /></MemoryRouter>);
    expect(screen.getByText('Not an image.')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Choose favicon image' })).toHaveAttribute('aria-invalid', 'true');
    expect(screen.getByRole('button', { name: 'Choose image' })).not.toHaveAttribute('aria-invalid');
  });

  it('chooserOffersImagesOnly', async () => {
    let seen = '';
    server.use(http.get(`${API}/weblogs/alpha/media`, ({ request }) => {
      seen = request.url;
      return HttpResponse.json({ items: [], offset: 0, limit: 50, hasMore: false, total: 0 });
    }));
    show(base, 'site');
    await userEvent.click(screen.getByRole('button', { name: 'Choose favicon image' }));
    await waitFor(() => { expect(seen).not.toBe(''); });
    expect(new URL(seen, 'http://x').searchParams.get('type')).toBe('image');
  });

  it('faviconAppliesOnEveryThemeSoItIsNotUnderTheNotOnSiteNote', () => {
    show(base, 'journal');
    const note = document.getElementById('site-look-not-on-site');
    expect(note).toHaveTextContent(/look choices and the logo/);
    const row = document.getElementById('site_favicon_label')?.closest('[role="group"]') ?? null;
    expect(row).not.toBeNull();
    expect(note?.contains(row)).toBe(false);
    expect(row).toHaveTextContent(/on every theme/);
    expect(row?.closest('[inert]')).toBeNull();
    expect(screen.getByRole('button', { name: 'Choose favicon image' })).toBeEnabled();
  });

  it('showsTheNotOnSiteThemeNoteOnlyWhenTheThemeIsNotSite', () => {
    show(base, 'journal');
    expect(screen.getByText(/uses another theme/)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Go to the Theme screen' })).toHaveAttribute('href', '/weblogs/alpha/theme');
  });

  it('saysTheLookIsKeptEvenOnTheSiteTheme', () => {
    show(base, 'site');
    expect(screen.queryByText(/uses another theme/)).toBeNull();
    expect(screen.queryByRole('link', { name: 'Go to the Theme screen' })).toBeNull();
    expect(screen.getByText(/only when the blog uses the Site theme/)).toBeInTheDocument();
  });

  it('showsAServerRefusalOnItsOwnField', () => {
    renderInApp(<MemoryRouter><SiteLook values={base} onChange={vi.fn()} handle="alpha" theme="site"
      fieldProps={(k) => ({ id: `f_${k}`, ...(k === 'sitePalette' ? { 'aria-invalid': true as const } : {}) })}
      feedback={(k) => (k === 'sitePalette' ? <span>Not a palette.</span> : null)} /></MemoryRouter>);
    expect(screen.getByLabelText('Palette')).toHaveAttribute('aria-invalid', 'true');
    expect(screen.getByText('Not a palette.')).toBeInTheDocument();
  });
});
