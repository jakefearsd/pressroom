import { useEffect, useRef, useState, type FocusEvent, type KeyboardEvent } from 'react';
import { useT } from '../i18n/messages';
import { INSERT_ORDER, type ShortcodeCard, type ShortcodeGroup } from './shortcodeCards';

const GROUPS: readonly ShortcodeGroup[] = ['blocks', 'content'];

/**
 * The cards of one group (each card's own `group`), in INSERT_ORDER's order; a card the order does not name goes at
 * the group's end, in the order the cards came, so a new card shows up rather than vanishing from the menu.
 */
function cardsOf(cards: readonly ShortcodeCard[], group: ShortcodeGroup): ShortcodeCard[] {
  const order = INSERT_ORDER[group];
  const rank = (card: ShortcodeCard) => {
    const at = order.indexOf(card.name);
    return at < 0 ? order.length : at;
  };
  return cards.filter((card) => card.group === group).sort((a, b) => rank(a) - rank(b));
}

/**
 * The toolbar's Insert menu: the cards in two labelled groups, closing on Escape (focus back on the button), a
 * click outside, focus leaving (the window losing focus too, as on a click into the preview frame), or a pick. It
 * only reports the pick; what a card does stays with the host.
 * Group labels: editor.insert.group.blocks editor.insert.group.content
 */
export function InsertMenu({ cards, onPick, disabled = false }: {
  cards: readonly ShortcodeCard[]; onPick: (card: ShortcodeCard) => void; disabled?: boolean;
}) {
  const t = useT();
  const [open, setOpen] = useState(false);
  const root = useRef<HTMLDivElement>(null);
  const button = useRef<HTMLButtonElement>(null);
  const menu = useRef<HTMLUListElement>(null);

  // A disabled toolbar takes the open menu with it (state adjusted during render, not in an effect).
  if (disabled && open) {
    setOpen(false);
  }

  const items = () => Array.from(menu.current?.querySelectorAll<HTMLElement>('[role="menuitem"]') ?? []);

  useEffect(() => {
    if (!open) return undefined;
    items()[0]?.focus();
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

  const onBlur = (event: FocusEvent) => {
    const to = event.relatedTarget as Node | null;
    if (to !== null && !root.current?.contains(to)) setOpen(false);
  };

  return (
    <div className="dropdown d-inline-block" id="shortcodeInsertMenu" ref={root} onKeyDown={onKeyDown} onBlur={onBlur}>
      <button className="editor-tool dropdown-toggle" type="button" id="shortcodeInsertButton" ref={button}
              aria-haspopup="menu" aria-expanded={open} disabled={disabled} onClick={() => { setOpen((o) => !o); }}>
        {t('weblogEdit.insertShortcode')}
      </button>
      <ul className={`dropdown-menu insert-menu${open ? ' show' : ''}`} role="menu" ref={menu} aria-labelledby="shortcodeInsertButton">
        {GROUPS.map((group) => (
          <li key={group} role="presentation" className="insert-section">
            <span className="insert-group" role="presentation">{t(`editor.insert.group.${group}`)}</span>
            <ul role="group" aria-label={t(`editor.insert.group.${group}`)}>
              {cardsOf(cards, group).map((card) => (
                <li key={card.name} role="presentation">
                  <button type="button" role="menuitem" tabIndex={-1} className="dropdown-item shortcode-card"
                          data-shortcode={card.name} data-snippet={card.snippet} data-chooser={String(card.usesMediaChooser)}
                          onClick={() => { setOpen(false); onPick(card); }}>
                    {t(card.labelKey)}
                  </button>
                </li>
              ))}
            </ul>
          </li>
        ))}
      </ul>
    </div>
  );
}
