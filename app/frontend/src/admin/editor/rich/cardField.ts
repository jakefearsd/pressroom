import { StateField, type EditorState, type Range } from '@codemirror/state';
import { Decoration, EditorView, type DecorationSet } from '@codemirror/view';
import { scanCards, type CardScan, type CardSpec } from './cardScan';
import { CardWidget } from './cardWidget';
import { cardScanField } from './cardScanField';
import { SectionBarWidget, sectionDecorations } from './sectionBands';
import { hides, shownAsTextField } from './shownAsText';

/** The document's cards, the decorations that draw them (and the sections' bands) and the drawn blocks as atomic ranges. */
export interface CardState { scan: CardScan; decorations: DecorationSet; atomic: DecorationSet; }

const atomicMark = Decoration.mark({});

const keyOf = (source: string, selected: boolean, depth: number) => `${selected ? '1' : '0'}${String(depth)}:${source}`;

/** Each drawn card widget of `previous`, by what makes it equal, so an unchanged card keeps its instance. */
function lenders(previous: CardState | undefined): Map<string, CardWidget[]> {
  const out = new Map<string, CardWidget[]>();
  previous?.decorations.between(0, Number.MAX_SAFE_INTEGER, (_from, _to, deco) => {
    const widget: unknown = deco.spec.widget;
    if (!(widget instanceof CardWidget)) return;
    const key = keyOf(widget.source, widget.selected, widget.depth);
    const list = out.get(key);
    if (list === undefined) {
      out.set(key, [widget]);
    } else {
      list.push(widget);
    }
  });
  return out;
}

/** The decorations for `scan` (read from `state`'s text), lending `previous`'s widgets back where they are equal. */
function decorate(state: EditorState, scan: CardScan, previous: CardState | undefined): CardState {
  const shown = state.field(shownAsTextField, false) ?? [];
  const selection = state.selection.main;
  const lend = lenders(previous);
  const decorations: Range<Decoration>[] = [];
  const atomic: Range<Decoration>[] = [];
  // `depth`: how many drawn bands enclose this level.
  const visit = (level: readonly CardSpec[], depth: number): void => {
    for (const card of level) {
      if (card.kind === 'section') {
        const band = sectionDecorations(state, card, shown, depth);
        for (const r of band) {
          decorations.push(r);
          if (r.value.spec.widget instanceof SectionBarWidget) atomic.push(atomicMark.range(r.from, r.to));
        }
        visit(card.children, band.length > 0 ? depth + 1 : depth);
        continue;
      }
      if (hides(shown, card)) continue;
      const source = state.doc.sliceString(card.from, card.to);
      const selected = !selection.empty && selection.from <= card.from && card.to <= selection.to;
      const widget = lend.get(keyOf(source, selected, depth))?.pop() ?? new CardWidget(card.name, source, selected, depth);
      decorations.push(Decoration.replace({ widget, block: true }).range(card.from, card.to));
      atomic.push(atomicMark.range(card.from, card.to));
    }
  };
  visit(scan.cards, 0);
  return { scan, decorations: Decoration.set(decorations, true), atomic: Decoration.set(atomic, true) };
}

/** The scan field's scan (Rich installs it), else a scan of the text. */
function scanOf(state: EditorState): CardScan {
  return state.field(cardScanField, false) ?? scanCards(state.doc.toString());
}

/** A pure function of the state's text, its shown-as-text ranges and its selection; `previous` only lends widget instances back. */
export function buildCardState(state: EditorState, previous?: CardState): CardState {
  return decorate(state, scanCards(state.doc.toString()), previous);
}

/**
 * Rich's cards: every whole-line block not shown as text, as one block replace decoration over its lines and the same
 * range as an atomic one; a section is a band instead (sectionBands.ts), its two bar lines replaced and atomic, its
 * body lines ruled and left as text, the cards inside drawn one band deeper. A text change rescans the whole text
 * once, in cardScanField (linear, which the cost test holds it to); a selection or shown-as-text change redraws from
 * the same scan.
 */
export const cardField: StateField<CardState> = StateField.define<CardState>({
  create: (state) => decorate(state, scanOf(state), undefined),
  update(value, tr) {
    if (tr.docChanged) {
      return decorate(tr.state, scanOf(tr.state), value);
    }
    const shownChanged = tr.state.field(shownAsTextField, false) !== tr.startState.field(shownAsTextField, false);
    const selectionMatters = tr.selection !== undefined && !(tr.startState.selection.main.empty && tr.newSelection.main.empty);
    return shownChanged || selectionMatters ? decorate(tr.state, value.scan, value) : value;
  },
  provide: (field) => [
    EditorView.decorations.from(field, (cards) => cards.decorations),
    EditorView.atomicRanges.of((view) => view.state.field(field).atomic)
  ]
});
