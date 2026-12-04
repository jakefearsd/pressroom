import type { WriteMode } from './writeModeField';

/** The install's choice, per context path like the preview settings: `pressroom.editor.writeMode.v1:<contextPath>`. */
export const WRITE_MODE_KEY_PREFIX = 'pressroom.editor.writeMode.v1:';

/** What an author who never chose gets; a stored explicit choice of Source still wins. */
export const DEFAULT_WRITE_MODE: WriteMode = 'rich';

/** Narrower than this, Rich is not offered: the cards need the room. */
export const RICH_MIN_WIDTH = 760;

/** The stored choice; a missing, corrupt or unreadable value gives the default. */
export function readWriteMode(storage: Storage, contextPath: string): WriteMode {
  try {
    const stored = storage.getItem(`${WRITE_MODE_KEY_PREFIX}${contextPath}`);
    return stored === 'rich' || stored === 'source' ? stored : DEFAULT_WRITE_MODE;
  } catch {
    return DEFAULT_WRITE_MODE;
  }
}

export function writeWriteMode(storage: Storage, contextPath: string, mode: WriteMode): void {
  try {
    storage.setItem(`${WRITE_MODE_KEY_PREFIX}${contextPath}`, mode);
  } catch {
    /* storage unavailable: the choice simply does not persist */
  }
}

/** Fine pointer and innerWidth >= RICH_MIN_WIDTH; false without matchMedia. */
export function richAvailable(win: { matchMedia?: (query: string) => { matches: boolean }; innerWidth: number }): boolean {
  return win.matchMedia?.('(pointer: fine)').matches === true && win.innerWidth >= RICH_MIN_WIDTH;
}
