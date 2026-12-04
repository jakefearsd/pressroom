import { EditorView } from '@codemirror/view';
import { flattenCards, partAt } from './cardScan';
import { cardScanField } from './cardScanField';

/** The drawn card or section bar whose widget starts at `from`, or null (not drawn: shown as text, or outside what the editor renders). */
function cardRoot(view: EditorView, from: number): HTMLElement | null {
  for (const el of view.contentDOM.querySelectorAll<HTMLElement>('.rich-card, .rich-band, .rich-band-end')) {
    if (view.posAtDOM(el) === from) return el;
  }
  return null;
}

/** How many measure cycles a focus waits for a block that is not drawn yet (it comes into the rendered range as the scroll lands). */
const MEASURES = 3;

/** Focuses the root at `at` after the next measure (CodeMirror draws the lines near the viewport), if the caret is still there. */
function focusWhenDrawn(view: EditorView, at: number, left: number): void {
  view.requestMeasure({
    read: () => null,
    write: () => {
      const selection = view.state.selection.main;
      const active = view.root.activeElement;
      // Not if the author has moved on: the caret elsewhere, or focus taken outside the editor.
      if (view.composing || !selection.empty || selection.head !== at || (active !== null && active !== document.body && !view.dom.contains(active))) return;
      const root = cardRoot(view, at);
      if (root !== null) {
        root.focus();
      } else if (left > 1) {
        focusWhenDrawn(view, at, left - 1);
      }
    }
  });
}

/**
 * Focuses the card (or section bar) starting at `from`: DOM focus on its root, the editor's cursor at `from`
 * (the first position of a card, which is not inside it, so the card stays drawn), scrolled into view. False
 * when no card is drawn there (the cursor has still moved) or while an IME is composing (nothing is touched). A
 * block outside the range the editor has drawn (a move past a very long paragraph) is focused once the scroll has
 * drawn it, a measure or two later; this call still answers false.
 */
export function focusCard(view: EditorView, from: number): boolean {
  if (view.composing) return false;
  const at = Math.min(Math.max(0, from), view.state.doc.length);
  view.dispatch({ selection: { anchor: at }, effects: EditorView.scrollIntoView(at, { y: 'nearest' }) });
  const root = cardRoot(view, at);
  if (root === null) {
    focusWhenDrawn(view, at, MEASURES);
    return false;
  }
  root.focus();
  return true;
}

/** Where focus goes after an edit: the card (or a section's top bar) at `at` if there is one, else the caret at `at`. */
export function focusAfter(view: EditorView, at: number): void {
  const scan = view.state.field(cardScanField, false);
  const isCard = scan !== undefined && flattenCards(scan).some((c) => c.from === at);
  if (isCard && focusCard(view, at)) return;
  if (view.composing) return;
  const caret = Math.min(Math.max(0, at), view.state.doc.length);
  view.dispatch({ selection: { anchor: caret }, effects: EditorView.scrollIntoView(caret, { y: 'nearest' }) });
  view.focus();
}

/**
 * Focuses the innermost card holding `offset`, or the section bar whose line holds it; false in Source (no scan), on
 * a section's body (its lines are text: the caret goes there instead) or when no card holds it.
 */
export function focusCardHolding(view: EditorView, offset: number): boolean {
  const scan = view.state.field(cardScanField, false);
  const part = scan === undefined ? null : partAt(view.state.doc, scan, offset);
  return part !== null && focusCard(view, part.from);
}
