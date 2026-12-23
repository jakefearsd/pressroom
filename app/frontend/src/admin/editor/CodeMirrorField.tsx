import { useEffect, useImperativeHandle, useRef, type Ref } from 'react';
import { EditorView } from '@codemirror/view';
import { useLatest } from './useLatest';
import { applyChanges, type ApplyOptions, type TextChange } from './rich/applyChanges';
import { ChangeSet, type ChangeDesc, type Extension } from '@codemirror/state';
import { blockInsertion } from './rich/cardActions';
import { flattenCards, scanCards } from './rich/cardScan';
import type { SlashRange } from './rich/slashMenu';
import { focusAfter, focusCardHolding } from './rich/cardFocus';
import { cardScanField } from './rich/cardScanField';
import { sharedTree } from './rich/runCardAction';
import { switchWriteMode, topVisibleOffset, writeModeOf, writeModeSetup, type WriteMode } from './rich/writeModeField';
import { create, type PressroomEditor, type ShortcodeOption } from '../../editor.js';

/** What the surface and the screen may do to the editor: editor.js's own API plus the one in-place replace. */
export interface EditorHandle extends PressroomEditor {
  /** Inserts `text` (Rich: as a block on its own lines); false when Rich refused the write (read-only, an IME composing). */
  insert(text: string): boolean;
  /** Replaces the first occurrence of `needle`, leaving the caret where it is; false when it is gone. */
  replaceInEditor(needle: string, replacement: string): boolean;
  /** Puts the caret at `offset`, scrolled to the editor's top, and focuses the editor; nothing while an IME is composing. */
  scrollToOffset(offset: number): void;
  /** The offset at the top of the editor's visible text (within a wrapped line, in proportion to how far down it is). */
  topVisibleOffset(): number;
  /** Every Rich write: sorted, clamped, one undo step; false (nothing written) when read-only, composing, empty or overlapping, or with no editor. */
  applyChanges(changes: readonly TextChange[], options?: ApplyOptions): boolean;
  /**
   * Rich: the next `insert` replaces `range` (the "/query" a slash-menu choice typed) with the block, in one change, when that range still
   * holds the same text and the caret is at its end; otherwise it is an ordinary insert and the text stays. `null` forgets it (a cancel).
   * One use only: any insert, Source's too, forgets it.
   */
  replaceOnInsert(range: SlashRange | null): void;
  /** Rich: focuses the innermost card holding `offset` as a unit (the card stays drawn); false in Source, when no card holds it, or while composing. */
  focusCardAt(offset: number): boolean;
}

/** Whether `block` (a block's own text, from column 0) is drawn as a card where it lands: a real block, not a table or an upload placeholder. */
const isCardText = (block: string): boolean => flattenCards(scanCards(block)).some((card) => card.from === 0);

/**
 * Writes a block insertion and puts the caret where the author goes on: on the new card (focused) when the block is one;
 * otherwise (a table, an upload's placeholder) on an empty paragraph line of its own after it: the block, a blank line,
 * the caret's line, a blank line, then the text that followed (at the end of the text, nothing after the caret's line).
 * Line breaks already there count, none is added twice. So the next words are a paragraph, never glued in front of the
 * block, tight under it (a table row, part of the image's HTML block) or onto the next paragraph (review I-2, re-review
 * N-3). One write, one undo step; false when refused.
 */
function writeBlock(view: EditorView, changes: TextChange[], block: string, focusAt: number): boolean {
  if (isCardText(block)) {
    if (!applyChanges(view, changes, { selection: { anchor: focusAt } })) return false;
    focusAfter(view, focusAt);
    return true;
  }
  const end = focusAt + block.length;
  const set = ChangeSet.of(changes, view.state.doc.length);
  const after = set.apply(view.state.doc);
  let breaks = 0;
  while (end + breaks < after.length && after.sliceString(end + breaks, end + breaks + 1) === '\n') breaks += 1;
  const wanted = end + breaks === after.length ? 2 : 4;
  let write = changes;
  if (breaks < wanted) {
    const combined = set.compose(ChangeSet.of({ from: end, insert: '\n'.repeat(wanted - breaks) }, set.newLength));
    write = [];
    combined.iterChanges((from, to, _fromB, _toB, inserted) => { write.push({ from, to, insert: inserted.toString() }); });
  }
  if (!applyChanges(view, write, { selection: { anchor: end + 2 }, scrollIntoView: true })) return false;
  view.focus();
  return true;
}

/**
 * Rich's insert: `text` as a block on its own lines at the caret's block boundary (after the paragraph or unit holding the
 * caret, never inside one), then the caret on it (see writeBlock). Leading line breaks are the block's own spacing, which
 * Rich supplies. With a still-valid `replace` (a slash-menu "/query"), the block is placed as if the "/query" were not
 * there and both are one change. False when the write was refused (read-only, or an IME composing): nothing changed.
 */
function insertBlock(view: EditorView, text: string, replace: SlashRange | null): boolean {
  const block = text.replace(/^\n+/, '').replace(/\n$/, '');
  const { state } = view;
  const holds = replace !== null && state.selection.main.head === replace.to && state.sliceDoc(replace.from, replace.to) === replace.text;
  if (!holds) {
    const edit = blockInsertion(state, state.field(cardScanField), state.selection.main.head, block, sharedTree(state));
    return writeBlock(view, edit.changes, block, edit.focusAt);
  }
  const removal = ChangeSet.of({ from: replace.from, to: replace.to, insert: '' }, state.doc.length);
  const without = state.update({ changes: removal }).state;
  const edit = blockInsertion(without, without.field(cardScanField), replace.from, block, sharedTree(without));
  const combined = removal.compose(ChangeSet.of(edit.changes, without.doc.length));
  const changes: TextChange[] = [];
  combined.iterChanges((from, to, _fromB, _toB, inserted) => { changes.push({ from, to, insert: inserted.toString() }); });
  return writeBlock(view, changes, block, edit.focusAt);
}

export interface CodeMirrorFieldProps {
  /** The text; a change that did not come from typing (a restored draft, a reload) is pushed into the editor. */
  value: string;
  onChange: (text: string) => void;
  /** Each document change, for mapping a position across it (the preview's source marks). */
  onDocChange?: (change: ChangeDesc) => void;
  label: string;
  placeholder: string;
  shortcodes: readonly ShortcodeOption[];
  onSave?: () => void;
  onPublish?: () => void;
  onHelp?: () => void;
  onBold?: () => void;
  onItalic?: () => void;
  onLink?: () => void;
  /** Mod-E; offer it only where Rich is offered, since a key with no callback is left to the editor. */
  onToggleMode?: () => void;
  onUpload?: (files: File[]) => void;
  /** Rich or Source; a changed value switches the mode in place (the mode at mount is the first value). Default 'source'. */
  writeMode?: WriteMode;
  /** The extensions Rich adds; called each time the mode becomes Rich. Default none. */
  rich?: () => Extension;
  ref?: Ref<EditorHandle>;
}

/**
 * The CodeMirror 6 editor of editor.js (the same `create()` the JSP editors mount, not a
 * fork) inside React. editor.js wants a textarea it can hide and a wrapper it inserts before
 * it, so both live in a host div React renders no children into: React never sees the DOM
 * the editor adds. The editor is created once; callbacks are read through a ref so a new
 * render never rebuilds it (and a rebuild would lose the caret and the undo history).
 */
export function CodeMirrorField(props: CodeMirrorFieldProps) {
  const host = useRef<HTMLDivElement>(null);
  const editor = useRef<EditorHandle | null>(null);
  const armed = useRef<SlashRange | null>(null);
  const { ref: handleRef, value } = props;
  const latest = useLatest(props);

  useImperativeHandle(handleRef, () => ({
    get view() { return editor.current?.view as EditorHandle['view']; },
    getValue: () => editor.current?.getValue() ?? '',
    setValue: (text) => { editor.current?.setValue(text); },
    insert: (text) => {
      const view = editor.current?.view;
      const replace = armed.current;
      armed.current = null;
      // Rich puts a block on its own lines; Source inserts at the caret, as it always has.
      if (view !== undefined && writeModeOf(view.state) === 'rich') return insertBlock(view, text, replace);
      editor.current?.insert(text);
      return true;
    },
    replaceOnInsert: (range) => { armed.current = range; },
    focus: () => { editor.current?.focus(); },
    destroy: () => { editor.current?.destroy(); },
    wrapSelection: (before, after, fallback) => { editor.current?.wrapSelection(before, after, fallback); },
    toggleLinePrefix: (prefix) => { editor.current?.toggleLinePrefix(prefix); },
    scrollFraction: () => editor.current?.scrollFraction() ?? 0,
    stats: () => editor.current?.stats() ?? { words: 0, minutes: 0 },
    replaceInEditor(needle, replacement) {
      const view = editor.current?.view;
      if (view === undefined) {
        return false;
      }
      const at = view.state.doc.toString().indexOf(needle);
      if (at < 0) {
        return false;
      }
      if (writeModeOf(view.state) !== 'rich') {
        view.dispatch({ changes: { from: at, to: at + needle.length, insert: replacement } });
        return true;
      }
      // Rich writes through applyChanges (its own undo step). An IME composing refuses it: the replace waits for the
      // composition to end and tries once more (the needle found again, wherever the author's typing has moved it).
      if (view.composing) {
        view.contentDOM.addEventListener('compositionend', () => {
          setTimeout(() => { this.replaceInEditor(needle, replacement); }, 0);
        }, { once: true });
        return true;
      }
      return applyChanges(view, [{ from: at, to: at + needle.length, insert: replacement }]);
    },
    scrollToOffset(offset) {
      const view = editor.current?.view;
      // A dispatch during composition would cut the IME's text short: the caret stays where the author is typing.
      if (view === undefined || view.composing) {
        return;
      }
      const at = Math.min(Math.max(0, offset), view.state.doc.length);
      // At the top, as the preview puts the block at the editor's top line: the clicked block is at the top of both.
      view.dispatch({ selection: { anchor: at }, effects: EditorView.scrollIntoView(at, { y: 'start' }) });
      view.focus();
    },
    topVisibleOffset() {
      const view = editor.current?.view;
      return view === undefined ? 0 : topVisibleOffset(view);
    },
    applyChanges(changes, options) {
      const view = editor.current?.view;
      return view === undefined ? false : applyChanges(view, changes, options);
    },
    focusCardAt(offset) {
      const view = editor.current?.view;
      return view === undefined ? false : focusCardHolding(view, offset);
    }
  }), []);

  useEffect(() => {
    const element = host.current;
    if (element === null) {
      return undefined;
    }
    const textarea = document.createElement('textarea');
    textarea.id = 'edit_content';
    textarea.rows = 18;
    textarea.value = latest.current.value;
    element.append(textarea);
    // Each callback is looked up when it fires, but only offered to editor.js when this screen
    // supplied one: a key with no callback is left to CodeMirror (see keys.js).
    const via = (name: 'onSave' | 'onPublish' | 'onHelp' | 'onBold' | 'onItalic' | 'onLink' | 'onToggleMode') =>
      latest.current[name] === undefined ? {} : { [name]: () => { latest.current[name]?.(); } };
    const created = create({
      textarea,
      label: latest.current.label,
      placeholder: latest.current.placeholder,
      shortcodes: latest.current.shortcodes,
      extensions: [writeModeSetup(latest.current.writeMode ?? 'source', () => latest.current.rich?.() ?? [])],
      ...via('onSave'), ...via('onPublish'), ...via('onHelp'), ...via('onBold'), ...via('onItalic'), ...via('onLink'), ...via('onToggleMode'),
      ...(latest.current.onUpload === undefined ? {} : { onUpload: (files: File[]) => { latest.current.onUpload?.(files); } }),
      onChange: () => { latest.current.onChange(created.getValue()); },
      onChanges: (changes: ChangeDesc) => { latest.current.onDocChange?.(changes); }
    });
    editor.current = created as EditorHandle;
    // The stand-in carries the id a refusal names (`text`); what focuses it means the editor that hides it.
    textarea.focus = () => { created.focus(); };
    // The browser suite's seam (it/support/Editor.java), the names the JSP editors' page script gave: the one
    // place a test reads or replaces the text without naming the editor's DOM.
    const seam = window as unknown as Record<string, unknown>;
    seam['pressroomGetEntryText'] = () => created.getValue();
    seam['pressroomSetEntryText'] = (text: string) => { created.setValue(text); };
    return () => {
      delete seam['pressroomGetEntryText'];
      delete seam['pressroomSetEntryText'];
      created.destroy();
      textarea.remove();
      editor.current = null;
    };
  }, [latest]);

  useEffect(() => {
    const current = editor.current;
    if (current !== null && current.getValue() !== value) {
      current.setValue(value);
    }
  }, [value]);

  const { writeMode } = props;
  useEffect(() => {
    const view = editor.current?.view;
    if (view !== undefined) {
      switchWriteMode(view, writeMode ?? 'source');
    }
  }, [writeMode]);

  return <div className="editor-write" ref={host} />;
}
