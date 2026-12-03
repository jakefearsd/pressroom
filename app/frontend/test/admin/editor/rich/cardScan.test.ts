import { readFileSync } from 'node:fs';
import { parseShortcodes } from '../../../../src/admin/editor/shortcodeParser';
import { CARD_NAMES, cardAt, flattenCards, scanCards, type CardSpec } from '../../../../src/admin/editor/rich/cardScan';

interface Fixture { name: string; names: string[]; text: string; cards?: [number, number][]; }

const fixtures: Fixture[] = JSON.parse(
  readFileSync('../src/test/resources/shortcodes/parser-fixtures.json', 'utf8')
).cases;

/** The oracle: top-level tags that start a line and end a line, widened to whole lines. */
function oracle(f: Fixture): [number, number][] {
  const out: [number, number][] = [];
  for (const t of parseShortcodes(f.text, f.names)) {
    if (t.from !== 0 && f.text.charAt(t.from - 1) !== '\n') continue;
    const m = /^([ \t]*)(?:\n|$)/.exec(f.text.slice(t.to));
    if (m === null) continue;
    out.push([t.from, t.to + (m[1] ?? '').length]);
  }
  return out;
}

const lineOf = (text: string, pos: number): number => text.slice(0, pos).split('\n').length;
const ranges = (cards: readonly CardSpec[]): [number, number][] => cards.map((c) => [c.from, c.to]);
const only = <T,>(items: readonly T[], i = 0): T => {
  const item = items[i];
  if (item === undefined) throw new Error(`no item ${i}`);
  return item;
};

describe('scanCards', () => {
  it('card ranges are exactly the top-level whole-line tags of every parser fixture', () => {
    for (const f of fixtures) {
      const scan = scanCards(f.text, f.names);
      // A fixture that names a real block and leaves it unclosed is an unparsed opener, not a card.
      const expected = oracle(f).filter(([from]) => !scan.unparsed.some((u) => u.from === from));
      expect({ case: f.name, cards: ranges(scan.cards) }).toEqual({ case: f.name, cards: expected });
      if (f.cards !== undefined) {
        expect({ case: f.name, lines: scan.cards.map((c) => [lineOf(f.text, c.from), lineOf(f.text, c.to)]) })
          .toEqual({ case: f.name, lines: f.cards });
      }
    }
  });

  it('an inline tag, an escaped tag and an indented opener stay text', () => {
    const text = 'Use [cta label="a"] here.\n\n[[cta label="b"]]\n\n  [cta label="c"]\n\nx [cta label="d"]\n';
    expect(scanCards(text, ['cta'])).toEqual({ cards: [], unparsed: [] });
  });

  it('an unclosed container is an unparsed opener, not a card', () => {
    expect(scanCards('[timeline]\n[event title="a"]x[/event]\n')).toEqual({ cards: [], unparsed: [{ name: 'timeline', from: 0 }] });
    expect(scanCards('Hi\n\n[section tone="soft"]\ntext\n')).toEqual({ cards: [], unparsed: [{ name: 'section', from: 4 }] });
    expect(scanCards('[map]\n')).toEqual({ cards: [], unparsed: [{ name: 'map', from: 0 }] });
    expect(scanCards('[faq]\n[q]a[/q]\n')).toEqual({ cards: [], unparsed: [{ name: 'faq', from: 0 }] });
  });

  it('a block that cannot be read as a block is an unparsed opener', () => {
    expect(scanCards('[hero]\n').unparsed).toEqual([{ name: 'hero', from: 0 }]);
    expect(scanCards('[posts]no body[/posts]\n').unparsed).toEqual([{ name: 'posts', from: 0 }]);
  });

  it('a whole-line tag whose name is not asked for is ignored', () => {
    expect(scanCards('[cta label="a"]\n', ['hero'])).toEqual({ cards: [], unparsed: [] });
    expect(only(scanCards('[cta label="a"]\n').cards).kind).toBe('card');
    expect(CARD_NAMES).toContain('hero');
  });

  it('a section\'s whole-line blocks are its children', () => {
    const text = '[section]\nText\n\n[hero]\nHi\n[/hero]\nmid [cta label="x"] line\n[/section]\n';
    const scan = scanCards(text);
    const section = only(scan.cards);
    expect(scan.cards).toHaveLength(1);
    expect(section.kind).toBe('section');
    expect(section.sectionFrom).toBeNull();
    expect(section.children.map((c) => c.name)).toEqual(['hero']);
    const hero = only(section.children);
    expect(text.slice(hero.from, hero.to)).toBe('[hero]\nHi\n[/hero]');
    expect(hero.sectionFrom).toBe(0);
    expect(hero.kind).toBe('card');
    expect(hero.children).toEqual([]);
    expect(flattenCards(scan).map((c) => c.name)).toEqual(['section', 'hero']);
  });

  it('a section in a section is a section with children', () => {
    const text = '[section]\n[section tone="soft"]\n[cta label="x"]\n[/section]\n[/section]\n';
    const scan = scanCards(text);
    const outer = only(scan.cards);
    const inner = only(outer.children);
    expect(inner.kind).toBe('section');
    expect(inner.sectionFrom).toBe(0);
    expect(only(inner.children).sectionFrom).toBe(inner.from);
    expect(flattenCards(scan).map((c) => c.name)).toEqual(['section', 'section', 'cta']);
  });

  it('two cards with nothing between them are two cards', () => {
    const text = '[cta label="a"]\n[cta label="b"]\n';
    expect(ranges(scanCards(text).cards)).toEqual([[0, 15], [16, 31]]);
  });

  it('a card at the very start and one at the very end', () => {
    const text = '[subpages]\ntext\n[cta label="a"]';
    expect(ranges(scanCards(text).cards)).toEqual([[0, 10], [16, 31]]);
  });

  it('trailing spaces and tabs belong to the card; other trailing text does not', () => {
    expect(ranges(scanCards('[subpages] \t\nx').cards)).toEqual([[0, 12]]);
    expect(scanCards('[subpages] x\n').cards).toEqual([]);
  });

  // The editor's document is always LF (CodeMirror normalises line breaks), so CRLF is not scanned for.
  it('CRLF text is not a concern: the LF text is what is tested', () => {
    expect(ranges(scanCards('a\n[subpages]\nb\n').cards)).toEqual([[2, 12]]);
  });

  it('cardAt finds the innermost card, bounds included', () => {
    const text = '[section]\n[cta label="x"]\n[/section]\n';
    const scan = scanCards(text);
    const section = only(scan.cards);
    const cta = only(section.children);
    expect(cardAt(scan, 0)).toBe(section);
    expect(cardAt(scan, cta.from)).toBe(cta);
    expect(cardAt(scan, cta.to)).toBe(cta);
    expect(cardAt(scan, cta.to + 1)).toBe(section);
    expect(cardAt(scan, section.to)).toBe(section);
    expect(cardAt(scan, section.to + 1)).toBeNull();
    expect(cardAt(scanCards('plain'), 2)).toBeNull();
  });
});
