/**
 * The keyboard of Rich's cards (spec 2.6): a drawn card is one position. From text, an arrow key whose target
 * falls in a card focuses it (and the first Backspace or Delete beside it does); a focused card has its own keys
 * (its root's keydown), because CodeMirror ignores every event that starts inside a widget. A card's "focused"
 * state is the editor's caret at the card's first position plus DOM focus on its root; that position is not strictly
 * inside the card, so the standing caret rule (shownAsText.ts) leaves the card drawn.
 *
 * A section's two bars are positions of the same kind. The top bar's keys act on the whole section as a card's act on
 * the card (Enter edits its tone, Alt+arrows move it, Backspace or Delete removes it, copy and cut take it all); a
 * character typed on it starts a paragraph at the top of the body. The closing bar is a stop for the arrows and takes
 * a character as a paragraph after the section; Enter, Backspace, Delete and Alt+arrows on it do nothing.
 *
 * Nothing here writes while an IME is composing, and every key it does not use is left alone (no preventDefault),
 * so Ctrl+S, Ctrl+Enter, Ctrl+/, Ctrl+E and the browser's own chords still reach the page.
 */
import { startCompletion } from '@codemirror/autocomplete';
import { redo, selectAll, undo } from '@codemirror/commands';
import { Prec, type EditorState, type Extension, type SelectionRange, type Transaction } from '@codemirror/state';
import { Direction, EditorView, keymap } from '@codemirror/view';
import { applyChanges } from './applyChanges';
import { newParagraphAfter } from './cardActions';
import { focusAfter, focusCard } from './cardFocus';
import type { CardPart } from './cardScan';
import { drawnAt, drawnParts } from './drawn';
import { richHostFacet } from './richHost';
import { runCardAction } from './runCardAction';
import { setWriteModeEffect } from './writeModeField';

const ltr = (view: EditorView): boolean => view.textDirectionAt(view.state.selection.main.head) === Direction.LTR;

/**
 * The first drawn card or bar the move from `start` to `target` reaches or passes, nearest `start` first: forward, one
 * that starts at or after `start` and at or before `target`; backward, one that ends at or before `start` and at or after
 * `target`. A vertical move can land past a block widget (it has no line to land on), so landing inside is not the test.
 */
function cardReached(state: EditorState, start: number, target: number): CardPart | null {
  const cards = drawnParts(state);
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

/**
 * The first Backspace after a card (at the start of the line below it), or Delete before one (at the end of the line
 * above it), focuses it; so does Backspace with the caret on a drawn card's or bar's last position, or Delete on its
 * first (spec 2.6: the first press selects). With any modifier too: CodeMirror's word and line deletes would otherwise
 * delete the atomic range or join the line onto the block.
 */
function focusNeighbour(view: EditorView, forward: boolean): boolean {
  const { state } = view;
  const selection = state.selection.main;
  if (!selection.empty || view.composing) return false;
  const on = drawnAt(state, selection.head);
  if (on !== null && selection.head === (forward ? on.from : on.to)) {
    focusCard(view, on.from);
    return true;
  }
  const line = state.doc.lineAt(selection.head);
  if (forward ? selection.head !== line.to || line.number === state.doc.lines : selection.head !== line.from || line.number === 1) return false;
  const card = drawnAt(state, forward ? line.to + 1 : line.from - 1);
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
    ...['Backspace', 'Shift-Backspace', 'Mod-Backspace', 'Alt-Backspace'].map((key) => ({ key, run: (view: EditorView) => focusNeighbour(view, false) })),
    ...['Delete', 'Shift-Delete', 'Mod-Delete', 'Alt-Delete'].map((key) => ({ key, run: (view: EditorView) => focusNeighbour(view, true) }))
  ]));
}

/** The author's own typing or deleting: the one kind of edit after which a caret on a block's edge stays in the text. */
const typedOrDeleted = (tr: Transaction): boolean => tr.isUserEvent('input') || tr.isUserEvent('delete');

/**
 * Focuses the drawn card or bar whose edge holds `head` once the current event is done (a microtask: a dispatch from
 * inside an update is forbidden, and a pointer handler may still be running), if by then the caret is still that
 * empty caret and the editor's text still has focus (so a move made while the title or a dialog has focus leaves it there).
 */
function focusEdgeSoon(view: EditorView, head: number): void {
  queueMicrotask(() => {
    const selection = view.state.selection.main;
    if (!view.dom.isConnected || view.composing || !selection.empty || selection.head !== head || view.root.activeElement !== view.contentDOM) return;
    const part = drawnAt(view.state, head);
    if (part !== null) focusCard(view, part.from);
  });
}

/**
 * The second half of "a focused card is the caret at its first position plus DOM focus on its root" (review I-1): when
 * the caret comes to rest on a drawn card's or bar's edge with the editor's text focused, by anything but the author's
 * own typing and deleting (a click, an arrow, undo or redo, a whole-text replacement, a mode switch), the block takes
 * focus, so the next key is the card's. Typing is left alone so that a hand-typed tag followed by Enter still makes a
 * new line. The edge guard (edgeGuard.ts) keeps any edit made before focus lands from touching the hidden text.
 */
export const cardSelectionFocus: Extension = EditorView.updateListener.of((update) => {
  const { head, empty } = update.state.selection.main;
  if (!empty || drawnAt(update.state, head) === null) return;
  // Only a real change arms the rule: focusCard's own dispatch puts the caret where it already is, so it arms nothing
  // and the rule can never chase itself (re-review N-2: a root that cannot take focus looped in microtasks).
  const moved = update.transactions.some((tr) =>
    (!tr.startState.selection.eq(tr.newSelection) || tr.docChanged || tr.effects.some((e) => e.is(setWriteModeEffect))) && !typedOrDeleted(tr));
  if (moved) focusEdgeSoon(update.view, head);
});

/**
 * Focus arriving in the editor's text (Tab from the title, a focus() call) with the caret on a block's edge focuses the
 * block. Read at the DOM focus event, before the browser's own placement of the selection reaches the editor: Chrome puts
 * it after a leading block widget, on the line below, so on a page that starts with a card the author's first letters
 * landed there instead of on the card the caret was on. A pointer press has already moved the caret before focus.
 */
export const cardFocusArrival: Extension = EditorView.domEventHandlers({
  focus(event, view) {
    const { head, empty } = view.state.selection.main;
    if (event.target === view.contentDOM && empty && drawnAt(view.state, head) !== null) focusEdgeSoon(view, head);
    return false;
  }
});

/** Where the caret goes when an arrow leaves the card or bar at `from`..`to` on its way `forward`; null at the document's edge. */
function caretBeside(view: EditorView, card: CardPart, forward: boolean): number | null {
  const at = forward ? card.to + 1 : card.from - 1;
  return at < 0 || at > view.state.doc.length ? null : at;
}

/** Past the card: onto the next card when one starts right there, else the caret on the adjacent line; nothing beyond leaves it focused. */
function stepPast(view: EditorView, card: CardPart, forward: boolean): void {
  const at = caretBeside(view, card, forward);
  if (at === null) return;
  const next = drawnAt(view.state, at);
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
  const card = empty ? drawnAt(view.state, head) : null;
  if (card !== null && card.from === head) focusCard(view, head); else view.focus();
}

/** Typing or pasting on a focused card or bar: a paragraph after it (after a top bar: at the top of the body) holding `typed`, the caret after that. */
function startParagraph(view: EditorView, part: CardPart, typed: string): void {
  const edit = newParagraphAfter(view.state, { ...part.card, to: part.to }, typed);
  if (applyChanges(view, edit.changes, { selection: { anchor: edit.focusAt } })) focusAfter(view, edit.focusAt);
}

/** A character key: one character, no Ctrl, Meta or Alt (AltGr, which reports Ctrl and Alt together, is a character). */
function typedCharacter(event: KeyboardEvent): string | null {
  if ([...event.key].length !== 1) return null;
  const altGraph = event.getModifierState('AltGraph');
  return (event.ctrlKey || event.metaKey || event.altKey) && !altGraph ? null : event.key;
}

/** What a key does on a focused card or bar; true when it was used (the caller then prevents the default). */
function cardKey(view: EditorView, card: CardPart, event: KeyboardEvent): boolean {
  const mod = event.ctrlKey || event.metaKey;
  if (mod && !event.altKey) {
    const key = event.key.toLowerCase();
    if (key === 'a') {
      // The whole text, as from text: the browser's own would select the card's DOM and leave the editor's caret on the card.
      selectAll(view);
      view.focus();
      return true;
    }
    if (key !== 'z' && key !== 'y') return false;
    (key === 'y' || event.shiftKey ? redo : undo)(view);
    refocus(view);
    return true;
  }
  // The closing bar has no actions: what would act on the section from it is taken and does nothing.
  const acts = card.bar !== 'end';
  if (event.altKey && !mod && !event.shiftKey) {
    if (event.key !== 'ArrowUp' && event.key !== 'ArrowDown') return false;
    if (acts) runCardAction(view, card.card.from, event.key === 'ArrowUp' ? 'up' : 'down');
    return true;
  }
  const typed = typedCharacter(event);
  if (typed !== null) {
    // A space would scroll the page; nothing writes a paragraph of blanks.
    if (typed.trim() !== '') {
      startParagraph(view, card, typed);
      // A "/" starts the paragraph like any character, and opens the slash menu in it (the menu's own rule for "/").
      if (typed === '/') startCompletion(view);
    }
    return true;
  }
  if (mod || event.altKey || event.shiftKey) return false;
  switch (event.key) {
    case 'ArrowDown': stepPast(view, card, true); return true;
    case 'ArrowUp': stepPast(view, card, false); return true;
    case 'ArrowRight': stepPast(view, card, ltr(view)); return true;
    case 'ArrowLeft': stepPast(view, card, !ltr(view)); return true;
    // A held key's repeats are taken and do nothing (review I-4): only a fresh press edits or deletes, so a Backspace held
    // to rub out a line, which focuses the block when it reaches it, never goes on to delete it.
    case 'Enter':
      if (acts && !event.repeat) runCardAction(view, card.card.from, 'edit');
      return true;
    case 'Backspace':
    case 'Delete':
      if (acts && !event.repeat) runCardAction(view, card.card.from, 'delete');
      return true;
    default: return false;
  }
}

/** Whether a drag carries files (from the desktop), not text or a link. */
const carriesFiles = (data: DataTransfer | null | undefined): boolean => Array.from(data?.types ?? []).includes('Files');

/** The image files of a drop or a paste. */
const images = (files: FileList | readonly File[] | null | undefined): File[] => Array.from(files ?? []).filter((f) => f.type.startsWith('image/'));

/** The card or bar whose root this is, when it is drawn: keys act on the one that holds DOM focus, wherever the editor's caret is. */
function focusedCard(view: EditorView, root: HTMLElement): CardPart | null {
  const card = drawnAt(view.state, view.posAtDOM(root));
  return card !== null && card.from === view.posAtDOM(root) ? card : null;
}

/**
 * The card root's own handlers: keys, paste, copy and cut, file drops and mouse. Only events aimed at the root itself count (a key on one of its
 * buttons is the button's), and none acts while an IME is composing.
 */
export function attachCardKeys(view: EditorView, root: HTMLElement): void {
  root.addEventListener('keydown', (event) => {
    if (event.target !== root || event.isComposing || view.composing) return;
    const card = focusedCard(view, root);
    if (card !== null && cardKey(view, card, event)) event.preventDefault();
  });
  // CodeMirror's own file paste and drop never see an event inside a widget (review I-6), so the card takes files itself:
  // a file dragged over it may be dropped (else the browser opens the file in the tab), and images upload after it.
  root.addEventListener('dragover', (event) => {
    if (carriesFiles(event.dataTransfer)) event.preventDefault();
  });
  root.addEventListener('drop', (event) => {
    if (!carriesFiles(event.dataTransfer)) return;
    event.preventDefault();
    const files = images(event.dataTransfer?.files);
    if (files.length === 0 || view.composing) return;
    // The caret on this card, so each upload's insert goes in after it.
    focusCard(view, view.posAtDOM(root));
    view.state.facet(richHostFacet).upload(files);
  });
  root.addEventListener('paste', (event) => {
    if (event.target !== root) return;
    // Whatever the clipboard holds (an image, HTML only), nothing lands in the content around the card.
    event.preventDefault();
    const files = images(event.clipboardData?.files);
    if (files.length > 0) {
      if (!view.composing && focusedCard(view, root) !== null) view.state.facet(richHostFacet).upload(files);
      return;
    }
    const text = (event.clipboardData?.getData('text/plain') ?? '').replace(/\r\n?/g, '\n').replace(/\n+$/, '');
    const card = text === '' || view.composing ? null : focusedCard(view, root);
    if (card !== null) startParagraph(view, card, text);
  });
  // Copy and cut are the only writes to the clipboard: the card's own text, as the chord asks.
  for (const kind of ['copy', 'cut'] as const) {
    root.addEventListener(kind, (event) => {
      const card = event.target === root ? focusedCard(view, root) : null;
      // The closing bar holds nothing to copy: the browser's own (empty) copy.
      if (card === null || card.bar === 'end') return;
      event.preventDefault();
      event.clipboardData?.setData('text/plain', view.state.doc.sliceString(card.card.from, card.card.to));
      if (kind === 'cut') runCardAction(view, card.card.from, 'delete');
    });
  }
  root.addEventListener('mousedown', (event) => {
    // A button keeps its own click; any other press on the card focuses it (and no caret is left on its lines).
    if (event.button !== 0 || (event.target as Element).closest('button') !== null) return;
    event.preventDefault();
    focusCard(view, view.posAtDOM(root));
  });
}
