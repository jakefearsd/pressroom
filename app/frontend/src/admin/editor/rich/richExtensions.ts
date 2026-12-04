import { EditorState, type Extension, type StateField } from '@codemirror/state';
import { cardScanField } from './cardScanField';
import { cardField } from './cardField';
import { cardFocusArrival, cardKeymap, cardSelectionFocus } from './cardKeys';
import { cardActionState } from './cardWidget';
import { edgeGuard } from './edgeGuard';
import type { EditorCommand } from './commandRegistry';
import { richHostFacet, type RichHost } from './richHost';
import { richTheme } from './richTheme';
import { shownAsTextField } from './shownAsText';
import { slashCompletion, slashDismissal, slashTheme, type SlashRange } from './slashMenu';
import { unparsedGutter } from './unparsedGutter';

/**
 * Everything Rich adds, installed only inside the write-mode compartment; safe to build at every switch. Find,
 * replace and select-all-matches need nothing of their own: the shown-as-text field's caret rule shows the card
 * holding the current match. `runCommand` is what a command chosen from the slash menu does (the screen's own run, which
 * knows the editor, the block form and the media chooser); the menu is a completion source in the language data, so
 * it is Rich's alone.
 */
export function richExtensions(host: RichHost, runCommand: (command: EditorCommand, range: SlashRange) => void = () => undefined): Extension {
  const slash = slashCompletion(runCommand);
  return [
    richHostFacet.of(host), cardScanField, shownAsTextField, cardField, cardActionState, cardKeymap(), cardSelectionFocus, cardFocusArrival, edgeGuard,
    unparsedGutter(), richTheme, slashTheme, slashDismissal, EditorState.languageData.of(() => [{ autocomplete: slash }])
  ];
}

/** The state fields Rich installs (the Source-purity test checks none is present in Source). */
export const RICH_FIELDS: readonly StateField<unknown>[] = [cardField, shownAsTextField, cardScanField] as unknown as readonly StateField<unknown>[];
