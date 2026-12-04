import { StateEffect, StateField, type ChangeDesc, type EditorState, type SelectionRange, type StateEffectType } from '@codemirror/state';
import { cardAt, type CardScan } from './cardScan';
import { cardScanField } from './cardScanField';
import { setWriteModeEffect } from './writeModeField';

/** A span of the document, in its current coordinates. */
export interface TextRange { from: number; to: number; }

/** Widened through an edit at either end, so text typed at a shown block's edge stays in it. */
function mapRange(range: TextRange, changes: ChangeDesc): TextRange {
  return { from: changes.mapPos(range.from, -1), to: changes.mapPos(range.to, 1) };
}

/** Shows the block over `range` as text (Edit as text; find's current match). */
export const showAsText: StateEffectType<TextRange> = StateEffect.define<TextRange>({ map: mapRange });

const holds = (head: number) => (r: TextRange) => r.from <= head && head <= r.to;
const same = (a: TextRange, b: TextRange) => a.from === b.from && a.to === b.to;
const overlaps = (card: TextRange) => (r: TextRange) => r.from <= card.to && card.from <= r.to;

/**
 * The caret rule: a card holding the main selection's head or anchor strictly inside it (not on its first or
 * last position) is shown as text, whatever put the selection there (a click, undo, find, replace, an edit
 * that moved a card's end), so the caret is never hidden inside a drawn card.
 */
function revealCaret(ranges: readonly TextRange[], scan: CardScan | undefined, selection: SelectionRange): readonly TextRange[] {
  let next = ranges;
  for (const pos of selection.empty ? [selection.head] : [selection.head, selection.anchor]) {
    const card = scan === undefined ? null : cardAt(scan, pos);
    if (card !== null && card.kind === 'card' && card.from < pos && pos < card.to && !next.some(overlaps(card))) {
      next = [...next, { from: card.from, to: card.to }];
    }
  }
  return next;
}

/**
 * The blocks Rich shows as text instead of as cards. Mapped through changes (a range emptied by a deletion
 * leaves); a range leaves when the main selection's head leaves it (one added in this transaction is kept until
 * the next), and all leave on a mode effect. After every transaction the caret rule above adds the card holding
 * the caret. No history extension knows this field, so undo neither brings a range back nor takes one away;
 * only the selection undo restores can show a card again, through the caret rule.
 */
export const shownAsTextField: StateField<readonly TextRange[]> = StateField.define<readonly TextRange[]>({
  create: (state: EditorState) => revealCaret([], state.field(cardScanField, false), state.selection.main),
  update(ranges, tr) {
    let next = ranges;
    if (tr.docChanged && next.length > 0) {
      next = next.map((r) => mapRange(r, tr.changes)).filter((r) => r.from < r.to);
    }
    if ((tr.selection !== undefined || tr.docChanged) && next.length > 0) {
      const kept = next.filter(holds(tr.newSelection.main.head));
      next = kept.length === next.length ? next : kept;
    }
    for (const effect of tr.effects) {
      if (effect.is(setWriteModeEffect)) {
        next = next.length === 0 ? next : [];
      } else if (effect.is(showAsText) && !next.some((r) => same(r, effect.value))) {
        next = [...next, effect.value];
      }
    }
    return revealCaret(next, tr.state.field(cardScanField, false), tr.newSelection.main);
  }
});
