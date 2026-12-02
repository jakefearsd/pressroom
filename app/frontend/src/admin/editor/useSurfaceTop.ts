import { useLayoutEffect, type RefObject } from 'react';

/** The gap left under the surface, in px. */
export const SURFACE_BOTTOM_MARGIN = 24;

/**
 * Tells the surface how much of the window sits above it: its own document top plus the bottom margin, as the
 * CSS variable `--editor-above-surface` that `.editor-surface` subtracts from the viewport height. Measured on
 * mount, on a window resize and whenever the layout above it changes (the header wraps, a banner appears),
 * so the surface ends at the window's foot on any screen.
 */
export function useSurfaceTop(ref: RefObject<HTMLElement | null>, bottomMargin: number = SURFACE_BOTTOM_MARGIN): void {
  useLayoutEffect(() => {
    const el = ref.current;
    if (el === null) {
      return undefined;
    }
    const measure = () => {
      const top = el.getBoundingClientRect().top + window.scrollY;
      el.style.setProperty('--editor-above-surface', `${String(Math.round(top + bottomMargin))}px`);
    };
    measure();
    window.addEventListener('resize', measure);
    // Every browser has it; jsdom does not, and the resize listener alone still covers a window change.
    const observer = typeof ResizeObserver === 'undefined' ? null : new ResizeObserver(measure);
    observer?.observe(document.body);
    return () => {
      window.removeEventListener('resize', measure);
      observer?.disconnect();
    };
  }, [ref, bottomMargin]);
}
