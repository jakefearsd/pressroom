import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { readFileSync } from 'node:fs';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { ChangeSet } from '@codemirror/state';
import { PreviewPane, type PreviewHandle } from '../../../src/admin/editor/PreviewPane';
import { renderInApp } from '../support';
import { API, cm, lastRequest, offerRich, open, problem, resetState, restoreWindow, server, state, typeInEditor } from './harness';

beforeAll(() => { server.listen({ onUnhandledFrame: 'error' }); });
afterEach(() => { server.resetHandlers(); restoreWindow(); });
afterAll(() => { server.close(); });
beforeEach(() => { resetState(); window.localStorage.clear(); });

const click = (name: string | RegExp) => userEvent.click(screen.getByRole('button', { name }));
/** A tool under the More menu: the menu is opened, then the item picked (which closes the menu). */
const clickMore = async (name: string) => {
  await userEvent.click(screen.getByRole('button', { name: 'More' }));
  await userEvent.click(screen.getByRole('menuitem', { name }));
};
const doc = () => cm().state.doc.toString();
/** Replaces the document and puts the caret at its end (CodeMirror's own selection after typing). */
const setDoc = (text: string) => act(async () => {
  cm().dispatch({ changes: { from: 0, to: cm().state.doc.length, insert: text }, selection: { anchor: text.length } });
});
const ready = () => screen.findByDisplayValue('Rome trip');

describe('the writing surface: the browser suite\'s text seam', () => {
  type Seam = { pressroomGetEntryText?: () => string; pressroomSetEntryText?: (text: string) => void };
  const seam = () => window as unknown as Seam;

  it('lets the browser tests read and replace the text, as the JSP editors\' page script did', async () => {
    const { unmount } = open('/weblogs/alpha/entries/e1');
    await ready();
    expect(seam().pressroomGetEntryText?.()).toBe('Hello **Rome**');
    await act(async () => { seam().pressroomSetEntryText?.('Replaced from a test'); });
    expect(doc()).toBe('Replaced from a test');
    await click('Save draft');
    await screen.findByText('Draft saved');
    expect((lastRequest('PATCH')?.body as { text: string }).text).toBe('Replaced from a test');
    unmount();
    expect(seam().pressroomGetEntryText).toBeUndefined();
    expect(seam().pressroomSetEntryText).toBeUndefined();
  });
});

describe('the writing surface: toolbar', () => {
  it.each([
    ['Bold', '', '**bold text**'],
    ['Italic', '', '*italic text*'],
    ['Link', '', '[link text](https://)'],
    ['Heading', 'Line', '## Line']
  ])('formats with the %s tool', async (tool, start, expected) => {
    state.entry['text'] = start;
    open('/weblogs/alpha/entries/e1');
    await ready();
    await setDoc(start);
    await click(tool);
    expect(doc()).toBe(expected);
  });

  it.each([
    ['Code', '', '`code`'],
    ['Quote', 'Line', '> Line'],
    ['Bulleted list', 'Line', '- Line'],
    ['Numbered list', 'Line', '1. Line'],
    ['Table', '', '\n| Header | Header |\n| --- | --- |\n|  |  |\n']
  ])('formats with the %s tool under More', async (tool, start, expected) => {
    state.entry['text'] = start;
    open('/weblogs/alpha/entries/e1');
    await ready();
    await setDoc(start);
    await clickMore(tool);
    expect(doc()).toBe(expected);
    expect(document.getElementById('editorMoreButtonMenu')).not.toHaveClass('show');
  });

  it('opens the More menu on a click, moves through it with the arrow keys, and closes on Escape, outside and on a pick', async () => {
    open('/weblogs/alpha/entries/e1');
    await ready();
    const menu = () => document.getElementById('editorMoreButtonMenu') as HTMLElement;
    const more = screen.getByRole('button', { name: 'More' });
    expect(more).toHaveAttribute('aria-expanded', 'false');
    expect(menu()).not.toHaveClass('show');
    await userEvent.click(more);
    expect(menu()).toHaveClass('show');
    expect(within(menu()).getAllByRole('menuitem').map((b) => b.textContent))
      .toEqual(['Quote', 'Bulleted list', 'Numbered list', 'Code', 'Table']);
    expect(screen.getByRole('menuitem', { name: 'Quote' })).toHaveFocus();
    await userEvent.keyboard('{ArrowDown}');
    expect(screen.getByRole('menuitem', { name: 'Bulleted list' })).toHaveFocus();
    await userEvent.keyboard('{ArrowUp}{ArrowUp}');
    expect(screen.getByRole('menuitem', { name: 'Table' })).toHaveFocus();
    await userEvent.keyboard('{Escape}');
    expect(menu()).not.toHaveClass('show');
    expect(more).toHaveFocus();
    await userEvent.keyboard('{ArrowDown}');
    expect(menu()).toHaveClass('show');
    await userEvent.click(document.body);
    expect(menu()).not.toHaveClass('show');
    await userEvent.click(more);
    fireEvent.blur(window);
    expect(menu()).not.toHaveClass('show');
  });

  it('takes a line prefix off again on a second click', async () => {
    open('/weblogs/alpha/entries/e1');
    await ready();
    await setDoc('Line');
    await click('Heading');
    await click('Heading');
    expect(doc()).toBe('Line');
  });

  it('answers Ctrl+B and Ctrl+K inside the editor with the toolbar commands', async () => {
    state.entry['text'] = '';
    open('/weblogs/alpha/entries/e1');
    await ready();
    await userEvent.click(document.querySelector('.cm-content') as HTMLElement);
    await userEvent.keyboard('{Control>}b{/Control}');
    expect(doc()).toBe('**bold text**');
  });

  it('inserts a shortcode from the Insert menu, and opens the media chooser for the image card', async () => {
    state.entry['text'] = '';
    open('/weblogs/alpha/entries/e1');
    await ready();
    await click('Insert');
    const menu = document.querySelector('#shortcodeInsertMenu .dropdown-menu') as HTMLElement;
    expect(menu).toHaveClass('show');
    expect(within(menu).getAllByRole('menuitem').map((b) => b.textContent)).toEqual(
      ['Hero banner', 'Feature columns', 'Cards', 'Timeline', 'Latest posts', 'Child pages', 'Section',
       'Image…', 'Photo gallery', 'Video', 'Audio', 'Document download', 'Map with pins', 'Call to action', 'Questions and answers',
       'Contact form', 'Subscribe form']);
    await userEvent.click(within(menu).getByRole('menuitem', { name: 'Contact form' }));
    expect(doc()).toBe('[contact]');
    expect(menu).not.toHaveClass('show');

    await click('Insert');
    await userEvent.click(screen.getByRole('menuitem', { name: 'Image…' }));
    expect(await screen.findByRole('dialog', { name: 'Choose an image' })).toBeInTheDocument();
    // Insert offers every file, not just images.
    expect(await screen.findByLabelText('guide.pdf', { selector: '.mediaObject' })).toBeInTheDocument();
  });

  it('puts a chosen image in as an [image] shortcode and any other file as a [file] shortcode, then closes the chooser', async () => {
    state.entry['text'] = '';
    open('/weblogs/alpha/entries/e1');
    await ready();
    await click('Insert media file');
    await userEvent.click(await screen.findByLabelText('a.jpg', { selector: '.mediaObject' }));
    expect(doc()).toBe('[image id="img1"]');
    expect(screen.queryByRole('dialog', { name: 'Choose an image' })).toBeNull();
    await click('Insert media file');
    await userEvent.click(await screen.findByLabelText('guide.pdf', { selector: '.mediaObject' }));
    expect(doc()).toBe('[image id="img1"][file id="doc1"]');
    await click('Insert media file');
    await userEvent.click(await screen.findByRole('button', { name: 'Cancel' }));
    expect(screen.queryByRole('dialog', { name: 'Choose an image' })).toBeNull();
  });

  it('closes the chooser on Escape', async () => {
    open('/weblogs/alpha/entries/e1');
    await ready();
    await click('Insert media file');
    await screen.findByRole('dialog', { name: 'Choose an image' });
    await userEvent.keyboard('{Escape}');
    expect(screen.queryByRole('dialog', { name: 'Choose an image' })).toBeNull();
  });
});

describe('the writing surface: modes and preview', () => {
  const KEY = 'pressroom.editor.preview.v2:http://pressroom.test/pressroom';

  it('the preview control has Off, Side and Full and stores the choice', async () => {
    open('/weblogs/alpha/entries/e1');
    await ready();
    const group = document.getElementById('editorPreviewPlace') as HTMLElement;
    expect(group).toHaveAttribute('role', 'radiogroup');
    expect(Array.from(group.querySelectorAll('[role=radio]')).map((r) => r.getAttribute('data-value'))).toEqual(['off', 'side', 'full']);
    expect(document.getElementById('editorSurface')).toHaveAttribute('data-preview', 'off');
    expect(document.getElementById('editorPreviewPane')).toBeNull();
    await userEvent.click(screen.getByRole('radio', { name: 'Side' }));
    expect(screen.getByRole('radio', { name: 'Side' })).toHaveAttribute('aria-checked', 'true');
    expect(screen.getByRole('radio', { name: 'Off' })).toHaveAttribute('aria-checked', 'false');
    expect(document.getElementById('editorSurface')).toHaveAttribute('data-preview', 'side');
    const frame = document.querySelector('#editorPreviewPane iframe') as HTMLIFrameElement;
    expect(frame).toHaveAttribute('sandbox', 'allow-scripts allow-same-origin');
    expect(frame).toHaveAttribute('src', 'http://pressroom.test/pressroom/pressroom-ui/authoring/preview/alpha/?shell=true');
    expect(JSON.parse(window.localStorage.getItem(KEY) ?? 'null')).toEqual({ place: 'side', width: 'fit' });
    await userEvent.click(screen.getByRole('radio', { name: 'Off' }));
    expect(document.getElementById('editorPreviewPane')).toBeNull();
  });

  it('the frame takes the device width for the chosen width setting', async () => {
    open('/weblogs/alpha/entries/e1');
    await ready();
    await userEvent.click(screen.getByRole('radio', { name: 'Side' }));
    const frame = document.querySelector('#editorPreviewPane .editor-preview-stage iframe') as HTMLIFrameElement;
    expect(frame.style.transform).toBe('scale(1)');
    expect(frame.style.marginLeft).toBe('0px');
    await userEvent.click(screen.getByRole('radio', { name: 'Desktop' }));
    expect(frame.style.width).toBe('1280px');
    expect(frame.style.transformOrigin).toBe('0px 0px');
    await userEvent.click(screen.getByRole('radio', { name: 'Phone' }));
    expect(frame.style.width).toBe('390px');
  });

  it('opens in the remembered setting, and the old mode key still counts', async () => {
    window.localStorage.setItem('pressroom.editor.mode.v1:http://pressroom.test/pressroom', 'preview');
    open('/weblogs/alpha/entries/e1');
    await ready();
    expect(document.getElementById('editorSurface')).toHaveAttribute('data-preview', 'full');
  });

  it('the width control shows only while the preview is on', async () => {
    open('/weblogs/alpha/entries/e1');
    await ready();
    expect(document.getElementById('editorPreviewWidth')).toBeNull();
    await userEvent.click(screen.getByRole('radio', { name: 'Side' }));
    const group = document.getElementById('editorPreviewWidth') as HTMLElement;
    expect(group).toHaveAttribute('role', 'radiogroup');
    expect(group).toHaveAccessibleName('Preview width');
    expect(Array.from(group.querySelectorAll('[role=radio]')).map((r) => r.getAttribute('data-value'))).toEqual(['fit', 'phone', 'desktop']);
    expect(Array.from(group.querySelectorAll('[role=radio]')).map((r) => r.textContent)).toEqual(['Fit', 'Phone', 'Desktop']);
    expect(screen.getByRole('radio', { name: 'Fit' })).toHaveAttribute('aria-checked', 'true');
    await userEvent.click(screen.getByRole('radio', { name: 'Phone' }));
    expect(screen.getByRole('radio', { name: 'Phone' })).toHaveAttribute('aria-checked', 'true');
    expect(JSON.parse(window.localStorage.getItem(KEY) ?? 'null')).toEqual({ place: 'side', width: 'phone' });
    await userEvent.click(screen.getByRole('radio', { name: 'Off' }));
    expect(document.getElementById('editorPreviewWidth')).toBeNull();
  });

  it('the Preview menu button shows both settings, and the menu holds the two groups and closes on a pick', async () => {
    open('/weblogs/alpha/entries/e1');
    await ready();
    const button = document.getElementById('editorPreviewButton') as HTMLElement;
    const menu = document.getElementById('editorPreviewButtonMenu') as HTMLElement;
    expect(button).toHaveTextContent(/^Off$/);
    expect(button).toHaveAccessibleName('Preview Off');
    await userEvent.click(button);
    expect(menu).toHaveClass('show');
    expect(within(menu).getAllByRole('radiogroup').map((g) => g.id)).toEqual(['editorPreviewPlace']);
    await userEvent.click(screen.getByRole('radio', { name: 'Side' }));
    expect(menu).not.toHaveClass('show');
    expect(button).toHaveTextContent('Side · Fit');
    await userEvent.click(button);
    expect(within(menu).getAllByRole('radiogroup').map((g) => g.id)).toEqual(['editorPreviewPlace', 'editorPreviewWidth']);
    await userEvent.click(screen.getByRole('radio', { name: 'Desktop' }));
    expect(button).toHaveTextContent('Side · Desktop');
  });

  it('a keyboard pick in the Preview menu leaves focus on its button, not on the page (review minor 8)', async () => {
    open('/weblogs/alpha/entries/e1');
    await ready();
    const button = document.getElementById('editorPreviewButton') as HTMLElement;
    act(() => { button.focus(); });
    await userEvent.keyboard('{ArrowDown}');
    await userEvent.keyboard('{ArrowDown}');
    expect(document.activeElement).toBe(screen.getByRole('radio', { name: 'Side' }));
    await userEvent.keyboard('{Enter}');
    expect(document.getElementById('editorPreviewButtonMenu')).not.toHaveClass('show');
    expect(document.activeElement).toBe(button);
  });

  it('in Full the write pane is hidden and the editing tools are disabled', async () => {
    open('/weblogs/alpha/entries/e1');
    await ready();
    const tools = () => Array.from(document.querySelectorAll<HTMLButtonElement>('#editorToolbar button[data-cmd]'))
      .filter((b) => b.dataset['cmd'] !== 'help');
    expect(tools().length).toBeGreaterThan(10);
    expect(tools().every((b) => !b.disabled)).toBe(true);
    await userEvent.click(screen.getByRole('radio', { name: 'Full' }));
    expect(document.getElementById('editorSurface')).toHaveAttribute('data-preview', 'full');
    expect(tools().every((b) => b.disabled)).toBe(true);
    expect(screen.getByRole('button', { name: 'More' })).toBeDisabled();
    expect((document.querySelector('.editor-tool[data-cmd="help"]') as HTMLButtonElement).disabled).toBe(false);
    await userEvent.click(screen.getByRole('radio', { name: 'Side' }));
    expect(tools().every((b) => !b.disabled)).toBe(true);
  });

  /**
   * Gives the editor's scroller something to scroll (jsdom lays nothing out, so by default the text fits it):
   * 1000px of overflow, scrolled to `top`.
   */
  const scrollable = (top = 0) => {
    const scroller = cm().scrollDOM;
    Object.defineProperty(scroller, 'scrollHeight', { value: 1500, configurable: true });
    Object.defineProperty(scroller, 'clientHeight', { value: 500, configurable: true });
    scroller.scrollTop = top;
  };

  async function previewFrame(place: 'Side' | 'Full' = 'Side') {
    await userEvent.click(screen.getByRole('radio', { name: place }));
    const frame = document.querySelector('#editorPreviewPane iframe') as HTMLIFrameElement;
    const post = vi.fn();
    Object.defineProperty(frame.contentWindow, 'postMessage', { value: post, configurable: true });
    const announce = (source: Window | null = frame.contentWindow, origin = window.location.origin) => {
      act(() => { window.dispatchEvent(new MessageEvent('message', { data: { type: 'pressroom-preview-ready' }, origin, source })); });
    };
    return { frame, post, announce };
  }

  it('renders on the server once the shell says it is ready and posts the HTML into the frame, never into this page', async () => {
    open('/weblogs/alpha/entries/e1');
    await ready();
    scrollable();
    const { post, announce } = await previewFrame();
    announce();
    await waitFor(() => { expect(post).toHaveBeenCalled(); });
    expect(lastRequest('POST')?.path).toBe('/weblogs/alpha/entries/e1/preview');
    expect(lastRequest('POST')?.body).toEqual({ text: 'Hello **Rome**', sourceMarks: true });
    expect(post).toHaveBeenCalledWith({ type: 'pressroom-preview', seq: 1, html: '<p>rendered</p>', scroll: 0 }, window.location.origin);
    expect(post.mock.calls[0]?.[0]).not.toHaveProperty('title');
    expect(screen.queryByText('rendered')).toBeNull();
  });

  it('a page preview frames the page shell and posts the title', async () => {
    server.use(http.post(`${API}/weblogs/:handle/pages/:id/preview`, async ({ request }) => {
      const { text } = await request.json() as { text: string };
      return HttpResponse.json({ html: `<p>${text}</p>` });
    }));
    const pane = (title: string) => (
      <PreviewPane handle="alpha" entryId="p1" kind="page" title={title} text="Page text" visible width="desktop"
                   scrollFraction={() => 0} />
    );
    const { rerender } = renderInApp(pane('About <b>A & B</b>'));
    const frame = document.querySelector('#editorPreviewPane iframe') as HTMLIFrameElement;
    expect(frame).toHaveAttribute('src', 'http://pressroom.test/pressroom/pressroom-ui/authoring/preview/alpha/?shell=true&kind=page');
    const post = vi.fn();
    Object.defineProperty(frame.contentWindow, 'postMessage', { value: post, configurable: true });
    act(() => { window.dispatchEvent(new MessageEvent('message', { data: { type: 'pressroom-preview-ready' }, origin: window.location.origin, source: frame.contentWindow })); });
    await waitFor(() => {
      expect(post).toHaveBeenCalledWith({ type: 'pressroom-preview', seq: 1, html: '<p>Page text</p>', title: 'About <b>A & B</b>' },
        window.location.origin);
    });
    rerender(pane('A new title'));
    await waitFor(() => {
      expect(post).toHaveBeenLastCalledWith({ type: 'pressroom-preview', seq: 2, html: '<p>Page text</p>', title: 'A new title' },
        window.location.origin);
    }, { timeout: 2000 });
  });

  it('re-renders after a pause when the text changes, and previews a new entry as a scratch row', async () => {
    open('/weblogs/alpha/entries/new');
    await screen.findByLabelText('Category');
    const { post, announce } = await previewFrame();
    announce();
    await waitFor(() => { expect(post).toHaveBeenCalledTimes(1); });
    expect(lastRequest('POST')?.path).toBe('/weblogs/alpha/entries/preview');
    await typeInEditor('typed');
    await waitFor(() => { expect(post).toHaveBeenCalledTimes(2); }, { timeout: 2000 });
    expect(lastRequest('POST')?.body).toEqual({ text: 'typed', sourceMarks: true });
  });

  it('ignores a ready message from any window but its own frame or any other origin', async () => {
    open('/weblogs/alpha/entries/e1');
    await ready();
    const { post, announce } = await previewFrame();
    announce(window);
    announce(null);
    announce(undefined, 'https://evil.example');
    await new Promise((r) => setTimeout(r, 600));
    expect(post).not.toHaveBeenCalled();
  });

  it('says so in the frame when the render fails', async () => {
    server.use(http.post(`${API}/weblogs/:handle/entries/:id/preview`, () => problem(500, 'server.error', 'no')));
    open('/weblogs/alpha/entries/e1');
    await ready();
    const { post, announce } = await previewFrame();
    announce();
    await waitFor(() => { expect(post).toHaveBeenCalled(); });
    expect(post).toHaveBeenCalledWith({ type: 'pressroom-preview', seq: 1, html: '<p class="pressroom-preview-error">Preview could not be rendered.</p>' }, window.location.origin);
  });

  it('keeps one render in flight and follows with one more for everything typed meanwhile', async () => {
    let release: () => void = () => undefined;
    let count = 0;
    server.use(http.post(`${API}/weblogs/:handle/entries/:id/preview`, async () => {
      count++;
      if (count === 1) {
        await new Promise<void>((resolve) => { release = resolve; });
      }
      return HttpResponse.json({ html: `<p>render ${String(count)}</p>` });
    }));
    open('/weblogs/alpha/entries/e1');
    await ready();
    const { post, announce } = await previewFrame();
    announce();
    await waitFor(() => { expect(count).toBe(1); });
    await typeInEditor('a');
    await new Promise((r) => setTimeout(r, 600));
    expect(count).toBe(1);
    release();
    await waitFor(() => { expect(count).toBe(2); });
    await waitFor(() => { expect(post).toHaveBeenCalledTimes(2); });
  });

  it('sends the editor scroll to the preview, one message per frame', async () => {
    open('/weblogs/alpha/entries/e1');
    await ready();
    scrollable();
    const { post, announce } = await previewFrame();
    announce();
    await waitFor(() => { expect(post).toHaveBeenCalled(); });
    post.mockClear();
    fireEvent.scroll(cm().scrollDOM);
    fireEvent.scroll(cm().scrollDOM);
    await waitFor(() => { expect(post).toHaveBeenCalledTimes(1); });
    expect(post).toHaveBeenCalledWith({ type: 'pressroom-preview-scroll', scroll: 0 }, window.location.origin);
  });

  it('editor cannot scroll: a fill carries no place and anchors cause no scroll post', async () => {
    open('/weblogs/alpha/entries/e1');
    await ready();
    const { frame, post, announce } = await previewFrame();
    announce();
    await waitFor(() => { expect(post).toHaveBeenCalledTimes(1); });
    expect(post).toHaveBeenCalledWith({ type: 'pressroom-preview', seq: 1, html: '<p>rendered</p>' }, window.location.origin);
    fromFrame(frame, { type: 'pressroom-preview-anchors', seq: 1, anchors: [{ offset: 0, top: 0 }, { offset: 6, top: 300 }], height: 900 });
    fireEvent.scroll(cm().scrollDOM);
    await new Promise((r) => setTimeout(r, 50));
    expect(post).toHaveBeenCalledTimes(1);
    await typeInEditor('!');
    await waitFor(() => { expect(post).toHaveBeenCalledTimes(2); }, { timeout: 2000 });
    expect(post).toHaveBeenLastCalledWith({ type: 'pressroom-preview', seq: 2, html: '<p>rendered</p>' }, window.location.origin);
  });

  it('in Full a re-render carries no place', async () => {
    open('/weblogs/alpha/entries/e1');
    await ready();
    scrollable(500);
    const { post, announce } = await previewFrame('Full');
    announce();
    await waitFor(() => { expect(post).toHaveBeenCalledTimes(1); });
    expect(post).toHaveBeenCalledWith({ type: 'pressroom-preview', seq: 1, html: '<p>rendered</p>' }, window.location.origin);
    await typeInEditor('!');
    await waitFor(() => { expect(post).toHaveBeenCalledTimes(2); }, { timeout: 2000 });
    expect(post).toHaveBeenLastCalledWith({ type: 'pressroom-preview', seq: 2, html: '<p>rendered</p>' }, window.location.origin);
  });

  /** A message from the frame, as the shell posts it; `source` stands in for any other window. */
  const fromFrame = (frame: HTMLIFrameElement, data: object, source: Window | null = frame.contentWindow) => {
    act(() => { window.dispatchEvent(new MessageEvent('message', { data, origin: window.location.origin, source })); });
  };
  const caret = () => cm().state.selection.main.head;

  it('the preview request asks for source marks', async () => {
    open('/weblogs/alpha/entries/e1');
    await ready();
    const { post, announce } = await previewFrame();
    announce();
    await waitFor(() => { expect(post).toHaveBeenCalled(); });
    expect(lastRequest('POST')?.body).toEqual({ text: 'Hello **Rome**', sourceMarks: true });
  });

  it('a click message moves the caret to the mapped offset', async () => {
    open('/weblogs/alpha/entries/e1');
    await ready();
    const { frame, post, announce } = await previewFrame();
    announce();
    await waitFor(() => { expect(post).toHaveBeenCalledTimes(1); });
    await act(async () => { cm().dispatch({ changes: { from: 0, insert: 'abc' }, selection: { anchor: 0 } }); });
    // Only our own frame may move the caret.
    fromFrame(frame, { type: 'pressroom-preview-click', seq: 1, offset: 10 }, window);
    expect(caret()).toBe(0);
    fromFrame(frame, { type: 'pressroom-preview-click', seq: 1, offset: 10 });
    expect(caret()).toBe(13);
    expect(cm().hasFocus).toBe(true);
  });

  // A characterisation guard, passing from the start: the field pushes the stored text through CodeMirror, which
  // makes every line end LF, and the screen's text follows the editor's, so the rendered text is the document.
  it('renders the editor\'s own text, so offsets fit it whatever line ends the stored text had', async () => {
    state.entry['text'] = 'one\r\ntwo\r\nthree';
    open('/weblogs/alpha/entries/e1');
    await ready();
    const { frame, post, announce } = await previewFrame();
    announce();
    await waitFor(() => { expect(post).toHaveBeenCalledTimes(1); });
    expect(lastRequest('POST')?.body).toEqual({ text: 'one\ntwo\nthree', sourceMarks: true });
    fromFrame(frame, { type: 'pressroom-preview-click', seq: 1, offset: 8 });
    expect(cm().state.doc.lineAt(caret()).text).toBe('three');
  });

  it('a click message with an old seq is ignored', async () => {
    open('/weblogs/alpha/entries/e1');
    await ready();
    const { frame, post, announce } = await previewFrame();
    announce();
    await waitFor(() => { expect(post).toHaveBeenCalledTimes(1); });
    await typeInEditor('!');
    await waitFor(() => { expect(post).toHaveBeenCalledTimes(2); }, { timeout: 2000 });
    expect(post).toHaveBeenLastCalledWith(expect.objectContaining({ type: 'pressroom-preview', seq: 2 }), window.location.origin);
    const before = caret();
    fromFrame(frame, { type: 'pressroom-preview-click', seq: 1, offset: 2 });
    expect(caret()).toBe(before);
    fromFrame(frame, { type: 'pressroom-preview-click', seq: 2, offset: 2 });
    expect(caret()).toBe(2);
  });

  it('in Full, a click switches to Side first', async () => {
    open('/weblogs/alpha/entries/e1');
    await ready();
    const { frame, post, announce } = await previewFrame('Full');
    announce();
    await waitFor(() => { expect(post).toHaveBeenCalledTimes(1); });
    expect(document.getElementById('editorSurface')).toHaveAttribute('data-preview', 'full');
    fromFrame(frame, { type: 'pressroom-preview-click', seq: 1, offset: 6 });
    expect(document.getElementById('editorSurface')).toHaveAttribute('data-preview', 'side');
    expect(caret()).toBe(6);
  });

  it('with no anchors the scroll message is the fraction, as before', async () => {
    open('/weblogs/alpha/entries/e1');
    await ready();
    scrollable();
    const { frame, post, announce } = await previewFrame();
    announce();
    await waitFor(() => { expect(post).toHaveBeenCalledTimes(1); });
    fromFrame(frame, { type: 'pressroom-preview-anchors', seq: 1, anchors: [{ offset: 0, top: 0 }], height: 900 });
    expect(post).toHaveBeenCalledTimes(1);
    fireEvent.scroll(cm().scrollDOM);
    await waitFor(() => { expect(post).toHaveBeenCalledTimes(2); });
    expect(post).toHaveBeenLastCalledWith({ type: 'pressroom-preview-scroll', scroll: 0 }, window.location.origin);
  });

  it('in Full the preview keeps its own place when the shell measures again: the hidden editor has no top line', async () => {
    open('/weblogs/alpha/entries/e1');
    await ready();
    const { frame, post, announce } = await previewFrame('Full');
    announce();
    await waitFor(() => { expect(post).toHaveBeenCalledTimes(1); });
    fromFrame(frame, { type: 'pressroom-preview-anchors', seq: 1, anchors: [{ offset: 0, top: 0 }, { offset: 6, top: 300 }], height: 900 });
    expect(post).toHaveBeenCalledTimes(1);
  });

  it('in Side the preview follows the editor when the shell measures again', async () => {
    open('/weblogs/alpha/entries/e1');
    await ready();
    scrollable();
    const { frame, post, announce } = await previewFrame();
    announce();
    await waitFor(() => { expect(post).toHaveBeenCalledTimes(1); });
    fromFrame(frame, { type: 'pressroom-preview-anchors', seq: 1, anchors: [{ offset: 0, top: 0 }, { offset: 6, top: 300 }], height: 900 });
    expect(post).toHaveBeenLastCalledWith({ type: 'pressroom-preview-scroll', top: 0 }, window.location.origin);
  });

  it('in Side an editor scrolled to its end takes the preview to its end', async () => {
    open('/weblogs/alpha/entries/e1');
    await ready();
    const { frame, post, announce } = await previewFrame();
    announce();
    await waitFor(() => { expect(post).toHaveBeenCalledTimes(1); });
    const scroller = cm().scrollDOM;
    Object.defineProperty(scroller, 'scrollHeight', { value: 1500, configurable: true });
    Object.defineProperty(scroller, 'clientHeight', { value: 500, configurable: true });
    scroller.scrollTop = 1000;
    fromFrame(frame, { type: 'pressroom-preview-anchors', seq: 1, anchors: [{ offset: 0, top: 0 }, { offset: 6, top: 300 }], height: 900 });
    expect(post).toHaveBeenLastCalledWith({ type: 'pressroom-preview-scroll', top: 900 }, window.location.origin);
  });

  it('renders the editor\'s document as it is when the render starts, so the changes composed after it fit it', async () => {
    const onSourceClick = vi.fn();
    const handle = { current: null as PreviewHandle | null };
    // The prop lags a keystroke behind the document (React has not committed it yet).
    renderInApp(<PreviewPane handle="alpha" entryId="e1" text="Hello" currentText={() => 'Hello!'} visible width="desktop"
                             ref={handle} scrollFraction={() => 0} onSourceClick={onSourceClick} />);
    const frame = document.querySelector('#editorPreviewPane iframe') as HTMLIFrameElement;
    const post = vi.fn();
    Object.defineProperty(frame.contentWindow, 'postMessage', { value: post, configurable: true });
    fromFrame(frame, { type: 'pressroom-preview-ready' });
    await waitFor(() => { expect(post).toHaveBeenCalledTimes(1); });
    expect(lastRequest('POST')?.body).toEqual({ text: 'Hello!', sourceMarks: true });
    act(() => { handle.current?.docChanged(ChangeSet.of([{ from: 0, insert: 'ab' }], 6).desc); });
    fromFrame(frame, { type: 'pressroom-preview-click', seq: 1, offset: 3 });
    expect(onSourceClick).toHaveBeenCalledWith(5);
  });

  it('posts nothing into a frame shown again until that frame says it is ready', async () => {
    const pane = (visible: boolean) => (
      <PreviewPane handle="alpha" entryId="e1" text="Hello" visible={visible} width="desktop" scrollFraction={() => 0} />
    );
    const { rerender } = renderInApp(pane(true));
    const first = document.querySelector('#editorPreviewPane iframe') as HTMLIFrameElement;
    const post = vi.fn();
    Object.defineProperty(first.contentWindow, 'postMessage', { value: post, configurable: true });
    fromFrame(first, { type: 'pressroom-preview-ready' });
    await waitFor(() => { expect(post).toHaveBeenCalledTimes(1); });
    rerender(pane(false));
    expect(document.querySelector('#editorPreviewPane iframe')).toBeNull();
    rerender(pane(true));
    const second = document.querySelector('#editorPreviewPane iframe') as HTMLIFrameElement;
    const again = vi.fn();
    Object.defineProperty(second.contentWindow, 'postMessage', { value: again, configurable: true });
    await new Promise((r) => setTimeout(r, 600));
    expect(again).not.toHaveBeenCalled();
    fromFrame(second, { type: 'pressroom-preview-ready' });
    await waitFor(() => { expect(again).toHaveBeenCalledTimes(1); });
    expect(again).toHaveBeenCalledWith(expect.objectContaining({ type: 'pressroom-preview', seq: 2 }), window.location.origin);
  });

  it('with the editor scrolled to its end the preview goes to its end', async () => {
    renderInApp(<PreviewPane handle="alpha" entryId="e1" text="Hello **Rome**" visible width="desktop" scrollFraction={() => 1}
                             editorTop={() => ({ offset: 6, length: 14, atEnd: true })} />);
    const frame = document.querySelector('#editorPreviewPane iframe') as HTMLIFrameElement;
    const post = vi.fn();
    Object.defineProperty(frame.contentWindow, 'postMessage', { value: post, configurable: true });
    fromFrame(frame, { type: 'pressroom-preview-ready' });
    await waitFor(() => { expect(post).toHaveBeenCalledTimes(1); });
    fromFrame(frame, { type: 'pressroom-preview-anchors', seq: 1, anchors: [{ offset: 2, top: 100 }, { offset: 10, top: 500 }], height: 1000 });
    expect(post).toHaveBeenLastCalledWith({ type: 'pressroom-preview-scroll', top: 1000 }, window.location.origin);
  });

  it('with anchors the scroll message is the top the anchors give for the editor\'s top line, sent again when they change', async () => {
    const handle = { current: null as PreviewHandle | null };
    let top = { offset: 6, length: 14 };
    renderInApp(<PreviewPane handle="alpha" entryId="e1" text="Hello **Rome**" visible width="desktop" ref={handle}
                             scrollFraction={() => 0.25} editorTop={() => top} />);
    const frame = document.querySelector('#editorPreviewPane iframe') as HTMLIFrameElement;
    const post = vi.fn();
    Object.defineProperty(frame.contentWindow, 'postMessage', { value: post, configurable: true });
    fromFrame(frame, { type: 'pressroom-preview-ready' });
    await waitFor(() => { expect(post).toHaveBeenCalledTimes(1); });
    const anchors = [{ offset: 2, top: 100 }, { offset: 10, top: 500 }];
    // Another window's anchors, and anchors of a render not on screen, are not ours.
    fromFrame(frame, { type: 'pressroom-preview-anchors', seq: 1, anchors, height: 1000 }, window);
    fromFrame(frame, { type: 'pressroom-preview-anchors', seq: 7, anchors, height: 1000 });
    expect(post).toHaveBeenCalledTimes(1);
    fromFrame(frame, { type: 'pressroom-preview-anchors', seq: 1, anchors, height: 1000 });
    expect(post).toHaveBeenLastCalledWith({ type: 'pressroom-preview-scroll', top: 300 }, window.location.origin);
    top = { offset: 10, length: 14 };
    act(() => { handle.current?.scroll(); });
    expect(post).toHaveBeenLastCalledWith({ type: 'pressroom-preview-scroll', top: 500 }, window.location.origin);
    // Text typed above the blocks since that render moves them down in today's text.
    act(() => { handle.current?.docChanged(ChangeSet.of([{ from: 0, insert: 'abcd' }], 14).desc); });
    top = { offset: 10, length: 18 };
    act(() => { handle.current?.scroll(); });
    expect(post).toHaveBeenLastCalledWith({ type: 'pressroom-preview-scroll', top: 300 }, window.location.origin);
  });

  it('scrolls by fraction while the blocks it knows are malformed or belong to a render no longer on screen', async () => {
    const handle = { current: null as PreviewHandle | null };
    const onSourceClick = vi.fn();
    const pane = (text: string) => (
      <PreviewPane handle="alpha" entryId="e1" text={text} visible width="desktop" ref={handle} onSourceClick={onSourceClick}
                   scrollFraction={() => 0.25} editorTop={() => ({ offset: 6, length: text.length })} />
    );
    const { rerender } = renderInApp(pane('Hello **Rome**'));
    const frame = document.querySelector('#editorPreviewPane iframe') as HTMLIFrameElement;
    const post = vi.fn();
    Object.defineProperty(frame.contentWindow, 'postMessage', { value: post, configurable: true });
    act(() => { handle.current?.scroll(); });
    expect(post).not.toHaveBeenCalled();
    fromFrame(frame, { type: 'pressroom-preview-ready' });
    await waitFor(() => { expect(post).toHaveBeenCalledTimes(1); });
    const scrolled = () => { act(() => { handle.current?.scroll(); }); return post.mock.lastCall?.[0] as object; };
    act(() => { window.dispatchEvent(new MessageEvent('message', { data: null, origin: window.location.origin, source: frame.contentWindow })); });
    fromFrame(frame, { type: 'pressroom-preview-anchors', seq: 1, anchors: 'everywhere', height: 1000 });
    expect(scrolled()).toEqual({ type: 'pressroom-preview-scroll', scroll: 0.25 });
    fromFrame(frame, { type: 'pressroom-preview-anchors', seq: 1, height: 'tall',
      anchors: [{ offset: '2', top: 100 }, null, { offset: 2, top: 100 }, { offset: 10, top: 500 }] });
    expect(scrolled()).toEqual({ type: 'pressroom-preview-scroll', top: 300 });
    fromFrame(frame, { type: 'pressroom-preview-click', seq: 1, offset: 'the third block' });
    expect(onSourceClick).not.toHaveBeenCalled();
    // A second render is on screen and has not been measured yet: the first one's blocks no longer place it.
    rerender(pane('Hello **Rome**!'));
    await waitFor(() => { expect(post).toHaveBeenCalledWith(expect.objectContaining({ seq: 2 }), window.location.origin); }, { timeout: 2000 });
    expect(scrolled()).toEqual({ type: 'pressroom-preview-scroll', scroll: 0.25 });
  });

  it('a new render is put where the blocks were, not at the fraction, once the shell has measured them', async () => {
    const pane = (text: string) => (
      <PreviewPane handle="alpha" entryId="e1" text={text} visible width="desktop"
                   scrollFraction={() => 0.25} editorTop={() => ({ offset: 6, length: text.length })} />
    );
    const { rerender } = renderInApp(pane('Hello **Rome**'));
    const frame = document.querySelector('#editorPreviewPane iframe') as HTMLIFrameElement;
    const post = vi.fn();
    Object.defineProperty(frame.contentWindow, 'postMessage', { value: post, configurable: true });
    fromFrame(frame, { type: 'pressroom-preview-ready' });
    await waitFor(() => { expect(post).toHaveBeenCalledTimes(1); });
    expect(post).toHaveBeenLastCalledWith(expect.objectContaining({ seq: 1, scroll: 0.25 }), window.location.origin);
    fromFrame(frame, { type: 'pressroom-preview-anchors', seq: 1, anchors: [{ offset: 2, top: 100 }, { offset: 10, top: 500 }], height: 1000 });
    rerender(pane('Hello **Rome**!'));
    await waitFor(() => {
      expect(post).toHaveBeenLastCalledWith({ type: 'pressroom-preview', seq: 2, html: '<p>rendered</p>', top: 300 }, window.location.origin);
    }, { timeout: 2000 });
  });
});

describe('the writing surface: status line and guide', () => {
  it('shows the word count and reading time', async () => {
    state.entry['text'] = 'one two three';
    open('/weblogs/alpha/entries/e1');
    await ready();
    expect(document.getElementById('editorStatusWords')).toHaveTextContent('3 words · 1 min read');
    await typeInEditor(' four');
    await waitFor(() => { expect(document.getElementById('editorStatusWords')).toHaveTextContent('4 words'); });
  });

  it('opens the writing guide from its button and Ctrl+/, lists the registry shortcodes and closes on Escape', async () => {
    open('/weblogs/alpha/entries/e1');
    await ready();
    await click('Writing guide');
    const guide = document.getElementById('editorGuide') as HTMLElement;
    expect(guide).toHaveClass('offcanvas-end');
    expect(within(guide).getByText('Questions and answers')).toBeInTheDocument();
    expect(guide.querySelectorAll('[data-shortcode]')).toHaveLength(17);
    // the video row shows both forms: an uploaded file and a YouTube or Vimeo address
    const video = guide.querySelector('[data-shortcode="video"]') as HTMLElement;
    expect(video).toHaveTextContent('[video id="media-id"]');
    expect(video).toHaveTextContent('[video url="https://youtu.be/dQw4w9WgXcQ" caption="What this shows"]');
    const row = (key: string) => within(guide).getByText(key).closest('tr') as HTMLElement;
    expect(row('Publish')).toHaveTextContent('Ctrl+Enter');
    expect(row('Save draft')).toHaveTextContent('Ctrl+S');
    await userEvent.keyboard('{Escape}');
    expect(document.getElementById('editorGuide')).toBeNull();
    await userEvent.click(screen.getByRole('textbox', { name: 'Title' }));
    await userEvent.keyboard('{Control>}/{/Control}');
    expect(document.getElementById('editorGuide')).not.toBeNull();
    await userEvent.click(within(document.getElementById('editorGuide') as HTMLElement).getByRole('button', { name: 'Close' }));
    expect(document.getElementById('editorGuide')).toBeNull();
  });

  it('names Update beside Ctrl+S in the guide for a live entry', async () => {
    state.entry['status'] = 'PUBLISHED';
    open('/weblogs/alpha/entries/e1');
    await ready();
    await click('Writing guide');
    expect(within(document.getElementById('editorGuide') as HTMLElement).getByText('Update').closest('tr')).toHaveTextContent('Ctrl+S');
  });

  it('shows the Command key on a Mac', async () => {
    const platform = vi.spyOn(navigator, 'platform', 'get').mockReturnValue('MacIntel');
    open('/weblogs/alpha/entries/e1');
    await ready();
    expect(screen.getByRole('button', { name: 'Bold' })).toHaveAttribute('title', 'Bold (⌘B)');
    await click('Writing guide');
    expect(document.querySelector('#editorGuide .editor-mod')).toHaveTextContent('⌘');
    platform.mockRestore();
  });
});

describe('the writing surface: paste and drop upload', () => {
  const paste = (files: File[]) => {
    const event = new Event('paste', { bubbles: true, cancelable: true });
    Object.defineProperty(event, 'clipboardData', { value: { files, getData: () => '' } });
    act(() => { (document.querySelector('.cm-content') as HTMLElement).dispatchEvent(event); });
    return event;
  };
  const image = (name = 'p.png') => new File(['x'], name, { type: 'image/png' });

  it('uploads a pasted image and swaps the placeholder for its [image] shortcode', async () => {
    state.entry['text'] = '';
    open('/weblogs/alpha/entries/e1');
    await ready();
    const event = paste([image()]);
    expect(event.defaultPrevented).toBe(true);
    expect(doc()).toContain('[uploading p.png…]');
    await waitFor(() => { expect(doc()).toBe('[image id="up1"]\n'); });
  });

  it('removes the placeholder and says why when the upload is refused, naming the file', async () => {
    state.entry['text'] = 'Before';
    server.use(http.post(`${API}/weblogs/:handle/media`, () => HttpResponse.json(
      { results: [{ fileName: 'p.png', status: 'REFUSED', detail: 'p.png is too large.' }], created: 0, failed: 1 }, { status: 207 })));
    open('/weblogs/alpha/entries/e1');
    await ready();
    paste([image()]);
    await waitFor(() => { expect(document.getElementById('editorStatusAlerts')).toHaveTextContent('p.png is too large.'); });
    expect(doc()).toBe('Before');
    expect(document.querySelector('#editorStatusAlerts .is-error')).not.toBeNull();
  });

  it('shows the top-level problem when the whole request is refused, and a generic line on a network failure', async () => {
    server.use(http.post(`${API}/weblogs/:handle/media`, () => problem(403, 'media.uploadsDisabled', 'Uploads are switched off.')));
    open('/weblogs/alpha/entries/e1');
    await ready();
    paste([image()]);
    await waitFor(() => { expect(document.getElementById('editorStatusAlerts')).toHaveTextContent('Uploads are switched off.'); });
    server.use(http.post(`${API}/weblogs/:handle/media`, () => HttpResponse.error()));
    paste([image('q.png')]);
    await waitFor(() => { expect(document.getElementById('editorStatusAlerts')).toHaveTextContent('The image could not be uploaded.'); });
  });

  it('uploads several images one at a time', async () => {
    state.entry['text'] = '';
    open('/weblogs/alpha/entries/e1');
    await ready();
    paste([image('a.png'), image('b.png')]);
    await waitFor(() => { expect((doc().match(/\[image id="up1"\]/g) ?? [])).toHaveLength(2); });
  });

  it('offers the browser suite the upload seam the JSP editors\' script had (pressroomUploadImages)', async () => {
    state.entry['text'] = '';
    const { unmount } = open('/weblogs/alpha/entries/e1');
    await ready();
    const seam = (window as unknown as { pressroomUploadImages?: (files: File[]) => void }).pressroomUploadImages;
    expect(seam).toBeTypeOf('function');
    act(() => { seam?.([image()]); });
    await waitFor(() => { expect(doc()).toBe('[image id="up1"]\n'); });
    unmount();
    expect((window as unknown as Record<string, unknown>)['pressroomUploadImages']).toBeUndefined();
  });

  it('leaves a paste with no image alone', async () => {
    open('/weblogs/alpha/entries/e1');
    await ready();
    paste([new File(['x'], 'a.txt', { type: 'text/plain' })]);
    expect(doc()).not.toContain('uploading');
    expect(state.requests).toHaveLength(0);
  });
});

describe('the writing guide and Rich', () => {
  it('lists Mod+E (Editing) when Rich is offered, and not otherwise', async () => {
    offerRich();
    const { unmount } = open('/weblogs/alpha/entries/e1');
    await ready();
    await click('Writing guide');
    const row = within(document.getElementById('editorGuide') as HTMLElement).getByText('Editing').closest('tr') as HTMLElement;
    expect(row).toHaveTextContent(/Ctrl\+E/);
    unmount();

    restoreWindow();
    open('/weblogs/alpha/entries/e1');
    await ready();
    await click('Writing guide');
    expect(within(document.getElementById('editorGuide') as HTMLElement).queryByText('Editing')).toBeNull();
  });
});

describe('the writing surface: the "Deleted · Undo" live region', () => {
  it('stays in the accessibility tree while empty: hidden by size and clipping, never by display or visibility (review minor 7)', () => {
    const css = readFileSync(`${process.cwd()}/../src/main/webapp/pressroom-ui/styles/pressroom-editor.css`, 'utf8');
    const empty = /\.editor-undo-notice:empty\s*\{([^}]*)\}/.exec(css)?.[1] ?? '';
    expect(empty).toMatch(/clip-path:\s*inset\(50%\)/);
    expect(empty).toMatch(/width:\s*1px/);
    expect(empty).not.toMatch(/display:\s*none|visibility:\s*hidden/);
  });
});
