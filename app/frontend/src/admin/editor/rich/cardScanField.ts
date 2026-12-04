import { StateField } from '@codemirror/state';
import { scanCards, type CardScan } from './cardScan';

/**
 * The document's cards, rescanned on each text change. Its own field so that both the shown-as-text set (which
 * shows the card holding the caret) and the card field (which reads that set) can read it without a cycle.
 */
export const cardScanField: StateField<CardScan> = StateField.define<CardScan>({
  create: (state) => scanCards(state.doc.toString()),
  update: (scan, tr) => tr.docChanged ? scanCards(tr.newDoc.toString()) : scan
});
