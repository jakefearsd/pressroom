import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { undo } from '@codemirror/commands';
import { deleteCard, duplicateCard, moveCard } from '../../../../src/admin/editor/rich/cardActions';
import { focusCardHolding } from '../../../../src/admin/editor/rich/cardFocus';
import { flattenCards, scanCards } from '../../../../src/admin/editor/rich/cardScan';
import { unitTree } from '../../../../src/admin/editor/rich/units';
import { WRITE_MODE_KEY_PREFIX } from '../../../../src/admin/editor/rich/writeModeSetting';
import { cm, offerRich, open, resetState, restoreWindow, server, state } from '../harness';

beforeAll(() => { server.listen({ onUnhandledFrame: 'error' }); });
afterEach(() => { server.resetHandlers(); restoreWindow(); vi.useRealTimers(); });
afterAll(() => { server.close(); });
beforeEach(() => { resetState(); window.localStorage.clear(); });

const KEY = `${WRITE_MODE_KEY_PREFIX}http://pressroom.test/pressroom`;
const HERO = '[hero side="right"]\nWelcome\n[/hero]';
const CONTACT = '[contact]';
const CTA = '[cta href="https://example.com/book" label="Book"]';
const ready = () => screen.findByDisplayValue('Rome trip');
const doc = () => cm().state.doc.toString();

/** Opens the entry in Rich (offered and stored) holding `text`. */
async function openRich(text: string) {
  window.localStorage.setItem(KEY, 'rich');
  offerRich();
  state.entry['text'] = text;
  open('/weblogs/alpha/entries/e1');
  await ready();
  expect(doc()).toBe(text);
}

const card = (name: string) => {
  const el = document.querySelector<HTMLElement>(`.rich-card[data-block="${name}"]`);
  if (el === null) throw new Error(`no ${name} card`);
  return el;
};
const button = (name: string, action: string) => {
  const el = card(name).querySelector<HTMLButtonElement>(`button[data-action="${action}"]`);
  if (el === null) throw new Error(`no ${action} button on ${name}`);
  return el;
};
/** The live region is always in the page; the notice is what it holds. */
const region = () => document.getElementById('editorUndoNotice');
const notice = () => (region()?.textContent === '' ? null : region());

/** The edit the pure action says for the card named `name` in the current document. */
function expectedDoc(action: 'up' | 'down' | 'duplicate' | 'delete', name: string): string {
  const state = cm().state;
  const text = state.doc.toString();
  const scan = scanCards(text);
  const spec = flattenCards(scan).find((c) => c.name === name);
  if (spec === undefined) throw new Error(`no ${name}`);
  const tree = unitTree(state, text.length);
  const edit = action === 'duplicate' ? duplicateCard(state, spec) : action === 'delete' ? deleteCard(state, scan, spec, tree)
    : moveCard(state, scan, spec, action === 'up' ? -1 : 1, tree);
  if (edit === null) throw new Error('not possible');
  return [...edit.changes].sort((a, b) => b.from - a.from).reduce((t, c) => t.slice(0, c.from) + c.insert + t.slice(c.to), text);
}

describe('the card actions row', () => {
  it('every button names the block', async () => {
    await openRich(`Intro\n\n${HERO}\n\nEnd`);
    const hero = within(card('hero'));
    for (const name of ['Edit Hero banner', 'Move Hero banner up', 'Move Hero banner down', 'Duplicate Hero banner',
      'Delete Hero banner', 'More actions for Hero banner']) {
      expect(hero.getByRole('button', { name })).toBeInTheDocument();
    }
    expect(button('hero', 'edit').textContent).toBe('Edit');
    await userEvent.click(hero.getByRole('button', { name: 'More actions for Hero banner' }));
    expect(hero.getByRole('menuitem', { name: 'Edit as text: Hero banner' })).toHaveAttribute('data-action', 'text');
  });

  it('the overflow item reads "Edit as text" and is named for the block', async () => {
    await openRich(`${HERO}`);
    await userEvent.click(button('hero', 'more'));
    const item = screen.getByRole('menuitem', { name: 'Edit as text: Hero banner' });
    expect(item.textContent).toBe('Edit as text');
  });

  it('a card with no form says "Edit as text" on its main button, which keeps data-action edit', async () => {
    await openRich(`${CTA}\n\n${HERO}`);
    const cta = button('cta', 'edit');
    expect(cta.textContent).toBe('Edit as text');
    expect(cta.getAttribute('aria-label')).toBe('Edit as text: Call to action');
    expect(button('hero', 'edit').textContent).toBe('Edit');
    expect(button('hero', 'edit').getAttribute('aria-label')).toBe('Edit Hero banner');
  });

  it('the label of a block with no message is its name, never a key', async () => {
    await openRich('[subpages]\n\n[hero side="right"]\nHi\n[/hero]');
    expect(card('subpages').querySelector('button[data-action="duplicate"]')?.getAttribute('aria-label')).toBe('Duplicate Child pages');
  });

  it('the overflow opens and closes, and Escape and an outside click close it', async () => {
    await openRich(`${CONTACT}\n\n${HERO}`);
    const more = button('contact', 'more');
    const menu = () => card('contact').querySelector<HTMLElement>('[role="menu"]');
    expect(more).toHaveAttribute('aria-expanded', 'false');
    expect(menu()?.hidden).toBe(true);
    await userEvent.click(more);
    expect(more).toHaveAttribute('aria-expanded', 'true');
    expect(menu()?.hidden).toBe(false);
    await userEvent.keyboard('{Escape}');
    expect(menu()?.hidden).toBe(true);
    expect(document.activeElement).toBe(more);
    await userEvent.click(more);
    await userEvent.click(document.body);
    expect(menu()?.hidden).toBe(true);
    expect(more).toHaveAttribute('aria-expanded', 'false');
  });

  it('a card\'s buttons are out of the page\'s Tab order until the card (or one of them) has focus (review minor 5)', async () => {
    await openRich(`Intro\n\n${CONTACT}\n\n${HERO}`);
    const tabbable = (name: string) => [...card(name).querySelectorAll<HTMLButtonElement>('.rich-card-actions button')]
      .filter((b) => b.tabIndex >= 0).map((b) => b.getAttribute('data-action'));
    expect(tabbable('contact')).toEqual([]);
    expect(tabbable('hero')).toEqual([]);
    act(() => { card('contact').focus(); });
    expect(tabbable('contact')).toEqual(['edit', 'up', 'down', 'duplicate', 'delete', 'more']);
    expect(tabbable('hero')).toEqual([]);
    act(() => { button('contact', 'delete').focus(); });
    expect(tabbable('contact')).toEqual(['edit', 'up', 'down', 'duplicate', 'delete', 'more']);
    act(() => { screen.getByDisplayValue('Rome trip').focus(); });
    expect(tabbable('contact')).toEqual([]);
  });

  it('the overflow\'s items move with the arrow keys, Home and End (review minor 6)', async () => {
    await openRich(`${CONTACT}\n\n${HERO}`);
    await userEvent.click(button('contact', 'more'));
    const asText = button('contact', 'text');
    const above = button('contact', 'above');
    expect(document.activeElement).toBe(asText);
    await userEvent.keyboard('{ArrowDown}');
    expect(document.activeElement).toBe(above);
    await userEvent.keyboard('{ArrowDown}');
    expect(document.activeElement).toBe(asText);
    await userEvent.keyboard('{ArrowUp}');
    expect(document.activeElement).toBe(above);
    await userEvent.keyboard('{Home}');
    expect(document.activeElement).toBe(asText);
    await userEvent.keyboard('{End}');
    expect(document.activeElement).toBe(above);
    expect(doc()).toBe(`${CONTACT}\n\n${HERO}`);
  });

  it('a focused card is described by its summary for a screen reader (review minor 13)', async () => {
    await openRich(`${CTA}\n\n${HERO}`);
    const described = (name: string) => {
      const id = card(name).getAttribute('aria-describedby') ?? '';
      return document.getElementById(id);
    };
    expect(described('cta')).toBe(card('cta').querySelector('.rich-card-summary'));
    expect(described('hero')).toBe(card('hero').querySelector('.rich-card-summary'));
    expect(described('hero')?.textContent).toContain('Welcome');
  });

  it('Tab away from an open overflow closes it', async () => {
    await openRich(`${CONTACT}\n\n${HERO}`);
    await userEvent.click(button('contact', 'more'));
    const menu = card('contact').querySelector<HTMLElement>('[role="menu"]');
    expect(menu?.hidden).toBe(false);
    fireEvent.focusOut(card('contact').querySelector('[data-action="text"]') as HTMLElement, { relatedTarget: document.body });
    expect(menu?.hidden).toBe(true);
  });

  it('focusing a card by offset fails in Source and for a card shown as text', async () => {
    await openRich(`${HERO}\n\nEnd`);
    expect(focusCardHolding(cm(), 3)).toBe(true);
    expect(focusCardHolding(cm(), `${HERO}\n\nEn`.length)).toBe(false);
    await userEvent.click(button('hero', 'more'));
    await userEvent.click(screen.getByRole('menuitem', { name: 'Edit as text: Hero banner' }));
    expect(focusCardHolding(cm(), 3)).toBe(false);
    await userEvent.click(screen.getByRole('radio', { name: 'Source' }));
    expect(focusCardHolding(cm(), 3)).toBe(false);
  });

  it('move up is disabled on the first card and move down on the last, and the state follows a move', async () => {
    await openRich(`${CONTACT}\n\n${HERO}`);
    expect(button('contact', 'up')).toBeDisabled();
    expect(button('contact', 'down')).toBeEnabled();
    expect(button('hero', 'up')).toBeEnabled();
    expect(button('hero', 'down')).toBeDisabled();
    await userEvent.click(button('contact', 'down'));
    expect(doc()).toBe(`${HERO}\n\n${CONTACT}`);
    expect(button('hero', 'up')).toBeDisabled();
    expect(button('contact', 'down')).toBeDisabled();
    expect(button('contact', 'up')).toBeEnabled();
  });

  it('a card with a paragraph above can still move up', async () => {
    await openRich(`Intro\n\n${CONTACT}`);
    expect(button('contact', 'up')).toBeEnabled();
  });

  it.each(['up', 'down', 'duplicate', 'delete'] as const)('%s is one undo step and undo restores the text exactly', async (action) => {
    const original = `Intro\n\n${CONTACT}\n\n${HERO}\n\nMiddle paragraph.\n\n${CTA}\n\nEnd`;
    await openRich(original);
    const name = action === 'up' ? 'hero' : 'contact';
    const expected = expectedDoc(action, name);
    expect(expected).not.toBe(original);
    await userEvent.click(button(name, action));
    expect(doc()).toBe(expected);
    act(() => { undo(cm()); });
    expect(doc()).toBe(original);
    // One step: nothing more to undo to.
    act(() => { undo(cm()); });
    expect(doc()).toBe(original);
  });

  it('after a move or a duplicate the moved card or the copy has focus', async () => {
    await openRich(`${CONTACT}\n\n${HERO}\n\nEnd`);
    await userEvent.click(button('contact', 'down'));
    expect(doc()).toBe(`${HERO}\n\n${CONTACT}\n\nEnd`);
    expect(document.activeElement).toBe(card('contact'));
    await userEvent.click(button('hero', 'duplicate'));
    expect(doc()).toBe(`${HERO}\n\n${HERO}\n\n${CONTACT}\n\nEnd`);
    const heroes = document.querySelectorAll<HTMLElement>('.rich-card[data-block="hero"]');
    expect(heroes).toHaveLength(2);
    expect(document.activeElement).toBe(heroes[1]);
  });

  it('delete says Deleted and Undo puts it back and focuses it', async () => {
    const original = `Intro\n\n${HERO}\n\nEnd`;
    await openRich(original);
    expect(notice()).toBeNull();
    await userEvent.click(button('hero', 'delete'));
    expect(doc()).toBe('Intro\n\nEnd');
    const status = notice();
    expect(status).toHaveAttribute('role', 'status');
    expect(status?.textContent).toContain('Deleted');
    await userEvent.click(within(status as HTMLElement).getByRole('button', { name: 'Undo' }));
    expect(doc()).toBe(original);
    expect(notice()).toBeNull();
    await waitFor(() => { expect(document.activeElement).toBe(card('hero')); });
  });

  it('the notice goes after five seconds and on the next edit', async () => {
    await openRich(`Intro\n\n${HERO}\n\n${CONTACT}`);
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] });
    fireEvent.click(button('hero', 'delete'));
    expect(notice()).not.toBeNull();
    act(() => { vi.advanceTimersByTime(4900); });
    expect(notice()).not.toBeNull();
    act(() => { vi.advanceTimersByTime(200); });
    expect(notice()).toBeNull();

    fireEvent.click(button('contact', 'delete'));
    expect(notice()).not.toBeNull();
    act(() => { cm().dispatch({ changes: { from: 0, insert: 'x' } }); });
    expect(notice()).toBeNull();
  });

  it('the live region is in the page before anything is deleted, and holds the notice', async () => {
    await openRich(`Intro\n\n${HERO}`);
    const before = region();
    expect(before).toHaveAttribute('role', 'status');
    expect(before?.textContent).toBe('');
    await userEvent.click(button('hero', 'delete'));
    expect(region()).toBe(before);
    expect(before?.textContent).toContain('Deleted');
  });

  it('the notice is not taken away while keyboard focus is inside it', async () => {
    await openRich(`Intro\n\n${HERO}`);
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] });
    fireEvent.click(button('hero', 'delete'));
    const undoButton = within(region() as HTMLElement).getByRole('button', { name: 'Undo' });
    act(() => { undoButton.focus(); });
    act(() => { vi.advanceTimersByTime(6000); });
    expect(notice()).not.toBeNull();
    act(() => { undoButton.blur(); });
    expect(notice()).toBeNull();
  });

  it('typing a line above a card, then Delete, removes that card\'s text and nothing else', async () => {
    await openRich(`${CONTACT}\n\n${HERO}`);
    act(() => { cm().dispatch({ changes: { from: 0, insert: 'A new line typed above.\n\n' } }); });
    await userEvent.click(button('hero', 'delete'));
    expect(doc()).toBe(`A new line typed above.\n\n${CONTACT}`);
  });

  it('after a delete the neighbouring card has focus', async () => {
    await openRich(`${CONTACT}\n\n${CTA}\n\n${HERO}`);
    await userEvent.click(button('cta', 'delete'));
    expect(doc()).toBe(`${CONTACT}\n\n${HERO}`);
    expect(document.activeElement).toBe(card('hero'));
    // The last card: its predecessor.
    await userEvent.click(button('hero', 'delete'));
    expect(doc()).toBe(CONTACT);
    expect(document.activeElement).toBe(card('contact'));
  });

  it('deleting the only card leaves an empty document and the caret in the editor', async () => {
    await openRich(CONTACT);
    await userEvent.click(button('contact', 'delete'));
    expect(doc()).toBe('');
    expect(cm().hasFocus).toBe(true);
    await userEvent.click(within(notice() as HTMLElement).getByRole('button', { name: 'Undo' }));
    expect(doc()).toBe(CONTACT);
    expect(document.activeElement).toBe(card('contact'));
  });

  it('a card action on a card that has gone does nothing', async () => {
    await openRich(`${CONTACT}\n\n${HERO}`);
    const stale = button('hero', 'delete');
    act(() => { cm().dispatch({ changes: { from: 0, to: cm().state.doc.length, insert: 'plain' } }); });
    fireEvent.click(stale);
    expect(doc()).toBe('plain');
    expect(notice()).toBeNull();
  });

  it('delete, switch to Source, undo restores the card\'s text', async () => {
    const original = `Intro\n\n${HERO}\n\nEnd`;
    await openRich(original);
    await userEvent.click(button('hero', 'delete'));
    await userEvent.click(screen.getByRole('radio', { name: 'Source' }));
    expect(document.querySelector('.rich-card')).toBeNull();
    act(() => { undo(cm()); });
    expect(doc()).toBe(original);
  });

  it('a card without a form edits as text and the card returns when the caret leaves', async () => {
    const original = `Intro\n\n${CTA}\n\nEnd`;
    await openRich(original);
    await userEvent.click(button('cta', 'edit'));
    expect(screen.queryByRole('dialog')).toBeNull();
    expect(document.querySelector('.rich-card[data-block="cta"]')).toBeNull();
    expect(document.querySelector('.cm-content')?.textContent).toContain(CTA);
    expect(doc()).toBe(original);
    act(() => { cm().dispatch({ selection: { anchor: 0 } }); });
    expect(card('cta')).toBeInTheDocument();
    expect(doc()).toBe(original);
  });

  it('Edit as text from the overflow shows any card\'s text and focuses the editor', async () => {
    const original = `${HERO}\n\nEnd`;
    await openRich(original);
    await userEvent.click(button('hero', 'more'));
    await userEvent.click(screen.getByRole('menuitem', { name: 'Edit as text: Hero banner' }));
    expect(document.querySelector('.rich-card[data-block="hero"]')).toBeNull();
    expect(cm().state.selection.main.head).toBe(0);
    expect(cm().hasFocus).toBe(true);
    expect(doc()).toBe(original);
  });

  it('clicking a card body changes no text: it focuses the card (cardKeys.test.tsx holds the keys)', async () => {
    const original = `Intro\n\n${HERO}\n\nEnd`;
    await openRich(original);
    await userEvent.click(card('hero').querySelector('.rich-card-body') as HTMLElement);
    await userEvent.click(card('hero').querySelector('.rich-card-label') as HTMLElement);
    expect(doc()).toBe(original);
    expect(cm().state.selection.main.head).toBe(original.indexOf('[hero'));
    expect(document.activeElement).toBe(card('hero'));
    expect(screen.queryByRole('dialog')).toBeNull();
    expect(notice()).toBeNull();
    expect(card('hero')).toBeInTheDocument();
  });

  it('does nothing while an IME is composing, and says nothing was written', async () => {
    const original = `${CONTACT}\n\n${HERO}`;
    await openRich(original);
    Object.defineProperty(cm(), 'composing', { configurable: true, get: () => true });
    await userEvent.click(button('contact', 'down'));
    await userEvent.click(button('hero', 'delete'));
    expect(doc()).toBe(original);
    expect(notice()).toBeNull();
  });
});

describe('a click in the preview', () => {
  async function previewFrame() {
    await userEvent.click(screen.getByRole('radio', { name: 'Side' }));
    const frame = document.querySelector('#editorPreviewPane iframe') as HTMLIFrameElement;
    const post = vi.fn();
    Object.defineProperty(frame.contentWindow, 'postMessage', { value: post, configurable: true });
    act(() => { window.dispatchEvent(new MessageEvent('message', { data: { type: 'pressroom-preview-ready' }, origin: window.location.origin, source: frame.contentWindow })); });
    await waitFor(() => { expect(post).toHaveBeenCalledTimes(1); });
    return frame;
  }
  const click = (frame: HTMLIFrameElement, offset: number) => {
    act(() => { window.dispatchEvent(new MessageEvent('message', { data: { type: 'pressroom-preview-click', seq: 1, offset }, origin: window.location.origin, source: frame.contentWindow })); });
  };

  it('in Rich focuses the card holding the offset, and in Source moves the caret as before', async () => {
    const text = `Intro\n\n${HERO}\n\n${CONTACT}\n\nEnd`;
    await openRich(text);
    const frame = await previewFrame();
    click(frame, text.indexOf('Welcome'));
    expect(document.activeElement).toBe(card('hero'));
    // The card stays drawn: it was focused as a unit, not revealed as text.
    expect(cm().state.selection.main.head).toBe(text.indexOf('[hero'));
    click(frame, text.indexOf('[contact]'));
    expect(document.activeElement).toBe(card('contact'));
    // A click on a paragraph has no card: the caret goes there, as in Source.
    click(frame, text.indexOf('End'));
    expect(cm().state.selection.main.head).toBe(text.indexOf('End'));

    await userEvent.click(screen.getByRole('radio', { name: 'Source' }));
    click(frame, text.indexOf('Welcome'));
    expect(cm().state.selection.main.head).toBe(text.indexOf('Welcome'));
    expect(cm().hasFocus).toBe(true);
  });
});
