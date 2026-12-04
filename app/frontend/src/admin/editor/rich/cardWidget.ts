/**
 * The card Rich draws over a block's text. Every word reaches the DOM through `textContent` or an
 * attribute setter, never as markup: a value is shown exactly as written.
 *
 * Message keys composed here and in cardSummary.ts (MessageKeyTest cannot see a composed key):
 * `shortcode.*.label` (the card's label), `block.hero.side.*` and `block.section.tone.*` (built from the
 * raw attribute value, so a value with no message is shown as written), `editor.card.items`,
 * `editor.card.posts`, `editor.card.pins`, `editor.card.questions`.
 */
import { WidgetType, type EditorView } from '@codemirror/view';
import type { Translate } from '../../i18n/messages';
import { CARD_NAMES, scanCards } from './cardScan';
import { summarizeCard, type CardSummary, type SummaryPart } from './cardSummary';
import type { MediaInfo, MediaLookup } from './mediaLookup';
import { richHostFacet } from './richHost';

/** Keys built from a raw attribute value: when the bundle has no such key, the value itself is shown. */
const RAW_VALUE_PREFIXES: readonly string[] = ['block.hero.side.', 'block.section.tone.'];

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

function element<K extends keyof HTMLElementTagNameMap>(tag: K, className: string, text?: string): HTMLElementTagNameMap[K] {
  const el = document.createElement(tag);
  el.className = className;
  if (text !== undefined) {
    el.textContent = text;
  }
  return el;
}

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

/** A block replace widget: equal by name, source text and selected flag, so an unchanged card is not redrawn. */
export class CardWidget extends WidgetType {
  constructor(readonly name: string, readonly source: string, readonly selected: boolean) {
    super();
  }

  override eq(other: CardWidget): boolean {
    return other.name === this.name && other.selected === this.selected && other.source === this.source;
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

    const head = element('div', 'rich-card-head');
    head.append(element('span', 'rich-card-label', label), element('span', 'rich-card-actions'));

    const body = element('div', 'rich-card-body');
    const text = element('span', 'rich-card-summary');
    summary.parts.forEach((part, i) => {
      if (i > 0) {
        text.append(element('span', 'rich-card-dot', ' · '));
      }
      text.append(this.partElement(part, t, media, load));
    });
    body.append(text);
    root.append(head, body);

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
