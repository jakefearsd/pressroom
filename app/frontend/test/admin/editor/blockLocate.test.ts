import { locateBlock } from '../../../src/admin/editor/blockLocate';

const PAGE = [
  'Intro prose.',
  '[section tone="soft"]',
  'Text',
  '[cards style="grid"]',
  '[card title="One"]First body[/card]',
  '[/cards]',
  '[image id="m1"]',
  '[/section]',
  'Outro prose.'
].join('\n');

const at = (needle: string, within = 0): number => PAGE.indexOf(needle) + within;

describe('locateBlock', () => {
  it('returns the innermost block around the cursor', () => {
    const hit = locateBlock(PAGE, at('First body', 2));
    expect(hit?.schemaName).toBe('card');
    expect(hit?.tag.name).toBe('card');
    expect(hit?.parent?.name).toBe('cards');
  });

  it('a cursor in a container\'s own attributes returns the container', () => {
    const hit = locateBlock(PAGE, at('style="grid"', 3));
    expect(hit?.schemaName).toBe('cards');
    expect(hit?.parent).toBeNull();
  });

  it('a cursor in the text between a container\'s children returns the container', () => {
    // at('[/cards]') - 1 is right after [/card]'s bracket, which counts as inside the card.
    const hit = locateBlock(PAGE, at('[/cards]'));
    expect(hit?.schemaName).toBe('cards');
  });

  it('a cursor in prose between blocks returns null', () => {
    expect(locateBlock(PAGE, 3)).toBeNull();
    expect(locateBlock(PAGE, PAGE.length - 2)).toBeNull();
    expect(locateBlock('no blocks at all', 4)).toBeNull();
  });

  it('[image] inside a [section] is skipped (no schema) and the section is returned', () => {
    const hit = locateBlock(PAGE, at('[image id', 4));
    expect(hit?.schemaName).toBe('section');
  });

  it('an escaped [[hero]] is not a block', () => {
    expect(locateBlock('text [[hero]]x[[/hero]] more', 10)).toBeNull();
  });

  it('a child name outside its container is not a block', () => {
    expect(locateBlock('[card title="x"]body[/card]', 5)).toBeNull();
    expect(locateBlock('[features][card title="x"]body[/card][/features]', 20)?.schemaName).toBe('features');
  });

  it('a block nested in a section is found with no parent', () => {
    const text = '[section]\n[hero side="left"]Hi[/hero]\n[/section]';
    const hit = locateBlock(text, text.indexOf('Hi'));
    expect(hit?.schemaName).toBe('hero');
    expect(hit?.parent).toBeNull();
  });

  it('a caret right after a block\'s last bracket is still in it; one further is not', () => {
    const text = '[posts count="3"] tail';
    expect(locateBlock(text, text.indexOf(']'))?.schemaName).toBe('posts');
    expect(locateBlock(text, text.indexOf(']') + 1)?.schemaName).toBe('posts');
    expect(locateBlock(text, text.indexOf(']') + 2)).toBeNull();
    const hero = '[hero]Hi[/hero]';
    expect(locateBlock(hero, hero.length)?.schemaName).toBe('hero');
  });

  // The expander reads only the six block names at the top level; a container reads its own child name in
  // its own body. A stray child tag outside a container must not swallow the container that follows it.
  it('a stray child tag before a container does not hide the container or its children', () => {
    const text = 'Note: [card title="stray"] here.\n[cards]\n[card title="b"]Body b[/card]\n[/cards]';
    const hit = locateBlock(text, text.indexOf('Body b') + 2);
    expect(hit?.schemaName).toBe('card');
    expect(hit?.parent?.name).toBe('cards');
    expect(text.slice(hit?.tag.from, hit?.tag.to)).toBe('[card title="b"]Body b[/card]');
  });
});
