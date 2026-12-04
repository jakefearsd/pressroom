/**
 * A section drawn as a band, not a card (spec 2.7): a section wraps prose and other blocks, so hiding its body would
 * hide the page. Its opener line and its closer line each become a slim bar; the lines between stay ordinary editable
 * text, ruled down the side by a line decoration (no height of its own, so wrapped lines move as anywhere else); the
 * blocks inside are cards, drawn by cardField like any other, indented into the band.
 *
 * The top bar's actions act on the whole section, opener through closer (runCardAction finds the section by the bar's
 * position, which is the section's `from`); the closing bar has none. Both bars are atomic, and a section is drawn
 * only while neither bar line is shown as text (the caret rule shows the bar line holding the caret, so the author
 * never types into hidden text; the section's frame is then text and its body and cards stay as they were).
 *
 * Words reach the DOM through `textContent` and attribute setters only. Message keys composed here (MessageKeyTest
 * cannot see a composed key): `block.section.tone.*`, built from the raw tone, which is shown as written when the
 * bundle has no such key. Fixed keys: `editor.card.sectionEnd`, and `shortcode.section.label` through cardLabel.
 */
import type { EditorState, Range } from '@codemirror/state';
import { Decoration, EditorView, WidgetType } from '@codemirror/view';
import type { Translate } from '../../i18n/messages';
import { attachCardKeys } from './cardKeys';
import { sectionBars, type CardSpec } from './cardScan';
import { actionsRow, cardLabel, element, nestIn, refreshWhenDrawn } from './cardWidget';
import { cardDrawn, sectionDrawn } from './drawn';
import { richHostFacet } from './richHost';
import { bandDrawn, type TextRange } from './shownAsText';

/** The tone's word, or the tone as written when the bundle has none. */
function toneWord(t: Translate, tone: string): string {
  const key = `block.section.tone.${tone}`;
  const word = t(key);
  return word === key || word === '' ? tone : word;
}

/** One of a section's two bars: equal by which bar, tone, selected flag and depth, so an unchanged bar is not redrawn. */
export class SectionBarWidget extends WidgetType {
  /** How many bars have been built (the cost test counts work rather than time). */
  static constructed = 0;

  /** `tone`: the opener's tone attribute (null for none, and always for the closing bar); `depth`: how many bands enclose this one. */
  constructor(readonly bar: 'top' | 'end', readonly tone: string | null, readonly selected: boolean, readonly depth: number) {
    super();
    SectionBarWidget.constructed += 1;
  }

  override eq(other: SectionBarWidget): boolean {
    return other.bar === this.bar && other.tone === this.tone && other.selected === this.selected && other.depth === this.depth;
  }

  override get estimatedHeight(): number {
    return this.bar === 'top' ? 30 : 24;
  }

  override toDOM(view: EditorView): HTMLElement {
    const { t } = view.state.facet(richHostFacet);
    const root = element('div', this.bar === 'top' ? 'rich-band' : 'rich-band-end');
    if (this.selected) root.classList.add('is-selected');
    root.setAttribute('role', 'group');
    // Focus comes from the arrow keys, a click or an action, as a card's does.
    root.tabIndex = -1;
    nestIn(root, this.depth);
    attachCardKeys(view, root);
    if (this.bar === 'end') {
      const words = t('editor.card.sectionEnd');
      root.setAttribute('aria-label', words);
      root.append(element('span', 'rich-card-label', words));
      return root;
    }
    const label = cardLabel(t, 'section');
    root.setAttribute('data-block', 'section');
    root.setAttribute('aria-label', label);
    root.append(element('span', 'rich-card-label', label));
    if (this.tone !== null) root.append(element('span', 'rich-band-tone', ` · ${toneWord(t, this.tone)}`));
    root.append(actionsRow(view, root, t, label, 'section'));
    refreshWhenDrawn(view, root);
    return root;
  }

  override ignoreEvent(): boolean {
    return true;
  }
}

/** The side rule of a body line `depth` bands deep, one instance per depth. */
const rules: Decoration[] = [];
function rule(depth: number): Decoration {
  let deco = rules[depth];
  if (deco === undefined) {
    deco = Decoration.line({ class: 'rich-section-line', attributes: { style: `--rich-depth:${String(depth)}` } });
    rules[depth] = deco;
  }
  return deco;
}

/** The blocks within `level` that are drawn (cards not shown as text, sections drawn as bands), in order: their lines are theirs, not the body's. */
function drawnWithin(state: EditorState, level: readonly CardSpec[], shown: readonly TextRange[], out: TextRange[]): TextRange[] {
  for (const c of level) {
    if (c.kind === 'card') {
      if (cardDrawn(shown, c)) out.push(c);
    } else if (sectionDrawn(state.doc, shown, c)) {
      out.push(c);
    } else {
      drawnWithin(state, c.children, shown, out);
    }
  }
  return out;
}

/**
 * The band of `section`, inside `depth` other bands: a block replace over its opener line (the top bar), the side rule
 * on each body line that no drawn block inside covers (an inner band rules its own lines), and a block replace over its
 * closer line. Empty when the section has no bars or a bar line is shown as text: the section is then text.
 */
export function sectionDecorations(state: EditorState, section: CardSpec, shown: readonly TextRange[], depth = 0): Range<Decoration>[] {
  const bars = sectionBars(state.doc, section);
  if (!bandDrawn(shown, bars)) return [];
  const selection = state.selection.main;
  const selected = !selection.empty && selection.from <= section.from && section.to <= selection.to;
  const toneAttr = section.tag.attrs.find((a) => a.key === 'tone')?.value ?? '';
  const out: Range<Decoration>[] = [
    Decoration.replace({ widget: new SectionBarWidget('top', toneAttr === '' ? null : toneAttr, selected, depth), block: true })
      .range(bars.top.from, bars.top.to)
  ];
  const inside = drawnWithin(state, section.children, shown, []);
  const side = rule(depth + 1);
  let next = 0;
  for (let pos = bars.top.to + 1; pos < bars.end.from;) {
    while (next < inside.length && (inside[next] as TextRange).to < pos) next++;
    const block = inside[next];
    if (block !== undefined && block.from <= pos) {
      pos = block.to + 1;
      continue;
    }
    const line = state.doc.lineAt(pos);
    out.push(side.range(line.from));
    pos = line.to + 1;
  }
  out.push(Decoration.replace({ widget: new SectionBarWidget('end', null, selected, depth), block: true }).range(bars.end.from, bars.end.to));
  return out;
}
