/**
 * The edge guard (review I-1): no edit the author makes at the caret ever changes, joins or deletes part of a drawn
 * block's hidden text. A drawn card or section bar is atomic, but its first and last positions are ordinary caret
 * positions, and the caret reaches them with the editor's text focused by many roads (Tab into a page that starts
 * with a card, undo, an upload finishing, a mode switch, a restored draft, the seam). From there CodeMirror's own keys
 * would glue a typed letter onto the tag (`x[hero]`, no longer a block), delete the whole atomic range in one
 * Backspace (a section's opener alone, orphaning its closer), or join the line above or below onto it.
 *
 * So the guard is a transaction filter, in the path of every edit whatever produced it: typing, IME, paste, drop,
 * completion, every delete with any modifier, cut and drag-move (CodeMirror's `input`, `delete` and `move` user
 * events). For each drawn card or bar such an edit touches, the block must come out whole: its text unchanged, still
 * on lines of its own; or, only when the author's selection covered it, removed whole with its block (a card, or the
 * whole section for a bar), as select-all then Delete does in Source (spec 2.5). Anything else is rewritten or dropped:
 *
 * - text typed, pasted or dropped at an empty caret on the block's edge goes into a new paragraph after it (after a
 *   top bar: at the top of the body), as typing on a focused card does, the caret in it;
 * - everything else (a delete from a caret, a composition, a selection that would orphan a closer or glue text onto a
 *   tag) is dropped: nothing changes, and the keys' own rules (focus the block first) do the rest.
 *
 * Rich's own writes (applyChanges, marked `richWrite`), find's Replace and Replace all, undo and redo, whole-text
 * replacements (a restored draft, the seam) and blocks shown as text are not author input at a drawn edge and pass untouched. Installed only in Rich.
 */
import { EditorState, Transaction, type ChangeSet, type Extension, type TransactionSpec } from '@codemirror/state';
import { richWrite } from './applyChanges';
import { newParagraphAfter } from './cardActions';
import { sectionBars, type CardPart, type CardSpec } from './cardScan';
import { cardScanField } from './cardScanField';
import { cardDrawn } from './drawn';
import { bandDrawn, shownAsTextField } from './shownAsText';

/**
 * The author's own edit: typed, composed, pasted, dropped or completed text, a delete or cut, a drag-move. Never a Rich
 * write, and never find's Replace or Replace all (`input.replace`, `input.replace.all`): those are the author's explicit
 * instruction about the text they searched for, which the text under a card still is (spec 2.5), so they always apply
 * (re-review N-1: one match inside a card dropped a whole Replace all).
 */
export function authoredEdit(tr: Transaction): boolean {
  return tr.docChanged && tr.annotation(richWrite) !== true && !tr.isUserEvent('input.replace')
    && (tr.isUserEvent('input') || tr.isUserEvent('delete') || tr.isUserEvent('move'));
}

/** The drawn cards and bars of the start state whose blocks the changes touch (a section's bars only while it is a band). */
function touchedParts(tr: Transaction): CardPart[] {
  const { startState: state, changes } = tr;
  const scan = state.field(cardScanField, false);
  const shown = state.field(shownAsTextField, false) ?? [];
  const out: CardPart[] = [];
  const visit = (level: readonly CardSpec[]): void => {
    for (const card of level) {
      if (!changes.touchesRange(card.from, card.to)) continue;
      if (card.kind === 'card') {
        if (cardDrawn(shown, card)) out.push({ card, from: card.from, to: card.to, bar: null, bars: null });
        continue;
      }
      const bars = sectionBars(state.doc, card);
      if (bandDrawn(shown, bars)) {
        out.push({ card, ...bars.top, bar: 'top', bars }, { card, ...bars.end, bar: 'end', bars });
      }
      visit(card.children);
    }
  };
  visit(scan?.cards ?? []);
  return out;
}

/** Whether the changes delete every character of [from, to] (adjacent deletions taken together). */
function deletesAll(changes: ChangeSet, from: number, to: number): boolean {
  let start = -1;
  let end = -1;
  let covered = false;
  changes.iterChangedRanges((fromA, toA) => {
    if (toA <= fromA) return;
    if (fromA > end) start = fromA;
    end = Math.max(end, toA);
    if (start <= from && to <= end) covered = true;
  });
  return covered;
}

/** Whether the part's text comes out of the transaction unchanged and still on lines of its own. */
function survives(tr: Transaction, part: CardPart): boolean {
  const from = tr.changes.mapPos(part.from, 1);
  const to = tr.changes.mapPos(part.to, -1);
  const doc = tr.newDoc;
  return to - from === part.to - part.from
    && doc.sliceString(from, to) === tr.startState.doc.sliceString(part.from, part.to)
    && doc.lineAt(from).from === from && doc.lineAt(to).to === to;
}

/** Whether the transaction leaves the part as the invariant allows: untouched, whole on its own lines, or removed whole by a selection that held its block. */
export function leavesWhole(tr: Transaction, part: CardPart): boolean {
  if (!tr.changes.touchesRange(part.from, part.to)) return true;
  const block = part.bar === null ? part : part.card;
  if (deletesAll(tr.changes, block.from, block.to)) {
    return tr.startState.selection.ranges.some((r) => !r.empty && r.from <= block.from && block.to <= r.to);
  }
  return survives(tr, part);
}

/** The transaction's one change when it is an insertion at the start state's single empty caret, as [where, what]; else null. */
function insertionAtCaret(tr: Transaction): [number, string] | null {
  const { selection } = tr.startState;
  if (selection.ranges.length !== 1 || !selection.main.empty) return null;
  let found: [number, string] | null = null;
  let count = 0;
  tr.changes.iterChanges((fromA, toA, _fromB, _toB, inserted) => {
    count += 1;
    if (fromA === toA && fromA === selection.main.head) found = [fromA, inserted.toString()];
  });
  return count === 1 ? found : null;
}

/** Text typed, pasted or dropped on a part's edge, as a new paragraph after it (spec 2.6), the caret where the author's own edit put it. */
function asParagraphAfter(tr: Transaction, part: CardPart, at: number, inserted: string): TransactionSpec | null {
  const typed = inserted.replace(/\r\n?/g, '\n').replace(/\n+$/, '');
  if (typed.trim() === '') return null;
  const edit = newParagraphAfter(tr.startState, { ...part.card, to: part.to }, typed);
  const within = Math.min(Math.max(0, tr.newSelection.main.head - at), typed.length);
  const userEvent = tr.annotation(Transaction.userEvent);
  return {
    changes: edit.changes,
    selection: { anchor: edit.focusAt - typed.length + within },
    scrollIntoView: true,
    ...(userEvent === undefined ? {} : { userEvent })
  };
}

/** What the guard makes of one transaction (exported for the property test): the transaction itself, a rewrite, or nothing. */
export function guardEdit(tr: Transaction): Transaction | TransactionSpec {
  if (!authoredEdit(tr)) return tr;
  const harmed = touchedParts(tr).filter((part) => !leavesWhole(tr, part));
  if (harmed.length === 0) return tr;
  const insertion = insertionAtCaret(tr);
  const part = harmed[0];
  if (harmed.length === 1 && part !== undefined && insertion !== null && !tr.isUserEvent('input.type.compose') && tr.isUserEvent('input')
    && (insertion[0] === part.from || insertion[0] === part.to)) {
    return asParagraphAfter(tr, part, insertion[0], insertion[1]) ?? {};
  }
  return {};
}

/** The guard, installed with the rest of Rich (and so never in Source). */
export const edgeGuard: Extension = EditorState.transactionFilter.of(guardEdit);

