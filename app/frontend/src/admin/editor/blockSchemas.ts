/**
 * The field schemas of the page blocks (hero, features, cards, timeline, posts, section, file, video, audio): what the
 * block form shows and what the serialiser writes. A hand mirror of
 * app/src/main/resources/com/wikantik/pressroom/business/shortcodes/block-schemas.json, the single
 * source of truth the Java handlers read (a build-time JSON import would reach outside src);
 * blockSchemas.test.ts fails when the two drift. Change the JSON first, then here.
 */

export type FieldKind = 'text' | 'choice' | 'media' | 'markdown' | 'number' | 'icon' | 'opaque';

export interface FieldSchema {
  name: string;
  kind: FieldKind;
  required?: boolean;
  choices?: string[];
  defaultValue?: string;
  imagesOnly?: boolean;
  min?: number;
  max?: number;
}

export interface ChildSchema { name: string; fields: FieldSchema[]; }

export interface BlockSchema {
  fields: FieldSchema[];
  child?: ChildSchema | null;
}

export const BLOCK_SCHEMAS: Record<string, BlockSchema> = {
  hero: {
    fields: [
      { name: 'image', kind: 'media', required: false, imagesOnly: true },
      { name: 'side', kind: 'choice', required: false, choices: ['right','left','behind'], defaultValue: 'right' },
      { name: 'action', kind: 'text', required: false },
      { name: 'href', kind: 'text', required: false },
      { name: 'file', kind: 'media', required: false, imagesOnly: false },
      { name: 'body', kind: 'markdown', required: true }
    ],
    child: null
  },
  features: {
    fields: [
      { name: 'columns', kind: 'choice', required: false, choices: ['2','3','4'], defaultValue: '3' }
    ],
    child: { name: 'feature', fields: [
      { name: 'icon', kind: 'icon', required: false },
      { name: 'image', kind: 'media', required: false, imagesOnly: true },
      { name: 'title', kind: 'text', required: true },
      { name: 'body', kind: 'markdown', required: false }
    ] }
  },
  cards: {
    fields: [
      { name: 'style', kind: 'choice', required: false, choices: ['list','grid','large'], defaultValue: 'list' }
    ],
    child: { name: 'card', fields: [
      { name: 'image', kind: 'media', required: false, imagesOnly: true },
      { name: 'title', kind: 'text', required: true },
      { name: 'href', kind: 'text', required: false },
      { name: 'body', kind: 'markdown', required: false }
    ] }
  },
  timeline: {
    fields: [],
    child: { name: 'event', fields: [
      { name: 'when', kind: 'text', required: false },
      { name: 'title', kind: 'text', required: true },
      { name: 'place', kind: 'text', required: false },
      { name: 'body', kind: 'markdown', required: false }
    ] }
  },
  posts: {
    fields: [
      { name: 'count', kind: 'number', required: false, defaultValue: '3', min: 1, max: 12 },
      { name: 'category', kind: 'text', required: false },
      { name: 'title', kind: 'text', required: false }
    ],
    child: null
  },
  section: {
    fields: [
      { name: 'tone', kind: 'choice', required: false, choices: ['soft','strong','accent'] },
      { name: 'body', kind: 'opaque', required: true }
    ],
    child: null
  },
  file: {
    fields: [
      { name: 'id', kind: 'media', required: true, imagesOnly: false },
      { name: 'title', kind: 'text', required: false }
    ],
    child: null
  },
  video: {
    fields: [
      { name: 'id', kind: 'media', required: false, imagesOnly: false },
      { name: 'poster', kind: 'media', required: false, imagesOnly: true },
      { name: 'captions', kind: 'media', required: false, imagesOnly: false },
      { name: 'lang', kind: 'text', required: false },
      { name: 'label', kind: 'text', required: false },
      { name: 'url', kind: 'text', required: false },
      { name: 'caption', kind: 'text', required: false },
      { name: 'body', kind: 'markdown', required: false }
    ],
    child: null
  },
  audio: {
    fields: [
      { name: 'id', kind: 'media', required: true, imagesOnly: false },
      { name: 'body', kind: 'markdown', required: false }
    ],
    child: null
  }
};

/** Every name the editor reads as a block or as a container's child. */
export const BLOCK_NAMES: readonly string[] = Object.keys(BLOCK_SCHEMAS);

const CHILD_PARENTS: Record<string, string> = {};
for (const [block, schema] of Object.entries(BLOCK_SCHEMAS)) {
  if (schema.child) CHILD_PARENTS[schema.child.name] = block;
}

/** Block names plus child names: the tag names a block parse registers. */
export const BLOCK_TAG_NAMES: readonly string[] = [...BLOCK_NAMES, ...Object.keys(CHILD_PARENTS)];

/** The container a child tag belongs to (`card` gives `cards`), or null for any other name. */
export function parentBlockOf(childName: string): string | null {
  return CHILD_PARENTS[childName] ?? null;
}

/** The fields (and child, for a container) of a block or of a container's child; null for any other name. */
export function schemaOf(name: string): BlockSchema | null {
  const block = BLOCK_SCHEMAS[name];
  if (block !== undefined) return block;
  const parent = CHILD_PARENTS[name];
  const child = parent === undefined ? null : (BLOCK_SCHEMAS[parent]?.child ?? null);
  return child === null ? null : { fields: child.fields, child: null };
}

/** What a media field's chooser lists: images, video files, audio files or captions (.vtt) files. */
export type ChooserKind = 'video' | 'audio' | 'captions' | 'image';

/**
 * The files a media field may be given, by block and field (the JSON schema says only whether a field takes
 * images; the player blocks take one kind of file each). Undefined: any file.
 */
export function chooserKindOf(block: string, field: FieldSchema): ChooserKind | undefined {
  if (field.imagesOnly === true) return 'image';
  if (field.kind !== 'media') return undefined;
  if (block === 'video') return field.name === 'id' ? 'video' : field.name === 'captions' ? 'captions' : undefined;
  return block === 'audio' && field.name === 'id' ? 'audio' : undefined;
}
