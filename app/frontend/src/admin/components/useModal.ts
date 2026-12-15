import { useEffect, type RefObject } from 'react';
import { useLatest } from '../editor/useLatest';

const FOCUSABLE = 'a[href], button:not([disabled]), input:not([disabled]):not([type="hidden"]), select:not([disabled]), '
  + 'textarea:not([disabled]), [tabindex]:not([tabindex="-1"])';

/** The dialogs open now, innermost last: only the innermost keeps Tab. */
const open: object[] = [];

/** Keeps Tab inside `root`: off its last control to its first, off its first (Shift+Tab) to its last. */
function trapTab(event: KeyboardEvent, root: HTMLElement): void {
  const controls = [...root.querySelectorAll<HTMLElement>(FOCUSABLE)];
  const first = controls[0];
  const last = controls[controls.length - 1];
  if (first === undefined || last === undefined) {
    event.preventDefault();
    return;
  }
  const active = document.activeElement;
  if (!root.contains(active)) {
    event.preventDefault();
    (event.shiftKey ? last : first).focus();
  } else if (event.shiftKey && active === first) {
    event.preventDefault();
    last.focus();
  } else if (!event.shiftKey && active === last) {
    event.preventDefault();
    first.focus();
  }
}

/**
 * What every modal does: focus starts where `initial` says, Escape cancels, Tab stays inside `root`, and focus goes back to
 * what had it. It runs once per dialog: `onCancel` is read through a ref, because hosts pass an inline arrow, and an effect
 * keyed on it re-ran on every render of the host, pulling focus back to the first control while the person was typing.
 */
export function useModal(root: RefObject<HTMLElement | null>, onCancel: () => void, initial: () => HTMLElement | null | undefined): void {
  const cancel = useLatest(onCancel);
  const start = useLatest(initial);
  useEffect(() => {
    const token = {};
    open.push(token);
    const before = document.activeElement;
    (start.current() ?? root.current?.querySelector<HTMLElement>(FOCUSABLE))?.focus();
    const onKey = (event: KeyboardEvent) => {
      if (event.key === 'Escape') {
        if (open[open.length - 1] === token) {
          cancel.current();
        }
      } else if (event.key === 'Tab' && open[open.length - 1] === token && root.current !== null) {
        trapTab(event, root.current);
      }
    };
    document.addEventListener('keydown', onKey);
    return () => {
      document.removeEventListener('keydown', onKey);
      open.splice(open.indexOf(token), 1);
      if (before instanceof HTMLElement) {
        before.focus();
      }
    };
  }, [root, cancel, start]);
}
