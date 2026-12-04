/**
 * What a card's buttons do. Every text change is one `applyChanges` write (one undo step, refused while an IME
 * is composing or the editor is read-only) of the edit `cardActions.ts` computes; this file only finds the card,
 * writes, and moves focus. A card is found at click time by its `from`, in the scan, never held in the widget. A
 * section is acted on the same way, by its `from` (where its top bar stands), and every action takes the whole
 * section, opener through closer.
 */
import type { EditorState } from '@codemirror/state';
import type { EditorView } from '@codemirror/view';
import { SHORTCODE_CARDS } from '../shortcodeCards';
import { applyChanges } from './applyChanges';
import { deleteCard, duplicateCard, moveCard, newParagraphBefore, type CardEdit } from './cardActions';
import { flattenCards, scanCards, sectionBars, type CardScan, type CardSpec } from './cardScan';
import { cardScanField } from './cardScanField';
import { focusAfter } from './cardFocus';
import { richHostFacet } from './richHost';
import { showAsText } from './shownAsText';
import type { Tree } from '@lezer/common';
import { neighbourUnit, unitTree } from './units';

/** Whether the block has a form (Edit opens it); a block without one edits as text. */
export const cardHasForm = (name: string): boolean => SHORTCODE_CARDS.find((c) => c.name === name)?.hasForm === true;

export type CardAction = 'edit' | 'up' | 'down' | 'duplicate' | 'delete' | 'text' | 'above';

const trees = new WeakMap<EditorState, Tree>();

/** The tree of the whole text, asked for once per state: a parse can take up to 100 ms, and every drawn card needs it. */
export function sharedTree(state: EditorState): Tree {
  let tree = trees.get(state);
  if (tree === undefined) {
    tree = unitTree(state, state.doc.length);
    trees.set(state, tree);
  }
  return tree;
}

const scanOf = (state: EditorState): CardScan => state.field(cardScanField, false) ?? scanCards(state.doc.toString());

/** Whether the action applies (up at the first place and down at the last are not; nothing writes while read-only). */
export function cardActionEnabled(state: EditorState, card: CardSpec, action: CardAction): boolean {
  switch (action) {
    case 'up':
    case 'down':
      return !state.readOnly
        && neighbourUnit(state, scanOf(state), { from: card.from, to: card.to, card }, action === 'up' ? -1 : 1, sharedTree(state)) !== null;
    case 'duplicate':
    case 'delete':
    case 'above':
      return !state.readOnly;
    default:
      return true;
  }
}

function editFor(state: EditorState, scan: CardScan, card: CardSpec, action: 'up' | 'down' | 'duplicate' | 'delete'): CardEdit | null {
  if (action === 'duplicate') return duplicateCard(state, card);
  const tree = sharedTree(state);
  return action === 'delete' ? deleteCard(state, scan, card, tree) : moveCard(state, scan, card, action === 'up' ? -1 : 1, tree);
}

/** Shows the card as text (a section: its opener line, which shows its frame and leaves its body as it is), the caret at its start, and focuses the editor. */
function editAsText(view: EditorView, card: CardSpec): boolean {
  if (view.composing) return false;
  const range = sectionBars(view.state.doc, card)?.top ?? { from: card.from, to: card.to };
  // The caret on the card's first position would leave it drawn; the effect is what shows it.
  view.dispatch({ effects: showAsText.of(range), selection: { anchor: card.from }, scrollIntoView: true });
  view.focus();
  return true;
}

/**
 * Looks the card up in the field at click time by its `from`; writes through applyChanges; moves focus. False
 * when there is no such card, the action does not apply, or the write was refused (nothing changed then).
 */
export function runCardAction(view: EditorView, cardFrom: number, action: CardAction): boolean {
  const { state } = view;
  const scan = state.field(cardScanField, false);
  const card = scan === undefined ? undefined : flattenCards(scan).find((c) => c.from === cardFrom);
  if (scan === undefined || card === undefined) return false;
  const host = state.facet(richHostFacet);
  if (action === 'text') return editAsText(view, card);
  if (action === 'above') {
    const above = newParagraphBefore(state, card);
    if (!applyChanges(view, above.changes, { selection: { anchor: above.focusAt } })) return false;
    focusAfter(view, above.focusAt);
    return true;
  }
  if (action === 'edit') {
    if (!cardHasForm(card.name)) return editAsText(view, card);
    host.editCard(view, card);
    return true;
  }
  const edit = editFor(state, scan, card, action);
  if (edit === null || !applyChanges(view, edit.changes, { selection: { anchor: edit.focusAt } })) return false;
  if (action === 'delete') host.deleted(view, card.from);
  focusAfter(view, edit.focusAt);
  return true;
}
