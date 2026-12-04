import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { acceptCompletion, autocompletion, completionStatus, currentCompletions } from '@codemirror/autocomplete';
import { undo, history } from '@codemirror/commands';
import { EditorState } from '@codemirror/state';
import { richExtensions } from '../../../../src/admin/editor/rich/richExtensions';
import { writeModeSetup } from '../../../../src/admin/editor/rich/writeModeField';
import { markdownLanguage } from '@codemirror/lang-markdown';
import { EditorView } from '@codemirror/view';
import { create } from '../../../../src/editor.js';
import { WRITE_MODE_KEY_PREFIX } from '../../../../src/admin/editor/rich/writeModeSetting';
import { http, HttpResponse } from 'msw';
import { API, cm, offerRich, open, resetState, restoreWindow, server, state } from '../harness';

beforeAll(() => { server.listen({ onUnhandledFrame: 'error' }); });
afterEach(() => { server.resetHandlers(); restoreWindow(); });
afterAll(() => { server.close(); });
beforeEach(() => { resetState(); window.localStorage.clear(); });

const KEY = `${WRITE_MODE_KEY_PREFIX}http://pressroom.test/pressroom`;
const doc = () => cm().state.doc.toString();

async function openIn(text: string, mode: 'rich' | 'source') {
  window.localStorage.setItem(KEY, mode);
  offerRich();
  state.entry['text'] = text;
  open('/weblogs/alpha/entries/e1');
  await screen.findByDisplayValue('Rome trip');
  act(() => { cm().focus(); });
}
/** Types `text` at the caret as the browser's input does (one user-event "input.type" change). */
function type(view: EditorView, text: string) {
  const at = view.state.selection.main.head;
  act(() => { view.dispatch({ changes: { from: at, insert: text }, selection: { anchor: at + text.length }, userEvent: 'input.type' }); });
}
const labels = (view: EditorView) => currentCompletions(view.state).map((o) => o.label);
const opens = async (view: EditorView) => { await waitFor(() => { expect(completionStatus(view.state)).toBe('active'); }); };
/** Waits long enough for a debounced completion to have had its say. */
/** The menu ignores a choice made in its first moments (interactionDelay); a person is never that quick. */
const accept = async () => { await act(async () => { await new Promise((r) => setTimeout(r, 120)); acceptCompletion(cm()); }); };
const settle = () => act(async () => { await new Promise((r) => setTimeout(r, 250)); });

describe('the slash menu', () => {
  it('/ at a line start opens the grouped list', async () => {
    await openIn('', 'rich');
    type(cm(), '/');
    await opens(cm());
    expect(labels(cm())).toContain('Hero banner');
    expect(labels(cm())).toContain('Contact form');
    const sections = currentCompletions(cm().state).map((o) => (o.section as { name: string }).name);
    expect(sections[0]).toBe('Page blocks');
    expect(sections).toContain('Content');
  });

  it('after a space too', async () => {
    await openIn('Hello', 'rich');
    act(() => { cm().dispatch({ selection: { anchor: 5 } }); });
    type(cm(), ' ');
    type(cm(), '/');
    await opens(cm());
    expect(labels(cm()).length).toBeGreaterThan(10);
  });

  it.each(['a/', 'https://x', 'see 1/', 'a/b'])('not after a letter or in an address: %s', async (text) => {
    await openIn('', 'rich');
    type(cm(), text);
    await settle();
    expect(completionStatus(cm().state)).toBeNull();
  });

  it('not inside a code fence', async () => {
    await openIn('```\nx\n', 'rich');
    act(() => { cm().dispatch({ selection: { anchor: 6 } }); });
    type(cm(), '/');
    await settle();
    expect(completionStatus(cm().state)).toBeNull();
  });

  it('typing filters it', async () => {
    await openIn('', 'rich');
    type(cm(), '/');
    await opens(cm());
    type(cm(), 'tim');
    await waitFor(() => { expect(labels(cm())).toEqual(['Timeline']); });
  });

  it('typing something that matches nothing closes it and leaves the text', async () => {
    await openIn('', 'rich');
    type(cm(), '/');
    await opens(cm());
    type(cm(), 'zzzz');
    await waitFor(() => { expect(completionStatus(cm().state)).toBeNull(); });
    expect(doc()).toBe('/zzzz');
  });

  /** Opens Rich on 'A\n\n\n\nB' and types `query` on the blank line between the paragraphs: "A\n\n<query>\n\nB". */
  async function typedBetween(query: string, label: string) {
    await openIn('A\n\n\n\nB', 'rich');
    act(() => { cm().dispatch({ selection: { anchor: 3 } }); });
    type(cm(), query);
    await waitFor(() => { expect(labels(cm())).toEqual([label]); });
  }

  it('choosing a command with a form keeps the slash text while the form is open, and the save replaces it in one change', async () => {
    await typedBetween('/sect', 'Section');
    await accept();
    expect(doc()).toBe('A\n\n/sect\n\nB');
    expect(completionStatus(cm().state)).toBeNull();
    const form = await screen.findByRole('dialog', { name: 'Insert Section' });
    await userEvent.click(within(form).getByRole('button', { name: 'Save' }));
    await waitFor(() => { expect(doc()).toMatch(/^A\n\n\[section/); });
    expect(doc()).toMatch(/\[\/section\]\n\nB$/);
    expect(doc()).not.toMatch(/(^|\s)\/sect/);
    act(() => { undo(cm()); });
    expect(doc()).toBe('A\n\n/sect\n\nB');
  });

  it('cancelling the form leaves the document exactly as typed, the caret at the end of it, and the menu closed', async () => {
    await typedBetween('/tim', 'Timeline');
    await accept();
    const form = await screen.findByRole('dialog', { name: 'Insert Timeline' });
    await userEvent.click(within(form).getByRole('button', { name: 'Cancel' }));
    await waitFor(() => { expect(screen.queryByRole('dialog')).toBeNull(); });
    expect(doc()).toBe('A\n\n/tim\n\nB');
    expect(cm().state.selection.main.head).toBe(7);
    await settle();
    expect(completionStatus(cm().state)).toBeNull();
    expect(doc()).toBe('A\n\n/tim\n\nB');
  });

  it('cancelling the media chooser forgets the slash text: a later upload\'s refused placeholder never takes it (review minor 2)', async () => {
    server.use(http.post(`${API}/weblogs/:handle/media`, () => HttpResponse.json(
      { results: [{ fileName: 'p.png', status: 'REFUSED', detail: 'p.png is too large.' }], created: 0, failed: 1 }, { status: 207 })));
    await typedBetween('/imag', 'Image…');
    await accept();
    const chooser = await screen.findByRole('dialog');
    await userEvent.click(within(chooser).getByRole('button', { name: 'Cancel' }));
    await waitFor(() => { expect(screen.queryByRole('dialog')).toBeNull(); });
    expect(doc()).toBe('A\n\n/imag\n\nB');
    // The caret is still at the end of "/imag": a pasted picture goes in as a placeholder, then the upload is refused.
    act(() => { (window as unknown as { pressroomUploadImages: (f: File[]) => void }).pressroomUploadImages([new File(['x'], 'p.png', { type: 'image/png' })]); });
    await waitFor(() => { expect(document.getElementById('editorStatusAlerts')).toHaveTextContent('p.png is too large.'); });
    expect(doc()).toBe('A\n\n/imag\n\nB');
  });

  it('when the text changed under the form, the save is an ordinary Insert at the caret and the stray text stays', async () => {
    await typedBetween('/sect', 'Section');
    await accept();
    const form = await screen.findByRole('dialog', { name: 'Insert Section' });
    act(() => { cm().dispatch({ changes: { from: 0, insert: 'Z' } }); });
    await userEvent.click(within(form).getByRole('button', { name: 'Save' }));
    await waitFor(() => { expect(doc()).toContain('[section'); });
    expect(doc()).toMatch(/^ZA\n\n\/sect\n\n\[section/);
  });

  it('an immediate command is one change: the slash text goes and the block comes, and one undo gives the typed text back', async () => {
    await typedBetween('/contact', 'Contact form');
    await accept();
    expect(doc()).toBe('A\n\n[contact]\n\nB');
    act(() => { undo(cm()); });
    expect(doc()).toBe('A\n\n/contact\n\nB');
  });

  it('choosing a command with no form inserts its snippet in place of the slash text', async () => {
    await openIn('Intro.\n\n', 'rich');
    act(() => { cm().dispatch({ selection: { anchor: 8 } }); });
    type(cm(), '/contact');
    await waitFor(() => { expect(labels(cm())).toEqual(['Contact form']); });
    await accept();
    expect(doc()).toBe('Intro.\n\n[contact]');
    expect(completionStatus(cm().state)).toBeNull();
  });

  it('typing / on a focused card starts the paragraph and opens the menu', async () => {
    await openIn('[contact]', 'rich');
    const card = document.querySelector<HTMLElement>('.rich-card[data-block="contact"]') as HTMLElement;
    act(() => { card.focus(); });
    await userEvent.keyboard('/');
    expect(doc()).toBe('[contact]\n\n/');
    await opens(cm());
    await userEvent.keyboard('{Escape}');
    await waitFor(() => { expect(completionStatus(cm().state)).toBeNull(); });
    expect(doc()).toBe('[contact]\n\n/');
  });

  it('does nothing while an IME is composing', async () => {
    await openIn('Intro.\n\n', 'rich');
    act(() => { cm().dispatch({ selection: { anchor: 8 } }); });
    type(cm(), '/contact');
    await waitFor(() => { expect(labels(cm())).toEqual(['Contact form']); });
    Object.defineProperty(cm(), 'composing', { configurable: true, value: true });
    await accept();
    expect(doc()).toBe('Intro.\n\n/contact');
    Reflect.deleteProperty(cm(), 'composing');
  });

  it('Source has no slash menu', async () => {
    await openIn('', 'source');
    type(cm(), '/');
    await settle();
    expect(completionStatus(cm().state)).toBeNull();
  });
});

describe('Source completion as today', () => {
  function plain(text: string) {
    const textarea = document.createElement('textarea');
    textarea.value = text;
    document.body.append(textarea);
    const editor = create({ textarea, shortcodes: [{ name: 'hero', label: 'Hero banner', snippet: '[hero]' }, { name: 'cta', label: 'Button', snippet: '[cta]' }] });
    return editor;
  }

  // Characterisation: passes against editor.js as it is today, and must after the completion moves into language data.
  it('still completes [ and offers no HTML tags', async () => {
    const editor = plain('');
    type(editor.view, '[he');
    await waitFor(() => { expect(labels(editor.view)).toEqual(['[hero']); });
    editor.destroy();
    const html = plain('');
    type(html.view, '<di');
    await settle();
    expect(completionStatus(html.view.state)).toBeNull();
    html.destroy();
    expect(markdownLanguage.name).toBe('markdown');
  });
});

describe('the slash menu: more rules', () => {
  it('does not open inside a card, or in the text of a block still being written', async () => {
    await openIn('[cta label="Go "]', 'rich');
    act(() => { cm().dispatch({ selection: { anchor: 14 } }); });
    type(cm(), '/');
    await settle();
    expect(completionStatus(cm().state)).toBeNull();
    act(() => { cm().dispatch({ changes: { from: 0, to: cm().state.doc.length, insert: '[hero text="Open ' }, selection: { anchor: 17 } }); });
    type(cm(), '/');
    await settle();
    expect(completionStatus(cm().state)).toBeNull();
  });

  it('does not open inside text shown as text', async () => {
    await openIn('[contact]', 'rich');
    act(() => { cm().dispatch({ selection: { anchor: 4 } }); });
    type(cm(), ' /');
    await settle();
    expect(completionStatus(cm().state)).toBeNull();
  });

  it('after Escape it stays closed for that word, and a new slash opens it', async () => {
    await openIn('', 'rich');
    type(cm(), '/ti');
    await opens(cm());
    await userEvent.keyboard('{Escape}');
    await waitFor(() => { expect(completionStatus(cm().state)).toBeNull(); });
    type(cm(), 'm');
    await settle();
    expect(completionStatus(cm().state)).toBeNull();
    type(cm(), ' /');
    await opens(cm());
  });

  it('after Escape on a bare "/", the next letters keep it closed (re-review N-4)', async () => {
    await openIn('', 'rich');
    type(cm(), '/');
    await opens(cm());
    await userEvent.keyboard('{Escape}');
    await waitFor(() => { expect(completionStatus(cm().state)).toBeNull(); });
    type(cm(), 't');
    await settle();
    expect(completionStatus(cm().state)).toBeNull();
    type(cm(), 'i');
    await settle();
    expect(completionStatus(cm().state)).toBeNull();
    expect(doc()).toBe('/ti');
  });

  it('a "/" typed over a dismissed, selected "/word" opens the menu again (review minor 3a)', async () => {
    await openIn('', 'rich');
    type(cm(), '/ti');
    await opens(cm());
    await userEvent.keyboard('{Escape}');
    await waitFor(() => { expect(completionStatus(cm().state)).toBeNull(); });
    act(() => { cm().dispatch({ selection: { anchor: 0, head: 3 } }); });
    act(() => { cm().dispatch({ changes: { from: 0, to: 3, insert: '/' }, selection: { anchor: 1 }, userEvent: 'input.type' }); });
    await opens(cm());
  });

  it('a menu closed because the caret moved away marks no word: the "/word" it landed after still opens it (review minor 3b)', async () => {
    await openIn('/ti\n\n', 'rich');
    act(() => { cm().dispatch({ selection: { anchor: 5 } }); });
    type(cm(), '/ca');
    await opens(cm());
    act(() => { cm().dispatch({ selection: { anchor: 3 }, userEvent: 'select.pointer' }); });
    await waitFor(() => { expect(completionStatus(cm().state)).toBeNull(); });
    type(cm(), 'm');
    await waitFor(() => { expect(labels(cm())).toEqual(['Timeline']); });
  });

  it('puts a block inside a section after the paragraph holding the caret, never inside a tag', async () => {
    const text = '[section tone="soft"]\nBody line.\n[/section]';
    await openIn(text, 'rich');
    act(() => { cm().dispatch({ selection: { anchor: 32 } }); });
    type(cm(), ' /contact');
    await waitFor(() => { expect(labels(cm())).toEqual(['Contact form']); });
    await accept();
    expect(doc()).toBe('[section tone="soft"]\nBody line. \n\n[contact]\n\n[/section]');
  });
});

describe('the slash menu: any script', () => {
  const TITLES: Record<string, string> = {
    'shortcode.timeline.label': 'Línea de tiempo', 'shortcode.features.label': '功能列表', 'editor.insert.group.blocks': 'Bloques',
    'editor.insert.group.content': 'Contenido'
  };
  const host = { t: (key: string) => TITLES[key] ?? key, media: { peek: () => undefined, load: () => Promise.resolve(null) }, editCard: () => undefined, deleted: () => undefined, upload: () => undefined };
  const picked: Array<[string, string]> = [];
  const run = (command: { id: string }, range: { text: string }) => { picked.push([command.id, range.text]); };
  function mount() {
    const view = new EditorView({
      parent: document.body,
      state: EditorState.create({ doc: '', extensions: [history(), autocompletion(), writeModeSetup('rich', () => richExtensions(host, run))] })
    });
    return view;
  }

  it.each([['/lí', 'Línea de tiempo'], ['/LINEA', 'Línea de tiempo'], ['/功能', '功能列表']])('%s filters to %s and inserts it', async (query, title) => {
    picked.length = 0;
    const view = mount();
    type(view, query);
    await waitFor(() => { expect(labels(view)).toEqual([title]); });
    await act(async () => { await new Promise((r) => setTimeout(r, 120)); acceptCompletion(view); });
    expect(picked).toEqual([[title === '功能列表' ? 'features' : 'timeline', query]]);
    view.destroy();
  });
});
