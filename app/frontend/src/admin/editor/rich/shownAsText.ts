import { StateEffect, StateField, type ChangeDesc, type EditorState, type SelectionRange, type StateEffectType, type Text } from '@codemirror/state';
import { partAt, type CardScan, type SectionBars } from './cardScan';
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

/** Whether `shown` shows the block over `range` as text: a range of it (an empty one never counts) touches it. */
export function hides(shown: readonly TextRange[], range: TextRange): boolean {
  return shown.some((r) => r.from < r.to && r.from <= range.to && range.from <= r.to);
}

/** Whether a section with these bars is drawn as a band: it has bars, and neither bar's line is shown as text. */
export function bandDrawn(shown: readonly TextRange[], bars: SectionBars | null): bars is SectionBars {
  return bars !== null && !hides(shown, bars.top) && !hides(shown, bars.end);
}

/**
 * The caret rule: a card, or a section's bar, holding the main selection's head or anchor strictly inside it (not on
 * its first or last position) is shown as text, whatever put the selection there (a click, undo, find, replace, an
 * edit that moved a card's end), so the caret is never hidden inside a drawn card or bar. For a bar the range shown
 * is that bar's line, which shows the section's frame (both bar lines) as text and leaves its body and the cards in
 * it as they were.
 */
function revealCaret(ranges: readonly TextRange[], scan: CardScan | undefined, doc: Text, selection: SelectionRange, found = false): readonly TextRange[] {
  let next = ranges;
  for (const pos of selection.empty ? [selection.head] : [selection.head, selection.anchor]) {
    const part = scan === undefined ? null : partAt(doc, scan, pos);
    if (part !== null && part.from < pos && pos < part.to && !next.some(overlaps(part))) {
      next = [...next, { from: part.from, to: part.to }];
    }
  }
  // A find match that is a whole card or bar (its ends on the part's edges) shows it as text too: the match is never
  // hidden under a drawn card (spec 2.5; review minor 12). Only for find: a drag or Shift+arrows over a card selects it.
  if (found && !selection.empty && scan !== undefined) {
    const part = partAt(doc, scan, selection.from);
    if (part !== null && part.from <= selection.from && selection.to <= part.to && !next.some(overlaps(part))) {
      next = [...next, { from: part.from, to: part.to }];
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
  create: (state: EditorState) => revealCaret([], state.field(cardScanField, false), state.doc, state.selection.main),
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
    return revealCaret(next, tr.state.field(cardScanField, false), tr.state.doc, tr.newSelection.main, tr.isUserEvent('select.search'));
  }
});
