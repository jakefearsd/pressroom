import { StateField, type EditorState } from '@codemirror/state';
import { flattenCards, scanCards, type CardScan, type CardSpec } from './cardScan';

/**
 * The document's cards, rescanned on each text change. Its own field so that both the shown-as-text set (which
 * shows the card holding the caret) and the card field (which reads that set) can read it without a cycle.
 */
export const cardScanField: StateField<CardScan> = StateField.define<CardScan>({
  create: (state) => scanCards(state.doc.toString()),
  update: (scan, tr) => tr.docChanged ? scanCards(tr.newDoc.toString()) : scan
});

/** The scan for this state: the field's, or (a state built without Rich) a fresh scan. */
export function scanOf(state: EditorState): CardScan {
  return state.field(cardScanField, false) ?? scanCards(state.doc.toString());
}

const byFrom = new WeakMap<EditorState, Map<number, CardSpec>>();

/** Each card and section of the document by where it starts (a section's top bar stands there), built once per state however many ask. */
export function cardsByFrom(state: EditorState): ReadonlyMap<number, CardSpec> {
  let cards = byFrom.get(state);
  if (cards === undefined) {
    cards = new Map(flattenCards(scanOf(state)).map((c) => [c.from, c]));
    byFrom.set(state, cards);
  }
  return cards;
}
