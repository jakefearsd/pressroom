/**
 * The form model of a page block: a tag read into field values, and the model written back as
 * shortcode text. What the form does not model (unknown attributes, text between a container's
 * children, a section's body) is carried through verbatim, so editing one field rewrites that
 * field and nothing else. The grammar is shortcodeParser's; the fields are blockSchemas'.
 */
import { BLOCK_ICON_NAMES } from './blockIcons';
import { schemaOf, type FieldSchema } from './blockSchemas';
import { parseShortcodesIn, type Tag } from './shortcodeParser';

export interface BlockModel {
  name: string;
  /** Modelled attributes plus 'body' (markdown and opaque fields); absent is ''. */
  values: Record<string, string>;
  /** Unmodelled attributes, original order and values. */
  extras: Array<[key: string, value: string]>;
  /** A container's children; `lead` is the text before the child, verbatim. */
  items: Array<{ lead: string; model: BlockModel }>;
  /** Text after a container's last child, verbatim. */
  tail: string;
}

/** The tag cannot be read as a block: a container, or a block that needs a body, has no closer. */
export class BlockParseError extends Error {
  constructor(message: string) {
    super(message);
    this.name = 'BlockParseError';
  }
}

/** A value holds both quote kinds, which the shortcode grammar cannot carry in an attribute. */
export class UnserializableValueError extends Error {
  readonly field: string;

  constructor(field: string) {
    super(`The value of ${field} holds both quote kinds`);
    this.name = 'UnserializableValueError';
    this.field = field;
  }
}

const isBodyField = (f: FieldSchema): boolean => f.kind === 'markdown' || f.kind === 'opaque';

function requireSchema(name: string): { fields: FieldSchema[]; child: { name: string } | null; body: FieldSchema | null } {
  const schema = schemaOf(name);
  if (schema === null) throw new Error(`No block schema named ${name}`);
  return { fields: schema.fields, child: schema.child ?? null, body: schema.fields.find(isBodyField) ?? null };
}

function closerPattern(name: string): RegExp {
  return new RegExp(`\\[\\[/${name}\\]\\]`, 'gi');
}

/** Java's \s, the whitespace that may follow a tag name. */
const TAG_WS = '[ \\t\\n\\u000B\\f\\r]';

/** An opener of `name` as typed (not already the [[escape]]); group 1 is its attribute text. */
function openerPattern(name: string): RegExp {
  return new RegExp(`(?<!\\[)\\[${name}((?:${TAG_WS}[^\\]]*)?)\\](?!\\])`, 'gi');
}

/** The [[name ...]] escape of an opener; group 1 is its attribute text. */
function escapedOpenerPattern(name: string): RegExp {
  return new RegExp(`\\[\\[${name}((?:${TAG_WS}[^\\]]*)?)\\]\\]`, 'gi');
}

/** A markdown body as the form shows it: a body on its own lines loses the line break either side of it. */
function bodyValue(raw: string, tagName: string): string {
  const lead = raw.startsWith('\r\n') ? 2 : raw.startsWith('\n') ? 1 : 0;
  const trail = raw.endsWith('\r\n') ? 2 : raw.endsWith('\n') ? 1 : 0;
  const inner = lead > 0 && trail > 0 && raw.length >= lead + trail ? raw.slice(lead, raw.length - trail) : raw;
  return inner.replace(closerPattern(tagName), `[/${tagName}]`)
    .replace(escapedOpenerPattern(tagName), (_m, attrs: string) => `[${tagName}${attrs}]`);
}

/** The text `modelFromTag` reads: the tag and everything inside it, `text` being the whole document it was parsed from. */
export function modelFromTag(text: string, tag: Tag, schemaName: string): BlockModel {
  const schema = schemaOf(schemaName);
  if (schema === null) throw new BlockParseError(`No block schema named ${schemaName}`);
  const body = schema.fields.find(isBodyField) ?? null;
  const closed = tag.bodyFrom >= 0;
  if (!closed && (schema.child || body?.required === true)) {
    throw new BlockParseError(`[${tag.name}] has no closing [/${tag.name}]`);
  }
  const values: Record<string, string> = {};
  for (const f of schema.fields) values[f.name] = '';
  const extras: Array<[string, string]> = [];
  for (const a of tag.attrs) {
    const field = schema.fields.find((f) => f.name === a.key && !isBodyField(f));
    if (field === undefined) extras.push([a.key, a.value]);
    else values[a.key] = a.value;
  }
  const model: BlockModel = { name: schemaName, values, extras, items: [], tail: '' };
  if (!closed) return model;
  if (!schema.child && body === null && tag.bodyTo > tag.bodyFrom) {
    throw new BlockParseError(`[${tag.name}] takes no body, but has one`);
  }
  if (schema.child) {
    let at = tag.bodyFrom;
    // The children as the container reads them: its child name only, in its own body.
    for (const child of parseShortcodesIn(text, tag.bodyFrom, tag.bodyTo, [schema.child.name])) {
      model.items.push({ lead: text.slice(at, child.from), model: modelFromTag(text, child, child.name) });
      at = child.to;
    }
    model.tail = text.slice(at, tag.bodyTo);
  } else if (body !== null) {
    const raw = text.slice(tag.bodyFrom, tag.bodyTo);
    values.body = body.kind === 'opaque' ? raw : bodyValue(raw, tag.name);
  }
  return model;
}

/** A new block with every default filled in and no children. */
export function emptyModel(name: string): BlockModel {
  const schema = requireSchema(name);
  const values: Record<string, string> = {};
  for (const f of schema.fields) values[f.name] = f.defaultValue ?? '';
  return { name, values, extras: [], items: [], tail: schema.child ? '\n' : '' };
}

/** A new child for a container, starting on its own line. */
export function emptyChild(block: string): { lead: string; model: BlockModel } {
  const child = requireSchema(block).child;
  if (child === null) throw new Error(`${block} is not a container`);
  return { lead: '\n', model: emptyModel(child.name) };
}

function quoted(field: string, value: string): string {
  if (!value.includes('"')) return `"${value}"`;
  if (!value.includes("'")) return `'${value}'`;
  throw new UnserializableValueError(field);
}

function markdownBody(value: string, tagName: string): string {
  // Its own closer and its own opener, typed as text, would change where the server ends the block.
  const escaped = value.replace(new RegExp(`\\[/${tagName}\\]`, 'gi'), `[[/${tagName}]]`)
    .replace(openerPattern(tagName), (_m, attrs: string) => `[[${tagName}${attrs}]]`);
  if (!value.includes('\n')) return escaped;
  const eol = value.includes('\r\n') ? '\r\n' : '\n';
  return `${eol}${escaped}${eol}`;
}

/**
 * The blocks whose empty, optional body is not written: the players, whose body is only a caption. Elsewhere an
 * empty body keeps its closer (a container's child, say, where a bare tag would read as the start of the next).
 */
const BARE_WHEN_EMPTY: ReadonlySet<string> = new Set(['video', 'audio']);

/** The shortcode text of a model. Throws UnserializableValueError for a value the grammar cannot carry. */
export function serializeBlock(model: BlockModel): string {
  const schema = requireSchema(model.name);
  let open = `[${model.name}`;
  for (const f of schema.fields) {
    const value = model.values[f.name] ?? '';
    if (!isBodyField(f) && value !== '') open += ` ${f.name}=${quoted(f.name, value)}`;
  }
  for (const [key, value] of model.extras) open += ` ${key}=${quoted(key, value)}`;
  open += ']';
  const closer = `[/${model.name}]`;
  if (schema.child) {
    let inner = model.items.map((i) => i.lead + serializeBlock(i.model)).join('') + model.tail;
    if (!inner.endsWith('\n')) inner += '\n';
    return open + inner + closer;
  }
  if (schema.body === null) return open;
  const raw = model.values.body ?? '';
  // A player with no caption is written as the bare tag ([video id="m1"]), as the Insert menu's chooser writes it.
  if (raw === '' && schema.body.kind === 'markdown' && schema.body.required !== true && BARE_WHEN_EMPTY.has(model.name)) return open;
  return open + (schema.body.kind === 'opaque' ? raw : markdownBody(raw, model.name)) + closer;
}

/**
 * The link shapes the page keeps (BlockLinks): an http(s) URL with a host, a mailto: address, a #fragment,
 * or a page slug with at most one leading slash. Whether the slug names a published page only the server
 * knows; any other shape would be dropped from the page without a word.
 */
const LINK_SHAPES: readonly RegExp[] = [
  /^https?:\/\/[^\s/?#]+\S*$/i,
  /^mailto:[^\s"'<>]+$/i,
  /^#[^\s"'<>]+$/,
  /^\/?[^\s:/#][^\s:]*$/
];

/** Whether an href is a shape the page keeps (blank is no link, which is fine). */
export function isKeptLink(href: string): boolean {
  const value = href.trim();
  return value === '' || LINK_SHAPES.some((shape) => shape.test(value));
}

/** An opaque body (a section's) is the author's text, not the form's: the form never judges it. */
function check(prefix: string, fields: FieldSchema[], values: Record<string, string>, errors: Record<string, string>): void {
  for (const f of fields.filter((field) => field.kind !== 'opaque')) {
    const value = values[f.name] ?? '';
    const path = prefix + f.name;
    if (f.required === true && value.trim() === '') {
      errors[path] = 'block.error.required';
    } else if (f.kind === 'choice' && value !== '' && !(f.choices ?? []).includes(value)) {
      errors[path] = 'block.error.choice';
    } else if (f.name === 'href' && !isKeptLink(value)) {
      errors[path] = 'block.error.href';
    } else if (f.kind === 'icon' && value.trim() !== '' && !BLOCK_ICON_NAMES.includes(value.trim().toLowerCase())) {
      errors[path] = 'block.error.icon';
    } else if (f.kind === 'number' && value !== '') {
      const n = Number(value);
      if (!/^-?\d+$/.test(value) || n < (f.min ?? -Infinity) || n > (f.max ?? Infinity)) errors[path] = 'block.error.range';
    }
  }
}

/** Field path ('count', 'items.0.title') to message key; empty when the model can be saved. */
export function validateBlock(model: BlockModel): Record<string, string> {
  const errors: Record<string, string> = {};
  check('', requireSchema(model.name).fields, model.values, errors);
  // Neither field is required on its own (a file has an id, an embed an address), but a bare [video] shows nothing.
  if (model.name === 'video' && (model.values['id'] ?? '').trim() === '' && (model.values['url'] ?? '').trim() === '') {
    errors['id'] = 'block.video.error.source';
  }
  model.items.forEach((item, i) => check(`items.${i}.`, requireSchema(item.model.name).fields, item.model.values, errors));
  return errors;
}
