/** The 401 of a session that is still signed in, but no longer carries administrator rights. */
const LIMITED = 'session.limited';

/** Whether any call has answered 401: the session ended, or is limited. A tiny external store. */
export interface SessionStore {
  expired(): boolean;
  /** Of an expired one: whether the person is still signed in and only has to unlock the admin area. */
  limited(): boolean;
  /** Takes the 401's problem code; the first one stands. */
  expire(code?: string): void;
  subscribe(listener: () => void): () => void;
}

export function createSessionStore(): SessionStore {
  let expired = false;
  let limited = false;
  const listeners = new Set<() => void>();
  return {
    expired: () => expired,
    limited: () => limited,
    expire(code) {
      if (!expired) {
        expired = true;
        limited = code === LIMITED;
        listeners.forEach((listener) => { listener(); });
      }
    },
    subscribe(listener) {
      listeners.add(listener);
      return () => { listeners.delete(listener); };
    }
  };
}
