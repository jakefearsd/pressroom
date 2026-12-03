import { EditorState, StateField, type Extension, type Facet } from '@codemirror/state';
import { Decoration, EditorView, ViewPlugin, gutterLineClass, keymap, type DecorationSet } from '@codemirror/view';
import { history } from '@codemirror/commands';
import { richCompartment, setWriteModeEffect, switchWriteMode, topVisibleOffset, writeModeField, writeModeOf, writeModeSetup }
  from '../../../../src/admin/editor/rich/writeModeField';

/** Stands in for rich/richExtensions.ts until Task 6: a plugin and a field, enough to see them come and go. */
const stubField = StateField.define<number>({ create: () => 1, update: (v) => v });
const stubRich = (): Extension => [
  stubField,
  ViewPlugin.fromClass(class { decorations: DecorationSet = Decoration.none; }, { decorations: (v) => v.decorations }),
  EditorView.atomicRanges.of(() => Decoration.none),
  EditorState.transactionFilter.of((tr) => tr),
  EditorView.inputHandler.of(() => false),
  EditorView.updateListener.of(() => undefined),
  keymap.of([{ key: 'Mod-Alt-r', run: () => true }])
];
const RICH_FIELDS = [stubField];
const base: Extension = [history()];
const FACETS: Facet<unknown, unknown>[] = [
  EditorView.decorations, EditorView.atomicRanges, keymap, EditorState.transactionFilter, EditorState.transactionExtender,
  EditorView.inputHandler, EditorView.updateListener, EditorState.languageData, gutterLineClass
] as unknown as Facet<unknown, unknown>[];
const sizes = (state: EditorState) => FACETS.map((f) => (state.facet(f) as readonly unknown[]).length);

let views: EditorView[] = [];
afterEach(() => { views.forEach((v) => { v.destroy(); }); views = []; vi.restoreAllMocks(); });
const mount = (doc: string, mode: 'rich' | 'source' = 'source') => {
  const view = new EditorView({
    parent: document.body,
    state: EditorState.create({ doc, extensions: [base, writeModeSetup(mode, stubRich)] })
  });
  views.push(view);
  return view;
};

describe('the write mode field', () => {
  it('Source installs none of Rich\'s extensions', () => {
    const baseline = EditorState.create({ doc: 'a', extensions: base });
    const source = EditorState.create({ doc: 'a', extensions: [base, writeModeSetup('source', stubRich)] });
    const rich = EditorState.create({ doc: 'a', extensions: [base, writeModeSetup('rich', stubRich)] });
    expect(sizes(source)).toEqual(sizes(baseline));
    expect(richCompartment.get(source)).toEqual([]);
    RICH_FIELDS.forEach((f) => { expect(source.field(f, false)).toBeUndefined(); expect(rich.field(f, false)).toBe(1); });
    expect(sizes(rich)).not.toEqual(sizes(baseline));
    expect(writeModeOf(source)).toBe('source');
    expect(writeModeOf(rich)).toBe('rich');
  });

  it('reads source when the field is absent', () => {
    expect(writeModeOf(EditorState.create({ doc: '' }))).toBe('source');
    expect(EditorState.create({ doc: '', extensions: [writeModeField] }).field(writeModeField)).toBe('source');
    expect(setWriteModeEffect.of('rich').is(setWriteModeEffect)).toBe(true);
  });

  it('Rich installs them, and switching back removes them all', () => {
    const baseline = EditorState.create({ doc: 'a', extensions: base });
    const view = mount('a');
    expect(switchWriteMode(view, 'rich')).toBe(true);
    expect(writeModeOf(view.state)).toBe('rich');
    expect(richCompartment.get(view.state)).not.toEqual([]);
    expect(view.state.field(stubField, false)).toBe(1);
    expect(switchWriteMode(view, 'rich')).toBe(false);
    expect(switchWriteMode(view, 'source')).toBe(true);
    expect(richCompartment.get(view.state)).toEqual([]);
    expect(view.state.field(stubField, false)).toBeUndefined();
    expect(sizes(view.state)).toEqual(sizes(baseline));
  });

  it('a switch changes no text and keeps the selection', () => {
    const view = mount('hello world');
    view.dispatch({ selection: { anchor: 2, head: 7 } });
    switchWriteMode(view, 'rich');
    switchWriteMode(view, 'source');
    expect(view.state.doc.toString()).toBe('hello world');
    expect(view.state.selection.main.anchor).toBe(2);
    expect(view.state.selection.main.head).toBe(7);
  });

  it('a switch keeps the top visible line at the top', () => {
    const view = mount('one\ntwo\nthree');
    const scroll = vi.spyOn(EditorView, 'scrollIntoView');
    expect(topVisibleOffset(view)).toBe(0);
    switchWriteMode(view, 'rich');
    expect(scroll).toHaveBeenCalledWith(0, { y: 'start' });
  });

  it('switching while composing does nothing', () => {
    const view = mount('a');
    Object.defineProperty(view, 'composing', { value: true });
    expect(switchWriteMode(view, 'rich')).toBe(false);
    expect(writeModeOf(view.state)).toBe('source');
  });
});
