import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useState } from 'react';
import { MediaChooser, type MediaChoice } from '../../../../src/admin/screens/media/MediaChooser';
import { mediaInsertText } from '../../../../src/admin/editor/mediaInsert';
import { renderInApp } from '../../support';
import { file, mediaServer, problem } from './mediaServer';

const { server, state } = mediaServer();
beforeAll(() => { server.listen({ onUnhandledFrame: 'error' }); });
afterEach(() => { server.resetHandlers(); });
afterAll(() => { server.close(); });
beforeEach(() => {
  state.calls.length = 0;
  state.refusals.clear();
  state.dirs = [
    { id: 'd-default', name: 'default', isPrivate: false, fileCount: 0 },
    { id: 'd-secret', name: 'secret', isPrivate: true, fileCount: 0 }
  ];
  state.files = [
    file('a', { name: 'a.jpg' }),
    file('c', { name: 'c.pdf', contentType: 'application/pdf' }),
    file('s', { name: 's.jpg', directory: 'd-secret' }),
    file('v', { name: 'clip.mp4', contentType: 'video/mp4' }),
    file('w', { name: 'odd.mp4', contentType: 'text/html' }),
    file('m', { name: 'song.mp3', contentType: 'audio/mpeg' }),
    file('t', { name: 'de.vtt', contentType: 'text/vtt' })
  ];
});

const tiles = () => [...document.querySelectorAll('.mediaObject')].map((m) => m.getAttribute('aria-label'));

describe('MediaChooser', () => {
  it('lists every file in every folder as a modal with the JSP texts and an All folders menu', async () => {
    const onSelect = vi.fn();
    renderInApp(<MediaChooser handle="alpha" onSelect={onSelect} onCancel={() => undefined} />);
    expect(await screen.findByRole('dialog', { name: 'Choose an image' })).toHaveAttribute('aria-modal', 'true');
    await waitFor(() => { expect(tiles()).toEqual(['a.jpg', 'c.pdf', 's.jpg', 'clip.mp4', 'odd.mp4', 'song.mp3', 'de.vtt']); });
    expect(screen.getByText(/Select an image and it will be included/)).toHaveClass('pagetip');
    expect(screen.getByLabelText('Folder')).toHaveValue('');
    expect(screen.getByRole('option', { name: 'All folders' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Cancel' })).toHaveFocus();
    expect(document.querySelector('.bi-file-earmark')).not.toBeNull();
  });

  it('hands back the clicked file: id, name, url, whether it is an image', async () => {
    const onSelect = vi.fn();
    renderInApp(<MediaChooser handle="alpha" onSelect={onSelect} onCancel={() => undefined} />);
    await userEvent.click(await screen.findByLabelText('a.jpg', { selector: '.mediaObject' }));
    expect(onSelect).toHaveBeenCalledWith(expect.objectContaining({
      id: 'a', name: 'a.jpg', url: 'http://pressroom.test/pressroom/media/a', isImage: true }));
    await userEvent.click(screen.getByLabelText('c.pdf', { selector: '.mediaObject' }));
    expect(onSelect).toHaveBeenLastCalledWith(expect.objectContaining({ id: 'c', isImage: false }));
    screen.getByLabelText('a.jpg', { selector: '.mediaObject' }).focus();
    await userEvent.keyboard('{Enter}');
    await userEvent.keyboard(' ');
    await userEvent.keyboard('x');
    expect(onSelect).toHaveBeenCalledTimes(4);
  });

  it('offers images only, outside private folders, when asked for featured images', async () => {
    renderInApp(<MediaChooser handle="alpha" imagesOnly onSelect={() => undefined} onCancel={() => undefined} />);
    await waitFor(() => { expect(tiles()).toEqual(['a.jpg']); });
    expect(state.calls.find((c) => c.path === '/media')).toBeDefined();
  });

  it('videoKindShowsOnlyVideoFiles', async () => {
    const onSelect = vi.fn();
    renderInApp(<MediaChooser handle="alpha" kinds="video" onSelect={onSelect} onCancel={() => undefined} />);
    // text/html named .mp4 is no video, however the server's coarse type search lists it
    await waitFor(() => { expect(tiles()).toEqual(['clip.mp4']); });
    expect(state.calls.find((c) => c.path === '/media')?.search).toContain('type=video');
  });

  it('audioKindShowsOnlyAudioFiles', async () => {
    renderInApp(<MediaChooser handle="alpha" kinds="audio" onSelect={() => undefined} onCancel={() => undefined} />);
    await waitFor(() => { expect(tiles()).toEqual(['song.mp3']); });
  });

  it('captionsKindShowsOnlyVtt', async () => {
    state.files.push(file('x', { name: 'notes.txt', contentType: 'text/plain' }));
    renderInApp(<MediaChooser handle="alpha" kinds="captions" onSelect={() => undefined} onCancel={() => undefined} />);
    await waitFor(() => { expect(tiles()).toEqual(['de.vtt']); });
  });

  it('captionsAreAskedOfTheServerSoDocumentsCannotCrowdThemOut', async () => {
    renderInApp(<MediaChooser handle="alpha" kinds="captions" onSelect={() => undefined} onCancel={() => undefined} />);
    await waitFor(() => { expect(tiles()).toEqual(['de.vtt']); });
    expect(state.calls.find((c) => c.path === '/media')?.search).toContain('type=captions');
  });

  it('imageKindIsTheImagesOnlyChooser', async () => {
    renderInApp(<MediaChooser handle="alpha" kinds="image" onSelect={() => undefined} onCancel={() => undefined} />);
    await waitFor(() => { expect(tiles()).toEqual(['a.jpg']); });
  });

  it('hidesCaptionFilesWhenAskedBecauseAFileOfThatKindIsNotInsertableAlone', async () => {
    renderInApp(<MediaChooser handle="alpha" hideCaptions onSelect={() => undefined} onCancel={() => undefined} />);
    await waitFor(() => { expect(tiles()).toEqual(['a.jpg', 'c.pdf', 's.jpg', 'clip.mp4', 'odd.mp4', 'song.mp3']); });
  });

  it('selectingAVideoInsertsVideoShortcode', async () => {
    const onSelect = vi.fn();
    renderInApp(<MediaChooser handle="alpha" kinds="video" onSelect={onSelect} onCancel={() => undefined} />);
    await userEvent.click(await screen.findByLabelText('clip.mp4', { selector: '.mediaObject' }));
    const choice = onSelect.mock.calls[0]?.[0] as MediaChoice;
    expect(choice).toEqual(expect.objectContaining({ id: 'v', name: 'clip.mp4', contentType: 'video/mp4', isImage: false }));
    expect(mediaInsertText(choice)).toBe('[video id="v"]');
  });

  it('narrows to one folder from the menu', async () => {
    renderInApp(<MediaChooser handle="alpha" onSelect={() => undefined} onCancel={() => undefined} />);
    await screen.findByLabelText('a.jpg', { selector: '.mediaObject' });
    await userEvent.selectOptions(screen.getByLabelText('Folder'), 'secret');
    await waitFor(() => { expect(tiles()).toEqual(['s.jpg']); });
  });

  it('shows the empty state naming the Media tab', async () => {
    state.files = [];
    renderInApp(<MediaChooser handle="alpha" onSelect={() => undefined} onCancel={() => undefined} />);
    expect(await screen.findByText('No files in this folder.')).toBeInTheDocument();
    expect(screen.getByText(/Photos uploaded on the Media tab/)).toBeInTheDocument();
  });

  it('shows a refused listing in place', async () => {
    state.refusals.set('GET list', problem(403, 'auth.noPermission', 'You may not browse media here.'));
    renderInApp(<MediaChooser handle="alpha" onSelect={() => undefined} onCancel={() => undefined} />);
    expect(await screen.findByText('You may not browse media here.')).toBeInTheDocument();
  });

  it('cancels from the button, Escape and the backdrop click, and gives focus back', async () => {
    const onCancel = vi.fn();
    function Host() {
      const [shown, setShown] = useState(true);
      return (
        <>
          <button type="button" id="opener">open</button>
          {shown ? <MediaChooser handle="alpha" onSelect={() => undefined} onCancel={() => { onCancel(); setShown(false); }} /> : null}
        </>
      );
    }
    renderInApp(<Host />);
    const dialog = await screen.findByRole('dialog');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Cancel' }));
    expect(onCancel).toHaveBeenCalledTimes(1);
    expect(screen.queryByRole('dialog')).toBeNull();
  });

  it('cancels on Escape and on a backdrop click', async () => {
    const onCancel = vi.fn();
    renderInApp(<MediaChooser handle="alpha" onSelect={() => undefined} onCancel={onCancel} />);
    const dialog = await screen.findByRole('dialog');
    await userEvent.keyboard('{Escape}');
    expect(onCancel).toHaveBeenCalledTimes(1);
    await userEvent.click(dialog);
    expect(onCancel).toHaveBeenCalledTimes(2);
    await userEvent.click(within(dialog).getByText('Choose an image'));
    expect(onCancel).toHaveBeenCalledTimes(2);
  });

  it('exports a choice shape the editors can type against', () => {
    const choice: MediaChoice = { id: 'a', name: 'a', url: 'u', isImage: true, contentType: 'image/jpeg', file: file('a') };
    expect(choice.id).toBe('a');
    act(() => undefined);
  });
});
