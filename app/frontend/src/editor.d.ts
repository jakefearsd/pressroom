/** Types for editor.js (the CodeMirror 6 setup the JSP editors and the React admin share); the .js is not forked. */
import type { ChangeDesc, Extension } from '@codemirror/state';
import type { EditorView } from '@codemirror/view';

export interface ShortcodeOption {
  name: string;
  label: string;
  snippet: string;
}

export interface EditorOptions {
  textarea: HTMLTextAreaElement;
  label?: string;
  placeholder?: string;
  shortcodes?: readonly ShortcodeOption[];
  onChange?: () => void;
  /** Each document change, beside onChange: what changed, for mapping a position across it. */
  onChanges?: (changes: ChangeDesc) => void;
  onUpload?: (files: File[]) => void;
  onSave?: () => void;
  onPublish?: () => void;
  onHelp?: () => void;
  onBold?: () => void;
  onItalic?: () => void;
  onLink?: () => void;
  /** Rich | Source (Mod-E); left unbound when absent, so Mod-E keeps the editor's own meaning. */
  onToggleMode?: () => void;
  /** Extra CodeMirror extensions, appended after editor.js's own. */
  extensions?: readonly Extension[];
}

export interface PressroomEditor {
  view: EditorView;
  getValue(): string;
  setValue(text: string): void;
  insert(text: string): void;
  focus(): void;
  destroy(): void;
  wrapSelection(before: string, after: string, fallback: string): void;
  toggleLinePrefix(prefix: string): void;
  scrollFraction(): number;
  stats(): { words: number; minutes: number };
}

export function create(options: EditorOptions): PressroomEditor;
