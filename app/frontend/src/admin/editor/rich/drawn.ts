/**
 * Which blocks Rich draws: the one rule, read by the decorations (cardField, sectionBands), the keys (cardKeys), focus
 * (cardFocus) and the edge guard. A card is drawn unless it is shown as text; a section is drawn as a band while it has
 * bars and neither bar line is shown as text. Imports only the scan and the shown-as-text set, so every one of those
 * can use it without a cycle.
 */
import type { EditorState, Text } from '@codemirror/state';
import { partAt, sectionBars, type CardPart, type CardSpec } from './cardScan';
import { cardScanField } from './cardScanField';
import { bandDrawn, hides, shownAsTextField, type TextRange } from './shownAsText';

/** Whether the card is drawn (not shown as text). */
export const cardDrawn = (shown: readonly TextRange[], card: TextRange): boolean => !hides(shown, card);

/** Whether the section is drawn as a band. */
export const sectionDrawn = (doc: Text, shown: readonly TextRange[], section: CardSpec): boolean => bandDrawn(shown, sectionBars(doc, section));

/** Whether the part is drawn: a card not shown as text, or a bar of a section drawn as a band. */
export function isDrawn(shown: readonly TextRange[], part: CardPart): boolean {
  return part.bar === null ? cardDrawn(shown, part) : bandDrawn(shown, part.bars);
}

/** The card or section bar drawn at `pos` (a position within its [from, to]), or null: nothing there, a section's body, or something shown as text. */
export function drawnAt(state: EditorState, pos: number): CardPart | null {
  const scan = state.field(cardScanField, false);
  const part = scan === undefined ? null : partAt(state.doc, scan, pos);
  return part !== null && isDrawn(state.field(shownAsTextField, false) ?? [], part) ? part : null;
}

/** Every drawn card and bar in document order (a section's top bar, its contents, its closing bar). */
export function drawnParts(state: EditorState): CardPart[] {
  const scan = state.field(cardScanField, false);
  const shown = state.field(shownAsTextField, false) ?? [];
  const out: CardPart[] = [];
  const visit = (level: readonly CardSpec[]): void => {
    for (const card of level) {
      if (card.kind === 'card') {
        if (cardDrawn(shown, card)) out.push({ card, from: card.from, to: card.to, bar: null, bars: null });
        continue;
      }
      const bars = sectionBars(state.doc, card);
      const drawn = bandDrawn(shown, bars);
      if (drawn) out.push({ card, ...bars.top, bar: 'top', bars });
      visit(card.children);
      if (drawn) out.push({ card, ...bars.end, bar: 'end', bars });
    }
  };
  visit(scan?.cards ?? []);
  return out;
}
