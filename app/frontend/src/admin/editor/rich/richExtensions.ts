import type { Extension, StateField } from '@codemirror/state';
import { cardScanField } from './cardScanField';
import { cardField } from './cardField';
import { cardKeymap, cardSelectionFocus } from './cardKeys';
import { cardActionState } from './cardWidget';
import { richHostFacet, type RichHost } from './richHost';
import { richTheme } from './richTheme';
import { shownAsTextField } from './shownAsText';
import { unparsedGutter } from './unparsedGutter';

/**
 * Everything Rich adds, installed only inside the write-mode compartment; safe to build at every switch. Find,
 * replace and select-all-matches need nothing of their own: the shown-as-text field's caret rule shows the card
 * holding the current match.
 */
export function richExtensions(host: RichHost): Extension {
  return [richHostFacet.of(host), cardScanField, shownAsTextField, cardField, cardActionState, cardKeymap(), cardSelectionFocus, unparsedGutter(), richTheme];
}

/** The state fields Rich installs (the Source-purity test checks none is present in Source). */
export const RICH_FIELDS: readonly StateField<unknown>[] = [cardField, shownAsTextField, cardScanField] as unknown as readonly StateField<unknown>[];
