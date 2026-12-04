import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { currentCompletions } from '@codemirror/autocomplete';
import { undo } from '@codemirror/commands';
import { commandsIn, editorCommands, type EditorCommand } from '../../../../src/admin/editor/rich/commandRegistry';
import { WRITE_MODE_KEY_PREFIX } from '../../../../src/admin/editor/rich/writeModeSetting';
import { realMessages } from '../../support';
import { API, cm, offerRich, open, resetState, restoreWindow, server, state } from '../harness';

beforeAll(() => { server.listen({ onUnhandledFrame: 'error' }); });
afterEach(() => { server.resetHandlers(); restoreWindow(); });
afterAll(() => { server.close(); });
beforeEach(() => { resetState(); window.localStorage.clear(); });

const KEY = `${WRITE_MODE_KEY_PREFIX}http://pressroom.test/pressroom`;
const ready = () => screen.findByDisplayValue('Rome trip');
const doc = () => cm().state.doc.toString();

async function openIn(text: string, mode: 'rich' | 'source', caret: number) {
  window.localStorage.setItem(KEY, mode);
  offerRich();
  state.entry['text'] = text;
  open('/weblogs/alpha/entries/e1');
  await ready();
  act(() => { cm().focus(); cm().dispatch({ selection: { anchor: caret } }); });
}
const insertItem = async (name: string) => {
  await userEvent.click(screen.getByRole('button', { name: 'Insert' }));
  await userEvent.click(within(document.querySelector('#shortcodeInsertMenu .dropdown-menu') as HTMLElement).getByRole('menuitem', { name }));
};
const ids = (list: readonly EditorCommand[]) => list.map((c) => c.id);

describe('the command registry', () => {
  it('the toolbar, the Insert menu and the slash menu list the same commands from one registry', async () => {
    await openIn('', 'rich', 0);
    const toolbar = [...document.querySelectorAll('#editorToolbar [data-cmd]')]
      .map((el) => el.getAttribute('data-cmd')).filter((c) => c !== 'editBlock' && c !== 'help');
    expect(toolbar).toEqual(ids(commandsIn('format')));
    const wanted = [...commandsIn('blocks'), ...commandsIn('content')];
    const menu = [...document.querySelectorAll('#shortcodeInsertMenu .shortcode-card')].map((el) => el.getAttribute('data-shortcode'));
    expect(menu).toEqual(ids(wanted));
    act(() => { cm().dispatch({ changes: { from: 0, insert: '/' }, selection: { anchor: 1 }, userEvent: 'input.type' }); });
    await waitFor(() => { expect(currentCompletions(cm().state).length).toBeGreaterThan(0); });
    const options = currentCompletions(cm().state);
    expect(options.map((o) => o.label)).toEqual(wanted.map((c) => realMessages[c.titleKey]));
    const headings = options.map((o) => (o.section as { name: string }).name);
    expect(headings).toEqual(wanted.map((c) => realMessages[`editor.insert.group.${c.group}`]));
  });

  it('every command has a title in every bundle', () => {
    expect(editorCommands().length).toBeGreaterThan(20);
    editorCommands().forEach((c) => { expect(realMessages[c.titleKey], c.titleKey).toBeTruthy(); });
    expect(ids(commandsIn('format'))).toEqual(['bold', 'italic', 'heading', 'link', 'image', 'quote', 'ul', 'ol', 'code', 'table']);
    expect(ids(commandsIn('blocks'))).toEqual(['hero', 'features', 'cards', 'timeline', 'posts', 'subpages', 'section']);
  });

  it('in Rich, Insert puts a block on its own lines after the paragraph holding the caret', async () => {
    await openIn('Intro words here.\n\nSecond paragraph.', 'rich', 6);
    await insertItem('Contact form');
    expect(doc()).toBe('Intro words here.\n\n[contact]\n\nSecond paragraph.');
    await waitFor(() => { expect((document.activeElement as HTMLElement).getAttribute('data-block')).toBe('contact'); });
  });

  it('in Rich, a media pick mid-paragraph lands after the paragraph', async () => {
    await openIn('Intro words here.\n\nSecond paragraph.', 'rich', 6);
    await userEvent.click(screen.getByRole('button', { name: 'Insert media file' }));
    await userEvent.click(await screen.findByLabelText('a.jpg', { selector: '.mediaObject' }));
    await waitFor(() => { expect(doc()).toBe('Intro words here.\n\n[image id="img1"]\n\nSecond paragraph.'); });
  });

  it('in Rich, Insert with the caret in a section\'s body puts the block inside the section after that paragraph', async () => {
    await openIn('[section tone="soft"]\nBody line.\n[/section]', 'rich', 26);
    await insertItem('Contact form');
    expect(doc()).toBe('[section tone="soft"]\nBody line.\n\n[contact]\n\n[/section]');
  });

  const TABLE = '| Header | Header |\n| --- | --- |\n|  |  |';
  const table = async () => {
    await userEvent.click(screen.getByRole('button', { name: 'More' }));
    await userEvent.click(screen.getByRole('menuitem', { name: 'Table' }));
  };
  const replaceText = (text: string, caret: number) => {
    act(() => { cm().dispatch({ changes: { from: 0, to: cm().state.doc.length, insert: text }, selection: { anchor: caret } }); });
  };

  it('in Rich, Table goes on its own lines, and the caret on an empty paragraph line of its own after it (review I-2, re-review N-3)', async () => {
    // Mid-document: the table, a blank line, the caret's line, a blank line, then the next paragraph.
    await openIn('One.\n\nTwo.', 'rich', 1);
    await table();
    expect(doc()).toBe(`One.\n\n${TABLE}\n\n\n\nTwo.`);
    expect(cm().state.selection.main.head).toBe(`One.\n\n${TABLE}\n\n`.length);
    expect(cm().hasFocus).toBe(true);
    // Typed words are a paragraph of their own, not a table row and not joined to "Two.".
    act(() => { const at = cm().state.selection.main.head; cm().dispatch({ changes: { from: at, insert: 'Typed' }, selection: { anchor: at + 5 }, userEvent: 'input.type' }); });
    expect(doc()).toBe(`One.\n\n${TABLE}\n\nTyped\n\nTwo.`);
  });

  it('at the end of the text, Table leaves one blank line and the caret on the last line, nothing after it (re-review N-3)', async () => {
    await openIn('Intro words here.', 'rich', 3);
    await table();
    expect(doc()).toBe(`Intro words here.\n\n${TABLE}\n\n`);
    expect(cm().state.selection.main.head).toBe(doc().length);
  });

  it('where the empty paragraph line is already there after the table, none is added (re-review N-3)', async () => {
    // The caret on the empty line between two blank lines: the table takes that place, then the spacing is made once.
    await openIn('One.\n\n\n\nTwo.', 'rich', 0);
    replaceText('One.\n\n\n\nTwo.', 'One.\n\n'.length);
    await table();
    expect(doc()).toBe(`One.\n\n${TABLE}\n\n\n\nTwo.`);
    expect(cm().state.selection.main.head).toBe(`One.\n\n${TABLE}\n\n`.length);
  });

  it('the toolbar\'s Image and Table work while the selection touches a card, as Insert > Image does (review I-3)', async () => {
    const text = '[hero side="right"]\nWelcome\n[/hero]\n\nPara';
    window.localStorage.setItem(KEY, 'rich');
    offerRich();
    state.entry['text'] = text;
    open('/weblogs/alpha/entries/e1');
    await ready();
    // Freshly opened: the caret at 0, on the hero card, nothing clicked in the editor.
    expect(cm().state.selection.main.head).toBe(0);
    await userEvent.click(screen.getByRole('button', { name: 'Insert media file' }));
    await userEvent.click(await screen.findByLabelText('a.jpg', { selector: '.mediaObject' }));
    await waitFor(() => { expect(doc()).toBe('[hero side="right"]\nWelcome\n[/hero]\n\n[image id="img1"]\n\nPara'); });
    act(() => { cm().dispatch({ selection: { anchor: 0 } }); });
    await userEvent.click(screen.getByRole('button', { name: 'More' }));
    await userEvent.click(screen.getByRole('menuitem', { name: 'Table' }));
    expect(doc()).toContain('[/hero]\n\n| Header | Header |');
  });

  it('in Source, Insert is today\'s insert at the caret', async () => {
    await openIn('Intro words here.\n\nSecond paragraph.', 'source', 6);
    await insertItem('Contact form');
    expect(doc()).toBe('Intro [contact]words here.\n\nSecond paragraph.');
  });

  it('format commands do nothing on a focused card, and work beside it', async () => {
    const text = 'Intro.\n\n[contact]\n\nAfter.';
    await openIn(text, 'rich', 0);
    act(() => { cm().dispatch({ selection: { anchor: 8 } }); });
    await userEvent.click(screen.getByRole('button', { name: 'Bold' }));
    await userEvent.click(screen.getByRole('button', { name: 'Heading' }));
    expect(doc()).toBe(text);
    act(() => { cm().dispatch({ selection: { anchor: 0, head: 12 } }); });
    await userEvent.click(screen.getByRole('button', { name: 'Italic' }));
    expect(doc()).toBe(text);
    act(() => { cm().dispatch({ selection: { anchor: 2 } }); });
    await userEvent.click(screen.getByRole('button', { name: 'Heading' }));
    expect(doc()).toBe(`## ${text}`);
  });

  it('format commands work inside a section\'s body, and not on its bars', async () => {
    const text = '[section tone="soft"]\nBody line.\n[/section]';
    await openIn(text, 'rich', 24);
    await userEvent.click(screen.getByRole('button', { name: 'Heading' }));
    expect(doc()).toBe('[section tone="soft"]\n## Body line.\n[/section]');
    act(() => { cm().dispatch({ selection: { anchor: 3 } }); });
    await userEvent.click(screen.getByRole('button', { name: 'Heading' }));
    expect(doc()).toBe('[section tone="soft"]\n## Body line.\n[/section]');
  });
});

describe('pressroomUploadImages in Rich', () => {
  const image = (name = 'p.png') => new File(['x'], name, { type: 'image/png' });
  const seam = () => (window as unknown as { pressroomUploadImages: (files: File[]) => void }).pressroomUploadImages;

  it('puts the image on its own lines', async () => {
    await openIn('Intro words here.\n\nSecond paragraph.', 'rich', 6);
    act(() => { seam()([image()]); });
    // The image, a blank line, the caret's empty paragraph line, a blank line, the next paragraph (re-review N-3).
    await waitFor(() => { expect(doc()).toBe('Intro words here.\n\n[image id="up1"]\n\n\n\nSecond paragraph.'); });
    expect(cm().state.selection.main.head).toBe('Intro words here.\n\n[image id="up1"]\n\n'.length);
  });

  it('the author typing on during and after the upload never glues words onto the placeholder or the image (review I-2)', async () => {
    const typeAtCaret = (insert: string) => {
      const view = cm();
      const { head } = view.state.selection.main;
      view.dispatch({ changes: { from: head, insert }, selection: { anchor: head + insert.length }, userEvent: 'input.type' });
    };
    server.use(http.post(`${API}/weblogs/:handle/media`, () => {
      // The request is out: the author carries on writing where the caret is.
      typeAtCaret('during');
      return HttpResponse.json({ results: [{ fileName: 'p.png', status: 'CREATED', file: { id: 'up1' } }], created: 1, failed: 0 }, { status: 201 });
    }));
    await openIn('Intro words here.\n\nSecond paragraph.', 'rich', 6);
    act(() => { seam()([image()]); });
    await waitFor(() => { expect(doc()).toContain('[image id="up1"]'); });
    act(() => { typeAtCaret(' after'); });
    // The image, a blank line, the author's words as a paragraph of their own, a blank line, the next paragraph (re-review N-3).
    expect(doc()).toBe('Intro words here.\n\n[image id="up1"]\n\nduring after\n\nSecond paragraph.');
  });

  it('an upload that finishes while an IME is composing waits for the composition to end, then is its own undo step (review minor 16)', async () => {
    server.use(http.post(`${API}/weblogs/:handle/media`, () => {
      Object.defineProperty(cm(), 'composing', { configurable: true, get: () => true });
      return HttpResponse.json({ results: [{ fileName: 'p.png', status: 'CREATED', file: { id: 'up1' } }], created: 1, failed: 0 }, { status: 201 });
    }));
    await openIn('Intro words here.\n\nSecond paragraph.', 'rich', 6);
    act(() => { seam()([image()]); });
    await act(async () => { await new Promise((r) => setTimeout(r, 100)); });
    const placeholder = doc();
    expect(placeholder).toContain('p.png');
    expect(placeholder).not.toContain('[image');
    Reflect.deleteProperty(cm(), 'composing');
    act(() => { cm().contentDOM.dispatchEvent(new Event('compositionend')); });
    await waitFor(() => { expect(doc()).toBe('Intro words here.\n\n[image id="up1"]\n\n\n\nSecond paragraph.'); });
    // React renders the replace (it came from a timer, outside act) before the author's undo, as a browser would.
    await act(async () => { await Promise.resolve(); });
    act(() => { undo(cm()); });
    expect(doc()).toBe(placeholder);
  });

  it('a refused upload leaves the text as it was', async () => {
    const text = 'Intro words here.\n\nSecond paragraph.';
    server.use(http.post(`${API}/weblogs/:handle/media`, () => HttpResponse.json(
      { results: [{ fileName: 'p.png', status: 'REFUSED', detail: 'p.png is too large.' }], created: 0, failed: 1 }, { status: 207 })));
    await openIn(text, 'rich', 6);
    act(() => { seam()([image()]); });
    await waitFor(() => { expect(document.getElementById('editorStatusAlerts')).toHaveTextContent('p.png is too large.'); });
    expect(doc()).toBe(text);
  });

  it('a refused upload takes out only what is still recognisably the insert when its neighbours were edited meanwhile', async () => {
    // The author types between the paragraph and the placeholder while the upload is out (the handler is where the request is "out").
    server.use(http.post(`${API}/weblogs/:handle/media`, () => {
      cm().dispatch({ changes: { from: 'Intro words here.\n'.length, insert: 'Z' } });
      return HttpResponse.json({ results: [{ fileName: 'p.png', status: 'REFUSED', detail: 'p.png is too large.' }], created: 0, failed: 1 }, { status: 207 });
    }));
    await openIn('Intro words here.\n\nSecond paragraph.', 'rich', 6);
    act(() => { seam()([image()]); });
    await waitFor(() => { expect(document.getElementById('editorStatusAlerts')).toHaveTextContent('p.png is too large.'); });
    // The placeholder and the one blank line that came with it are gone; the author's "Z" and both paragraphs are untouched.
    expect(doc()).toBe('Intro words here.\nZ\n\nSecond paragraph.');
  });
});
