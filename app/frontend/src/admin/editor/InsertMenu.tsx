import { useT } from '../i18n/messages';
import { inInsertOrder, type EditorCommand } from './rich/commandRegistry';
import { SHORTCODE_CARDS, type ShortcodeGroup } from './shortcodeCards';
import { useDropdown } from './useDropdown';

const GROUPS: readonly ShortcodeGroup[] = ['blocks', 'content'];

/**
 * The toolbar's Insert menu: the registry's blocks and content commands in two labelled groups, closing as `useDropdown`
 * says or on a pick. It only reports the pick; what a command does is its own `run`, which the host calls.
 * Group labels: editor.insert.group.blocks editor.insert.group.content
 */
export function InsertMenu({ commands, onPick, disabled = false }: {
  commands: readonly EditorCommand[]; onPick: (command: EditorCommand) => void; disabled?: boolean;
}) {
  const t = useT();
  const { open, toggle, close, root, button, panel, onKeyDown, onBlur } = useDropdown<HTMLUListElement>('[role="menuitem"]', disabled);

  return (
    <div className="dropdown d-inline-block" id="shortcodeInsertMenu" ref={root} onKeyDown={onKeyDown} onBlur={onBlur}>
      <button className="editor-tool dropdown-toggle" type="button" id="shortcodeInsertButton" ref={button}
              aria-haspopup="menu" aria-expanded={open} disabled={disabled} onClick={toggle}>
        {t('weblogEdit.insertShortcode')}
      </button>
      <ul className={`dropdown-menu insert-menu${open ? ' show' : ''}`} role="menu" ref={panel} aria-labelledby="shortcodeInsertButton">
        {GROUPS.map((group) => (
          <li key={group} role="presentation" className="insert-section">
            <span className="insert-group" role="presentation">{t(`editor.insert.group.${group}`)}</span>
            <ul role="group" aria-label={t(`editor.insert.group.${group}`)}>
              {inInsertOrder(commands, group).map((command) => {
                const card = SHORTCODE_CARDS.find((c) => c.name === command.id);
                return (
                  <li key={command.id} role="presentation">
                    <button type="button" role="menuitem" tabIndex={-1} className="dropdown-item shortcode-card"
                            data-shortcode={command.id} data-snippet={card?.snippet ?? ''} data-chooser={String(card?.usesMediaChooser === true)}
                            onClick={() => { close(); onPick(command); }}>
                      {t(command.titleKey)}
                    </button>
                  </li>
                );
              })}
            </ul>
          </li>
        ))}
      </ul>
    </div>
  );
}
