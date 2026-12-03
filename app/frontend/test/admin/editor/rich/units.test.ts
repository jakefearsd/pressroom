import { markdown } from '@codemirror/lang-markdown';
import { syntaxTree } from '@codemirror/language';
import { EditorState } from '@codemirror/state';
import { scanCards } from '../../../../src/admin/editor/rich/cardScan';
import { neighbourUnit, unitAt, unitTree, type Unit } from '../../../../src/admin/editor/rich/units';

const stateOf = (doc: string): EditorState => EditorState.create({ doc, extensions: [markdown()] });

function setup(doc: string) {
  const state = stateOf(doc);
  return { state, scan: scanCards(doc), tree: unitTree(state, doc.length) };
}
const text = (state: EditorState, u: Unit | null): string | null => (u === null ? null : state.doc.sliceString(u.from, u.to));

describe('units', () => {
  it('the unit after a card is the next card when one starts there', () => {
    const doc = '[cta label="A"]\n\n[cta label="B"]';
    const { state, scan, tree } = setup(doc);
    const a = unitAt(state, scan, 0, tree) as Unit;
    const b = neighbourUnit(state, scan, a, 1, tree) as Unit;
    expect(text(state, b)).toBe('[cta label="B"]');
    expect(b.card?.name).toBe('cta');
  });

  it('else the Markdown block there', () => {
    const doc = '[cta label="A"]\n\n# Head\n\n- one\n- two\n\n  more\n\n```\ncode\n\nstill\n```\n\nEnd';
    const { state, scan, tree } = setup(doc);
    let u = unitAt(state, scan, 0, tree) as Unit;
    const seen: (string | null)[] = [];
    for (let i = 0; i < 4; i++) {
      u = neighbourUnit(state, scan, u, 1, tree) as Unit;
      seen.push(text(state, u));
      expect(u.card).toBeNull();
    }
    expect(seen).toEqual(['# Head', '- one\n- two\n\n  more', '```\ncode\n\nstill\n```', 'End']);
    expect(neighbourUnit(state, scan, u, 1, tree)).toBeNull();
    expect(text(state, neighbourUnit(state, scan, u, -1, tree))).toBe('```\ncode\n\nstill\n```');
  });

  it('a paragraph running straight into a card line stops before the card', () => {
    const doc = 'Para one\nPara two\n[cta label="A"]\nAfter';
    const { state, scan, tree } = setup(doc);
    expect(text(state, unitAt(state, scan, 0, tree))).toBe('Para one\nPara two');
    const card = unitAt(state, scan, doc.indexOf('[cta'), tree) as Unit;
    expect(text(state, neighbourUnit(state, scan, card, -1, tree))).toBe('Para one\nPara two');
    expect(text(state, neighbourUnit(state, scan, card, 1, tree))).toBe('After');
  });

  it('a blank line is no unit', () => {
    const { state, scan, tree } = setup('a\n\nb');
    expect(unitAt(state, scan, 2, tree)).toBeNull();
  });

  it('inside a section the neighbours stop at its bars', () => {
    const doc = '[section]\nIn one\n\n[cta label="A"]\n\nIn two\n[/section]\nOutside';
    const { state, scan, tree } = setup(doc);
    const first = unitAt(state, scan, doc.indexOf('In one'), tree) as Unit;
    expect(first.card).toBeNull();
    expect(neighbourUnit(state, scan, first, -1, tree)).toBeNull();
    const card = neighbourUnit(state, scan, first, 1, tree) as Unit;
    expect(card.card?.name).toBe('cta');
    const last = neighbourUnit(state, scan, card, 1, tree) as Unit;
    expect(text(state, last)).toBe('In two');
    expect(neighbourUnit(state, scan, last, 1, tree)).toBeNull();
    const section = unitAt(state, scan, 0, tree) as Unit;
    expect(section.card?.kind).toBe('section');
    expect(text(state, neighbourUnit(state, scan, section, 1, tree))).toBe('Outside');
  });

  it('past a partial tree the unit is the blank-line-separated run', () => {
    const filler = Array.from({ length: 60000 }, (_, i) => `Line ${i} of filler text\n`).join('\n');
    const doc = `${filler}\n\n[cta label="A"]\n\nTail one\nTail two\n\nLast`;
    const state = stateOf(doc);
    const tree = syntaxTree(state);
    expect(tree.length).toBeLessThan(doc.length);
    const scan = scanCards(doc);
    const at = doc.indexOf('Tail one');
    expect(at).toBeGreaterThan(tree.length);
    expect(text(state, unitAt(state, scan, at + 2, tree))).toBe('Tail one\nTail two');
    const card = unitAt(state, scan, doc.indexOf('[cta'), tree) as Unit;
    expect(text(state, neighbourUnit(state, scan, card, 1, tree))).toBe('Tail one\nTail two');
    expect(text(state, neighbourUnit(state, scan, card, -1, tree))).toBe('Line 59999 of filler text');
  });
});
