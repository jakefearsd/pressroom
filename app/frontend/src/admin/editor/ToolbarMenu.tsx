import type { ReactNode } from 'react';
import { useDropdown } from './useDropdown';

/**
 * A toolbar button that opens a small menu (the More tools and the Preview menus), closing as `useDropdown` says or on a
 * click on any button inside it. The panel stays in the document while closed, so the controls in it keep their ids and
 * attributes; it is only hidden.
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
  const { open, toggle, close, root, button, panel, onKeyDown, onBlur } = useDropdown<HTMLDivElement>('button:not(:disabled)', disabled);

  // A pick closes the panel; focus goes back to the menu's button unless the pick moved it elsewhere (More's tools
  // put it in the editor), so a keyboard pick never leaves focus on a hidden item (review minor 8).
  const closeAfterPick = () => {
    close();
    const active = document.activeElement;
    if (active === null || active === document.body || root.current?.contains(active) === true) button.current?.focus();
  };

  return (
    <div className="dropdown d-inline-block" id={`${id}Root`} ref={root} onKeyDown={onKeyDown} onBlur={onBlur}>
      <button className={`${buttonClassName} dropdown-toggle`} type="button" id={id} ref={button}
              aria-haspopup={role === 'menu' ? 'menu' : 'true'} aria-expanded={open} disabled={disabled}
              {...(labelledBy === undefined ? {} : { 'aria-labelledby': labelledBy })}
              onClick={toggle}>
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
