import { act, fireEvent, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { deleteCharBackward } from '@codemirror/commands';
import { EditorSelection, EditorState, StateEffect } from '@codemirror/state';
import { EditorView } from '@codemirror/view';
import { cardAt, scanCards } from '../../../../src/admin/editor/rich/cardScan';
import { WRITE_MODE_KEY_PREFIX } from '../../../../src/admin/editor/rich/writeModeSetting';
import { cm, lastRequest, offerRich, open, resetState, restoreWindow, server, state } from '../harness';

beforeAll(() => { server.listen({ onUnhandledFrame: 'error' }); });
afterEach(() => { server.resetHandlers(); restoreWindow(); vi.restoreAllMocks(); });
afterAll(() => { server.close(); });
beforeEach(() => { resetState(); window.localStorage.clear(); });

const KEY = `${WRITE_MODE_KEY_PREFIX}http://pressroom.test/pressroom`;
const HERO = '[hero side="right"]\nWelcome\n[/hero]';
const CONTACT = '[contact]';
const SUBPAGES = '[subpages]';
const ready = () => screen.findByDisplayValue('Rome trip');
const doc = () => cm().state.doc.toString();
const head = () => cm().state.selection.main.head;

/** Opens the entry holding `text` in `mode` (Rich offered), the editor not focused. */
async function openIn(text: string, mode: 'rich' | 'source' = 'rich') {
  window.localStorage.setItem(KEY, mode);
  offerRich();
  state.entry['text'] = text;
  open('/weblogs/alpha/entries/e1');
  await ready();
  expect(doc()).toBe(text);
}
const openRich = (text: string) => openIn(text, 'rich');

const card = (name: string) => {
  const el = document.querySelector<HTMLElement>(`.rich-card[data-block="${name}"]`);
  if (el === null) throw new Error(`no ${name} card`);
  return el;
};
/** The caret in the editor's text at `pos`, with the editor focused (as after a click there). */
function caretAt(pos: number) {
  act(() => { cm().focus(); cm().dispatch({ selection: { anchor: pos } }); });
}
const focusedBlock = () => (document.activeElement as HTMLElement | null)?.getAttribute('data-block') ?? null;
const inText = () => document.activeElement === cm().contentDOM;
type Spy = { mock: { calls: unknown[][] } };
const dispatched = (spy: Spy) => spy.mock.calls.length;
/** Dispatches Rich made: a Rich write (input.rich) or a focus move (a scroll effect). CodeMirror's own composition and DOM-selection transactions are neither. */
const richDispatches = (spy: Spy) => spy.mock.calls.filter(([spec]) => {
  const s = spec as { effects?: unknown; userEvent?: string };
  return (Array.isArray(s.effects) ? s.effects.length > 0 : s.effects !== undefined) || s.userEvent === 'input.rich';
}).length;
const cardRange = (text: string, name: string) => {
  const spec = scanCards(text).cards.find((c) => c.name === name);
  if (spec === undefined) throw new Error(`no ${name}`);
  return spec;
};

/**
 * jsdom has no layout, so CodeMirror's vertical movement jumps to the document's ends. Up and down become one document
 * line at the same column (as in a paragraph that does not wrap); the browser test holds the real movement.
 */
function verticalByLine() {
  vi.spyOn(cm(), 'moveVertically').mockImplementation((range, forward) => {
    const { doc } = cm().state;
    const line = doc.lineAt(range.head);
    const next = doc.line(Math.min(doc.lines, Math.max(1, line.number + (forward ? 1 : -1))));
    return EditorSelection.cursor(Math.min(next.to, next.from + (range.head - line.from)));
  });
}

describe('the arrow keys step onto a card and past it', () => {
  const text = `Intro\n\n${CONTACT}\n\nEnd`;
  const c = cardRange(text, 'contact');

  it('down, then down again: onto the card, then to the line after it', async () => {
    await openRich(text);
    verticalByLine();
    caretAt(6);
    await userEvent.keyboard('{ArrowDown}');
    expect(document.activeElement).toBe(card('contact'));
    expect(head()).toBe(c.from);
    await userEvent.keyboard('{ArrowDown}');
    expect(inText()).toBe(true);
    expect(head()).toBe(c.to + 1);
    expect(doc()).toBe(text);
  });

  it('right, then right again, the same', async () => {
    await openRich(text);
    caretAt(6);
    await userEvent.keyboard('{ArrowRight}');
    expect(document.activeElement).toBe(card('contact'));
    await userEvent.keyboard('{ArrowRight}');
    expect(inText()).toBe(true);
    expect(head()).toBe(c.to + 1);
  });

  it('up and left from the line after it: onto the card, then to the line before it', async () => {
    await openRich(text);
    verticalByLine();
    caretAt(c.to + 1);
    await userEvent.keyboard('{ArrowUp}');
    expect(document.activeElement).toBe(card('contact'));
    await userEvent.keyboard('{ArrowUp}');
    expect(inText()).toBe(true);
    expect(head()).toBe(c.from - 1);

    caretAt(c.to + 1);
    await userEvent.keyboard('{ArrowLeft}');
    expect(document.activeElement).toBe(card('contact'));
    await userEvent.keyboard('{ArrowLeft}');
    expect(inText()).toBe(true);
    expect(head()).toBe(c.from - 1);
    expect(doc()).toBe(text);
  });

  it('a vertical move that would land past the card (a block widget has no line to land on) stops on it', async () => {
    await openRich(text);
    caretAt(6);
    vi.spyOn(cm(), 'moveVertically').mockReturnValue(EditorSelection.cursor(c.to + 2));
    await userEvent.keyboard('{ArrowDown}');
    expect(document.activeElement).toBe(card('contact'));
    caretAt(c.to + 1);
    vi.spyOn(cm(), 'moveVertically').mockReturnValue(EditorSelection.cursor(2));
    await userEvent.keyboard('{ArrowUp}');
    expect(document.activeElement).toBe(card('contact'));
    // A move that stays short of the card (or goes the other way) is the editor's.
    caretAt(2);
    vi.spyOn(cm(), 'moveVertically').mockReturnValue(EditorSelection.cursor(4));
    await userEvent.keyboard('{ArrowDown}');
    expect(inText()).toBe(true);
    expect(doc()).toBe(text);
  });

  it('two adjacent cards are two steps', async () => {
    const two = `${CONTACT}\n${SUBPAGES}`;
    await openRich(two);
    verticalByLine();
    // The caret on the first card's first position, the editor focused: the card takes focus (review I-1).
    caretAt(0);
    await act(async () => { await Promise.resolve(); });
    expect(focusedBlock()).toBe('contact');
    await userEvent.keyboard('{ArrowDown}');
    expect(focusedBlock()).toBe('subpages');
    await userEvent.keyboard('{ArrowUp}');
    expect(focusedBlock()).toBe('contact');
    await userEvent.keyboard('{ArrowRight}');
    expect(focusedBlock()).toBe('subpages');
    await userEvent.keyboard('{ArrowLeft}');
    expect(focusedBlock()).toBe('contact');
    expect(doc()).toBe(two);
  });

  it('at the document start and end the card stays focused', async () => {
    await openRich(CONTACT);
    verticalByLine();
    caretAt(0);
    await userEvent.keyboard('{ArrowDown}');
    expect(focusedBlock()).toBe('contact');
    for (const key of ['{ArrowDown}', '{ArrowRight}', '{ArrowUp}', '{ArrowLeft}']) {
      await userEvent.keyboard(key);
      expect(focusedBlock()).toBe('contact');
    }
    expect(doc()).toBe(CONTACT);
  });

  it('ordinary text keeps its arrows: a caret in a paragraph moves as it did', async () => {
    await openRich(`Hello\n\n${CONTACT}`);
    caretAt(2);
    await userEvent.keyboard('{ArrowRight}');
    expect(head()).toBe(3);
    expect(inText()).toBe(true);
    await userEvent.keyboard('{ArrowLeft}{ArrowLeft}');
    expect(head()).toBe(1);
  });
});

describe('on a focused card', () => {
  const original = `Intro\n\n[cta href="https://example.com" label="Go"]\n\n${HERO}\n\nOutro`;

  async function focusHero() {
    await openRich(original);
    act(() => { card('hero').focus(); });
    expect(focusedBlock()).toBe('hero');
  }

  it('Enter opens its form', async () => {
    await focusHero();
    await userEvent.keyboard('{Enter}');
    expect(await screen.findByRole('dialog', { name: 'Edit Hero banner' })).toBeInTheDocument();
    expect(doc()).toBe(original);
  });

  it('Alt+Up and Alt+Down move it and it keeps focus', async () => {
    await focusHero();
    await userEvent.keyboard('{Alt>}{ArrowUp}{/Alt}');
    const moved = `Intro\n\n${HERO}\n\n[cta href="https://example.com" label="Go"]\n\nOutro`;
    expect(doc()).toBe(moved);
    expect(focusedBlock()).toBe('hero');
    await userEvent.keyboard('{Alt>}{ArrowDown}{/Alt}');
    expect(doc()).toBe(original);
    expect(focusedBlock()).toBe('hero');
    // The last place of the cards still has a paragraph after it: it moves below it.
    await userEvent.keyboard('{Alt>}{ArrowDown}{/Alt}');
    expect(doc()).toBe(`Intro\n\n[cta href="https://example.com" label="Go"]\n\nOutro\n\n${HERO}`);
    await userEvent.keyboard('{Alt>}{ArrowDown}{/Alt}');
    expect(focusedBlock()).toBe('hero');
  });

  it('Delete removes it and the neighbour has focus; Ctrl+Z restores it', async () => {
    await focusHero();
    await userEvent.keyboard('{Alt>}{ArrowUp}{/Alt}');
    const moved = doc();
    await userEvent.keyboard('{Delete}');
    expect(doc()).not.toContain('[hero');
    expect(focusedBlock()).toBe('cta');
    await userEvent.keyboard('{Control>}z{/Control}');
    expect(doc()).toBe(moved);
    expect(focusedBlock()).toBe('hero');
    // Redo with both spellings, and one more undo then redo to be sure each is bound.
    await userEvent.keyboard('{Control>}{Shift>}z{/Shift}{/Control}');
    expect(doc()).not.toContain('[hero');
    await userEvent.keyboard('{Control>}z{/Control}');
    expect(doc()).toBe(moved);
    await userEvent.keyboard('{Control>}y{/Control}');
    expect(doc()).not.toContain('[hero');
  });

  it('Backspace removes it as Delete does', async () => {
    await focusHero();
    await userEvent.keyboard('{Backspace}');
    expect(doc()).not.toContain('[hero');
    expect(doc()).toContain('Outro');
  });

  it('Tab moves to the card\'s own buttons, and Enter on a button is the button\'s, not the card\'s', async () => {
    await focusHero();
    await userEvent.keyboard('{Tab}');
    const active = document.activeElement as HTMLElement;
    expect(active.tagName).toBe('BUTTON');
    expect(card('hero').contains(active)).toBe(true);
    const form = screen.queryByRole('dialog');
    expect(form).toBeNull();
    await userEvent.keyboard('{Delete}');
    expect(doc()).toBe(original);
  });

  it('Ctrl+S, Ctrl+Enter, Ctrl+/ and Ctrl+E are left to the page, Ctrl+C changes nothing', async () => {
    await focusHero();
    await userEvent.keyboard('{Control>}s{/Control}');
    await screen.findByText('Draft saved');
    expect(state.requests.filter((r) => r.method === 'PATCH')).toHaveLength(1);
    expect(lastRequest('PATCH')).toBeDefined();
    for (const chord of ['{Control>}c{/Control}', '{Meta>}x{/Meta}', '{Alt>}q{/Alt}']) {
      await userEvent.keyboard(chord);
    }
    expect(doc()).toBe(original);
    expect(focusedBlock()).toBe('hero');
  });

  it('Ctrl+E toggles the mode from a card and keyboard focus stays in the editor, the caret where the card was (review I-5)', async () => {
    await openRich(original);
    // Focused as the keys and the mouse focus a card: the caret on its first position, DOM focus on its root.
    fireEvent.mouseDown(card('hero').querySelector('.rich-card-summary') as HTMLElement, { button: 0 });
    expect(focusedBlock()).toBe('hero');
    await userEvent.keyboard('{Control>}e{/Control}');
    expect(document.querySelector('.rich-card')).toBeNull();
    expect(doc()).toBe(original);
    expect(document.activeElement).toBe(cm().contentDOM);
    expect(head()).toBe(original.indexOf('[hero'));
  });

  it('Ctrl+A selects the whole text in the editor, as from text (review minor 4)', async () => {
    await focusHero();
    await userEvent.keyboard('{Control>}a{/Control}');
    expect(cm().state.selection.main.from).toBe(0);
    expect(cm().state.selection.main.to).toBe(original.length);
    expect(document.activeElement).toBe(cm().contentDOM);
    expect(doc()).toBe(original);
  });
});

describe('Backspace and Delete next to a card', () => {
  const original = `Intro\n\n${HERO}\n\nEnd`;
  const c = cardRange(original, 'hero');

  it('Backspace at the start of the line after a card first focuses it, the second press deletes it', async () => {
    await openRich(original);
    caretAt(c.to + 1);
    await userEvent.keyboard('{Backspace}');
    expect(document.activeElement).toBe(card('hero'));
    expect(doc()).toBe(original);
    await userEvent.keyboard('{Backspace}');
    expect(doc()).not.toContain('[hero');
  });

  it('Delete at the end of the line before a card likewise', async () => {
    await openRich(original);
    caretAt(c.from - 1);
    await userEvent.keyboard('{Delete}');
    expect(document.activeElement).toBe(card('hero'));
    expect(doc()).toBe(original);
    await userEvent.keyboard('{Delete}');
    expect(doc()).not.toContain('[hero');
  });

  it('elsewhere Backspace and Delete are the editor\'s own', async () => {
    await openRich(original);
    caretAt(3);
    await userEvent.keyboard('{Backspace}');
    expect(doc()).toBe(original.slice(0, 2) + original.slice(3));
    caretAt(doc().length);
    await userEvent.keyboard('{Backspace}');
    expect(doc().endsWith('En')).toBe(true);
    caretAt(0);
    await userEvent.keyboard('{Backspace}');
    expect(doc().startsWith('In')).toBe(true);
  });

  it('a selection is deleted as text, not taken for the card', async () => {
    await openRich(original);
    act(() => { cm().focus(); cm().dispatch({ selection: { anchor: c.to + 1, head: c.to + 3 } }); });
    await userEvent.keyboard('{Backspace}');
    expect(document.querySelector('.rich-card[data-block="hero"]')).not.toBeNull();
    expect(doc()).toContain('[/hero]');
  });
});

describe('the caret on a drawn block\'s edge with the editor focused (review I-1)', () => {
  const settle = () => act(async () => { await Promise.resolve(); });
  const SECTION_TEXT = 'Intro.\n\n[section tone="soft"]\nBody\n[/section]\n\nEnd';
  const topBar = () => document.querySelector<HTMLElement>('.rich-band') as HTMLElement;

  it('focus arriving in the editor on a page that starts with a card focuses the card; a letter then starts a paragraph after it', async () => {
    const original = `${HERO}\n\nPara`;
    await openRich(original);
    expect(head()).toBe(0);
    act(() => { cm().contentDOM.focus(); });
    await settle();
    expect(focusedBlock()).toBe('hero');
    await userEvent.keyboard('x');
    expect(doc()).toBe(`${HERO}\n\nx\n\nPara`);
  });

  it('undo from text that puts the caret back on a card focuses the card, and the next letter does not dissolve it', async () => {
    const original = `Intro.\n\n${CONTACT}\n\nEnd`;
    await openRich(original);
    fireEvent.mouseDown(card('contact').querySelector('.rich-card-summary') as HTMLElement, { button: 0 });
    await userEvent.keyboard('y');
    expect(inText()).toBe(true);
    await userEvent.keyboard('{Control>}z{/Control}');
    await settle();
    expect(doc()).toBe(original);
    expect(focusedBlock()).toBe('contact');
    await userEvent.keyboard('z');
    expect(doc()).toBe(`Intro.\n\n${CONTACT}\n\nz\n\nEnd`);
  });

  it('a caret left on a top bar\'s end (as undo leaves it) focuses the bar, and no Backspace there orphans the closer', async () => {
    await openRich(SECTION_TEXT);
    const barEnd = SECTION_TEXT.indexOf('\nBody');
    // Before the focus move lands, CodeMirror's own Backspace would delete the opener line alone: the guard refuses it.
    act(() => { cm().focus(); cm().dispatch({ selection: { anchor: barEnd } }); deleteCharBackward(cm()); });
    expect(doc()).toBe(SECTION_TEXT);
    await settle();
    expect(document.activeElement).toBe(topBar());
  });

  it('a whole-text replacement (the seam, a restored draft) that leaves the caret on a card with the editor focused focuses it', async () => {
    await openRich('Plain text.');
    caretAt(0);
    act(() => { cm().dispatch({ changes: { from: 0, to: cm().state.doc.length, insert: `${CONTACT}\n\nAfter` } }); });
    await settle();
    expect(focusedBlock()).toBe('contact');
  });

  it('a programmatic caret move while focus is elsewhere (the title) leaves focus where it is', async () => {
    await openRich(`Intro.\n\n${CONTACT}`);
    const title = screen.getByDisplayValue('Rome trip');
    act(() => { title.focus(); cm().dispatch({ selection: { anchor: doc().indexOf('[') } }); });
    await settle();
    expect(document.activeElement).toBe(title);
  });

  it('switching to Rich with the caret on a block\'s first position (not inside) focuses the card when the editor had focus', async () => {
    const original = `Intro\n\n${HERO}\n\nEnd`;
    await openIn(original, 'source');
    act(() => { cm().focus(); cm().dispatch({ selection: { anchor: original.indexOf('[hero') } }); });
    await userEvent.keyboard('{Control>}e{/Control}');
    await settle();
    expect(document.activeElement).toBe(card('hero'));
  });

  it('Backspace at a card\'s last position, and Delete at its first, focus it (the first press selects)', async () => {
    const original = `Intro\n\n${HERO}\n\nEnd`;
    const c = cardRange(original, 'hero');
    await openRich(original);
    act(() => { cm().focus(); cm().dispatch({ selection: { anchor: c.to }, userEvent: 'input.type' }); });
    await userEvent.keyboard('{Backspace}');
    expect(document.activeElement).toBe(card('hero'));
    expect(doc()).toBe(original);
    // Back in the text first (focus arriving on the card's edge would focus the card by itself).
    caretAt(0);
    await settle();
    act(() => { cm().dispatch({ selection: { anchor: c.from }, userEvent: 'input.type' }); });
    await userEvent.keyboard('{Delete}');
    expect(document.activeElement).toBe(card('hero'));
    expect(doc()).toBe(original);
  });

  for (const chord of ['{Control>}{Backspace}{/Control}', '{Shift>}{Backspace}{/Shift}', '{Alt>}{Backspace}{/Alt}']) {
    it(`${chord} at the start of the line after a card focuses it and changes nothing`, async () => {
      const original = `Intro\n\n${HERO}\nEnd`;
      await openRich(original);
      caretAt(cardRange(original, 'hero').to + 1);
      await userEvent.keyboard(chord);
      expect(document.activeElement).toBe(card('hero'));
      expect(doc()).toBe(original);
    });
  }

  for (const chord of ['{Control>}{Delete}{/Control}', '{Alt>}{Delete}{/Alt}', '{Shift>}{Delete}{/Shift}']) {
    it(`${chord} at the end of the line before a card focuses it and changes nothing`, async () => {
      const original = `Intro\n${HERO}\n\nEnd`;
      await openRich(original);
      caretAt(cardRange(original, 'hero').from - 1);
      await userEvent.keyboard(chord);
      expect(document.activeElement).toBe(card('hero'));
      expect(doc()).toBe(original);
    });
  }

  it('Ctrl+Backspace at the start of a section\'s first body line focuses the top bar and changes nothing', async () => {
    await openRich(SECTION_TEXT);
    caretAt(SECTION_TEXT.indexOf('Body'));
    await userEvent.keyboard('{Control>}{Backspace}{/Control}');
    expect(document.activeElement).toBe(topBar());
    expect(doc()).toBe(SECTION_TEXT);
  });
});

describe('a held key on a focused card or bar (review I-4)', () => {
  const repeat = (target: Element, key: string) => fireEvent.keyDown(target, { key, repeat: true });

  it('a repeated Backspace, Delete or Enter does nothing: only a fresh press acts', async () => {
    const original = `Intro\n\n${HERO}\n\nEnd`;
    await openRich(original);
    act(() => { card('hero').focus(); });
    for (const key of ['Backspace', 'Delete', 'Enter']) {
      expect(repeat(card('hero'), key)).toBe(false);
    }
    expect(doc()).toBe(original);
    expect(screen.queryByRole('dialog')).toBeNull();
    expect(focusedBlock()).toBe('hero');
    await userEvent.keyboard('{Backspace}');
    expect(doc()).not.toContain('[hero');
  });

  it('on a section\'s top bar, a repeated Backspace leaves the section', async () => {
    const original = 'Intro.\n\n[section tone="soft"]\nBody\n[/section]\n\nEnd';
    await openRich(original);
    caretAt(original.indexOf('Body'));
    await userEvent.keyboard('{Backspace}');
    const bar = document.activeElement as HTMLElement;
    expect(bar.classList.contains('rich-band')).toBe(true);
    repeat(bar, 'Backspace');
    repeat(bar, 'Backspace');
    expect(doc()).toBe(original);
  });
});

describe('typing and pasting on a focused card', () => {
  const type = (key: string, init: KeyboardEventInit = {}) => {
    const target = document.activeElement as HTMLElement;
    return fireEvent.keyDown(target, { key, ...init });
  };

  it('a character starts a paragraph after the card and the caret follows it', async () => {
    const original = `Intro\n\n${HERO}\n\nOutro`;
    await openRich(original);
    act(() => { card('hero').focus(); });
    await userEvent.keyboard('x');
    expect(doc()).toBe(`Intro\n\n${HERO}\n\nx\n\nOutro`);
    expect(inText()).toBe(true);
    expect(head()).toBe(`Intro\n\n${HERO}\n\nx`.length);
    // The card's own lines are what they were.
    expect(doc().slice(7, 7 + HERO.length)).toBe(HERO);
  });

  it('a card directly followed by another card gets its paragraph between them', async () => {
    await openRich(`${CONTACT}\n${SUBPAGES}`);
    act(() => { card('contact').focus(); });
    await userEvent.keyboard('é');
    expect(doc()).toBe(`${CONTACT}\n\né\n\n${SUBPAGES}`);
    expect(card('subpages')).toBeInTheDocument();
  });

  it('the last card of the document', async () => {
    await openRich(`Intro\n\n${CONTACT}`);
    act(() => { card('contact').focus(); });
    await userEvent.keyboard('Z');
    expect(doc()).toBe(`Intro\n\n${CONTACT}\n\nZ`);
    expect(head()).toBe(doc().length);
  });

  it('a letter is one undo step', async () => {
    const original = `Intro\n\n${CONTACT}`;
    await openRich(original);
    act(() => { card('contact').focus(); });
    await userEvent.keyboard('Z');
    await userEvent.keyboard('{Control>}z{/Control}');
    expect(doc()).toBe(original);
  });

  it('modified keys, dead keys, composition input and non-characters write nothing', async () => {
    const original = `Intro\n\n${CONTACT}`;
    await openRich(original);
    act(() => { card('contact').focus(); });
    const dispatch = vi.spyOn(cm(), 'dispatch');
    type('c', { ctrlKey: true });
    type('c', { metaKey: true });
    type('c', { altKey: true });
    type('Dead');
    type('Process');
    type('a', { isComposing: true });
    type('F5');
    type('Shift');
    type('Escape');
    expect(doc()).toBe(original);
    expect(dispatched(dispatch)).toBe(0);
    Object.defineProperty(cm(), 'composing', { configurable: true, get: () => true });
    type('a');
    type('Backspace');
    type('Enter');
    type('ArrowDown');
    expect(doc()).toBe(original);
    expect(dispatched(dispatch)).toBe(0);
    expect(focusedBlock()).toBe('contact');
  });

  it('a space is not a paragraph, but AltGr characters are', async () => {
    const original = `Intro\n\n${CONTACT}`;
    await openRich(original);
    act(() => { card('contact').focus(); });
    expect(type(' ')).toBe(false);
    expect(doc()).toBe(original);
    const altGraph = (key: string) => {
      const event = new KeyboardEvent('keydown', { key, ctrlKey: true, altKey: true, bubbles: true, cancelable: true });
      Object.defineProperty(event, 'getModifierState', { value: (name: string) => name === 'AltGraph' });
      return document.activeElement?.dispatchEvent(event);
    };
    altGraph('@');
    expect(doc()).toBe(`${original}\n\n@`);
  });

  it('a paste puts the clipboard text after the card', async () => {
    const original = `Intro\n\n${HERO}\n\nOutro`;
    await openRich(original);
    act(() => { card('hero').focus(); });
    const paste = (text: string) => fireEvent.paste(document.activeElement as HTMLElement, { clipboardData: { getData: (type: string) => (type === 'text/plain' ? text : ''), files: [] } });
    // Nothing as plain text (an image, HTML only): nothing lands in the surrounding content either.
    expect(paste('')).toBe(false);
    expect(doc()).toBe(original);
    expect(paste('Line one\r\nLine two')).toBe(false);
    expect(doc()).toBe(`Intro\n\n${HERO}\n\nLine one\nLine two\n\nOutro`);
    expect(head()).toBe(`Intro\n\n${HERO}\n\nLine one\nLine two`.length);
    expect(inText()).toBe(true);
  });

  it('does nothing while read-only', async () => {
    await openRich(`Intro\n\n${CONTACT}`);
    act(() => { card('contact').focus(); });
    const text = doc();
    act(() => { cm().dispatch({ effects: StateEffect.appendConfig.of(EditorState.readOnly.of(true)) }); });
    await userEvent.keyboard('Z');
    await userEvent.keyboard('{Delete}');
    await userEvent.keyboard('{Alt>}{ArrowUp}{/Alt}');
    expect(doc()).toBe(text);
  });
});

describe('files dropped or pasted on a card (review I-6)', () => {
  const original = `Intro\n\n${HERO}\n\nEnd`;
  const image = () => new File(['x'], 'p.png', { type: 'image/png' });
  // The image after the card, then the caret's own empty paragraph line between blank lines (re-review N-3).
  const withImage = `Intro\n\n${HERO}\n\n[image id="up1"]\n\n\n\nEnd`;
  const uploads = () => state.requests.length;

  it('a file dragged over a card may be dropped there, and an image dropped on it is uploaded and goes in after the card', async () => {
    await openRich(original);
    expect(fireEvent.dragOver(card('hero'), { dataTransfer: { types: ['Files'], files: [] } })).toBe(false);
    // Text dragged from elsewhere is not the card's: the browser's own (no drop target there).
    expect(fireEvent.dragOver(card('hero'), { dataTransfer: { types: ['text/plain'], files: [] } })).toBe(true);
    expect(fireEvent.drop(card('hero'), { dataTransfer: { types: ['Files'], files: [image()] } })).toBe(false);
    await waitFor(() => { expect(doc()).toBe(withImage); });
  });

  it('a dropped file that is not an image is taken (the browser would open it in the tab) and uploads nothing', async () => {
    await openRich(original);
    const before = uploads();
    expect(fireEvent.drop(card('hero'), { dataTransfer: { types: ['Files'], files: [new File(['%PDF'], 'cv.pdf', { type: 'application/pdf' })] } })).toBe(false);
    await act(async () => { await Promise.resolve(); });
    expect(doc()).toBe(original);
    expect(uploads()).toBe(before);
  });

  it('an image pasted on a focused card is uploaded and goes in after the card, not swallowed', async () => {
    await openRich(original);
    fireEvent.mouseDown(card('hero').querySelector('.rich-card-summary') as HTMLElement, { button: 0 });
    expect(fireEvent.paste(card('hero'), { clipboardData: { getData: () => '', files: [image()] } })).toBe(false);
    await waitFor(() => { expect(doc()).toBe(withImage); });
  });
});

describe('a composition next to a card', () => {
  it('on the line after a card leaves the card alone', async () => {
    const original = `${HERO}\n\nEnd`;
    await openRich(original);
    const c = cardRange(original, 'hero');
    caretAt(c.to + 1);
    Object.defineProperty(cm(), 'composing', { configurable: true, get: () => true });
    const dispatch = vi.spyOn(cm(), 'dispatch');
    // What CodeMirror dispatches as the composed text arrives, at the start of the line after the card.
    act(() => { cm().dispatch({ changes: { from: c.to + 1, insert: 'あ' }, selection: { anchor: c.to + 2 }, userEvent: 'input.type.compose' }); });
    act(() => { cm().dispatch({ changes: { from: c.to + 1, to: c.to + 2, insert: '愛' }, selection: { anchor: c.to + 2 }, userEvent: 'input.type.compose' }); });
    await act(async () => { await Promise.resolve(); });
    expect(richDispatches(dispatch)).toBe(0);
    expect(doc()).toBe(`${HERO}\n愛\nEnd`);
    expect(doc().slice(c.from, c.to)).toBe(HERO);
    expect(card('hero')).toBeInTheDocument();
  });
});

describe('the mouse', () => {
  const original = `Intro\n\n${HERO}\n\nEnd`;
  const c = cardRange(original, 'hero');

  it('a click near a card\'s edge focuses the card and leaves no caret on its line', async () => {
    await openRich(original);
    act(() => { cm().focus(); });
    // What CodeMirror dispatches for a pointer selection landing at the card's last position.
    act(() => { cm().dispatch({ selection: { anchor: c.to }, userEvent: 'select.pointer' }); });
    await waitFor(() => { expect(document.activeElement).toBe(card('hero')); });
    expect(head()).toBe(c.from);
    expect(cm().state.selection.main.empty).toBe(true);
    expect(doc()).toBe(original);
    expect(card('hero')).toBeInTheDocument();
  });

  it('a keyboard or pointer selection elsewhere is left alone', async () => {
    await openRich(original);
    act(() => { cm().focus(); cm().dispatch({ selection: { anchor: 2 }, userEvent: 'select.pointer' }); });
    await act(async () => { await Promise.resolve(); });
    expect(inText()).toBe(true);
    expect(head()).toBe(2);
    // A range ending in a card is a selection, not a cursor.
    act(() => { cm().dispatch({ selection: { anchor: 2, head: c.to }, userEvent: 'select.pointer' }); });
    await act(async () => { await Promise.resolve(); });
    expect(inText()).toBe(true);
  });

  it('a card shown as text keeps the caret the author put in it', async () => {
    await openRich(original);
    await userEvent.click(card('hero').querySelector('button[data-action="more"]') as HTMLElement);
    await userEvent.click(screen.getByRole('menuitem', { name: 'Edit as text: Hero banner' }));
    act(() => { cm().dispatch({ selection: { anchor: c.from + 3 }, userEvent: 'select.pointer' }); });
    await act(async () => { await Promise.resolve(); });
    expect(document.querySelector('.rich-card[data-block="hero"]')).toBeNull();
    expect(head()).toBe(c.from + 3);
    expect(inText()).toBe(true);
  });

  it('a mousedown on a card body focuses it, and one on a button leaves the button its own', async () => {
    await openRich(original);
    fireEvent.mouseDown(card('hero').querySelector('.rich-card-summary') as HTMLElement, { button: 0 });
    expect(document.activeElement).toBe(card('hero'));
    expect(head()).toBe(c.from);
    caretAt(0);
    fireEvent.mouseDown(card('hero').querySelector('button[data-action="down"]') as HTMLElement, { button: 0 });
    expect(head()).toBe(0);
    expect(doc()).toBe(original);
  });

  it('a mousedown on a card does nothing while composing', async () => {
    await openRich(original);
    caretAt(0);
    Object.defineProperty(cm(), 'composing', { configurable: true, get: () => true });
    fireEvent.mouseDown(card('hero').querySelector('.rich-card-summary') as HTMLElement, { button: 0 });
    expect(head()).toBe(0);
  });
});

describe('switching to Rich with the caret inside a card\'s text', () => {
  const original = `Intro\n\n${HERO}\n\nEnd`;
  const at = original.indexOf('Welcome') + 3;

  it('with Ctrl+E from the editor focuses that card, drawn as a card', async () => {
    await openIn(original, 'source');
    act(() => { cm().focus(); cm().dispatch({ selection: { anchor: at } }); });
    await userEvent.keyboard('{Control>}e{/Control}');
    expect(document.activeElement).toBe(card('hero'));
    expect(head()).toBe(cardRange(original, 'hero').from);
    expect(doc()).toBe(original);
  });

  it('with the radio the card is drawn and focus stays on the control', async () => {
    await openIn(original, 'source');
    act(() => { cm().focus(); cm().dispatch({ selection: { anchor: at } }); });
    await userEvent.click(screen.getByRole('radio', { name: 'Rich' }));
    expect(card('hero')).toBeInTheDocument();
    expect(head()).toBe(cardRange(original, 'hero').from);
    expect(document.activeElement).toBe(screen.getByRole('radio', { name: 'Rich' }));
  });

  it('a caret outside any card, and a selection, are left as they were', async () => {
    await openIn(original, 'source');
    act(() => { cm().focus(); cm().dispatch({ selection: { anchor: 2 } }); });
    await userEvent.keyboard('{Control>}e{/Control}');
    expect(head()).toBe(2);
    await userEvent.keyboard('{Control>}e{/Control}');
    act(() => { cm().focus(); cm().dispatch({ selection: { anchor: at, head: at + 2 } }); });
    await userEvent.keyboard('{Control>}e{/Control}');
    expect(cm().state.selection.main.from).toBe(at);
    expect(cm().state.selection.main.to).toBe(at + 2);
  });
});

describe('a block that cannot be read is announced', () => {
  const original = 'Intro\n\n[faq]\nno closing tag\n\nEnd';
  /** The announcements dispatched so far (CodeMirror shows each in its live region). */
  const announcements = (spy: Spy) => spy.mock.calls
    .map(([spec]) => (spec as { effects?: StateEffect<unknown> | StateEffect<unknown>[] }).effects ?? [])
    .flatMap((e) => (Array.isArray(e) ? e : [e]))
    .filter((e) => e.is(EditorView.announce)).map((e) => e.value as string);
  const settle = () => act(async () => { await Promise.resolve(); });

  it('once when the caret arrives on its opener\'s line, not on every keystroke, and again on a new arrival', async () => {
    expect(scanCards(original).unparsed).toHaveLength(1);
    await openRich(original);
    const line = original.indexOf('[faq]');
    caretAt(0);
    const spy = vi.spyOn(cm(), 'dispatch');
    act(() => { cm().dispatch({ selection: { anchor: line + 2 } }); });
    await settle();
    expect(announcements(spy)).toHaveLength(1);
    expect(announcements(spy)[0]).toMatch(/block cannot be read/);
    expect(announcements(spy)[0]).toContain('Questions and answers');
    expect(cm().dom.querySelector('.cm-announced')?.textContent).toMatch(/cannot be read/);
    // Moving along the line and typing on it do not repeat it.
    act(() => { cm().dispatch({ selection: { anchor: line + 5 } }); });
    act(() => { cm().dispatch({ changes: { from: line + 5, insert: ' ' } }); });
    await settle();
    expect(announcements(spy)).toHaveLength(1);
    // Leaving and coming back says it again.
    act(() => { cm().dispatch({ selection: { anchor: 0 } }); });
    act(() => { cm().dispatch({ selection: { anchor: line + 1 } }); });
    await settle();
    expect(announcements(spy)).toHaveLength(2);
  });

  it('says nothing for a block that reads, and nothing while composing', async () => {
    await openRich(`Intro\n\n${CONTACT}\n\n[faq]\nx\n`);
    caretAt(0);
    const spy = vi.spyOn(cm(), 'dispatch');
    act(() => { cm().dispatch({ selection: { anchor: 3 } }); });
    act(() => { cm().dispatch({ selection: { anchor: 8 } }); });
    await settle();
    expect(announcements(spy)).toEqual([]);
    Object.defineProperty(cm(), 'composing', { configurable: true, get: () => true });
    act(() => { cm().dispatch({ selection: { anchor: doc().indexOf('[faq]') + 1 } }); });
    await settle();
    expect(announcements(spy)).toEqual([]);
  });

  it('Source does not announce', async () => {
    await openIn(original, 'source');
    const spy = vi.spyOn(cm(), 'dispatch');
    act(() => { cm().focus(); cm().dispatch({ selection: { anchor: original.indexOf('[faq]') + 1 } }); });
    await settle();
    expect(announcements(spy)).toEqual([]);
    expect(cardAt(scanCards(original), 3)).toBeNull();
  });
});

describe('copy and cut on a focused card', () => {
  const original = `Intro\n\n${HERO}\n\nOutro`;
  const clip = () => {
    const data: Record<string, string> = {};
    return { data, clipboardData: { setData: (type: string, value: string) => { data[type] = value; }, getData: (type: string) => data[type] ?? '' } };
  };

  it('copy puts the shortcode text on the clipboard and changes nothing', async () => {
    await openRich(original);
    act(() => { card('hero').focus(); });
    const { data, clipboardData } = clip();
    expect(fireEvent.copy(card('hero'), { clipboardData })).toBe(false);
    expect(data['text/plain']).toBe(HERO);
    expect(doc()).toBe(original);
    expect(focusedBlock()).toBe('hero');
  });

  it('cut copies it and removes the card as Delete does: one undo step, the notice, an exact restore', async () => {
    await openRich(original);
    act(() => { card('hero').focus(); });
    const { data, clipboardData } = clip();
    expect(fireEvent.cut(card('hero'), { clipboardData })).toBe(false);
    expect(data['text/plain']).toBe(HERO);
    expect(doc()).not.toContain('[hero');
    expect(document.getElementById('editorUndoNotice')?.textContent).toContain('Deleted');
    await userEvent.keyboard('{Control>}z{/Control}');
    expect(doc()).toBe(original);
  });

  it('no other key writes the clipboard, and a copy aimed at a button is the browser\'s', async () => {
    await openRich(original);
    act(() => { card('hero').focus(); });
    const { data, clipboardData } = clip();
    fireEvent.keyDown(card('hero'), { key: 'c', ctrlKey: true });
    fireEvent.keyDown(card('hero'), { key: 'x', ctrlKey: true });
    expect(data).toEqual({});
    const button = card('hero').querySelector('button[data-action="down"]') as HTMLElement;
    expect(fireEvent.copy(button, { clipboardData })).toBe(true);
    expect(data).toEqual({});
  });
});

describe('Add text above', () => {
  const item = () => screen.getByRole('menuitem', { name: 'Add text above: Hero banner' });

  it('the overflow item puts the caret on a new empty line above the first card, one undo step', async () => {
    const original = `${HERO}\n\nEnd`;
    await openRich(original);
    await userEvent.click(card('hero').querySelector('button[data-action="more"]') as HTMLElement);
    expect(item()).toHaveAttribute('data-action', 'above');
    expect(item().textContent).toBe('Add text above');
    await userEvent.click(item());
    expect(doc()).toBe(`\n\n${original}`);
    expect(head()).toBe(0);
    expect(inText()).toBe(true);
    await userEvent.keyboard('{Control>}z{/Control}');
    expect(doc()).toBe(original);
  });
});

describe('switching to Rich with the caret inside a card nested in a section', () => {
  const original = `[section tone="soft"]\nText\n\n${HERO}\n[/section]\n\nEnd`;
  const at = original.indexOf('Welcome') + 2;
  const from = original.indexOf('[hero');

  it('Ctrl+E focuses that card', async () => {
    await openIn(original, 'source');
    act(() => { cm().focus(); cm().dispatch({ selection: { anchor: at } }); });
    await userEvent.keyboard('{Control>}e{/Control}');
    expect(document.activeElement).toBe(card('hero'));
    expect(head()).toBe(from);
    expect(doc()).toBe(original);
  });

  it('the radio draws it and leaves focus on the control', async () => {
    await openIn(original, 'source');
    act(() => { cm().focus(); cm().dispatch({ selection: { anchor: at } }); });
    await userEvent.click(screen.getByRole('radio', { name: 'Rich' }));
    expect(card('hero')).toBeInTheDocument();
    expect(head()).toBe(from);
    expect(document.activeElement).toBe(screen.getByRole('radio', { name: 'Rich' }));
  });
});
