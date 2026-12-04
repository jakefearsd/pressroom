/**
 * The card Rich draws over a block's text. Every word reaches the DOM through `textContent` or an
 * attribute setter, never as markup: a value is shown exactly as written.
 *
 * Message keys composed here and in cardSummary.ts (MessageKeyTest cannot see a composed key):
 * `shortcode.*.label` (the card's label), `block.hero.side.*` (built from the raw attribute value, so a
 * value with no message is shown as written; a section's tone is its band's, in sectionBands.ts), `editor.card.items`,
 * `editor.card.posts`, `editor.card.pins`, `editor.card.questions`. The buttons' names are fixed keys: `editor.card.edit`,
 * `editor.card.editShort`, `editor.card.moveUp`, `editor.card.moveDown`, `editor.card.duplicate`, `editor.card.delete`,
 * `editor.card.more`, `editor.card.editAsText`, `editor.card.editAsTextShort`, `editor.card.addAbove`, `editor.card.addAboveShort`.
 */
import { EditorView, WidgetType, type ViewUpdate } from '@codemirror/view';
import type { Translate } from '../../i18n/messages';
import { CARD_NAMES, flattenCards, scanCards, type CardSpec } from './cardScan';
import { summarizeCard, type CardSummary, type SummaryPart } from './cardSummary';
import type { MediaInfo, MediaLookup } from './mediaLookup';
import { richHostFacet } from './richHost';
import { cardsByFrom, scanOf } from './cardScanField';
import { attachCardKeys } from './cardKeys';
import { cardActionEnabled, cardHasForm, runCardAction, type CardAction } from './runCardAction';

/** Keys built from a raw attribute value: when the bundle has no such key, the value itself is shown. */
const RAW_VALUE_PREFIXES: readonly string[] = ['block.hero.side.'];

/** The block's label, or its name when the bundle has none: never the key. */
export function cardLabel(t: Translate, name: string): string {
  const key = `shortcode.${name}.label`;
  const label = t(key);
  return label === key || label === '' ? name : label;
}

function messageText(t: Translate, key: string, args: readonly string[]): string {
  const value = t(key, ...args);
  if (value !== key) {
    return value;
  }
  const prefix = RAW_VALUE_PREFIXES.find((p) => key.startsWith(p));
  return prefix === undefined ? args.join(' ') : key.slice(prefix.length);
}

export function element<K extends keyof HTMLElementTagNameMap>(tag: K, className: string, text?: string): HTMLElementTagNameMap[K] {
  const el = document.createElement(tag);
  el.className = className;
  if (text !== undefined) {
    el.textContent = text;
  }
  return el;
}

/** Numbers the summaries' ids (each drawn card's own, for aria-describedby). */
let summaryIds = 0;

/** One load per id per card, however many parts name it. */
function loader(media: MediaLookup): (id: string) => Promise<MediaInfo | null> {
  const pending = new Map<string, Promise<MediaInfo | null>>();
  return (id) => {
    let promise = pending.get(id);
    if (promise === undefined) {
      promise = media.load(id).catch(() => null);
      pending.set(id, promise);
    }
    return promise;
  };
}

/** What the card for `source` (the block's own text, from column 0) says. */
function summaryOf(name: string, source: string): CardSummary {
  const card = scanCards(source, CARD_NAMES).cards[0];
  return card === undefined ? { labelKey: `shortcode.${name}.label`, parts: [], thumbnailId: null } : summarizeCard(source, card);
}

/** Marks a card or bar drawn inside `depth` section bands (the theme indents it and rules the bands' sides beside it). */
export function nestIn(root: HTMLElement, depth: number): void {
  if (depth > 0) {
    root.classList.add('rich-nested');
    root.style.setProperty('--rich-depth', String(depth));
  }
}

/** A block replace widget: equal by name, source text, selected flag and depth, so an unchanged card is not redrawn. */
export class CardWidget extends WidgetType {
  /** How many widgets have been built (the cost test counts work rather than time). */
  static constructed = 0;

  /** `depth`: how many section bands the card is drawn inside. */
  constructor(readonly name: string, readonly source: string, readonly selected: boolean, readonly depth = 0) {
    super();
    CardWidget.constructed += 1;
  }

  override eq(other: CardWidget): boolean {
    return other.name === this.name && other.selected === this.selected && other.source === this.source && other.depth === this.depth;
  }

  override get estimatedHeight(): number {
    return 58;
  }

  override toDOM(view: EditorView): HTMLElement {
    const { t, media } = view.state.facet(richHostFacet);
    const load = loader(media);
    const summary = summaryOf(this.name, this.source);
    const label = cardLabel(t, this.name);

    const root = element('div', this.selected ? 'rich-card is-selected' : 'rich-card');
    root.setAttribute('data-block', this.name);
    root.setAttribute('role', 'group');
    root.setAttribute('aria-label', label);
    // Focus comes from the arrow keys, a click, a preview click or an action (never from Tab, which goes to the buttons).
    root.tabIndex = -1;
    nestIn(root, this.depth);
    attachCardKeys(view, root);

    const head = element('div', 'rich-card-head');
    head.append(element('span', 'rich-card-label', label), actionsRow(view, root, t, label, this.name));

    const body = element('div', 'rich-card-body');
    const text = element('span', 'rich-card-summary');
    // A screen reader says the summary after the card's name (review minor 13).
    text.id = `rich-card-summary-${String(++summaryIds)}`;
    root.setAttribute('aria-describedby', text.id);
    summary.parts.forEach((part, i) => {
      if (i > 0) {
        text.append(element('span', 'rich-card-dot', ' · '));
      }
      text.append(this.partElement(part, t, media, load));
    });
    body.append(text);
    root.append(head, body);
    refreshWhenDrawn(view, root);

    // The thumbnail, once its URL is known, goes before the summary text, as the approved mock draws it.
    if (summary.thumbnailId !== null) {
      const known = media.peek(summary.thumbnailId);
      if (known === undefined) {
        void load(summary.thumbnailId).then((info) => {
          if (info?.thumbnailUrl != null && root.isConnected) {
            body.prepend(thumbnail(info.thumbnailUrl));
          }
        });
      } else if (known?.thumbnailUrl != null) {
        body.prepend(thumbnail(known.thumbnailUrl));
      }
    }
    return root;
  }

  private partElement(part: SummaryPart, t: Translate, media: MediaLookup, load: (id: string) => Promise<MediaInfo | null>): HTMLElement {
    if (part.kind === 'text') {
      return element('span', 'rich-card-part', part.text);
    }
    if (part.kind === 'message') {
      return element('span', 'rich-card-part', messageText(t, part.key, part.args));
    }
    const known = media.peek(part.id);
    const span = element('span', 'rich-card-part', known?.name ?? part.id);
    if (known === undefined) {
      void load(part.id).then((info) => {
        if (info !== null && span.isConnected) {
          span.textContent = info.name;
        }
      });
    }
    return span;
  }

  override ignoreEvent(): boolean {
    return true;
  }
}

function thumbnail(url: string): HTMLImageElement {
  const img = element('img', 'rich-card-thumb');
  img.alt = '';
  img.src = url;
  return img;
}

const SVG = 'http://www.w3.org/2000/svg';

/** The approved mock's icons (Bootstrap Icons): the path data of each, in a 16px box. */
const ICONS: Record<'up' | 'down' | 'duplicate' | 'delete' | 'more', readonly string[]> = {
  up: ['M8 15a.5.5 0 0 0 .5-.5V2.707l3.146 3.147a.5.5 0 0 0 .708-.708l-4-4a.5.5 0 0 0-.708 0l-4 4a.5.5 0 1 0 .708.708L7.5 2.707V14.5a.5.5 0 0 0 .5.5'],
  down: ['M8 1a.5.5 0 0 1 .5.5v11.793l3.146-3.147a.5.5 0 0 1 .708.708l-4 4a.5.5 0 0 1-.708 0l-4-4a.5.5 0 0 1 .708-.708L7.5 13.293V1.5A.5.5 0 0 1 8 1'],
  duplicate: ['M4 2a2 2 0 0 1 2-2h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2zm2-1a1 1 0 0 0-1 1v8a1 1 0 0 0 1 1h8a1 1 0 0 0 1-1V2a1 1 0 0 0-1-1zM2 5a1 1 0 0 0-1 1v8a1 1 0 0 0 1 1h8a1 1 0 0 0 1-1v-1h1v1a2 2 0 0 1-2 2H2a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2h1v1z'],
  delete: [
    'M5.5 5.5A.5.5 0 0 1 6 6v6a.5.5 0 0 1-1 0V6a.5.5 0 0 1 .5-.5m2.5 0a.5.5 0 0 1 .5.5v6a.5.5 0 0 1-1 0V6a.5.5 0 0 1 .5-.5m3 .5a.5.5 0 0 0-1 0v6a.5.5 0 0 0 1 0z',
    'M14.5 3a1 1 0 0 1-1 1H13v9a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V4h-.5a1 1 0 0 1-1-1V2a1 1 0 0 1 1-1H6a1 1 0 0 1 1-1h2a1 1 0 0 1 1 1h3.5a1 1 0 0 1 1 1zM4.118 4 4 4.059V13a1 1 0 0 0 1 1h6a1 1 0 0 0 1-1V4.059L11.882 4zM2.5 3h11V2h-11z'
  ],
  more: ['M3 9.5a1.5 1.5 0 1 1 0-3 1.5 1.5 0 0 1 0 3m5 0a1.5 1.5 0 1 1 0-3 1.5 1.5 0 0 1 0 3m5 0a1.5 1.5 0 1 1 0-3 1.5 1.5 0 0 1 0 3']
};

/** A 16x16 icon from path data, hidden from assistive technology (its button or marker carries the name). */
export function svgIcon(paths: readonly string[]): SVGElement {
  const svg = document.createElementNS(SVG, 'svg');
  svg.setAttribute('viewBox', '0 0 16 16');
  svg.setAttribute('aria-hidden', 'true');
  for (const d of paths) {
    const path = document.createElementNS(SVG, 'path');
    path.setAttribute('d', d);
    path.setAttribute('fill', 'currentColor');
    svg.append(path);
  }
  return svg;
}

const icon = (name: keyof typeof ICONS): SVGElement => svgIcon(ICONS[name]);

/** A button named for the block: the name is both its accessible name and its tooltip. */
function actionButton(action: CardAction | 'more', className: string, name: string): HTMLButtonElement {
  const b = element('button', className);
  b.type = 'button';
  b.setAttribute('data-action', action);
  b.setAttribute('aria-label', name);
  b.title = name;
  return b;
}

/**
 * The card's buttons, in the approved mock's order: Edit, Move up, Move down, Duplicate, Delete and the overflow
 * (whose items are Edit as text and Add text above). One click listener on the row; the card is looked up at click time by where
 * its widget stands, so a widget that outlives an edit still acts on the right text.
 */
export function actionsRow(view: EditorView, root: HTMLElement, t: Translate, label: string, name: string): HTMLElement {
  const row = element('span', 'rich-card-actions');
  // A block with a form is edited in it; one without shows "Edit as text" (the button's data-action stays 'edit').
  const form = cardHasForm(name);
  const edit = actionButton('edit', 'rich-card-edit', t(form ? 'editor.card.edit' : 'editor.card.editAsText', label));
  edit.textContent = t(form ? 'editor.card.editShort' : 'editor.card.editAsTextShort');
  const icons: ReadonlyArray<readonly [CardAction, 'up' | 'down' | 'duplicate' | 'delete', string]> = [
    ['up', 'up', 'editor.card.moveUp'], ['down', 'down', 'editor.card.moveDown'],
    ['duplicate', 'duplicate', 'editor.card.duplicate'], ['delete', 'delete', 'editor.card.delete']
  ];
  row.append(edit);
  for (const [action, art, key] of icons) {
    const b = actionButton(action, 'rich-card-icon', t(key, label));
    b.append(icon(art));
    row.append(b);
  }

  const more = element('span', 'rich-card-more');
  const toggle = actionButton('more', 'rich-card-icon', t('editor.card.more', label));
  toggle.append(icon('more'));
  toggle.setAttribute('aria-haspopup', 'menu');
  toggle.setAttribute('aria-expanded', 'false');
  const menu = element('div', 'rich-card-menu');
  menu.setAttribute('role', 'menu');
  menu.hidden = true;
  const asText = actionButton('text', 'rich-card-menuitem', t('editor.card.editAsText', label));
  asText.setAttribute('role', 'menuitem');
  asText.textContent = t('editor.card.editAsTextShort');
  const above = actionButton('above', 'rich-card-menuitem', t('editor.card.addAbove', label));
  above.setAttribute('role', 'menuitem');
  above.textContent = t('editor.card.addAboveShort');
  menu.append(asText, above);
  more.append(toggle, menu);
  row.append(more);

  const outside = (event: Event) => {
    if (!root.isConnected || !more.contains(event.target as Node)) closeMenu(false);
  };
  function closeMenu(refocus: boolean): void {
    menu.hidden = true;
    toggle.setAttribute('aria-expanded', 'false');
    document.removeEventListener('mousedown', outside);
    if (refocus) toggle.focus();
  }
  function openMenu(): void {
    menu.hidden = false;
    toggle.setAttribute('aria-expanded', 'true');
    document.addEventListener('mousedown', outside);
    asText.focus();
  }

  row.addEventListener('click', (event) => {
    const button = (event.target as Element).closest<HTMLButtonElement>('button[data-action]');
    if (button === null || button.disabled) return;
    event.preventDefault();
    event.stopPropagation();
    const action = button.getAttribute('data-action') as CardAction | 'more';
    if (action === 'more') {
      if (menu.hidden) openMenu(); else closeMenu(true);
      return;
    }
    closeMenu(false);
    runCardAction(view, view.posAtDOM(root), action);
  });
  const items = [asText, above];
  row.addEventListener('keydown', (event) => {
    if (event.key === 'Escape' && !menu.hidden) {
      event.preventDefault();
      event.stopPropagation();
      closeMenu(true);
      return;
    }
    // The overflow is a menu: the arrow keys (wrapping), Home and End move between its items (review minor 6).
    const at = items.indexOf(event.target as HTMLButtonElement);
    const to = { ArrowDown: at + 1, ArrowUp: at - 1 + items.length, Home: 0, End: items.length - 1 }[event.key];
    if (at >= 0 && to !== undefined) {
      event.preventDefault();
      event.stopPropagation();
      items[to % items.length]?.focus();
    }
  });
  row.addEventListener('focusout', (event) => {
    if (!menu.hidden && !more.contains(event.relatedTarget as Node | null)) closeMenu(false);
  });
  // Out of the page's Tab order (six buttons per drawn card) until the card or one of its buttons has focus, so Tab
  // from a focused card still reaches them (review minor 5). The menu's items are reached through the overflow.
  const buttons = [edit, ...row.querySelectorAll<HTMLButtonElement>(':scope > button.rich-card-icon'), toggle];
  const tabbable = (on: boolean) => { buttons.forEach((b) => { b.tabIndex = on ? 0 : -1; }); };
  tabbable(false);
  items.forEach((b) => { b.tabIndex = -1; });
  root.addEventListener('focusin', () => { tabbable(true); });
  root.addEventListener('focusout', (event) => {
    if (!root.contains(event.relatedTarget as Node | null)) tabbable(false);
  });
  return row;
}

/** Refreshes the buttons of a card or bar once it is drawn: the widget does not know where it stands until it is in the document's DOM. */
export function refreshWhenDrawn(view: EditorView, root: HTMLElement): void {
  queueMicrotask(() => { refreshActions(view, root, cardsByFrom(view.state)); });
}

/** Enables each of the card's buttons exactly where its action applies (Move up on the first place and Move down on the last do not). */
function refreshActions(view: EditorView, root: HTMLElement, cards: ReadonlyMap<number, CardSpec>): void {
  if (!root.isConnected) return;
  const card = cards.get(view.posAtDOM(root));
  if (card === undefined) return;
  for (const button of root.querySelectorAll<HTMLButtonElement>('.rich-card-actions button[data-action]')) {
    const action = button.getAttribute('data-action') as CardAction | 'more';
    const enabled = action === 'more' || cardActionEnabled(view.state, card, action);
    if (button.disabled === enabled) button.disabled = !enabled;
  }
}

/**
 * Whether an update can change which buttons apply: the lines changed (their number, or a change
 * that touches a blank line or spans lines), or a card moved or resized. Typing inside a paragraph or a card's own
 * line changes none of that, and costs nothing here.
 */
function changesEnabledState(update: ViewUpdate): boolean {
  // Not the viewport: a card that scrolls into view is a new widget, which refreshes itself.
  if (!update.docChanged) return false;
  if (update.startState.doc.lines !== update.state.doc.lines) return true;
  let structural = false;
  update.changes.iterChangedRanges((fromA, toA, fromB) => {
    const before = update.startState.doc;
    const after = update.state.doc;
    if (before.lineAt(fromA).number !== before.lineAt(toA).number || before.lineAt(fromA).text.trim() === ''
      || after.lineAt(fromB).text.trim() === '') structural = true;
  });
  if (structural) return true;
  const was = flattenCards(scanOf(update.startState));
  const now = flattenCards(scanOf(update.state));
  return was.length !== now.length
    || was.some((c, i) => update.changes.mapPos(c.from, -1) !== now[i]?.from || update.changes.mapPos(c.to, 1) !== now[i]?.to);
}

/**
 * Keeps the drawn cards' buttons enabled only where they apply. A widget is reused across edits that leave its own
 * text alone while its neighbours come and go, so after such an update every card and section top bar in the DOM is read
 * again (the ones the editor draws, not the document's). A new widget refreshes itself once it is in the DOM (see toDOM).
 */
export const cardActionState = EditorView.updateListener.of((update) => {
  if (!changesEnabledState(update)) return;
  const cards = cardsByFrom(update.state);
  for (const root of update.view.contentDOM.querySelectorAll<HTMLElement>('.rich-card, .rich-band')) {
    refreshActions(update.view, root, cards);
  }
});
