/**
 * The shortcode grammar of the Java expander (ShortcodeExpander, ShortcodeSyntax) in TypeScript,
 * so the block editor reads the same tags the page renders. Both are checked against one file of
 * fixtures (app/src/test/resources/shortcodes/parser-fixtures.json); change the grammar in Java
 * and the fixtures first, then here.
 *
 * Deliberately a hand-written scan, not a translation of the Java regular expression: JavaScript
 * has no possessive quantifiers, and a scan has no backtracking and no recursion proportional to
 * the input, so unclosed prose and thousands of quoted values stay linear.
 */

export interface Attr { key: string; value: string; quote: '"' | "'" | ''; }

export interface Tag {
  /** Lower-cased. */
  name: string;
  /** The whole tag, closer included. */
  from: number;
  to: number;
  /** End of the opening tag. */
  openEnd: number;
  /** The body span; -1 when the tag is self-closing or has no closer. */
  bodyFrom: number;
  bodyTo: number;
  selfClosing: boolean;
  /** Keys lower-cased, source order, a repeated key listed each time. */
  attrs: Attr[];
  /** As written (the Java walk reports it with any [[escape]] unescaped). */
  body: string | null;
  /** Registered tags nested in the body. */
  children: Tag[];
}

/** How deep body expansion goes; a tag nested deeper is left alone. Identical to the Java constant. */
const MAX_NESTING_DEPTH = 10;

/** Java's \s: the characters a tag may use as whitespace. */
const WS = ' \t\n\u000B\f\r';

/** One opening tag as OPEN_TAG matches it. */
interface Open {
  start: number;
  end: number;
  doubled: boolean;
  /** As written; compare case-insensitively. */
  name: string;
  /** The attribute section, leading whitespace included, a trailing self-close slash too. */
  attrText: string;
  slash: boolean;
}

function isNameChar(c: string): boolean {
  return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c === '_' || c === '-';
}

function isLetter(c: string): boolean {
  return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
}

function isWs(c: string): boolean {
  return c !== '' && WS.includes(c);
}

/** Java's Character.isWhitespace, which is what stripTrailing and isBlank use: not the three no-break spaces. */
function isJavaWhitespace(c: string): boolean {
  return isWs(c) || (c >= '\u001C' && c <= '\u001F')
    || (/\s/.test(c) && c !== '\u00A0' && c !== '\u2007' && c !== '\u202F');
}

function stripTrailing(s: string): string {
  let end = s.length;
  while (end > 0 && isJavaWhitespace(s.charAt(end - 1))) end--;
  return s.slice(0, end);
}

/** The end of the plain run at `at`: anything but a closing bracket or a quote. */
function plainRunEnd(text: string, at: number): number {
  let p = at;
  while (p < text.length) {
    const c = text.charAt(p);
    if (c === ']' || c === '"' || c === "'") break;
    p++;
  }
  return p;
}

/** How many times the parser has tried to read an opening tag (the cost tests count work, not time). */
export const parserWork = { matchOpen: 0 };

/** OPEN_TAG, anchored at `at` (which holds a '['): the opening tag there, or null. */
function matchOpen(text: string, at: number): Open | null {
  parserWork.matchOpen += 1;
  let p = at + 1;
  const doubled = text.charAt(p) === '[';
  if (doubled) p++;
  if (p >= text.length || !isLetter(text.charAt(p))) return null;
  const nameStart = p;
  while (p < text.length && isNameChar(text.charAt(p))) p++;
  const nameEnd = p;
  let attrEnd = p;
  if (p < text.length && isWs(text.charAt(p))) {
    p = plainRunEnd(text, p + 1);
    while (p < text.length && (text.charAt(p) === '"' || text.charAt(p) === "'")) {
      const close = text.indexOf(text.charAt(p), p + 1);
      if (close < 0) return null;
      p = plainRunEnd(text, close + 1);
    }
    attrEnd = p;
  }
  // A '/' directly after the name: only reachable with no attribute section, as the plain run takes it otherwise.
  let slash = false;
  if (attrEnd === nameEnd && text.charAt(attrEnd) === '/') {
    slash = true;
    attrEnd++;
  }
  if (text.charAt(attrEnd) !== ']') return null;
  return {
    start: at, end: attrEnd + 1, doubled, name: text.slice(nameStart, nameEnd),
    attrText: slash ? '' : text.slice(nameEnd, attrEnd), slash
  };
}

function isSelfClosing(open: Open): boolean {
  return open.slash || stripTrailing(open.attrText).endsWith('/');
}

function closesDoubled(text: string, at: number): boolean {
  return at < text.length && text.charAt(at) === ']';
}

// Java's ATTRIBUTE pattern, with \s spelled as the ASCII class Java's \s means.
// eslint-disable-next-line no-control-regex -- \x0B is part of Java's \s, which the grammar is defined by
const ATTRIBUTE = /([\w-]+)[ \t\n\u000B\f\r]*=[ \t\n\u000B\f\r]*(?:"([^"]*)"|'([^']*)'|([^ \t\n\u000B\f\r\]]+))/g;

function parseAttributes(attrText: string): Attr[] {
  const attrs: Attr[] = [];
  if (attrText.trim() === '') return attrs;
  for (const m of attrText.matchAll(ATTRIBUTE)) {
    const [, name = '', double, single, bare = ''] = m;
    const key = name.toLowerCase();
    if (double !== undefined) attrs.push({ key, value: double, quote: '"' });
    else if (single !== undefined) attrs.push({ key, value: single, quote: "'" });
    else attrs.push({ key, value: bare, quote: '' });
  }
  return attrs;
}

/** Where findMatchingCloser's scan stands: the open depth and the closers seen. */
class CloserScan {
  depth = 1;
  /** The best closer so far once the tag is balanced. */
  candidate = -1;
  /** The unbalanced-opens fallback. */
  lastCloser = -1;

  /** Takes the closer at `idx` into account; returns where the scan resumes. */
  closerAt(text: string, idx: number, closerLength: number): number {
    if (idx > 0 && text.charAt(idx - 1) === '[' && closesDoubled(text, idx + closerLength)) {
      return idx + closerLength + 1; // [[/name]]: a literal mention, not structure
    }
    this.lastCloser = idx;
    if (this.depth > 0) this.depth--;
    if (this.depth === 0) this.candidate = idx;
    return idx + closerLength;
  }
}

/** Whether `text` holds the closer `[/name]` (any case) at `idx`: the scan's own test. */
const closerHere = (text: string, idx: number, closer: string): boolean => text.substr(idx, closer.length).toLowerCase() === closer;

/** The last position of `text` holding the closer, or -1: found once per level text and name (`lastClosers` is that level's). */
function lastCloser(text: string, closer: string, lastClosers: Map<string, number>): number {
  let last = lastClosers.get(closer);
  if (last === undefined) {
    last = -1;
    for (let idx = text.lastIndexOf('['); idx >= 0; idx = idx === 0 ? -1 : text.lastIndexOf('[', idx - 1)) {
      if (closerHere(text, idx, closer)) {
        last = idx;
        break;
      }
    }
    lastClosers.set(closer, last);
  }
  return last;
}

/**
 * The start of the `[/name]` closing the tag whose body begins at `from`, or -1 (port of findMatchingCloser). With no
 * closer text at or after `from` the scan below can only answer -1 (only a closer moves its depth or its answers), so
 * that case returns at once: a page of closerless tags (`[image]`) is linear, not a walk to the end per tag (review
 * minor 10). The answer is the Java parser's in every case; the shared fixtures hold it.
 */
function findMatchingCloser(text: string, name: string, from: number, lastClosers: Map<string, number>): number {
  const closer = `[/${name}]`;
  if (lastCloser(text, closer, lastClosers) < from) return -1;
  const scan = new CloserScan();
  let pos = from;
  for (let idx = text.indexOf('[', pos); idx >= 0; idx = text.indexOf('[', pos)) {
    if (closerHere(text, idx, closer)) {
      pos = scan.closerAt(text, idx, closer.length);
      continue;
    }
    const open = matchOpen(text, idx);
    if (open === null) {
      pos = idx + 1;
      continue;
    }
    const escapedOpen = open.doubled && closesDoubled(text, open.end);
    if (!escapedOpen && open.name.toLowerCase() === name && !isSelfClosing(open)) {
      if (scan.depth === 0) return scan.candidate; // the next run of closers belongs to this new open
      scan.depth++;
    }
    pos = escapedOpen ? open.end + 1 : open.end;
  }
  return scan.candidate >= 0 ? scan.candidate : scan.lastCloser;
}

/** The registered tags of `text` (a slice of the source starting at `base`) at nesting level `depth`. */
function parseLevel(text: string, base: number, names: ReadonlySet<string>, depth: number): Tag[] {
  const tags: Tag[] = [];
  if (depth > MAX_NESTING_DEPTH) return tags;
  const lastClosers = new Map<string, number>();
  let last = 0;
  while (last < text.length) {
    const open = nextOpen(text, last);
    if (open === null) break;
    const name = open.name.toLowerCase();
    if (!names.has(name)) {
      last = open.end; // unknown: passes through
      continue;
    }
    if (open.doubled && closesDoubled(text, open.end)) {
      last = open.end + 1; // [[name ...]] is the escape: literal text
      continue;
    }
    const tag = buildTag(text, base, names, depth, open, name, lastClosers);
    tags.push(tag);
    last = tag.to - base;
  }
  return tags;
}

/** The first opening tag at or after `from` (Matcher.find). */
function nextOpen(text: string, from: number): Open | null {
  for (let idx = text.indexOf('[', from); idx >= 0; idx = text.indexOf('[', idx + 1)) {
    const open = matchOpen(text, idx);
    if (open !== null) return open;
  }
  return null;
}

function buildTag(text: string, base: number, names: ReadonlySet<string>, depth: number, open: Open, name: string, lastClosers: Map<string, number>): Tag {
  const selfClosing = isSelfClosing(open);
  let attrText = open.attrText;
  if (selfClosing) {
    const stripped = stripTrailing(attrText);
    if (stripped.endsWith('/')) attrText = stripped.slice(0, -1);
  }
  const closerAt = selfClosing ? -1 : findMatchingCloser(text, name, open.end, lastClosers);
  const tagStart = open.start + (open.doubled ? 1 : 0); // "[[name]" with no closing pair: the first bracket is text
  const tag: Tag = {
    name, from: base + tagStart, to: base + open.end, openEnd: base + open.end,
    bodyFrom: -1, bodyTo: -1, selfClosing, attrs: parseAttributes(attrText), body: null, children: []
  };
  if (closerAt >= 0) {
    const body = text.slice(open.end, closerAt);
    tag.bodyFrom = base + open.end;
    tag.bodyTo = base + closerAt;
    tag.body = body;
    tag.children = parseLevel(body, base + open.end, names, depth + 1);
    tag.to = base + closerAt + name.length + 3; // "[/" + name + "]"
  }
  return tag;
}

/**
 * The registered tags of `text`, the way the expander reads them. `names` are the registered
 * shortcode names (any case); anything else, escapes and malformed tags included, is not a tag.
 */
export function parseShortcodes(text: string, names: readonly string[]): Tag[] {
  return parseLevel(text, 0, new Set(names.map(n => n.toLowerCase())), 0);
}

/**
 * The registered tags of `text.slice(from, to)`, with offsets into the whole of `text`: how a container
 * reads its own children (the Java BlockChildren parse of the body with the child name only).
 */
export function parseShortcodesIn(text: string, from: number, to: number, names: readonly string[]): Tag[] {
  return parseLevel(text.slice(from, to), from, new Set(names.map(n => n.toLowerCase())), 0);
}

/** Tags in the Java walk order: a nested tag before its container, siblings in text order. */
export function walkOrder(tags: readonly Tag[]): Tag[] {
  const out: Tag[] = [];
  const visit = (level: readonly Tag[]): void => {
    for (const tag of level) {
      visit(tag.children);
      out.push(tag);
    }
  };
  visit(tags);
  return out;
}

/**
 * The chain of tags containing `offset`, outermost first (empty when none). A caret right after a tag's
 * last bracket counts as inside it, as it is where an author stands after typing the tag.
 */
export function tagsAt(tags: readonly Tag[], offset: number): Tag[] {
  const chain: Tag[] = [];
  let level = tags;
  for (;;) {
    const hit = level.find(t => t.from <= offset && offset <= t.to);
    if (hit === undefined) return chain;
    chain.push(hit);
    level = hit.children;
  }
}
