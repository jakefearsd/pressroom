/**
 * Which text of an entry is a block card. Pure: no DOM and no CodeMirror view. The grammar is
 * `shortcodeParser`'s (itself checked against the Java expander); this file only decides which of
 * the tags it finds stand on lines of their own, so the Rich editor can draw them as cards.
 *
 * The expander runs before Markdown and ignores Markdown code, so a column-0 whole-line tag inside
 * a fence is a card here as it is a block on the page (docs/dev/content-features.md, "Shortcodes").
 */
import { BlockParseError, modelFromTag } from '../blockModel';
import { schemaOf } from '../blockSchemas';
import { SHORTCODE_CARDS } from '../shortcodeCards';
import { parseShortcodes, type Tag } from '../shortcodeParser';
import type { Text } from '@codemirror/state';

export interface CardSpec {
  /** Lower-case. */
  name: string;
  kind: 'card' | 'section';
  /** Start of the opener's line; the opener is at column 0. */
  from: number;
  /** End of the closer's (or bare tag's) line, before its line break. */
  to: number;
  tag: Tag;
  /** A section's whole-line blocks, in order; [] otherwise. */
  children: readonly CardSpec[];
  /** `from` of the enclosing section, null at the top level. */
  sectionFrom: number | null;
}

/** A tag that stands on its own line but cannot be drawn as a card (an unclosed container, a malformed block). */
export interface UnparsedOpener { name: string; from: number; }

export interface CardScan { cards: readonly CardSpec[]; unparsed: readonly UnparsedOpener[]; }

export const CARD_NAMES: readonly string[] = SHORTCODE_CARDS.map((c) => c.name);

/** Blocks that need a closer though their schema does not say so. */
const NEEDS_CLOSER: ReadonlySet<string> = new Set(['map', 'faq']);

/** The end of the tag's line when only spaces and tabs follow the tag on it, else -1. */
function wholeLineEnd(text: string, tag: Tag): number {
  if (tag.from !== 0 && text.charAt(tag.from - 1) !== '\n') return -1;
  let p = tag.to;
  while (p < text.length && (text.charAt(p) === ' ' || text.charAt(p) === '\t')) p++;
  return p === text.length || text.charAt(p) === '\n' ? p : -1;
}

/** True when the tag cannot be read as the block its name says. */
function doesNotParse(text: string, tag: Tag): boolean {
  if (NEEDS_CLOSER.has(tag.name) && tag.bodyFrom < 0) return true;
  if (schemaOf(tag.name) === null) return false;
  try {
    modelFromTag(text, tag, tag.name);
    return false;
  } catch (e) {
    if (e instanceof BlockParseError) return true;
    throw e;
  }
}

function scanLevel(text: string, tags: readonly Tag[], sectionFrom: number | null, cards: CardSpec[], unparsed: UnparsedOpener[]): void {
  for (const tag of tags) {
    const to = wholeLineEnd(text, tag);
    if (to < 0) continue;
    if (doesNotParse(text, tag)) {
      unparsed.push({ name: tag.name, from: tag.from });
      continue;
    }
    const children: CardSpec[] = [];
    if (tag.name === 'section') scanLevel(text, tag.children, tag.from, children, unparsed);
    cards.push({ name: tag.name, kind: tag.name === 'section' ? 'section' : 'card', from: tag.from, to, tag, children, sectionFrom });
  }
}

/** The cards of `text` (and the openers that almost are), for the tag `names` asked for. */
export function scanCards(text: string, names: readonly string[] = CARD_NAMES): CardScan {
  const cards: CardSpec[] = [];
  const unparsed: UnparsedOpener[] = [];
  scanLevel(text, parseShortcodes(text, names), null, cards, unparsed);
  return { cards, unparsed };
}

/** Every card in document order, a section before its children. */
export function flattenCards(scan: CardScan): CardSpec[] {
  const out: CardSpec[] = [];
  const visit = (level: readonly CardSpec[]): void => {
    for (const c of level) {
      out.push(c);
      visit(c.children);
    }
  };
  visit(scan.cards);
  return out;
}

/** The innermost card with from <= pos <= to, or null. */
export function cardAt(scan: CardScan, pos: number): CardSpec | null {
  let found: CardSpec | null = null;
  let level = scan.cards;
  for (;;) {
    const hit = level.find((c) => c.from <= pos && pos <= c.to);
    if (hit === undefined) return found;
    found = hit;
    level = hit.children;
  }
}

/** A span of the text: from a line's start to its end, before the line break. */
export interface LineSpan { from: number; to: number; }

/** A section's opener line and closer line, which Rich draws as its two bars. */
export interface SectionBars { top: LineSpan; end: LineSpan; }

/**
 * The bars of a section, or null when it has none: the opener must stand alone on its line and the closer on another
 * (only spaces or tabs beside either), since a bar hides its whole line and no text but the tag may be hidden.
 */
export function sectionBars(doc: Text, section: CardSpec): SectionBars | null {
  const { tag } = section;
  if (section.kind !== 'section' || tag.bodyFrom < 0) return null;
  const top = doc.lineAt(section.from);
  const end = doc.lineAt(section.to);
  if (top.number >= end.number || tag.openEnd > top.to || tag.bodyTo < end.from) return null;
  const blank = (from: number, to: number) => /^[ \t]*$/.test(doc.sliceString(from, to));
  if (!blank(tag.openEnd, top.to) || !blank(end.from, tag.bodyTo)) return null;
  return { top: { from: top.from, to: top.to }, end: { from: end.from, to: end.to } };
}

/** What Rich draws at a position, shown as text or not: a card, or one of a section's bars. */
export interface CardPart {
  card: CardSpec;
  from: number;
  to: number;
  /** Which of the section's bars; null for a card. */
  bar: 'top' | 'end' | null;
  /** The section's bars; null for a card. */
  bars: SectionBars | null;
}

/** The innermost card holding `pos` (within [from, to]), or the bar of the innermost section whose bar line holds it; null on a section's body or off any block. */
export function partAt(doc: Text, scan: CardScan, pos: number): CardPart | null {
  const card = cardAt(scan, pos);
  if (card === null) return null;
  if (card.kind === 'card') return { card, from: card.from, to: card.to, bar: null, bars: null };
  const bars = sectionBars(doc, card);
  if (bars === null) return null;
  if (pos <= bars.top.to) return { card, ...bars.top, bar: 'top', bars };
  if (pos >= bars.end.from) return { card, ...bars.end, bar: 'end', bars };
  return null;
}
