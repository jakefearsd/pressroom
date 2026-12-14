import { useCallback, useRef, useState } from 'react';

export interface Busy {
  /** True while a call started through `once` is running: disable the buttons that start one. */
  busy: boolean;
  /** Runs `fn` unless one is already running (resolves undefined then): a second click sends no second request. */
  once: <R>(fn: () => Promise<R>) => Promise<R | undefined>;
}

/**
 * The guard for a row action or a dialog confirm: one call at a time. A ref carries the
 * answer between two clicks in the same tick; the state is what the buttons disable on.
 */
export function useBusy(): Busy {
  const running = useRef(false);
  const [busy, setBusy] = useState(false);
  const once = useCallback(async <R,>(fn: () => Promise<R>): Promise<R | undefined> => {
    if (running.current) {
      return undefined;
    }
    running.current = true;
    setBusy(true);
    try {
      return await fn();
    } finally {
      running.current = false;
      setBusy(false);
    }
  }, []);
  return { busy, once };
}
