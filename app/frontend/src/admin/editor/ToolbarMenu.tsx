import { useEffect, useRef, useState, type FocusEvent, type KeyboardEvent, type ReactNode } from 'react';

/**
 * A toolbar button that opens a small menu (the More tools and the Preview menus), closing on Escape (focus back on the
 * button), a click outside, focus leaving (the window losing focus too, as on a click into the preview frame), or a
 * click on any button inside it. The panel stays in the document while closed, so the controls in it keep their ids and
 * attributes; it is only hidden. Arrow keys move between the panel's buttons.
 */
export function ToolbarMenu({ id, label, labelledBy, buttonClassName, disabled = false, alignEnd = false, role, children }: {
  /** The button's id; the menu's is `${id}Menu`. */
  id: string;
  label: ReactNode;
  /** Ids naming the button for assistive technology, when its text alone does not. */
  labelledBy?: string;
  buttonClassName: string;
  disabled?: boolean;
  alignEnd?: boolean;
  /** `menu` when the panel holds menu items; none when it holds radio groups. */
  role?: 'menu';
  children: ReactNode;
}) {
  const [open, setOpen] = useState(false);
  const root = useRef<HTMLDivElement>(null);
  const button = useRef<HTMLButtonElement>(null);
  const panel = useRef<HTMLDivElement>(null);

  // A disabled toolbar takes the open menu with it (state adjusted during render, not in an effect).
  if (disabled && open) {
    setOpen(false);
  }

  const items = () => Array.from(panel.current?.querySelectorAll<HTMLElement>('button:not(:disabled)') ?? []);

  useEffect(() => {
    if (!open) return undefined;
    items()[0]?.focus();
    const away = (event: MouseEvent) => {
      if (!root.current?.contains(event.target as Node)) setOpen(false);
    };
    const left = () => { setOpen(false); };
    document.addEventListener('mousedown', away);
    window.addEventListener('blur', left);
    return () => {
      document.removeEventListener('mousedown', away);
      window.removeEventListener('blur', left);
    };
  }, [open]);

  const move = (event: KeyboardEvent, step: number) => {
    event.preventDefault();
    const all = items();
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

  // A pick closes the panel; focus goes back to the menu's button unless the pick moved it elsewhere (More's tools
  // put it in the editor), so a keyboard pick never leaves focus on a hidden item (review minor 8).
  const closeAfterPick = () => {
    setOpen(false);
    const active = document.activeElement;
    if (active === null || active === document.body || root.current?.contains(active) === true) button.current?.focus();
  };

  const onBlur = (event: FocusEvent) => {
    const to = event.relatedTarget as Node | null;
    if (to !== null && !root.current?.contains(to)) setOpen(false);
  };

  return (
    <div className="dropdown d-inline-block" id={`${id}Root`} ref={root} onKeyDown={onKeyDown} onBlur={onBlur}>
      <button className={`${buttonClassName} dropdown-toggle`} type="button" id={id} ref={button}
              aria-haspopup={role === 'menu' ? 'menu' : 'true'} aria-expanded={open} disabled={disabled}
              {...(labelledBy === undefined ? {} : { 'aria-labelledby': labelledBy })}
              onClick={() => { setOpen((o) => !o); }}>
        {label}
      </button>
      <div className={`dropdown-menu toolbar-menu${alignEnd ? ' toolbar-menu-end' : ''}${open ? ' show' : ''}`} id={`${id}Menu`}
           ref={panel} {...(role === undefined ? {} : { role, 'aria-labelledby': id })}
           onClick={(event) => { if ((event.target as HTMLElement).closest('button') !== null) closeAfterPick(); }}>
        {children}
      </div>
    </div>
  );
}
