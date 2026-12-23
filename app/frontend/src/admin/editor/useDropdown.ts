import { useEffect, useRef, useState, type FocusEvent, type KeyboardEvent, type RefObject } from 'react';

/** What a toolbar menu spreads on its root, its button and its panel. */
export interface Dropdown<P extends HTMLElement> {
  open: boolean;
  toggle: () => void;
  close: () => void;
  root: RefObject<HTMLDivElement | null>;
  button: RefObject<HTMLButtonElement | null>;
  panel: RefObject<P | null>;
  onKeyDown: (event: KeyboardEvent) => void;
  onBlur: (event: FocusEvent) => void;
}

/**
 * The behaviour the editor toolbar's menus share: opening moves focus to the first item, arrow keys go round the items
 * (and open the menu from its button), and it closes on Escape (focus back on the button), a mousedown outside, focus
 * leaving it, or the toolbar being disabled. `itemSelector` finds the items inside the panel.
 */
export function useDropdown<P extends HTMLElement>(itemSelector: string, disabled: boolean): Dropdown<P> {
  const [open, setOpen] = useState(false);
  const root = useRef<HTMLDivElement>(null);
  const button = useRef<HTMLButtonElement>(null);
  const panel = useRef<P>(null);

  // A disabled toolbar takes the open menu with it (state adjusted during render, not in an effect).
  if (disabled && open) {
    setOpen(false);
  }

  useEffect(() => {
    if (!open) return undefined;
    panel.current?.querySelector<HTMLElement>(itemSelector)?.focus();
    const away = (event: MouseEvent) => {
      if (!root.current?.contains(event.target as Node)) setOpen(false);
    };
    // A click into the preview iframe sends no mousedown here and blurs with no relatedTarget: the window's own blur
    // (fired only when this window loses focus, never for focus moving inside it) is what closes the menu then.
    const left = () => { setOpen(false); };
    document.addEventListener('mousedown', away);
    window.addEventListener('blur', left);
    return () => {
      document.removeEventListener('mousedown', away);
      window.removeEventListener('blur', left);
    };
  }, [open, itemSelector]);

  const move = (event: KeyboardEvent, step: number) => {
    event.preventDefault();
    const all = Array.from(panel.current?.querySelectorAll<HTMLElement>(itemSelector) ?? []);
    if (all.length === 0) return;
    const at = all.indexOf(document.activeElement as HTMLElement);
    const next = at < 0 ? (step > 0 ? 0 : all.length - 1) : (at + step + all.length) % all.length;
    all[next]?.focus();
  };

  const onKeyDown = (event: KeyboardEvent) => {
    if (event.key === 'Escape' && open) {
      event.preventDefault();
      setOpen(false);
      button.current?.focus();
    } else if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
      if (open) move(event, event.key === 'ArrowDown' ? 1 : -1);
      else if (event.target === button.current) { event.preventDefault(); setOpen(true); }
    }
  };

  const onBlur = (event: FocusEvent) => {
    const to = event.relatedTarget as Node | null;
    if (to !== null && !root.current?.contains(to)) setOpen(false);
  };

  return { open, toggle: () => { setOpen((o) => !o); }, close: () => { setOpen(false); }, root, button, panel, onKeyDown, onBlur };
}
