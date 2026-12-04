/**
 * What each card action changes in the text. Pure: it returns changes, and a later task applies
 * them through `applyChanges`. The rule for every action: text the author did not touch never
 * changes; the blank lines between the units an action touches become exactly one blank line.
 */
import type { EditorState } from '@codemirror/state';
import type { Tree } from '@lezer/common';
import type { TextChange } from './applyChanges';
import type { CardScan, CardSpec } from './cardScan';
import { neighbourUnit, unitAt, type Unit } from './units';

export interface CardEdit {
  changes: TextChange[];
  /** The span the action may change, in the old document. */
  range: { from: number; to: number };
  /** In the new document: where the acted-on card (or the neighbour after a delete, or the caret) is. */
  focusAt: number;
}

const GAP = '\n\n';

const unitOf = (card: CardSpec): Unit => ({ from: card.from, to: card.to, card });

/** True when the line after `to` (a line end) exists and has text. */
function textFollows(state: EditorState, to: number): boolean {
  return to < state.doc.length && state.doc.lineAt(to + 1).text.trim() !== '';
}

function oneChange(from: number, to: number, insert: string, focusAt: number): CardEdit {
  return { changes: [{ from, to, insert }], range: { from, to }, focusAt };
}

export function moveCard(state: EditorState, scan: CardScan, card: CardSpec, direction: -1 | 1, tree: Tree): CardEdit | null {
  const a = unitOf(card);
  const b = neighbourUnit(state, scan, a, direction, tree);
  if (b === null) return null;
  const first = direction === 1 ? a : b;
  const second = direction === 1 ? b : a;
  const before = neighbourUnit(state, scan, first, -1, tree);
  const after = neighbourUnit(state, scan, second, 1, tree);
  const text = (u: Unit): string => state.doc.sliceString(u.from, u.to);
  const from = before === null ? first.from : before.to;
  const to = after === null ? second.to : after.from;
  const lead = before === null ? '' : GAP;
  const insert = lead + text(second) + GAP + text(first) + (after === null ? '' : GAP);
  const movedStart = direction === 1 ? lead.length + text(second).length + GAP.length : lead.length;
  return oneChange(from, to, insert, from + movedStart);
}

export function duplicateCard(state: EditorState, card: CardSpec): CardEdit {
  return oneChange(card.to, card.to, GAP + state.doc.sliceString(card.from, card.to), card.to + GAP.length);
}

export function deleteCard(state: EditorState, scan: CardScan, card: CardSpec, tree: Tree): CardEdit {
  const a = unitOf(card);
  const next = neighbourUnit(state, scan, a, 1, tree);
  const prev = neighbourUnit(state, scan, a, -1, tree);
  if (next !== null && prev !== null) {
    // Two untouched units must stay apart: when no blank line would be left between them, make one.
    const kept = state.doc.sliceString(prev.to, a.from);
    if (kept.split('\n').length - 1 < 2) return oneChange(prev.to, next.from, GAP, prev.to + GAP.length);
  }
  if (next !== null) return oneChange(a.from, next.from, '', a.from);
  if (prev !== null) return oneChange(prev.to, a.to, '', prev.from);
  const end = Math.min(a.to + 1, state.doc.length);
  return oneChange(a.from, end, '', Math.min(a.from, state.doc.length - (end - a.from)));
}

/** Where a block goes in Rich: its own lines at the caret's block boundary (2.8). */
export function blockInsertion(state: EditorState, scan: CardScan, pos: number, text: string, tree: Tree): CardEdit {
  const doc = state.doc;
  const block = text.endsWith('\n') ? text.slice(0, -1) : text;
  if (doc.length === 0) return oneChange(0, 0, block, 0);
  const line = doc.lineAt(pos);
  let holder = unitAt(state, scan, pos, tree);
  if (holder === null && line.number > 1) {
    // A blank line inside a unit (a fenced block with a gap) is inside it, not between units.
    let n = line.number - 1;
    while (n > 1 && doc.line(n).text.trim() === '') n--;
    const above = doc.line(n);
    const u = above.text.trim() === '' ? null : unitAt(state, scan, above.from, tree);
    // A section whose opener is the line above holds this blank line in its body, not as a block.
    if (u !== null && u.to > line.from && u.card?.kind !== 'section') holder = u;
  }
  if (holder !== null) {
    const insert = GAP + block + (textFollows(state, holder.to) ? '\n' : '');
    return oneChange(holder.to, holder.to, insert, holder.to + GAP.length);
  }
  const lead = line.number > 1 && doc.line(line.number - 1).text.trim() !== '' ? '\n' : '';
  const trail = line.number < doc.lines && doc.line(line.number + 1).text.trim() !== '' ? '\n' : '';
  return oneChange(line.from, line.from, lead + block + trail, line.from + lead.length);
}

/** Typing (or pasting) on a focused card: a new paragraph after it holding `typed`; focusAt is the caret after it. */
export function newParagraphAfter(state: EditorState, card: CardSpec, typed: string): CardEdit {
  const insert = GAP + typed + (textFollows(state, card.to) ? '\n' : '');
  return oneChange(card.to, card.to, insert, card.to + GAP.length + typed.length);
}

/**
 * Add text above (a card with nothing above it to click into): an empty line above the card, one blank line between,
 * and a blank line between it and what precedes it. Inserted at the card's start, so a section's first card keeps it inside the section.
 */
export function newParagraphBefore(state: EditorState, card: CardSpec): CardEdit {
  const line = state.doc.lineAt(card.from);
  const lead = line.number > 1 && state.doc.line(line.number - 1).text.trim() !== '' ? '\n' : '';
  return oneChange(card.from, card.from, `${lead}\n\n`, card.from + lead.length);
}
