import { useEffect, useRef, type RefObject } from 'react';

const inWindow = (box: DOMRect) => box.top >= 0 && box.bottom <= window.innerHeight;

/** Brings `element` into the window by the shortest way; one that is wholly in it already moves nothing. Never animated. */
export function reveal(element: Element | null): void {
  if (element !== null && !inWindow(element.getBoundingClientRect())) {
    element.scrollIntoView({ block: 'nearest', behavior: 'instant' });
  }
}

/** Whether a message beside a refused control is on screen: the person is looking at it, so nothing may scroll away from it. */
const messageBesideControlInSight = () => [...document.querySelectorAll('.invalid-feedback')].some((message) => {
  const box = message.getBoundingClientRect();
  return box.height > 0 && inWindow(box);
});

/**
 * For a message that answers what the person just did: on mount it is brought into the window, wherever the page was
 * scrolled. It waits for the effects of the same render, because a refusal also puts the focus in the field it names
 * (forms/useFieldErrors); a `refusal` whose message shows beside that field leaves the window there.
 */
export function useReveal<E extends Element>({ refusal = false, still = false }: { refusal?: boolean; still?: boolean } = {}): RefObject<E | null> {
  const box = useRef<E>(null);
  useEffect(() => {
    if (still) {
      return;
    }
    queueMicrotask(() => {
      if (!(refusal && messageBesideControlInSight())) {
        reveal(box.current);
      }
    });
  }, [refusal, still]);
  return box;
}
