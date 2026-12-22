import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { editorBoot } from '../support';
import { API, fakeServer, handlers, problem, recording, renderPeople, seen, server } from './harness';

const { http, HttpResponse } = handlers;

fakeServer();

/** Profile for an account the server answers this about. */
function offering(offered: string | null, label: string | null = null, connected = false) {
  server.use(
    http.get(`${API}/me/profile`, () => HttpResponse.json({ userName: 'jake', kind: 'PERSON', sso: false })),
    http.get(`${API}/meta/weblog-options`, () => HttpResponse.json({ themes: [], locales: [], timeZones: [] })),
    http.get(`${API}/me/sign-ins`, () => HttpResponse.json({ offered, label, connected }))
  );
}

const START = `${editorBoot.contextPath}/pressroom-ui/sso/start?connect=1`;

describe('Connected sign-in', () => {
  it('offers an administrator the staff sign-in, with the merge notice before the link', async () => {
    offering('staff');
    renderPeople('/profile', editorBoot);
    const link = await screen.findByRole('link', { name: 'Connect staff sign-in' });
    expect(link).toHaveAttribute('href', START);
    const notice = screen.getByText(/connecting makes it part of this one/);
    expect(notice.compareDocumentPosition(link) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    expect(link).toHaveAccessibleDescription(/the reader account is removed. This cannot be undone/);
    expect(screen.queryByRole('button', { name: 'Disconnect' })).toBeNull();
  });

  it('offers an author the public sign-in under the name of its provider', async () => {
    offering('public', 'Google');
    renderPeople('/profile', editorBoot);
    expect(await screen.findByRole('link', { name: 'Connect Google sign-in' })).toHaveAttribute('href', START);
    expect(screen.getByText(/connecting makes it part of this one/)).toBeInTheDocument();
  });

  it('shows nothing when the server offers nothing, as for an account a reader sign-in made', async () => {
    offering(null);
    renderPeople('/profile', editorBoot);
    await screen.findByLabelText('Username');
    await waitFor(() => { expect(screen.queryByRole('heading', { name: 'Connected sign-in' })).toBeNull(); });
    expect(screen.queryByRole('link', { name: /Connect/ })).toBeNull();
  });

  it('disconnects a connected sign-in once confirmed, and offers it again', async () => {
    const user = userEvent.setup({ delay: null });
    offering('public', 'Google', true);
    server.use(http.delete(`${API}/me/sign-ins/:kind`, recording(() => {
      offering('public', 'Google');
      return new HttpResponse(null, { status: 204 });
    })));
    renderPeople('/profile', editorBoot);
    expect(await screen.findByText('Your Google sign-in is connected. Your password still works.')).toBeInTheDocument();
    expect(screen.queryByText(/connecting makes it part/)).toBeNull();
    await user.click(screen.getByRole('button', { name: 'Disconnect' }));
    const dialog = await screen.findByRole('dialog', { name: 'Disconnect your Google sign-in?' });
    await user.click(screen.getByRole('button', { name: 'Cancel' }));
    expect(dialog).not.toBeInTheDocument();
    expect(seen).toEqual([]);

    await user.click(screen.getByRole('button', { name: 'Disconnect' }));
    const buttons = await screen.findAllByRole('button', { name: 'Disconnect' });
    await user.click(buttons[buttons.length - 1] as HTMLElement);
    expect(await screen.findByRole('link', { name: 'Connect Google sign-in' })).toBeInTheDocument();
    expect(seen).toEqual([{ method: 'DELETE', path: '/me/sign-ins/public', body: undefined }]);
    expect(screen.queryByRole('dialog')).toBeNull();
  });

  it('says why a disconnect was refused, and keeps the sign-in', async () => {
    const user = userEvent.setup({ delay: null });
    offering('staff', null, true);
    server.use(http.delete(`${API}/me/sign-ins/:kind`, () => problem(403, 'signIn.passwordRequired', 'Use your password.')));
    renderPeople('/profile', editorBoot);
    await user.click(await screen.findByRole('button', { name: 'Disconnect' }));
    await screen.findByRole('dialog', { name: 'Disconnect your staff sign-in?' });
    const buttons = screen.getAllByRole('button', { name: 'Disconnect' });
    await user.click(buttons[buttons.length - 1] as HTMLElement);
    expect(await screen.findByRole('alert')).toHaveTextContent('Use your password.');
    expect(screen.getByText('Your staff sign-in is connected. Your password still works.')).toBeInTheDocument();
  });

  it('says so when it cannot be read, and leaves the rest of Profile usable', async () => {
    offering(null);
    server.use(http.get(`${API}/me/sign-ins`, () => problem(403, 'auth.forbidden', 'Not now.')));
    renderPeople('/profile', editorBoot);
    expect(await screen.findByText('Not now.')).toBeInTheDocument();
    expect(screen.getByLabelText('Username')).toHaveValue('jake');
  });

  it.each([
    ['connected', 'status', 'The sign-in is connected.'],
    ['merged', 'status', 'The sign-in is connected, and your reader account is now part of this one.'],
    ['taken', 'alert', /belongs to another account.*writes for a blog.*Nothing was changed/],
    ['failed', 'alert', /was not connected. Nothing was changed/]
  ])('says how it ended (%s) and takes that out of the address', async (result, role, text) => {
    offering('staff');
    const { router } = renderPeople(`/profile?signin=${result}&a=1`, editorBoot);
    expect(await screen.findByRole(role)).toHaveTextContent(text);
    await waitFor(() => { expect(router.state.location.search).toBe('?a=1'); });
    expect(router.state.historyAction).toBe('REPLACE');
    expect(screen.getByRole(role)).toHaveTextContent(text);
  });

  it('says nothing for a value it does not know', async () => {
    offering('staff');
    const { router } = renderPeople('/profile?signin=%3Cb%3Eowned', editorBoot);
    await screen.findByRole('link', { name: 'Connect staff sign-in' });
    await waitFor(() => { expect(router.state.location.search).toBe(''); });
    expect(screen.queryByRole('status')).toBeNull();
    expect(screen.queryByRole('alert')).toBeNull();
    expect(screen.queryByText(/owned/)).toBeNull();
  });
});
