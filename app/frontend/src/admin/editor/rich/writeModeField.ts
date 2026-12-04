import { Compartment, EditorState, Facet, StateEffect, StateField, type Extension, type StateEffectType } from '@codemirror/state';
import { EditorView } from '@codemirror/view';
import { focusCard } from './cardFocus';
import { partAt, scanCards } from './cardScan';

export type WriteMode = 'rich' | 'source';

export const setWriteModeEffect: StateEffectType<WriteMode> = StateEffect.define<WriteMode>();

const initialMode = Facet.define<WriteMode, WriteMode>({ combine: (values) => values[0] ?? 'source' });
const richFactory = Facet.define<() => Extension, () => Extension>({ combine: (values) => values[0] ?? (() => []) });

/** Which mode the editor is in; nothing but this field and the compartment below differs between the two. */
export const writeModeField: StateField<WriteMode> = StateField.define<WriteMode>({
  create: (state) => state.facet(initialMode),
  update(value, tr) {
    let next = value;
    for (const effect of tr.effects) {
      if (effect.is(setWriteModeEffect)) {
        next = effect.value;
      }
    }
    return next;
  }
});

/** Holds rich() in Rich and nothing in Source. */
export const richCompartment = new Compartment();

/** The mode field at `initial`, and the compartment holding rich() in Rich and [] in Source. */
export function writeModeSetup(initial: WriteMode, rich: () => Extension): Extension {
  return [
    initialMode.of(initial),
    richFactory.of(rich),
    writeModeField,
    richCompartment.of(initial === 'rich' ? rich() : [])
  ];
}

/** 'source' when the field is absent. */
export function writeModeOf(state: EditorState): WriteMode {
  return state.field(writeModeField, false) ?? 'source';
}

/** The offset at the top of the editor's visible text (within a wrapped line, in proportion to how far down it is). */
export function topVisibleOffset(view: EditorView): number {
  // documentTop is the first line's top on screen (past the padding); the scroller's top is the visible top.
  const height = Math.max(0, view.scrollDOM.getBoundingClientRect().top - view.documentTop);
  const block = view.lineBlockAtHeight(height);
  const within = block.height > 0 ? Math.min(1, Math.max(0, (height - block.top) / block.height)) : 0;
  return block.from + Math.round(within * block.length);
}

/** The first position of the block card (or section bar) a caret strictly inside it sits in (Rich would show it as text), else null. */
function cardStartAroundCaret(view: EditorView): number | null {
  const { head, empty } = view.state.selection.main;
  if (!empty) return null;
  // The innermost card, or the bar whose line holds the caret (a section's body is text, and stays where it is).
  const part = partAt(view.state.doc, scanCards(view.state.doc.toString()), head);
  return part !== null && part.from < head && head < part.to ? part.from : null;
}

/**
 * Switches mode in one transaction (the effect plus the reconfigure) and keeps the top visible line at the
 * top. A caret inside a block's text, going to Rich, moves to the block's first position so the block is drawn as a
 * card; the card takes focus when the editor had it (a Rich switch from the keyboard), and not when the control
 * itself has it. False when already in `mode` or while an IME is composing.
 */
export function switchWriteMode(view: EditorView, mode: WriteMode): boolean {
  if (view.composing || writeModeOf(view.state) === mode) {
    return false;
  }
  const top = topVisibleOffset(view);
  const cardStart = mode === 'rich' ? cardStartAroundCaret(view) : null;
  const hadFocus = view.hasFocus;
  // A focused card or bar is inside the editor but not its text: its DOM goes with the switch to Source (review I-5).
  const inside = view.dom.contains(view.root.activeElement);
  view.dispatch({
    ...(cardStart === null ? {} : { selection: { anchor: cardStart } }),
    effects: [
      setWriteModeEffect.of(mode),
      richCompartment.reconfigure(mode === 'rich' ? view.state.facet(richFactory)() : []),
      // No margin: the default 5px puts the line 5px down, and the next switch would then read the line above as the top.
      EditorView.scrollIntoView(top, { y: 'start', yMargin: 0 })
    ]
  });
  if (cardStart !== null && hadFocus) {
    focusCard(view, cardStart);
  } else if (inside && !view.dom.contains(view.root.activeElement)) {
    view.focus();
  }
  return true;
}
