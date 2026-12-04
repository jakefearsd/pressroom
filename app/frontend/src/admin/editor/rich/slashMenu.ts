/**
 * The slash menu (spec 2.8): "/" at a line start or after whitespace opens the Insert list as a CodeMirror completion,
 * grouped as the Insert menu groups it and filtered by what the author types after the slash (any script, ignoring case
 * and accents). Choosing a command does not touch the text itself: it hands the command the "/query" range, and the
 * command's own write replaces that range with the block in ONE change (so one undo gives the typed text back); a command
 * that opens a form or a chooser leaves the "/query" in the text until it saves, and a cancel leaves it exactly as typed.
 * Dismissing the menu, or typing what matches nothing, leaves the "/" as the ordinary character it is, and after Escape the
 * menu stays closed for that word. A "/" after a letter or digit, in an address, a path or a date (a/b, https://x, 1/2),
 * inside code, or inside a card, a section bar or a block's tag text never opens it. Installed through the language data
 * in Rich only, so Source has no slash menu.
 */
import { closeCompletion, completionStatus } from '@codemirror/autocomplete';
import type { Completion, CompletionContext, CompletionResult, CompletionSection, CompletionSource } from '@codemirror/autocomplete';
import { ensureSyntaxTree } from '@codemirror/language';
import { MapMode, type EditorState, type Extension } from '@codemirror/state';
import { EditorView } from '@codemirror/view';
import { commandsIn, type EditorCommand } from './commandRegistry';
import { partAt } from './cardScan';
import { cardScanField } from './cardScanField';
import { richHostFacet } from './richHost';
import { shownAsTextField } from './shownAsText';

/** The typed "/query" a chosen command replaces: its range and the text it held when chosen. */
export interface SlashRange { from: number; to: number; text: string; }

const CODE: ReadonlySet<string> = new Set(['FencedCode', 'CodeBlock', 'InlineCode']);

/** Whether `pos` is inside Markdown code, where a "/" is code. */
function inCode(state: EditorState, pos: number): boolean {
  const tree = ensureSyntaxTree(state, pos, 50);
  for (let node = tree?.resolveInner(pos, -1) ?? null; node !== null; node = node.parent) {
    if (CODE.has(node.name)) return true;
  }
  return false;
}

/** The slash and the letters, digits and marks of any script (and _ and -) after it, ending at `pos`. */
const TYPED = /\/[\p{L}\p{N}\p{M}_-]*$/u;
/** A shortcode tag begun and not closed earlier on the line: the "/" is inside its text. */
const OPEN_TAG = /\[\/?[A-Za-z][^\]]*$/;

/** Whether `pos` is in text Rich draws as a card or bar, shows as text, or a tag still being written. */
function inBlockText(state: EditorState, pos: number): boolean {
  const scan = state.field(cardScanField, false);
  if (scan !== undefined && partAt(state.doc, scan, pos) !== null) return true;
  if ((state.field(shownAsTextField, false) ?? []).some((range) => range.from <= pos && pos <= range.to)) return true;
  const line = state.doc.lineAt(pos);
  return OPEN_TAG.test(state.sliceDoc(line.from, pos));
}

/** Lower case without accents, each folded unit mapped to the index of the character it came from (for the highlight). */
function fold(text: string): { folded: string; origin: number[] } {
  let folded = '';
  const origin: number[] = [];
  let index = 0;
  for (const char of text) {
    const plain = char.normalize('NFD').replace(/\p{M}/gu, '').toLowerCase();
    for (let i = 0; i < plain.length; i += 1) origin.push(index);
    folded += plain;
    index += char.length;
  }
  return { folded, origin };
}

/** Where each view's menu was dismissed: the position of the "/" of the word it was dismissed on. */
const dismissed = new WeakMap<EditorView, number>();

/** Notes a menu closed by the author (no text changed) so the same word does not reopen it; keeps the note on its "/" as text changes. */
export const slashDismissal: Extension = EditorView.updateListener.of((update) => {
  const { view } = update;
  const noted = dismissed.get(view);
  if (noted !== undefined) {
    // A change that deletes the noted "/" itself (a new "/" typed over a selected "/word") starts a new word: forget the
    // note. Letters typed right after a bare "/" do not delete it, so they keep the menu closed (re-review N-4).
    const kept = update.changes.mapPos(noted, 1, MapMode.TrackAfter);
    const at = kept === null ? -1 : update.changes.mapPos(noted, -1);
    if (kept !== null && update.state.sliceDoc(at, at + 1) === '/') dismissed.set(view, at); else dismissed.delete(view);
  }
  // Only a close that leaves the caret where it was (Escape) is noted; noting a close because the caret moved away
  // would mark whatever "/word" the caret landed after.
  const moved = update.startState.selection.main.head !== update.state.selection.main.head;
  if (!update.docChanged && !moved && completionStatus(update.startState) === 'active' && completionStatus(update.state) === null) {
    const head = update.state.selection.main.head;
    const line = update.state.doc.lineAt(head);
    const typed = TYPED.exec(update.state.sliceDoc(line.from, head));
    if (typed !== null) dismissed.set(view, line.from + typed.index);
  }
});

/**
 * A completion source: "/" at a line start or after whitespace, filtered by what follows; the options are the blocks and
 * content commands, grouped (CompletionSection) as the Insert menu groups them. `run` is what a chosen command does, given
 * the "/query" range it replaces.
 * Group headings: editor.insert.group.blocks editor.insert.group.content
 */
export function slashCompletion(run: (command: EditorCommand, range: SlashRange) => void): CompletionSource {
  const groups = [
    { group: 'blocks' as const, commands: commandsIn('blocks') },
    { group: 'content' as const, commands: commandsIn('content') }
  ];
  return (context: CompletionContext): CompletionResult | null => {
    const { state } = context;
    const line = state.doc.lineAt(context.pos);
    const typed = TYPED.exec(state.sliceDoc(line.from, context.pos));
    if (typed === null) return null;
    const slash = line.from + typed.index;
    if (slash > line.from && !/\s/.test(state.sliceDoc(slash - 1, slash))) return null;
    if (context.view !== undefined && dismissed.get(context.view) === slash) return null;
    if (inCode(state, slash) || inBlockText(state, slash)) return null;
    const { t } = state.facet(richHostFacet);
    const query = fold(typed[0].slice(1)).folded;
    const options: Completion[] = [];
    const matched = new Map<Completion, [number, number]>();
    groups.forEach(({ group, commands }, rank) => {
      const section: CompletionSection = { name: t(`editor.insert.group.${group}`), rank };
      for (const command of commands) {
        const label = t(command.titleKey);
        const { folded, origin } = fold(label);
        const at = folded.indexOf(query);
        if (at < 0 && !command.keywords.some((word) => fold(word).folded.includes(query))) continue;
        const option: Completion = {
          label, section,
          // Past the slash: the "/query" is [from - 1, to]; the command's own write replaces it, so nothing is deleted here.
          apply: (view: EditorView, _option: Completion, from: number, to: number) => {
            if (view.composing) return;
            closeCompletion(view);
            run(command, { from: from - 1, to, text: view.state.sliceDoc(from - 1, to) });
          }
        };
        if (at >= 0 && query !== '') {
          const last = origin[at + query.length - 1] ?? 0;
          matched.set(option, [origin[at] ?? 0, last + (String.fromCodePoint(label.codePointAt(last) ?? 32)).length]);
        }
        options.push(option);
      }
    });
    if (options.length === 0) return null;
    return { from: slash + 1, options, filter: false, getMatch: (option) => matched.get(option) ?? [] };
  };
}

/** The list as the approved mock draws it: a caps group label, one quiet row each, the chosen row on the accent wash. */
export const slashTheme = EditorView.theme({
  '&.cm-editor .cm-tooltip.cm-tooltip-autocomplete': {
    backgroundColor: 'var(--surface)', border: '1px solid var(--line)', borderRadius: '6px', padding: '6px 0', color: 'var(--ink)'
  },
  '&.cm-editor .cm-tooltip.cm-tooltip-autocomplete > ul': {
    fontFamily: 'var(--font-ui)', fontSize: '14.5px', lineHeight: '1.6', minWidth: '210px', maxHeight: '34em'
  },
  '&.cm-editor .cm-tooltip.cm-tooltip-autocomplete > ul > li': { padding: '2px 14px', whiteSpace: 'nowrap', color: 'var(--ink)', lineHeight: '1.6' },
  '&.cm-editor .cm-tooltip.cm-tooltip-autocomplete > ul > li[aria-selected]': { backgroundColor: 'var(--accent-quiet)', color: 'var(--ink)' },
  '&.cm-editor .cm-tooltip-autocomplete .cm-completionMatchedText': { textDecoration: 'none', fontWeight: '600' },
  // CodeMirror draws a group heading as a <completion-section> element, with no class of its own.
  '&.cm-editor .cm-tooltip.cm-tooltip-autocomplete > ul > completion-section': {
    fontSize: '12px', letterSpacing: '.08em', textTransform: 'uppercase', fontWeight: '600', color: 'var(--ink-soft)',
    padding: '4px 14px 2px', border: 'none', opacity: '1', lineHeight: '1.6'
  },
  '&.cm-editor .cm-tooltip-autocomplete .cm-completionIcon': { display: 'none' }
});
