import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { acceptCompletion, completionStatus, currentCompletions } from '@codemirror/autocomplete';
import { markdownLanguage } from '@codemirror/lang-markdown';
import { EditorView } from '@codemirror/view';
import { create } from '../../../../src/editor.js';
import { WRITE_MODE_KEY_PREFIX } from '../../../../src/admin/editor/rich/writeModeSetting';
import { cm, offerRich, open, resetState, restoreWindow, server, state } from '../harness';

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

  it('choosing removes the slash text and opens the form, which inserts on its own lines', async () => {
    await openIn('Intro.\n\n', 'rich');
    act(() => { cm().dispatch({ selection: { anchor: 8 } }); });
    type(cm(), '/sect');
    await waitFor(() => { expect(labels(cm())).toEqual(['Section']); });
    await accept();
    expect(doc()).toBe('Intro.\n\n');
    const form = await screen.findByRole('dialog', { name: 'Insert Section' });
    await userEvent.click(within(form).getByRole('button', { name: 'Save' }));
    await waitFor(() => { expect(doc()).toMatch(/^Intro\.\n\n\[section/); });
    expect(doc()).not.toMatch(/(^|\s)\/sect/);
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
