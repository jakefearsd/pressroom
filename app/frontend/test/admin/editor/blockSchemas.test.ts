import { readFileSync } from 'node:fs';
import { BLOCK_ICON_NAMES } from '../../../src/admin/editor/blockIcons';
import { BLOCK_SCHEMAS, BLOCK_TAG_NAMES, chooserKindOf, parentBlockOf, schemaOf } from '../../../src/admin/editor/blockSchemas';
import { SHORTCODE_CARDS } from '../../../src/admin/editor/shortcodeCards';
import { emptyModel, modelFromTag, serializeBlock, validateBlock } from '../../../src/admin/editor/blockModel';
import { parseShortcodes } from '../../../src/admin/editor/shortcodeParser';

const RESOURCES = '../src/main/resources/com/wikantik/pressroom/business/shortcodes';
const ICON_LIST = `${RESOURCES}/block-icons.txt`;

describe('blockSchemas', () => {
  it('mirrors block-schemas.json', () => {
    expect(BLOCK_SCHEMAS).toEqual(JSON.parse(readFileSync(`${RESOURCES}/block-schemas.json`, 'utf8')));
  });

  it('mirrors block-icons.txt', () => {
    const names = readFileSync(ICON_LIST, 'utf8').split('\n').map((l) => l.trim()).filter((l) => l !== '');
    expect([...BLOCK_ICON_NAMES]).toEqual(names);
  });

  it('every shortcodeCards entry with a schema names a schema that exists', () => {
    const withSchema = SHORTCODE_CARDS.filter((c) => c.schema !== undefined);
    expect(withSchema.map((c) => c.name).sort()).toEqual(Object.keys(BLOCK_SCHEMAS).sort());
    for (const card of withSchema) {
      expect(card.schema).toBe(BLOCK_SCHEMAS[card.name]);
      expect(card.hasForm).toBe(true);
    }
    for (const card of SHORTCODE_CARDS.filter((c) => c.schema === undefined)) {
      expect(card.hasForm ?? false).toBe(false);
    }
  });

  it('every block card snippet parses, models and validates as written', () => {
    for (const card of SHORTCODE_CARDS.filter((c) => c.schema !== undefined)) {
      const [tag] = parseShortcodes(card.snippet, BLOCK_TAG_NAMES);
      if (tag === undefined) throw new Error(`no tag in the ${card.name} snippet`);
      const model = modelFromTag(card.snippet, tag, card.name);
      expect(validateBlock(model)).toEqual({});
      // a one-line body is rewritten inline (hero), so compare what the text reads as, not its bytes
      const [again] = parseShortcodes(serializeBlock(model), BLOCK_TAG_NAMES);
      if (again === undefined) throw new Error(`no tag after rewriting the ${card.name} snippet`);
      expect(modelFromTag(serializeBlock(model), again, card.name)).toEqual(model);
    }
  });

  it('looks a child up by its own name and knows its container', () => {
    expect(schemaOf('card')?.fields.map((f) => f.name)).toEqual(['image', 'title', 'href', 'body']);
    expect(parentBlockOf('card')).toBe('cards');
    expect(parentBlockOf('hero')).toBeNull();
    expect(schemaOf('image')).toBeNull();
    expect(schemaOf('hero')).toBe(BLOCK_SCHEMAS.hero);
  });
  it('videoFormHasIdPosterCaptionsLangLabelUrlAndCaption', () => {
    expect(schemaOf('video')?.fields.map((f) => f.name)).toEqual(
      ['id', 'poster', 'captions', 'lang', 'label', 'url', 'caption', 'body']);
    // none is required by the schema itself: a file has an id, an embed has a url (validateBlock asks for one of them)
    expect(schemaOf('video')?.fields.some((f) => f.required === true)).toBe(false);
  });

  it('audioFormHasIdAndCaption', () => {
    expect(schemaOf('audio')?.fields.map((f) => [f.name, f.kind])).toEqual([['id', 'media'], ['body', 'markdown']]);
  });

  it('videoFieldsUseChoosersFiltered', () => {
    const kind = (block: string, name: string) => {
      const f = schemaOf(block)?.fields.find((x) => x.name === name);
      if (f === undefined) throw new Error(`no ${block}.${name}`);
      return chooserKindOf(block, f);
    };
    expect(kind('video', 'id')).toBe('video');
    expect(kind('video', 'poster')).toBe('image');
    expect(kind('video', 'captions')).toBe('captions');
    expect(kind('audio', 'id')).toBe('audio');
    expect(kind('hero', 'image')).toBe('image');
    // every other media field keeps the unfiltered chooser
    expect(kind('file', 'id')).toBeUndefined();
    expect(kind('hero', 'file')).toBeUndefined();
  });

  it('videoNeedsAnIdOrAUrl', () => {
    const model = (values: Record<string, string>) => ({ ...emptyModel('video'), values });
    expect(validateBlock(model({ id: '', url: '' }))).toEqual({ id: 'block.video.error.source' });
    expect(validateBlock(model({ id: '  ', url: ' ' }))).toEqual({ id: 'block.video.error.source' });
    expect(validateBlock(model({ id: 'v1' }))).toEqual({});
    expect(validateBlock(model({ url: 'https://youtu.be/dQw4w9WgXcQ' }))).toEqual({});
    // a caption alone is not a source
    expect(validateBlock(model({ caption: 'x' }))).toEqual({ id: 'block.video.error.source' });
  });
});
