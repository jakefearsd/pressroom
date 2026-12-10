/**
 * The admin tests' default window: a matchMedia that matches nothing, so the editor does not offer Rich unless a
 * test asks for it (`offerRich()` in the editor harness). jsdom had no matchMedia before 31.1.0, and the tests were
 * written against that; its own matchMedia now reports a fine pointer, which would quietly open every editor in Rich.
 */
export function installNoMatchMedia(): void {
  Object.defineProperty(window, 'matchMedia', {
    configurable: true, writable: true,
    value: (query: string) => ({
      matches: false, media: query, onchange: null,
      // CodeMirror listens on its print query (old and new API).
      addListener: () => undefined, removeListener: () => undefined,
      addEventListener: () => undefined, removeEventListener: () => undefined, dispatchEvent: () => false
    })
  });
}
