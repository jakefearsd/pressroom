import { useId, useLayoutEffect, useRef, useState, type KeyboardEvent, type SyntheticEvent } from 'react';
import type { FieldErrors } from '../forms/useFieldErrors';
import { useT } from '../i18n/messages';
import { splitTags } from '../screens/media/shared';
import { useTags } from './queries';

/** The most suggestions listed at once. */
const MOST = 8;

/** The field's length limit; a completion that would pass it is not offered. */
const MAX_LENGTH = 255;

/**
 * The tag being typed: what lies between the last separator (space or comma) before the caret and the caret,
 * lower-cased as the server stores it, and the text before it (kept as typed, separator included). The caret
 * defaults to the end of the text.
 */
export function currentTagFragment(value: string, caret: number = value.length): { head: string; fragment: string } {
  const before = value.slice(0, caret);
  const cut = Math.max(before.lastIndexOf(' '), before.lastIndexOf(','), before.lastIndexOf('\n'), before.lastIndexOf('\t')) + 1;
  return { head: before.slice(0, cut), fragment: before.slice(cut).toLowerCase() };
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
  const [caretAt, setCaretAt] = useState<number | null>(null);
  const input = useRef<HTMLInputElement>(null);
  const placeCaret = useRef<number | null>(null);
  const tags = useTags(handle, asked);

  // Where the writer is typing: the caret, which may be mid-text; the end when it has not been read yet.
  const caret = Math.min(caretAt ?? value.length, value.length);
  const { head, fragment } = currentTagFragment(value, caret);
  // What follows the caret once the rest of the word under it is dropped: accepting a suggestion replaces the word.
  const tail = value.slice(caret).replace(/^[^\s,]+/, '');
  // A completion ends in a space unless a separator already follows it.
  const after = (name: string) => `${/^[\s,]/.test(tail) ? '' : ' '}${tail}`.length + name.length;
  const taken = new Set(splitTags(head).map((tag) => tag.toLowerCase()));
  const suggestions = fragment === '' ? [] : (tags.data ?? [])
    .map((tag) => tag.name ?? '')
    .filter((name) => name !== '' && name.startsWith(fragment) && name !== fragment && !taken.has(name)
      && head.length + after(name) <= MAX_LENGTH)
    .slice(0, MOST);
  const open = !closed && suggestions.length > 0;
  const optionId = (index: number) => `${listId}-${String(index)}`;

  // After a completion the caret goes behind the inserted tag (set once the new value is on the input).
  useLayoutEffect(() => {
    if (placeCaret.current !== null) {
      input.current?.setSelectionRange(placeCaret.current, placeCaret.current);
      placeCaret.current = null;
    }
  }, [value]);

  const accept = (name: string) => {
    const space = /^[\s,]/.test(tail) ? '' : ' ';
    const at = head.length + name.length + space.length;
    placeCaret.current = at;
    setCaretAt(at);
    onChange(`${head}${name}${space}${tail}`);
    setActive(-1);
    setClosed(true);
  };

  const follow = (event: SyntheticEvent<HTMLInputElement>) => { setCaretAt(event.currentTarget.selectionStart); };

  const onKeyDown = (event: KeyboardEvent<HTMLInputElement>) => {
    // The Enter or Tab that commits an input method's composition is not ours to take (Safari reports it as 229).
    if (event.nativeEvent.isComposing || event.keyCode === 229) {
      return;
    }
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
        <input ref={input} type="text" {...errors.props(field, 'form-control')} name="bean.tagsAsString" maxLength={MAX_LENGTH}
               role="combobox" aria-autocomplete="list" aria-expanded={open} aria-controls={listId} autoComplete="off"
               {...(open && active >= 0 ? { 'aria-activedescendant': optionId(active) } : {})}
               value={value}
               onChange={(e) => { setAsked(true); setClosed(false); setActive(-1); follow(e); onChange(e.target.value); }}
               onKeyDown={onKeyDown} onKeyUp={follow} onClick={follow} onSelect={follow}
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
