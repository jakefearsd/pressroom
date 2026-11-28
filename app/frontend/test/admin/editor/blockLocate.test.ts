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
    const hit = locateBlock(PAGE, at('[/cards]') - 1);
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

  it('the end of a block is outside it', () => {
    const text = '[posts count="3"] tail';
    expect(locateBlock(text, text.indexOf(']'))?.schemaName).toBe('posts');
    expect(locateBlock(text, text.indexOf(']') + 1)).toBeNull();
  });
});
