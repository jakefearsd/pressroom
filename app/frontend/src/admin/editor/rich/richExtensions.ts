import { EditorState, type Extension, type StateField } from '@codemirror/state';
import { cardAt } from './cardScan';
import { cardField } from './cardField';
import { richHostFacet, type RichHost } from './richHost';
import { richTheme } from './richTheme';
import { showAsText, shownAsTextField } from './shownAsText';
import { unparsedGutter } from './unparsedGutter';

/**
 * Find inside a card: when a search moves the selection into a card (the current match), that block is shown as
 * text; the shown-as-text field gives it back when the selection, and so the match, moves on.
 */
const findShowsMatch = EditorState.transactionExtender.of((tr) => {
  if (tr.selection === undefined || tr.docChanged || !tr.isUserEvent('select.search')) {
    return null;
  }
  const cards = tr.startState.field(cardField, false);
  const match = tr.selection.main;
  const card = cards === undefined ? null : cardAt(cards.scan, match.from);
  return card === null || card.kind !== 'card' || match.to > card.to ? null : { effects: showAsText.of({ from: card.from, to: card.to }) };
});

/** Everything Rich adds, installed only inside the write-mode compartment; safe to build at every switch. */
export function richExtensions(host: RichHost): Extension {
  return [richHostFacet.of(host), shownAsTextField, cardField, findShowsMatch, unparsedGutter(), richTheme];
}

/** The state fields Rich installs (the Source-purity test checks none is present in Source). */
export const RICH_FIELDS: readonly StateField<unknown>[] = [cardField, shownAsTextField] as unknown as readonly StateField<unknown>[];
