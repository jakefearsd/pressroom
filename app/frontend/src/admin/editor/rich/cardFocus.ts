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

/**
 * Focuses the card (or section bar) starting at `from`: DOM focus on its root, the editor's cursor at `from`
 * (the first position of a card, which is not inside it, so the card stays drawn), scrolled into view. False
 * when no card is drawn there (the cursor has still moved) or while an IME is composing (nothing is touched).
 */
export function focusCard(view: EditorView, from: number): boolean {
  if (view.composing) return false;
  const at = Math.min(Math.max(0, from), view.state.doc.length);
  view.dispatch({ selection: { anchor: at }, effects: EditorView.scrollIntoView(at, { y: 'nearest' }) });
  const root = cardRoot(view, at);
  if (root === null) return false;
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
