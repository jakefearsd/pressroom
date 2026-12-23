import { useEffect, useLayoutEffect, useRef } from 'react';
import { useLocation, useNavigationType } from 'react-router';

/** How long a restore waits for a screen that is still loading to grow tall enough. */
const PATIENCE_MS = 5_000;
/** What a person does to scroll for themselves: the page then stays theirs. */
const TAKES_OVER = ['wheel', 'touchstart', 'keydown', 'pointerdown'] as const;

/** Scrolls to `y`, again as the page grows, until it gets there, the person takes over or patience runs out. Returns the way to stop. */
function restore(y: number): () => void {
  window.scrollTo(0, y);
  if (window.scrollY >= Math.floor(y) || typeof ResizeObserver === 'undefined') {
    return () => undefined;
  }
  const observer = new ResizeObserver(() => {
    window.scrollTo(0, y);
    if (window.scrollY >= Math.floor(y)) {
      stop();
    }
  });
  const timer = setTimeout(() => { stop(); }, PATIENCE_MS);
  function stop() {
    observer.disconnect();
    clearTimeout(timer);
    TAKES_OVER.forEach((type) => { window.removeEventListener(type, stop); });
  }
  TAKES_OVER.forEach((type) => { window.addEventListener(type, stop, { passive: true }); });
  observer.observe(document.body);
  return stop;
}

/**
 * Where the window is after a navigation: a new screen starts at its top (or at the element its address names), Back and
 * Forward return to where that screen was left, and a change of the query alone (a filter, a page of a list) moves
 * nothing. The router's own ScrollRestoration jumps to the top on a filter and restores once, before a list has loaded.
 */
export function ScrollMemory() {
  const location = useLocation();
  const type = useNavigationType();
  const left = useRef(new Map<string, number>());
  const shown = useRef<typeof location | null>(null);

  useEffect(() => {
    // The app does it while it runs; a tab that leaves it (a full page load) is the browser's again.
    const take = () => { window.history.scrollRestoration = 'manual'; };
    const giveBack = () => { window.history.scrollRestoration = 'auto'; };
    const note = () => {
      if (shown.current !== null) {
        left.current.set(shown.current.key, window.scrollY);
      }
    };
    take();
    window.addEventListener('pageshow', take);
    window.addEventListener('pagehide', giveBack);
    window.addEventListener('scroll', note, { passive: true });
    return () => {
      giveBack();
      window.removeEventListener('pageshow', take);
      window.removeEventListener('pagehide', giveBack);
      window.removeEventListener('scroll', note);
    };
  }, []);

  useLayoutEffect(() => {
    const before = shown.current;
    shown.current = location;
    if (before === null || before.key === location.key) {
      return undefined;
    }
    const y = left.current.get(location.key);
    if (type === 'POP' && y !== undefined) {
      return restore(y);
    }
    const target = location.hash === '' ? null : document.getElementById(location.hash.slice(1));
    if (target !== null && (before.pathname !== location.pathname || before.hash !== location.hash)) {
      target.scrollIntoView({ behavior: 'instant' });
    } else if (before.pathname !== location.pathname) {
      window.scrollTo(0, 0);
    }
    // A screen nobody scrolls (a filtered list opened where the last one stood) is remembered too.
    left.current.set(location.key, window.scrollY);
    return undefined;
  }, [location, type]);

  return null;
}
