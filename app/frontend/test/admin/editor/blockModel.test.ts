import { readFileSync } from 'node:fs';
import {
  BlockParseError, UnserializableValueError, emptyChild, emptyModel, modelFromTag, serializeBlock, validateBlock,
  type BlockModel
} from '../../../src/admin/editor/blockModel';
import { BLOCK_SCHEMAS, BLOCK_TAG_NAMES, schemaOf } from '../../../src/admin/editor/blockSchemas';
import { parseShortcodes } from '../../../src/admin/editor/shortcodeParser';

interface FixtureItem { lead: string; values: Record<string, string>; extras: [string, string][]; }
interface Fixture {
  note: string; block: string; values: Record<string, string>; extras: [string, string][];
  items?: FixtureItem[]; tail?: string; text: string;
}

const fixtures: Fixture[] = JSON.parse(readFileSync('../src/test/resources/shortcodes/block-forms.json', 'utf8'));

/** A model with every schema field present ('' when the fixture leaves it out), as modelFromTag builds it. */
function full(name: string, values: Record<string, string>, extras: [string, string][]): BlockModel {
  const filled: Record<string, string> = {};
  for (const f of schemaOf(name)?.fields ?? []) filled[f.name] = values[f.name] ?? '';
  return { name, values: filled, extras, items: [], tail: '' };
}

function fixtureModel(f: Fixture): BlockModel {
  const model = full(f.block, f.values, f.extras);
  const childName = BLOCK_SCHEMAS[f.block]?.child?.name;
  if (childName !== undefined) {
    model.items = (f.items ?? []).map((i) => ({ lead: i.lead, model: full(childName, i.values, i.extras) }));
    model.tail = f.tail ?? '';
  }
  return model;
}

function parse(text: string, schemaName?: string): BlockModel {
  const [tag] = parseShortcodes(text, BLOCK_TAG_NAMES);
  if (tag === undefined) throw new Error('no tag');
  return modelFromTag(text, tag, schemaName ?? tag.name);
}

describe('blockModel', () => {
  it('has fixtures for every block, a two-child container, a nested block, an extra and a one-line child body', () => {
    expect(new Set(fixtures.map((f) => f.block))).toEqual(new Set(Object.keys(BLOCK_SCHEMAS)));
    expect(fixtures.some((f) => (f.items?.length ?? 0) >= 2)).toBe(true);
    expect(fixtures.some((f) => f.block === 'section' && /\[hero/.test(f.values.body ?? ''))).toBe(true);
    expect(fixtures.some((f) => f.extras.length > 0)).toBe(true);
    expect(fixtures.some((f) => f.items?.some((i) => i.values.body !== undefined && !i.values.body.includes('\n')))).toBe(true);
  });

  it('serialises every shared form fixture to its text', () => {
    for (const f of fixtures) {
      expect({ note: f.note, text: serializeBlock(fixtureModel(f)) }).toEqual({ note: f.note, text: f.text });
    }
  });

  it('parses every fixture text back to its values', () => {
    for (const f of fixtures) {
      expect({ note: f.note, model: parse(f.text) }).toEqual({ note: f.note, model: fixtureModel(f) });
    }
  });

  it('a form-written block parses to the values it was written from', () => {
    for (const f of fixtures) {
      const model = fixtureModel(f);
      expect(parse(serializeBlock(model))).toEqual(model);
    }
  });

  it('keeps unknown attributes and child content byte for byte', () => {
    const before = 'Intro\n\n';
    const after = '\n\nOutro [[hero]] stays';
    const block = '[cards style="grid" data-x="a]b" ]\n' +
      '[card title="One"]First[/card]\nprose between [b]children[/b]\n[note]x[/note]\n' +
      '[card title="Two" href="/two"]\nSecond\n\nbody\n[/card]\n[/cards]';
    const text = before + block + after;
    const [tag] = parseShortcodes(text, BLOCK_TAG_NAMES);
    if (tag === undefined) throw new Error('no tag');
    const model = modelFromTag(text, tag, 'cards');
    expect(model.extras).toEqual([['data-x', 'a]b']]);
    const first = model.items[0];
    if (first === undefined) throw new Error('no item');
    first.model.values.title = 'Changed';
    const written = serializeBlock(model);
    expect(written).toBe(block.replace('title="One"', 'title="Changed"').replace('style="grid" data-x="a]b" ]', 'style="grid" data-x="a]b"]'));
    // the unknown attribute sits after the modelled one
    expect(written.indexOf('style="grid"')).toBeLessThan(written.indexOf('data-x="a]b"'));
    // the unknown [note] child, its odd contents and the prose between children are untouched
    expect(written).toContain('\nprose between [b]children[/b]\n[note]x[/note]\n');
  });

  it('rewrites only the edited block', () => {
    const text = 'before [posts count="3"] and [hero]Hi[/hero] after';
    const [, hero] = parseShortcodes(text, BLOCK_TAG_NAMES);
    if (hero === undefined) throw new Error('no hero');
    const model = modelFromTag(text, hero, 'hero');
    model.values.body = 'Hello';
    const next = text.slice(0, hero.from) + serializeBlock(model) + text.slice(hero.to);
    expect(next).toBe('before [posts count="3"] and [hero]Hello[/hero] after');
  });

  it('omits defaults that were absent', () => {
    expect(serializeBlock(parse('[hero]x[/hero]'))).toBe('[hero]x[/hero]');
    expect(serializeBlock(parse('[cards]\n[card title="a"][/card]\n[/cards]'))).toBe('[cards]\n[card title="a"][/card]\n[/cards]');
    expect(serializeBlock(parse('[posts]'))).toBe('[posts]');
  });

  it('keeps a default that was written', () => {
    expect(serializeBlock(parse('[hero side="right"]x[/hero]'))).toBe('[hero side="right"]x[/hero]');
  });

  it('single-quoted and bare source values are written double-quoted', () => {
    expect(serializeBlock(parse('[hero action=\'Go\' href=/a side="left"]x[/hero]'))).toBe('[hero side="left" action="Go" href="/a"]x[/hero]');
  });

  it('refuses a value with both quote kinds', () => {
    const model = emptyModel('hero');
    model.values.action = 'it\'s a "test"';
    expect(() => serializeBlock(model)).toThrow(UnserializableValueError);
    try {
      serializeBlock(model);
    } catch (e) {
      expect((e as UnserializableValueError).field).toBe('action');
    }
    const extra = emptyModel('hero');
    extra.extras.push(['data-x', 'a\'b"c']);
    expect(() => serializeBlock(extra)).toThrow(/data-x/);
    const child = emptyModel('cards');
    const item = emptyChild('cards');
    item.model.values.title = 'a\'b"c';
    child.items.push(item);
    expect(() => serializeBlock(child)).toThrow(UnserializableValueError);
  });

  it('writes a value holding one quote kind in the other', () => {
    const model = emptyModel('hero');
    model.values.action = 'it\'s';
    expect(serializeBlock(model)).toContain('action="it\'s"');
  });

  it('escapes a closer typed in a body, and reads it back unescaped', () => {
    const model = emptyModel('hero');
    model.values.body = 'See [/hero] and [/HERO] typed';
    const text = serializeBlock(model);
    expect(text).toBe('[hero side="right"]See [[/hero]] and [[/hero]] typed[/hero]');
    expect(parse(text).values.body).toBe('See [/hero] and [/hero] typed');
    // only the tag's own closer is escaped
    model.values.body = 'a [/section] b';
    expect(serializeBlock(model)).toContain('a [/section] b');
  });

  // An opener of the block's own name typed in its body would count as nesting on the server and move
  // which closer ends the block: it is written as the [[name ...]] escape, and read back as typed.
  it('escapes an opener of its own name typed in a body, so the server ends the block where the form did', () => {
    const model = emptyModel('hero');
    model.values.body = 'Write [hero side="left"] or [HERO] to make one';
    const text = serializeBlock(model);
    expect(text).toBe('[hero side="right"]Write [[hero side="left"]] or [[hero]] to make one[/hero]');
    const [tag] = parseShortcodes(text, BLOCK_TAG_NAMES);
    expect(tag?.to).toBe(text.length);
    expect(parse(text).values.body).toBe('Write [hero side="left"] or [hero] to make one');
    // other tags in the body are left alone: an [image] in a hero body is meant to render
    model.values.body = 'a [image id="m1"] b [[hero]] c';
    expect(serializeBlock(model)).toContain('a [image id="m1"] b [[hero]] c');
  });

  it('reordering items moves each item with its lead', () => {
    const model = parse('[timeline]\n[event title="A"]a[/event]\nafter A\n[event title="B"]b[/event]\n[/timeline]');
    expect(model.items.map((i) => i.lead)).toEqual(['\n', '\nafter A\n']);
    model.items.reverse();
    expect(serializeBlock(model)).toBe('[timeline]\nafter A\n[event title="B"]b[/event]\n[event title="A"]a[/event]\n[/timeline]');
  });

  it('a section body is preserved verbatim, nested block included', () => {
    const text = '[section tone="strong"]\r\n  keep   spacing\r\n[hero side="left"]\r\nInner\r\n[/hero]\r\n[/section]';
    const model = parse(text);
    expect(model.values.body).toBe('\r\n  keep   spacing\r\n[hero side="left"]\r\nInner\r\n[/hero]\r\n');
    expect(serializeBlock(model)).toBe(text);
  });

  it('a CRLF body round-trips without doubling its line breaks', () => {
    const model = parse('[hero]\r\nOne\r\n\r\nTwo\r\n[/hero]');
    expect(model.values.body).toBe('One\r\n\r\nTwo');
  });

  it('a body that is only a leading or trailing line break is kept as written', () => {
    expect(parse('[hero]\nonly lead[/hero]').values.body).toBe('\nonly lead');
    expect(parse('[hero]only trail\n[/hero]').values.body).toBe('only trail\n');
  });

  it('a body value holding a line break at either end survives a round trip', () => {
    const model = emptyModel('hero');
    model.values.body = '\nx\n';
    expect(parse(serializeBlock(model)).values.body).toBe('\nx\n');
  });

  it('keeps every repeated attribute of an unknown key and the last value of a modelled one', () => {
    const model = parse('[hero side="left" x="1" x="2" side="behind"]b[/hero]');
    expect(model.values.side).toBe('behind');
    expect(model.extras).toEqual([['x', '1'], ['x', '2']]);
  });

  it('emptyModel fills the defaults, and emptyChild builds a child that starts on its own line', () => {
    expect(emptyModel('hero').values).toEqual({ image: '', side: 'right', action: '', href: '', file: '', body: '' });
    expect(emptyModel('posts').values.count).toBe('3');
    expect(serializeBlock(emptyModel('cards'))).toBe('[cards style="list"]\n[/cards]');
    const model = emptyModel('cards');
    const item = emptyChild('cards');
    item.model.values.title = 'New';
    model.items.push(item);
    expect(serializeBlock(model)).toBe('[cards style="list"]\n[card title="New"][/card]\n[/cards]');
    expect(emptyModel('hero').items).toEqual([]);
    expect(() => emptyChild('hero')).toThrow(/container/);
    expect(() => emptyModel('nope')).toThrow(/nope/);
  });

  it('validateBlock flags a missing title, a count of 0 or 13, a choice outside its list', () => {
    const card = parse('[cards style="wide"]\n[card title=""]x[/card]\n[card title="ok"]y[/card]\n[/cards]');
    expect(validateBlock(card)).toEqual({ style: 'block.error.choice', 'items.0.title': 'block.error.required' });
    const posts = parse('[posts count="0"]');
    expect(validateBlock(posts)).toEqual({ count: 'block.error.range' });
    posts.values.count = '13';
    expect(validateBlock(posts)).toEqual({ count: 'block.error.range' });
    posts.values.count = 'abc';
    expect(validateBlock(posts)).toEqual({ count: 'block.error.range' });
    posts.values.count = '12';
    expect(validateBlock(posts)).toEqual({});
    posts.values.count = '';
    expect(validateBlock(posts)).toEqual({});
    expect(validateBlock(parse('[hero side="left"]  [/hero]'))).toEqual({ body: 'block.error.required' });
    expect(validateBlock(parse('[hero side="left"]x[/hero]'))).toEqual({});
  });

  // What BlockLinks takes; anything else the server would drop without a word.
  it('validateBlock refuses a link the page would drop, and an icon name the set does not have', () => {
    const hero = parse('[hero action="Go"]x[/hero]');
    for (const ok of ['about', '/about', ' about ', 'https://example.com/a?b=c', 'http://x.org', 'mailto:hi@example.com', '#contact', '']) {
      hero.values.href = ok;
      expect(validateBlock(hero), ok).toEqual({});
    }
    for (const bad of ['tel:+15551234567', 'javascript:alert(1)', 'ftp://x', 'two words', '/', '//host/x', '#', 'mailto:', 'https://']) {
      hero.values.href = bad;
      expect(validateBlock(hero), bad).toEqual({ href: 'block.error.href' });
    }
    const cards = parse('[cards]\n[card title="a" href="tel:1"]x[/card]\n[/cards]');
    expect(validateBlock(cards)).toEqual({ 'items.0.href': 'block.error.href' });
    const features = parse('[features]\n[feature title="a" icon="kamera"]x[/feature]\n[feature title="b" icon="camera"]y[/feature]\n[/features]');
    expect(validateBlock(features)).toEqual({ 'items.0.icon': 'block.error.icon' });
  });

  it('an unclosed container throws BlockParseError', () => {
    const text = '[cards style="grid"]\n[card title="a"]x[/card]\n';
    const [tag] = parseShortcodes(text, BLOCK_TAG_NAMES);
    if (tag === undefined) throw new Error('no tag');
    expect(() => modelFromTag(text, tag, 'cards')).toThrow(BlockParseError);
    const hero = parseShortcodes('[hero side="left"]', BLOCK_TAG_NAMES)[0];
    if (hero === undefined) throw new Error('no tag');
    expect(() => modelFromTag('[hero side="left"]', hero, 'hero')).toThrow(BlockParseError);
    const section = parseShortcodes('[section tone="soft"]\nText', BLOCK_TAG_NAMES)[0];
    if (section === undefined) throw new Error('no tag');
    expect(() => modelFromTag('[section tone="soft"]\nText', section, 'section')).toThrow(BlockParseError);
  });

  it('a section body is required by the schema but never judged by the form, which edits only the attributes', () => {
    expect(BLOCK_SCHEMAS['section']?.fields.find((f) => f.name === 'body')?.required).toBe(true);
    const blank = parse('[section tone="soft"][/section]');
    expect(validateBlock(blank)).toEqual({});
    blank.values.tone = 'accent';
    expect(serializeBlock(blank)).toBe('[section tone="accent"][/section]');
  });

  it('an unclosed child with an optional body reads as an empty body', () => {
    const model = parse('[cards]\n[card title="a"]\n[/cards]');
    expect(model.items.map((i) => i.model.values.title)).toEqual(['a']);
  });

  it('refuses a schema name it does not know', () => {
    const [tag] = parseShortcodes('[hero]x[/hero]', BLOCK_TAG_NAMES);
    if (tag === undefined) throw new Error('no tag');
    expect(() => modelFromTag('[hero]x[/hero]', tag, 'nope')).toThrow(BlockParseError);
  });

  it('serialises a block with an unknown name through its schema only', () => {
    expect(() => serializeBlock({ name: 'nope', values: {}, extras: [], items: [], tail: '' })).toThrow(/nope/);
  });

  it('a block that takes no body but has one throws BlockParseError, so its text is never rewritten', () => {
    const text = '[posts count="3"]x[/posts]';
    const [tag] = parseShortcodes(text, BLOCK_TAG_NAMES);
    if (tag === undefined) throw new Error('no tag');
    expect(() => modelFromTag(text, tag, 'posts')).toThrow(BlockParseError);
    // an empty closed form loses nothing and still reads
    expect(parse('[posts][/posts]').values.count).toBe('');
  });

  it('a container\'s closer goes on its own line after an edit', () => {
    const model = parse('[cards][card title="a"]x[/card][/cards]');
    const first = model.items[0];
    if (first === undefined) throw new Error('no item');
    first.model.values.title = 'b';
    expect(serializeBlock(model)).toBe('[cards][card title="b"]x[/card]\n[/cards]');
    expect(serializeBlock(parse('[cards]\n[card title="a"]x[/card]\n[/cards]'))).toBe('[cards]\n[card title="a"]x[/card]\n[/cards]');
  });
});
