import { Facet } from '@codemirror/state';
import type { Translate } from '../../i18n/messages';
import type { MediaLookup } from './mediaLookup';

/** What Rich asks of the React screen around it: its messages and its media names. */
export interface RichHost { t: Translate; media: MediaLookup; }

/** Read only when Rich is installed without a host, which richExtensions never does: every message is '' (never a key) and no file is known. */
const NO_HOST: RichHost = { t: () => '', media: { peek: () => undefined, load: () => Promise.resolve(null) } };

/** The host richExtensions installs; the first one wins. */
export const richHostFacet: Facet<RichHost, RichHost> = Facet.define<RichHost, RichHost>({
  combine: (values) => values[0] ?? NO_HOST
});
