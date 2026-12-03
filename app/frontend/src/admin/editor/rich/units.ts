/**
 * The top-level units of an entry in Rich mode: a card (or section), or one top-level Markdown
 * block, as whole lines. Pure: no DOM and no CodeMirror view. The card actions move, copy and
 * delete units, so what counts as one thing is decided here and nowhere else.
 */
import { ensureSyntaxTree, syntaxTree } from '@codemirror/language';
import type { EditorState, Text } from '@codemirror/state';
import type { Tree } from '@lezer/common';
import type { CardScan, CardSpec } from './cardScan';

/** A top-level unit: a card (or section), or one top-level Markdown block, as whole lines. */
export interface Unit { from: number; to: number; card: CardSpec | null; }

/** The tree to read units from: complete up to `upto` if that is quick, else what there is. */
export function unitTree(state: EditorState, upto: number): Tree {
  return ensureSyntaxTree(state, upto, 100) ?? syntaxTree(state);
}

/** The cards at one nesting level and the span of lines they stand in. */
interface Level { cards: readonly CardSpec[]; from: number; to: number; }

const isBlank = (doc: Text, lineNo: number): boolean => doc.line(lineNo).text.trim() === '';

/** The level whose body holds `pos`: the innermost section whose body lines include it, else the document. */
function levelAt(doc: Text, scan: CardScan, pos: number): Level {
  let level: Level = { cards: scan.cards, from: 0, to: doc.length };
  for (;;) {
    const section = level.cards.find((c) => c.kind === 'section' && c.from <= pos && pos <= c.to);
    if (section === undefined) return level;
    const bodyFrom = doc.lineAt(section.from).to + 1;
    const bodyTo = doc.lineAt(section.to).from - 1;
    if (pos < bodyFrom || pos > bodyTo) return level;
    level = { cards: section.children, from: bodyFrom, to: bodyTo };
  }
}

/** The run of non-blank lines around line `lineNo`, as line numbers. */
function runAround(doc: Text, lineNo: number): { first: number; last: number } {
  let first = lineNo;
  while (first > 1 && !isBlank(doc, first - 1)) first--;
  let last = lineNo;
  while (last < doc.lines && !isBlank(doc, last + 1)) last++;
  return { first, last };
}

/** The unit holding the non-blank line that contains `pos`, inside `level`. */
function unitOnLine(state: EditorState, level: Level, pos: number, tree: Tree): Unit {
  const doc = state.doc;
  const card = level.cards.find((c) => c.from <= pos && pos <= c.to);
  if (card !== undefined) return { from: card.from, to: card.to, card };
  const line = doc.lineAt(pos);
  let from: number;
  let to: number;
  const node = pos < tree.length ? tree.topNode.childAfter(line.from) : null;
  if (node !== null && node.from <= line.from && line.from < node.to) {
    from = doc.lineAt(node.from).from;
    const end = node.to > node.from && doc.sliceString(node.to - 1, node.to) === '\n' ? node.to - 1 : node.to;
    to = doc.lineAt(end).to;
  } else {
    const run = runAround(doc, line.number);
    from = doc.line(run.first).from;
    to = doc.line(run.last).to;
  }
  from = Math.max(from, level.from);
  to = Math.min(to, level.to);
  for (const c of level.cards) {
    if (c.to < line.from) from = Math.max(from, c.to + 1);
    else if (c.from > line.to) to = Math.min(to, c.from - 1);
  }
  return { from, to, card: null };
}

/** The unit holding `pos`, or null on a blank line. */
export function unitAt(state: EditorState, scan: CardScan, pos: number, tree: Tree): Unit | null {
  const doc = state.doc;
  const line = doc.lineAt(pos);
  if (line.text.trim() === '') return null;
  return unitOnLine(state, levelAt(doc, scan, pos), pos, tree);
}

/** The unit next to `of` on the side `direction`, within the same section body (or the document); null at the edge. */
export function neighbourUnit(state: EditorState, scan: CardScan, of: Unit, direction: -1 | 1, tree: Tree): Unit | null {
  const doc = state.doc;
  const level = levelAt(doc, scan, of.from);
  let n = doc.lineAt(direction === 1 ? of.to : of.from).number + direction;
  while (n >= 1 && n <= doc.lines && isBlank(doc, n)) n += direction;
  if (n < 1 || n > doc.lines) return null;
  const line = doc.line(n);
  if (line.from < level.from || line.to > level.to) return null;
  return unitOnLine(state, level, line.from, tree);
}
