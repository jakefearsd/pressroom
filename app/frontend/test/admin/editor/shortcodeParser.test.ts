import { readFileSync } from 'node:fs';
import { parserWork, parseShortcodes, tagsAt, walkOrder, type Attr, type Tag } from '../../../src/admin/editor/shortcodeParser';

interface Fixture {
  name: string;
  names: string[];
  text: string;
  expect: { name: string; attributes: [string, string][]; body: string | null; written?: string }[];
}

const fixtures: Fixture[] = JSON.parse(
  readFileSync('../src/test/resources/shortcodes/parser-fixtures.json', 'utf8')
).cases;

function only<T>(items: readonly T[], index = 0): T {
  const item = items[index];
  if (item === undefined) throw new Error(`no item at ${index}`);
  return item;
}

/** The attributes as the Java map holds them: a repeated key keeps its first position and last value. */
function asMap(attrs: readonly Attr[]): [string, string][] {
  const map = new Map<string, string>();
  for (const a of attrs) map.set(a.key, a.value);
  return [...map.entries()];
}

describe('shortcodeParser', () => {
  it('matches every shared fixture in walk order', () => {
    expect(fixtures.length).toBeGreaterThan(40);
    for (const f of fixtures) {
      const seen = walkOrder(parseShortcodes(f.text, f.names)).map(t => ({
        name: t.name, attributes: asMap(t.attrs), body: t.body
      }));
      const expected = f.expect.map(e => ({ name: e.name, attributes: e.attributes, body: e.written ?? e.body }));
      expect({ case: f.name, tags: seen }).toEqual({ case: f.name, tags: expected });
    }
  });

  it('reports offsets: from/to/bodyFrom/bodyTo slice back to the source', () => {
    const text = 'pre [a x="1"]one [b y=2 /] two[/a] mid [b]z[/b] [c/] post';
    const tags = parseShortcodes(text, ['a', 'b', 'c']);
    expect(tags.map(t => text.slice(t.from, t.to))).toEqual(['[a x="1"]one [b y=2 /] two[/a]', '[b]z[/b]', '[c/]']);
    const [a, b, c] = [only(tags, 0), only(tags, 1), only(tags, 2)];
    expect(text.slice(a.from, a.openEnd)).toBe('[a x="1"]');
    expect(text.slice(a.bodyFrom, a.bodyTo)).toBe('one [b y=2 /] two');
    expect(a.body).toBe('one [b y=2 /] two');
    expect(a.selfClosing).toBe(false);
    expect(b.body).toBe('z');
    expect(c.selfClosing).toBe(true);
    expect([c.bodyFrom, c.bodyTo, c.body]).toEqual([-1, -1, null]);
    const inner = only(a.children);
    expect(text.slice(inner.from, inner.to)).toBe('[b y=2 /]');
    expect(inner.selfClosing).toBe(true);
    expect(a.attrs).toEqual([{ key: 'x', value: '1', quote: '"' }]);
    expect(inner.attrs).toEqual([{ key: 'y', value: '2', quote: '' }]);
  });

  it('keeps the quote kind and source order of every attribute', () => {
    const tag = only(parseShortcodes("[A K=1 j='2' l=\"3\" k=4]", ['a']));
    expect(tag.name).toBe('a');
    expect(tag.attrs).toEqual([
      { key: 'k', value: '1', quote: '' }, { key: 'j', value: '2', quote: "'" },
      { key: 'l', value: '3', quote: '"' }, { key: 'k', value: '4', quote: '' }
    ]);
  });

  it('strips trailing whitespace the way Java does before reading a self-close slash', () => {
    const attrs = (text: string): string[] => only(parseShortcodes(text, ['a'])).attrs.map(a => a.value);
    expect(only(parseShortcodes('[a x="1"\u2003/]', ['a'])).selfClosing).toBe(true);
    expect(attrs('[a x="1"\u2003/] [/a]')).toEqual(['1']);
    // a no-break space is not Java whitespace: it stays in a bare value
    expect(attrs('[a x=1\u00A0/]')).toEqual(['1\u00A0']);
    expect(only(parseShortcodes('[a x="1"\u001C/]', ['a'])).selfClosing).toBe(true);
  });

  it('offsets stay absolute for a tag nested in a body and after an escape', () => {
    const text = '[[a]] and [a]x [[/a]] y [b k=1][/a]';
    const a = only(parseShortcodes(text, ['a', 'b']));
    expect(text.slice(a.from, a.to)).toBe('[a]x [[/a]] y [b k=1][/a]');
    expect(text.slice(only(a.children).from, only(a.children).to)).toBe('[b k=1]');
  });

  it('tagsAt returns the outermost-first chain', () => {
    const text = '0 [a]1 [b]2[/b] 3[/a] 4';
    const tags = parseShortcodes(text, ['a', 'b']);
    const names = (offset: number): string[] => tagsAt(tags, offset).map((t: Tag) => t.name);
    expect(names(0)).toEqual([]);
    expect(names(text.indexOf('1'))).toEqual(['a']);
    expect(names(text.indexOf('2'))).toEqual(['a', 'b']);
    expect(names(text.indexOf('b]2') + 1)).toEqual(['a', 'b']);
    expect(names(text.indexOf('3'))).toEqual(['a']);
    expect(names(text.indexOf('4'))).toEqual([]);
    expect(names(text.indexOf('[a]'))).toEqual(['a']);
    // A caret right after a closing bracket is still in that tag (where typing "]" leaves it).
    expect(names(text.indexOf('[a]') + '[a]1 [b]2[/b] 3[/a]'.length)).toEqual(['a']);
    expect(names(text.indexOf('[/b]') + '[/b]'.length)).toEqual(['a', 'b']);
    expect(names(text.indexOf('[a]') + '[a]1 [b]2[/b] 3[/a] '.length)).toEqual([]);
  });

  it('the whitespace test spells the characters Java does not count as whitespace as escapes', () => {
    const source = readFileSync('src/admin/editor/shortcodeParser.ts', 'utf8');
    expect(source).not.toMatch(/[\u00A0\u2007\u202F]/);
    // Java's stripTrailing keeps a no-break space (not Character.isWhitespace) and strips an en space.
    expect(only(parseShortcodes('[b x=1 /\u00A0]', ['b'])).selfClosing).toBe(false);
    expect(only(parseShortcodes('[b x=1 /\u2002]', ['b'])).selfClosing).toBe(true);
  });

  it('parses 100000 characters of unclosed prose in under 1 second', () => {
    const text = '[Note that ' + 'the rest of this paragraph runs on. '.repeat(3000);
    expect(text.length).toBeGreaterThan(100000);
    const started = performance.now();
    expect(parseShortcodes(text, ['a'])).toEqual([]);
    expect(performance.now() - started).toBeLessThan(1000);
  });

  it('20000 quoted values in under 1 second', () => {
    const text = '[a word=x' + ' a="b"'.repeat(20000) + ']';
    const started = performance.now();
    const tag = only(parseShortcodes(text, ['a']));
    expect(tag.attrs).toHaveLength(20001);
    expect(performance.now() - started).toBeLessThan(1000);
  });
});

describe('the parser\'s cost (review minor 10)', () => {
  /** How many opening tags the parser tries to read for `text`: work, not time. */
  const work = (text: string, names: string[]) => {
    const before = parserWork.matchOpen;
    parseShortcodes(text, names);
    return parserWork.matchOpen - before;
  };
  const page = (n: number) => Array.from({ length: n }, (_, i) => `[image id="m${String(i)}"]\n\nSee [the map](https://example.com/${String(i)}).`).join('\n\n');
  const names = ['image', 'hero', 'section', 'contact'];

  it('tags with no closer anywhere after them cost the same per tag however many there are', () => {
    const small = work(page(200), names);
    const large = work(page(1600), names);
    expect(small).toBeGreaterThan(200);
    // Linear: eight times the tags, about eight times the work (quadratic would be about 64).
    expect(large / small).toBeLessThan(10);
  });

  it('the answer is unchanged by the shortcut: a closer after the tag is still found, and one before it never is', () => {
    const text = '[/hero] [hero]a [image id="x"] b[/hero] [hero]tail';
    const tags = parseShortcodes(text, names);
    expect(tags.map((t) => [t.name, t.body])).toEqual([['hero', 'a [image id="x"] b'], ['hero', null]]);
  });
});
