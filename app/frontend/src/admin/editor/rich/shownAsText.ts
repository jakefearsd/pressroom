import { StateEffect, StateField, type ChangeDesc, type StateEffectType } from '@codemirror/state';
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

/**
 * The blocks Rich shows as text instead of as cards. Mapped through changes; a range leaves when the main
 * selection's head leaves it (one added in this transaction is kept until the next), and all leave on a mode
 * effect. No history extension knows this field, so undo neither brings a range back nor takes one away.
 */
export const shownAsTextField: StateField<readonly TextRange[]> = StateField.define<readonly TextRange[]>({
  create: () => [],
  update(ranges, tr) {
    let next = ranges;
    if (tr.docChanged && next.length > 0) {
      next = next.map((r) => mapRange(r, tr.changes));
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
    return next;
  }
});
