import { isolateHistory } from '@codemirror/commands';
import { Annotation, type AnnotationType } from '@codemirror/state';
import type { EditorView } from '@codemirror/view';

/** Marks a transaction as a Rich write (applyChanges), which the edge guard leaves alone: it is a card action, not typing. */
export const richWrite: AnnotationType<boolean> = Annotation.define<boolean>();

export interface TextChange { from: number; to: number; insert: string; }
export interface ApplyOptions {
  /** In the document after the changes. */
  selection?: { anchor: number; head?: number };
  /** Default 'input.rich'. */
  userEvent?: string;
  scrollIntoView?: boolean;
}

/**
 * The one writer of Rich mode: sorts the changes by `from`, clamps each to the document, and dispatches
 * them as a single transaction that is exactly one undo step. False, and nothing dispatched, when the
 * editor is read-only, while an IME is composing (a dispatch would cut its text short), when the list is
 * empty, or when two changes overlap (touching ones are fine; clamping happens first).
 */
export function applyChanges(view: EditorView, changes: readonly TextChange[], options: ApplyOptions = {}): boolean {
  if (view.state.readOnly || view.composing || changes.length === 0) {
    return false;
  }
  const length = view.state.doc.length;
  const clamp = (n: number) => Math.min(Math.max(0, n), length);
  const sorted = changes
    .map((c) => ({ from: clamp(c.from), to: Math.max(clamp(c.from), clamp(c.to)), insert: c.insert }))
    .sort((a, b) => a.from - b.from || a.to - b.to);
  for (let i = 1; i < sorted.length; i += 1) {
    if ((sorted[i] as TextChange).from < (sorted[i - 1] as TextChange).to) {
      return false;
    }
  }
  view.dispatch({
    changes: sorted,
    ...(options.selection === undefined ? {} : { selection: options.selection }),
    userEvent: options.userEvent ?? 'input.rich',
    scrollIntoView: options.scrollIntoView === true,
    annotations: [isolateHistory.of('full'), richWrite.of(true)]
  });
  return true;
}
