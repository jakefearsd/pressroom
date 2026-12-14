import { useCallback, useEffect, useRef, useState } from 'react';
import { useLatest } from '../editor/useLatest';
import { useBoot } from '../context';
import { APP_DRAFT_PREFIX, readDraft, removeDraft, writeDraft, type StoredDraft } from './drafts';

export const DRAFT_DEBOUNCE_MS = 2000;

export interface DraftKeeper {
  /** Unsaved text found from an earlier visit that differs from what the editor loaded; null when none. */
  offer: StoredDraft | null;
  /** Takes the offered text (and stops offering it); null when there is none. */
  restore(): string | null;
  /** Throws the offered text away. */
  discard(): void;
  /** Call after a successful save: nothing is left to recover. */
  clear(): void;
  /** Writes the current text now, without waiting out the debounce (a save that met a 401 must not lose the last seconds). */
  flush(): void;
  /** When the text was last written to storage; null until it has been (the editor's "Draft saved locally"). */
  savedAt: number | null;
  /** The last write was refused by the browser: nothing is being kept, and the editor says so. */
  failed: boolean;
}

/**
 * Keeps an editor's unsaved text in localStorage and offers it back after a lost session
 * or a closed tab (spec A3). Local on purpose, like the JSP editors' pressroom-draft.js:
 * a server autosave would multiply revisions. Nothing is written until the text differs
 * from what the editor loaded, so an offer that has not been answered is never overwritten.
 */
export function useDraftKeeper(key: string, value: string): DraftKeeper {
  const { user } = useBoot();
  const storageKey = `${APP_DRAFT_PREFIX}${user.userName}:${key}`;
  const initial = useRef(value);
  const [offer, setOffer] = useState<StoredDraft | null>(() => {
    const found = readDraft(storageKey, Date.now());
    return found !== null && found.text !== value ? found : null;
  });
  const [savedAt, setSavedAt] = useState<number | null>(null);
  const [failed, setFailed] = useState(false);
  const store = (key: string, text: string, at: number) => {
    const kept = writeDraft(key, { text, at });
    setFailed(!kept);
    if (kept) {
      setSavedAt(at);
    }
  };
  const pending = offer !== null;

  useEffect(() => {
    if (pending || value === initial.current) {
      return undefined;
    }
    const timer = setTimeout(() => {
      // clear() after a save moves `initial` to the saved text: a timer from before it must not write.
      if (value !== initial.current) {
        store(storageKey, value, Date.now());
      }
    }, DRAFT_DEBOUNCE_MS);
    return () => { clearTimeout(timer); };
  }, [pending, value, storageKey]);

  // Leaving the editor (a click on the rail, Back) must not lose what was typed inside the debounce window: no browser
  // warning fires for an in-app move, so the draft is the only thing that brings the text back.
  const latest = useLatest({ pending, value, storageKey });
  useEffect(() => () => {
    const { pending: waiting, value: text, storageKey: key } = latest.current;
    if (!waiting && text !== initial.current) {
      writeDraft(key, { text, at: Date.now() });
    }
  }, [latest]);

  const restore = useCallback(() => {
    const text = offer?.text ?? null;
    setOffer(null);
    return text;
  }, [offer]);
  const discard = useCallback(() => {
    removeDraft(storageKey);
    setOffer(null);
  }, [storageKey]);
  const clear = useCallback(() => {
    removeDraft(storageKey);
    initial.current = value;
    setOffer(null);
    setSavedAt(null);
    setFailed(false);
  }, [storageKey, value]);
  const flush = useCallback(() => {
    if (!pending && value !== initial.current) {
      store(storageKey, value, Date.now());
    }
  }, [pending, storageKey, value]);

  return { offer, restore, discard, clear, flush, savedAt, failed };
}
