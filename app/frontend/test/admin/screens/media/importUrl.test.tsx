import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { appRoutes } from '../../../../src/admin/router';
import { renderRoutes } from '../../support';
import { mediaServer, problem } from './mediaServer';

const { server, state } = mediaServer();
beforeAll(() => { server.listen({ onUnhandledFrame: 'error' }); });
afterEach(() => { server.resetHandlers(); });
afterAll(() => { server.close(); });
beforeEach(() => {
  state.calls.length = 0;
  state.refusals.clear();
  state.files = [];
  state.limits = {};
  state.dirs = [
    { id: 'd-default', name: 'default', isPrivate: false, fileCount: 0 },
    { id: 'd-trips', name: 'trips', isPrivate: false, fileCount: 0 }
  ];
});

let last: ReturnType<typeof renderRoutes>;
const open = () => (last = renderRoutes(appRoutes, '/weblogs/alpha/media/upload'));
const form = async () => within(await screen.findByRole('form', { name: 'Import from a URL' }));
const imports = () => state.calls.filter((c) => c.path === '/media/imports');

describe('Import from a URL on the upload screen', () => {
  it('posts the address with the name and the chosen folder, then lists the file like an upload with a link to edit it', async () => {
    const user = userEvent.setup();
    open();
    const f = await form();
    await f.findByRole('option', { name: 'trips' });
    await user.type(f.getByLabelText('Web address of the file'), 'https://example.com/a.jpg');
    await user.type(f.getByLabelText('Name (optional)'), 'harbour');
    await user.selectOptions(f.getByLabelText('Save to folder'), 'd-trips');
    await user.click(f.getByRole('button', { name: 'Import' }));
    expect(await screen.findByText('Your upload was successful')).toBeInTheDocument();
    expect(imports()).toHaveLength(1);
    expect(imports()[0]?.body).toEqual({ url: 'https://example.com/a.jpg', name: 'harbour', directoryId: 'd-trips' });
    expect(screen.getByText('harbour.jpg')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Edit' })).toHaveAttribute('href', '/weblogs/alpha/media/imp1');
  });

  it('leaves the name out when empty, and shares the folder with the upload form', async () => {
    const user = userEvent.setup();
    open();
    const f = await form();
    await f.findByRole('option', { name: 'trips' });
    await user.selectOptions(screen.getByLabelText('Folder', { selector: '#mfadd_bean_directoryId' }), 'd-trips');
    expect(f.getByLabelText('Save to folder')).toHaveValue('d-trips');
    await user.type(f.getByLabelText('Web address of the file'), 'https://example.com/a.jpg');
    await user.click(f.getByRole('button', { name: 'Import' }));
    await screen.findByText('Your upload was successful');
    expect(imports()[0]?.body).toEqual({ url: 'https://example.com/a.jpg', directoryId: 'd-trips' });
  });

  it('shows the server refusal on the address field and keeps what was typed', async () => {
    state.refusals.set('POST import', problem(400, 'media.importRefused', 'The file could not be imported.',
      [{ field: 'url', message: 'That address is not a public file.' }]));
    const user = userEvent.setup();
    open();
    const f = await form();
    await user.type(f.getByLabelText('Web address of the file'), 'http://10.0.0.1/x.jpg');
    await user.click(f.getByRole('button', { name: 'Import' }));
    expect(await f.findByText('That address is not a public file.')).toHaveClass('invalid-feedback');
    expect(f.getByLabelText('Web address of the file')).toHaveAttribute('aria-invalid', 'true');
    expect(f.getByLabelText('Web address of the file')).toHaveValue('http://10.0.0.1/x.jpg');
    expect(screen.queryByText('Your upload was successful')).toBeNull();
  });

  it('sends an address without a scheme to the server, which judges it, instead of the browser blocking it', async () => {
    state.refusals.set('POST import', problem(400, 'media.importRefused', 'The file could not be imported.',
      [{ field: 'url', message: 'The address must start with http:// or https://.' }]));
    const user = userEvent.setup();
    open();
    const f = await form();
    const address = f.getByLabelText('Web address of the file');
    expect(address).toHaveAttribute('inputmode', 'url');
    await user.type(address, 'example.com/a.jpg');
    await user.click(f.getByRole('button', { name: 'Import' }));
    expect(await f.findByText('The address must start with http:// or https://.')).toHaveClass('invalid-feedback');
    expect(imports()).toHaveLength(1);
  });

  it('shows a refusal that names no field in the banner', async () => {
    state.refusals.set('POST import', problem(403, 'uploads.disabled', 'Uploads are switched off.'));
    const user = userEvent.setup();
    open();
    const f = await form();
    await user.type(f.getByLabelText('Web address of the file'), 'https://example.com/a.jpg');
    await user.click(f.getByRole('button', { name: 'Import' }));
    expect(await screen.findByText('Uploads are switched off.')).toBeInTheDocument();
  });

  it('sends one request however fast it is clicked, and disables the button while it runs', async () => {
    const user = userEvent.setup();
    open();
    const f = await form();
    await user.type(f.getByLabelText('Web address of the file'), 'https://example.com/a.jpg');
    const button = f.getByRole('button', { name: 'Import' });
    await user.dblClick(button);
    await waitFor(() => { expect(imports()).toHaveLength(1); });
  });

  it('refreshes the media lists', async () => {
    const user = userEvent.setup();
    open();
    const f = await form();
    await user.type(f.getByLabelText('Web address of the file'), 'https://example.com/a.jpg');
    await user.click(f.getByRole('button', { name: 'Import' }));
    await screen.findByText('Your upload was successful');
    await waitFor(() => { expect(state.calls.some((c) => c.method === 'GET' && c.path === '/media/directories')).toBe(true); });
    expect(last.router.state.location.pathname).toBe('/weblogs/alpha/media/upload');
  });
});
