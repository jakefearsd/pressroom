import { useId, useState, type KeyboardEvent } from 'react';
import type { FieldErrors } from '../forms/useFieldErrors';
import { useT } from '../i18n/messages';
import { splitTags } from '../screens/media/shared';
import { useTags } from './queries';

/** The most suggestions listed at once. */
const MOST = 8;

/**
 * The tag being typed: what follows the last separator (space or comma), lower-cased as the server stores it,
 * and the text before it (kept as typed, separator included).
 */
export function currentTagFragment(value: string): { head: string; fragment: string } {
  const cut = Math.max(value.lastIndexOf(' '), value.lastIndexOf(','), value.lastIndexOf('\n'), value.lastIndexOf('\t')) + 1;
  return { head: value.slice(0, cut), fragment: value.slice(cut).toLowerCase() };
}

/**
 * The entry editor's tags field (id `entry_bean_tagsAsString`, name `bean.tagsAsString`): free text, space or comma
 * separated, with the weblog's existing tags offered by prefix for the tag being typed. A combobox over a listbox:
 * Arrow keys move, Enter or Tab accept the active suggestion, Escape closes; with none active, Enter and Tab do what
 * they always did. The suggestions are a convenience: when they cannot be read the field is a plain text field.
 */
export function TagsField({ handle, value, onChange, errors, field }: {
  handle: string; value: string; onChange: (next: string) => void; errors: FieldErrors; field: string;
}) {
  const t = useT();
  const listId = useId();
  const [asked, setAsked] = useState(false);
  const [closed, setClosed] = useState(false);
  const [active, setActive] = useState(-1);
  const tags = useTags(handle, asked);

  const { head, fragment } = currentTagFragment(value);
  const taken = new Set(splitTags(head).map((tag) => tag.toLowerCase()));
  const suggestions = fragment === '' ? [] : (tags.data ?? [])
    .map((tag) => tag.name ?? '')
    .filter((name) => name !== '' && name.startsWith(fragment) && name !== fragment && !taken.has(name))
    .slice(0, MOST);
  const open = !closed && suggestions.length > 0;
  const optionId = (index: number) => `${listId}-${String(index)}`;

  const accept = (name: string) => {
    onChange(`${head}${name} `);
    setActive(-1);
    setClosed(true);
  };

  const onKeyDown = (event: KeyboardEvent<HTMLInputElement>) => {
    switch (event.key) {
      case 'ArrowDown':
      case 'ArrowUp':
        if (suggestions.length === 0) {
          return;
        }
        event.preventDefault();
        setClosed(false);
        setActive((now) => {
          const step = event.key === 'ArrowDown' ? 1 : -1;
          return open ? (now + step + suggestions.length) % suggestions.length : step === 1 ? 0 : suggestions.length - 1;
        });
        return;
      case 'Enter':
      case 'Tab': {
        const chosen = open ? suggestions[active] : undefined;
        if (chosen !== undefined) {
          event.preventDefault();
          accept(chosen);
        }
        return;
      }
      case 'Escape':
        if (open) {
          event.preventDefault();
          event.stopPropagation();
          setClosed(true);
          setActive(-1);
        }
        return;
      default:
    }
  };

  return (
    <>
      <label className="editor-field-label" htmlFor={errors.props(field).id}>{t('weblogEdit.tags')}</label>
      <div className="tags-field">
        <input type="text" {...errors.props(field, 'form-control')} name="bean.tagsAsString" maxLength={255}
               role="combobox" aria-autocomplete="list" aria-expanded={open} aria-controls={listId} autoComplete="off"
               {...(open && active >= 0 ? { 'aria-activedescendant': optionId(active) } : {})}
               value={value}
               onChange={(e) => { setAsked(true); setClosed(false); setActive(-1); onChange(e.target.value); }}
               onKeyDown={onKeyDown}
               onBlur={() => { setClosed(true); setActive(-1); }} />
        <ul id={listId} role="listbox" className="tags-suggestions list-unstyled" hidden={!open}>
          {open ? suggestions.map((name, index) => (
            <li key={name} id={optionId(index)} role="option" aria-selected={index === active}
                className={index === active ? 'active' : undefined}
                onMouseDown={(e) => { e.preventDefault(); accept(name); }}>
              {name}
            </li>
          )) : null}
        </ul>
      </div>
    </>
  );
}
