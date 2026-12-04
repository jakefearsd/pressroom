/**
 * The keyboard of Rich's cards (spec 2.6): a drawn card is one position. From text, an arrow key whose target
 * falls in a card focuses it (and the first Backspace or Delete beside it does); a focused card has its own keys
 * (its root's keydown), because CodeMirror ignores every event that starts inside a widget. A card's "focused"
 * state is the editor's caret at the card's first position plus DOM focus on its root; that position is not strictly
 * inside the card, so the standing caret rule (shownAsText.ts) leaves the card drawn.
 *
 * Nothing here writes while an IME is composing, and every key it does not use is left alone (no preventDefault),
 * so Ctrl+S, Ctrl+Enter, Ctrl+/, Ctrl+E and the browser's own chords still reach the page.
 */
import { redo, undo } from '@codemirror/commands';
import { Prec, type EditorState, type Extension, type SelectionRange } from '@codemirror/state';
import { Direction, EditorView, keymap } from '@codemirror/view';
import { applyChanges } from './applyChanges';
import { newParagraphAfter } from './cardActions';
import { focusAfter, focusCard } from './cardFocus';
import { cardAt, flattenCards, type CardSpec } from './cardScan';
import { cardScanField } from './cardScanField';
import { runCardAction } from './runCardAction';
import { shownAsTextField } from './shownAsText';

/**
 * The card drawn at `pos` (a position within [from, to]), or null: no card there, a section (not drawn), or a card
 * shown as text. The same test cardField draws by; repeated here because cardField imports the widget that imports this.
 */
function drawnCardAt(state: EditorState, pos: number): CardSpec | null {
  const scan = state.field(cardScanField, false);
  const card = scan === undefined ? null : cardAt(scan, pos);
  if (card === null || card.kind !== 'card') return null;
  const shown = state.field(shownAsTextField, false) ?? [];
  return shown.some((r) => r.from < r.to && r.from <= card.to && card.from <= r.to) ? null : card;
}

const ltr = (view: EditorView): boolean => view.textDirectionAt(view.state.selection.main.head) === Direction.LTR;

/**
 * The first drawn card the move from `start` to `target` reaches or passes, nearest `start` first: forward, one that
 * starts at or after `start` and at or before `target`; backward, one that ends at or before `start` and at or after
 * `target`. A vertical move can land past a block widget (it has no line to land on), so landing inside is not the test.
 */
function cardReached(state: EditorState, start: number, target: number): CardSpec | null {
  const scan = state.field(cardScanField, false);
  const cards = (scan === undefined ? [] : flattenCards(scan)).filter((c) => drawnCardAt(state, c.from) === c);
  return target >= start
    ? cards.find((c) => c.from >= start && c.from <= target) ?? null
    : cards.filter((c) => c.to <= start && c.to >= target).pop() ?? null;
}

/** Focuses the card an arrow key from text would reach; false (the key is the editor's) when it reaches none. */
function stepOnto(view: EditorView, target: (from: SelectionRange) => SelectionRange): boolean {
  const selection = view.state.selection.main;
  if (!selection.empty || view.composing) return false;
  const card = cardReached(view.state, selection.head, target(selection).head);
  if (card === null) return false;
  focusCard(view, card.from);
  return true;
}

/** The first Backspace after a card (at the start of the line below it) or Delete before one focuses it. */
function focusNeighbour(view: EditorView, forward: boolean): boolean {
  const { state } = view;
  const selection = state.selection.main;
  if (!selection.empty || view.composing) return false;
  const line = state.doc.lineAt(selection.head);
  if (forward ? selection.head !== line.to || line.number === state.doc.lines : selection.head !== line.from || line.number === 1) return false;
  const card = drawnCardAt(state, forward ? line.to + 1 : line.from - 1);
  if (card === null || (forward ? card.from !== line.to + 1 : card.to !== line.from - 1)) return false;
  focusCard(view, card.from);
  return true;
}

/**
 * The editor's keys for a caret in text. Prec.high: above the default arrows and Backspace, below the host's own
 * (Mod-s and the rest) and the completion popup's. Each returns false unless the caret is about to meet a card.
 */
export function cardKeymap(): Extension {
  return Prec.high(keymap.of([
    { key: 'ArrowDown', run: (view) => stepOnto(view, (r) => view.moveVertically(r, true)) },
    { key: 'ArrowUp', run: (view) => stepOnto(view, (r) => view.moveVertically(r, false)) },
    { key: 'ArrowRight', run: (view) => stepOnto(view, (r) => view.moveByChar(r, ltr(view))) },
    { key: 'ArrowLeft', run: (view) => stepOnto(view, (r) => view.moveByChar(r, !ltr(view))) },
    { key: 'Backspace', run: (view) => focusNeighbour(view, false) },
    { key: 'Delete', run: (view) => focusNeighbour(view, true) }
  ]));
}

/**
 * A selection the user made (a click, an arrow key) that ends as a caret within a drawn card focuses the card.
 * Deferred a microtask: a dispatch from inside an update is forbidden, and the pointer handler is still running.
 */
export const cardSelectionFocus: Extension = EditorView.updateListener.of((update) => {
  const { head, empty } = update.state.selection.main;
  if (!update.selectionSet || !empty || !update.transactions.some((tr) => tr.isUserEvent('select')) || drawnCardAt(update.state, head) === null) return;
  const { view } = update;
  queueMicrotask(() => {
    const card = view.dom.isConnected && !view.composing && view.state.selection.main.head === head ? drawnCardAt(view.state, head) : null;
    if (card !== null) focusCard(view, card.from);
  });
});

/** Where the caret goes when an arrow leaves the card at `from`..`to` on its way `forward`; null at the document's edge. */
function caretBeside(view: EditorView, card: CardSpec, forward: boolean): number | null {
  const at = forward ? card.to + 1 : card.from - 1;
  return at < 0 || at > view.state.doc.length ? null : at;
}

/** Past the card: onto the next card when one starts right there, else the caret on the adjacent line; nothing beyond leaves it focused. */
function stepPast(view: EditorView, card: CardSpec, forward: boolean): void {
  const at = caretBeside(view, card, forward);
  if (at === null) return;
  const next = drawnCardAt(view.state, at);
  if (next !== null) {
    focusCard(view, next.from);
    return;
  }
  view.dispatch({ selection: { anchor: at }, effects: EditorView.scrollIntoView(at, { y: 'nearest' }) });
  view.focus();
}

/** After an undo or redo: the card the caret is on, else the editor. */
function refocus(view: EditorView): void {
  const { head, empty } = view.state.selection.main;
  const card = empty ? drawnCardAt(view.state, head) : null;
  if (card !== null && card.from === head) focusCard(view, head); else view.focus();
}

/** Typing or pasting on a focused card: a paragraph after it holding `typed`, the caret after that. */
function startParagraph(view: EditorView, card: CardSpec, typed: string): void {
  const edit = newParagraphAfter(view.state, card, typed);
  if (applyChanges(view, edit.changes, { selection: { anchor: edit.focusAt } })) focusAfter(view, edit.focusAt);
}

/** A character key: one character, no Ctrl, Meta or Alt (AltGr, which reports Ctrl and Alt together, is a character). */
function typedCharacter(event: KeyboardEvent): string | null {
  if ([...event.key].length !== 1) return null;
  const altGraph = event.getModifierState('AltGraph');
  return (event.ctrlKey || event.metaKey || event.altKey) && !altGraph ? null : event.key;
}

/** What a key does on a focused card; true when it was used (the caller then prevents the default). */
function cardKey(view: EditorView, card: CardSpec, event: KeyboardEvent): boolean {
  const mod = event.ctrlKey || event.metaKey;
  if (mod && !event.altKey) {
    const key = event.key.toLowerCase();
    if (key !== 'z' && key !== 'y') return false;
    (key === 'y' || event.shiftKey ? redo : undo)(view);
    refocus(view);
    return true;
  }
  if (event.altKey && !mod && !event.shiftKey) {
    if (event.key !== 'ArrowUp' && event.key !== 'ArrowDown') return false;
    runCardAction(view, card.from, event.key === 'ArrowUp' ? 'up' : 'down');
    return true;
  }
  const typed = typedCharacter(event);
  if (typed !== null) {
    // A space would scroll the page; nothing writes a paragraph of blanks.
    if (typed.trim() !== '') startParagraph(view, card, typed);
    return true;
  }
  if (mod || event.altKey || event.shiftKey) return false;
  switch (event.key) {
    case 'ArrowDown': stepPast(view, card, true); return true;
    case 'ArrowUp': stepPast(view, card, false); return true;
    case 'ArrowRight': stepPast(view, card, ltr(view)); return true;
    case 'ArrowLeft': stepPast(view, card, !ltr(view)); return true;
    case 'Enter': runCardAction(view, card.from, 'edit'); return true;
    case 'Backspace':
    case 'Delete': runCardAction(view, card.from, 'delete'); return true;
    default: return false;
  }
}

/** The card whose root this is, when it is drawn: keys act on the card that holds DOM focus, wherever the editor's caret is. */
function focusedCard(view: EditorView, root: HTMLElement): CardSpec | null {
  const card = drawnCardAt(view.state, view.posAtDOM(root));
  return card !== null && card.from === view.posAtDOM(root) ? card : null;
}

/**
 * The card root's own handlers: keys, paste and mouse. Only events aimed at the root itself count (a key on one of its
 * buttons is the button's), and none acts while an IME is composing.
 */
export function attachCardKeys(view: EditorView, root: HTMLElement): void {
  root.addEventListener('keydown', (event) => {
    if (event.target !== root || event.isComposing || view.composing) return;
    const card = focusedCard(view, root);
    if (card !== null && cardKey(view, card, event)) event.preventDefault();
  });
  root.addEventListener('paste', (event) => {
    if (event.target !== root) return;
    // Whatever the clipboard holds (an image, HTML only), nothing lands in the content around the card.
    event.preventDefault();
    const text = (event.clipboardData?.getData('text/plain') ?? '').replace(/\r\n?/g, '\n').replace(/\n+$/, '');
    const card = text === '' || view.composing ? null : focusedCard(view, root);
    if (card !== null) startParagraph(view, card, text);
  });
  // Copy and cut are the only writes to the clipboard: the card's own text, as the chord asks.
  for (const kind of ['copy', 'cut'] as const) {
    root.addEventListener(kind, (event) => {
      const card = event.target === root ? focusedCard(view, root) : null;
      if (card === null) return;
      event.preventDefault();
      event.clipboardData?.setData('text/plain', view.state.doc.sliceString(card.from, card.to));
      if (kind === 'cut') runCardAction(view, card.from, 'delete');
    });
  }
  root.addEventListener('mousedown', (event) => {
    // A button keeps its own click; any other press on the card focuses it (and no caret is left on its lines).
    if (event.button !== 0 || (event.target as Element).closest('button') !== null) return;
    event.preventDefault();
    focusCard(view, view.posAtDOM(root));
  });
}
