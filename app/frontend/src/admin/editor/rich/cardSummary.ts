/**
 * What a card says about its block: a label key and a few parts the card draws from the tag's own
 * attributes. Pure: no DOM. Values are the parsed attributes as written; nothing is unescaped or
 * rendered, and the view puts every text part in with `textContent`.
 *
 * Message keys composed here (MessageKeyTest cannot see a composed key; cardWidget.ts translates them):
 * `shortcode.*.label`, `block.hero.side.*`, `block.section.tone.*` (from the raw attribute value, so the view
 * shows the value when the bundle has no such key), `editor.card.items`, `editor.card.posts`,
 * `editor.card.pins`, `editor.card.questions`.
 */
import { schemaOf } from '../blockSchemas';
import { parseShortcodesIn, type Tag } from '../shortcodeParser';
import type { CardSpec } from './cardScan';

export type SummaryPart =
  | { kind: 'text'; text: string }
  /** A file name to look up. */
  | { kind: 'media'; id: string }
  | { kind: 'message'; key: string; args: readonly string[] };

export interface CardSummary { labelKey: string; parts: readonly SummaryPart[]; thumbnailId: string | null; }

/** How much of a hero's first line a card shows. */
const FIRST_LINE_LIMIT = 80;

/** How many child titles a container card lists. */
const TITLES_SHOWN = 3;

/** The value of an attribute (the last when repeated, as the server's map keeps it), trimmed; '' when absent. */
function attr(tag: Tag, key: string): string {
  let value = '';
  for (const a of tag.attrs) if (a.key === key) value = a.value;
  return value.trim();
}

const text = (value: string): SummaryPart => ({ kind: 'text', text: value });
const message = (key: string, ...args: string[]): SummaryPart => ({ kind: 'message', key, args });
const media = (id: string): SummaryPart => ({ kind: 'media', id });

/** The parts for each set value, in order; an empty value is not set. */
const texts = (...values: string[]): SummaryPart[] => values.filter((v) => v !== '').map(text);
const orNull = (value: string): string | null => value === '' ? null : value;

/** A body's first non-blank line, without a heading, list or quote marker, cut to the limit. */
function firstLine(body: string | null): string {
  const line = (body ?? '').split('\n').map((l) => l.trim()).find((l) => l !== '');
  if (line === undefined) return '';
  const bare = line.replace(/^(?:(?:#{1,6}|[-*+]|\d+[.)])[ \t]+|>[ \t]*)*/, '');
  return bare.length > FIRST_LINE_LIMIT ? `${bare.slice(0, FIRST_LINE_LIMIT)}…` : bare;
}

/** The container's children, read as the block form reads them: its child name only, in its own body. */
function childrenOf(source: string, tag: Tag): Tag[] {
  const child = schemaOf(tag.name)?.child ?? null;
  return child === null || tag.bodyFrom < 0 ? [] : parseShortcodesIn(source, tag.bodyFrom, tag.bodyTo, [child.name]);
}

function countOf(source: string, tag: Tag, child: string): number {
  return tag.bodyFrom < 0 ? 0 : parseShortcodesIn(source, tag.bodyFrom, tag.bodyTo, [child]).length;
}

function summaryOf(source: string, tag: Tag): { parts: SummaryPart[]; thumbnail: string } {
  switch (tag.name) {
    case 'hero':
      return {
        parts: [...texts(firstLine(tag.body)), message(`block.hero.side.${attr(tag, 'side') || 'right'}`), ...texts(attr(tag, 'action'))],
        thumbnail: attr(tag, 'image')
      };
    case 'features':
    case 'cards':
    case 'timeline': {
      const items = childrenOf(source, tag);
      return {
        parts: [message('editor.card.items', String(items.length)),
          ...texts(items.slice(0, TITLES_SHOWN).map((c) => attr(c, 'title')).filter((v) => v !== '').join(', '))],
        thumbnail: ''
      };
    }
    case 'posts':
      return { parts: [message('editor.card.posts', attr(tag, 'count') || '3'), ...texts(attr(tag, 'category'), attr(tag, 'title'))], thumbnail: '' };
    case 'file':
    case 'audio':
      return { parts: attr(tag, 'id') === '' ? [] : [media(attr(tag, 'id'))], thumbnail: '' };
    case 'video': {
      const id = attr(tag, 'id');
      return { parts: id !== '' ? [media(id)] : texts(attr(tag, 'url')), thumbnail: attr(tag, 'poster') };
    }
    case 'image':
      return { parts: attr(tag, 'id') === '' ? [] : [media(attr(tag, 'id'))], thumbnail: attr(tag, 'id') };
    case 'gallery':
      return { parts: texts(attr(tag, 'dir')), thumbnail: '' };
    case 'map': {
      const auto = attr(tag, 'auto');
      return { parts: auto !== '' ? [text(auto)] : [message('editor.card.pins', String(countOf(source, tag, 'pin')))], thumbnail: '' };
    }
    case 'cta':
      return { parts: texts(attr(tag, 'label')), thumbnail: '' };
    case 'faq':
      return { parts: [message('editor.card.questions', String(countOf(source, tag, 'q')))], thumbnail: '' };
    case 'section': {
      const tone = attr(tag, 'tone');
      return { parts: tone === '' ? [] : [message(`block.section.tone.${tone}`)], thumbnail: '' };
    }
    default:
      return { parts: [], thumbnail: '' };
  }
}

/** What the card for `card` says; `source` is the document the card was scanned from. */
export function summarizeCard(source: string, card: CardSpec): CardSummary {
  const { parts, thumbnail } = summaryOf(source, card.tag);
  return { labelKey: `shortcode.${card.name}.label`, parts, thumbnailId: orNull(thumbnail) };
}
