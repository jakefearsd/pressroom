/**
 * The slash menu (spec 2.8): "/" at a line start or after whitespace opens the Insert list as a CodeMirror completion,
 * grouped as the Insert menu groups it and filtered by what the author types after the slash. Choosing a command removes
 * the typed "/query" (one change) and runs the command; dismissing the menu, or typing what matches nothing, leaves the
 * "/" as the ordinary character it is. A "/" after a letter or digit, in an address, a path or a date (a/b, https://x,
 * 1/2), or inside code, never opens it. Installed through the language data in Rich only, so Source has no slash menu.
 */
import type { Completion, CompletionContext, CompletionResult, CompletionSection, CompletionSource } from '@codemirror/autocomplete';
import { ensureSyntaxTree } from '@codemirror/language';
import type { EditorState } from '@codemirror/state';
import { EditorView } from '@codemirror/view';
import { applyChanges } from './applyChanges';
import { commandsIn, type EditorCommand } from './commandRegistry';
import { richHostFacet } from './richHost';

const CODE: ReadonlySet<string> = new Set(['FencedCode', 'CodeBlock', 'InlineCode']);

/** Whether `pos` is inside Markdown code, where a "/" is code. */
function inCode(state: EditorState, pos: number): boolean {
  const tree = ensureSyntaxTree(state, pos, 50);
  for (let node = tree?.resolveInner(pos, -1) ?? null; node !== null; node = node.parent) {
    if (CODE.has(node.name)) return true;
  }
  return false;
}

/**
 * A completion source: "/" at a line start or after whitespace, filtered by what follows; the options are the blocks and
 * content commands, grouped (CompletionSection) as the Insert menu groups them. `run` is what a chosen command does.
 * Group headings: editor.insert.group.blocks editor.insert.group.content
 */
export function slashCompletion(run: (command: EditorCommand) => void): CompletionSource {
  const groups = [
    { group: 'blocks' as const, commands: commandsIn('blocks') },
    { group: 'content' as const, commands: commandsIn('content') }
  ];
  return (context: CompletionContext): CompletionResult | null => {
    const typed = context.matchBefore(/\/[\w-]*/);
    if (typed === null) return null;
    const { state } = context;
    if (typed.from > 0 && !/\s/.test(state.sliceDoc(typed.from - 1, typed.from))) return null;
    if (inCode(state, typed.from)) return null;
    const { t } = state.facet(richHostFacet);
    const query = typed.text.slice(1).toLowerCase();
    const options: Completion[] = [];
    const matched = new Map<Completion, [number, number]>();
    groups.forEach(({ group, commands }, rank) => {
      const section: CompletionSection = { name: t(`editor.insert.group.${group}`), rank };
      for (const command of commands) {
        const label = t(command.titleKey);
        const at = label.toLowerCase().indexOf(query);
        if (at < 0 && !command.keywords.some((word) => word.includes(query))) continue;
        const option: Completion = {
          label, section,
          // Past the slash: the replaced range is "query", and the slash goes with it when the choice is made.
          apply: (view: EditorView, _option: Completion, from: number, to: number) => {
            if (applyChanges(view, [{ from: from - 1, to, insert: '' }], { userEvent: 'input.complete' })) run(command);
          }
        };
        if (at >= 0 && query !== '') matched.set(option, [at, at + query.length]);
        options.push(option);
      }
    });
    if (options.length === 0) return null;
    return { from: typed.from + 1, options, filter: false, getMatch: (option) => matched.get(option) ?? [] };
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
