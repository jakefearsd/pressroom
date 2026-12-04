import { Facet } from '@codemirror/state';
import type { EditorView } from '@codemirror/view';
import type { Translate } from '../../i18n/messages';
import type { CardSpec } from './cardScan';
import type { MediaLookup } from './mediaLookup';

/** What Rich asks of the React screen around it: its messages, its media names and the two things a card action needs a screen for. */
export interface RichHost {
  t: Translate;
  media: MediaLookup;
  /** Opens the block form for `card` (the screen saves it through applyChanges and returns focus to the card). */
  editCard(view: EditorView, card: CardSpec): void;
  /** A card was deleted: shows "Deleted · Undo". `restoredAt` is where undo brings the card back (its old `from`). */
  deleted(view: EditorView, restoredAt?: number): void;
  /** Uploads image files dropped or pasted on a card; each goes in at the caret, which the card has put on itself. */
  upload(files: File[]): void;
}

/** Read only when Rich is installed without a host, which richExtensions never does: every message is '' (never a key) and no file is known. */
const NO_HOST: RichHost = {
  t: () => '', media: { peek: () => undefined, load: () => Promise.resolve(null) }, editCard: () => undefined, deleted: () => undefined,
  upload: () => undefined
};

/** The host richExtensions installs; the first one wins. */
export const richHostFacet: Facet<RichHost, RichHost> = Facet.define<RichHost, RichHost>({
  combine: (values) => values[0] ?? NO_HOST
});
