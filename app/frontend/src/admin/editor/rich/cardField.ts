import { StateField, type EditorState } from '@codemirror/state';
import { Decoration, EditorView, type DecorationSet } from '@codemirror/view';
import { flattenCards, scanCards, type CardScan } from './cardScan';
import { CardWidget } from './cardWidget';
import { cardScanField } from './cardScanField';
import { shownAsTextField, type TextRange } from './shownAsText';

/** The document's cards, the replace decorations that draw them and the same ranges as atomic ones. */
export interface CardState { scan: CardScan; decorations: DecorationSet; atomic: DecorationSet; }

const atomicMark = Decoration.mark({});

const keyOf = (source: string, selected: boolean) => `${selected ? '1' : '0'}${source}`;

/** Each drawn widget of `previous`, by what makes it equal, so an unchanged card keeps its instance. */
function lenders(previous: CardState | undefined): Map<string, CardWidget[]> {
  const out = new Map<string, CardWidget[]>();
  previous?.decorations.between(0, Number.MAX_SAFE_INTEGER, (_from, _to, deco) => {
    const widget = deco.spec.widget as CardWidget;
    const key = keyOf(widget.source, widget.selected);
    const list = out.get(key);
    if (list === undefined) {
      out.set(key, [widget]);
    } else {
      list.push(widget);
    }
  });
  return out;
}

/** An empty range never hides a card: the shown-as-text field drops one, and this does not count it. */
const overlaps = (card: TextRange) => (r: TextRange) => r.from < r.to && r.from <= card.to && card.from <= r.to;

/** The decorations for `scan` (read from `state`'s text), lending `previous`'s widgets back where they are equal. */
function decorate(state: EditorState, scan: CardScan, previous: CardState | undefined): CardState {
  const shown = state.field(shownAsTextField, false) ?? [];
  const selection = state.selection.main;
  const lend = lenders(previous);
  const decorations = [];
  const atomic = [];
  for (const card of flattenCards(scan)) {
    if (card.kind !== 'card' || shown.some(overlaps(card))) {
      continue;
    }
    const source = state.doc.sliceString(card.from, card.to);
    const selected = !selection.empty && selection.from <= card.from && card.to <= selection.to;
    const widget = lend.get(keyOf(source, selected))?.pop() ?? new CardWidget(card.name, source, selected);
    decorations.push(Decoration.replace({ widget, block: true }).range(card.from, card.to));
    atomic.push(atomicMark.range(card.from, card.to));
  }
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
 * Rich's cards: every whole-line block that is not a section (sections stay text until their bands exist)
 * and not shown as text, as one block replace decoration over its lines, and the same range as an atomic
 * one. A text change rescans the whole text once, in cardScanField (linear, which the cost test holds it to);
 * a selection or shown-as-text change redraws from the same scan.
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
