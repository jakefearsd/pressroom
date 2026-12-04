import { EditorState, type Extension, type Facet } from '@codemirror/state';
import { EditorView, gutterLineClass, gutterWidgetClass, keymap, showPanel, showTooltip } from '@codemirror/view';
import { history } from '@codemirror/commands';
import { richCompartment, setWriteModeEffect, switchWriteMode, topVisibleOffset, writeModeField, writeModeOf, writeModeSetup }
  from '../../../../src/admin/editor/rich/writeModeField';
import { RICH_FIELDS, richExtensions } from '../../../../src/admin/editor/rich/richExtensions';
import { richHostFacet } from '../../../../src/admin/editor/rich/richHost';

const fakeHost = { t: (key: string) => key, media: { peek: () => undefined, load: () => Promise.resolve(null) }, editCard: () => undefined, deleted: () => undefined, upload: () => undefined };
const rich = (): Extension => richExtensions(fakeHost);
const base: Extension = [history()];
/** Every facet Rich could add to (Task 6 installs fields, decorations, atomic ranges, an extender, a gutter, a theme). */
const FACETS: Facet<unknown, unknown>[] = [
  EditorView.decorations, EditorView.outerDecorations, EditorView.blockWrappers, EditorView.atomicRanges,
  EditorView.bidiIsolatedRanges, keymap, EditorState.transactionFilter, EditorState.transactionExtender,
  EditorState.changeFilter, EditorView.inputHandler, EditorView.updateListener, EditorState.languageData,
  gutterLineClass, gutterWidgetClass, EditorView.styleModule, EditorView.editorAttributes, EditorView.contentAttributes,
  EditorView.clipboardInputFilter, EditorView.clipboardOutputFilter, EditorView.scrollHandler, EditorView.focusChangeEffect,
  EditorView.exceptionSink, EditorView.mouseSelectionStyle, EditorView.dragMovesSelection,
  EditorView.clickAddsSelectionRange, EditorView.scrollMargins, EditorView.editable, EditorView.darkTheme,
  showTooltip, showPanel
] as unknown as Facet<unknown, unknown>[];
const sizes = (state: EditorState) => FACETS.map((f) => {
  const value = state.facet(f);
  return Array.isArray(value) ? value.length : value;
});

let views: EditorView[] = [];
afterEach(() => { views.forEach((v) => { v.destroy(); }); views = []; vi.restoreAllMocks(); });
const mount = (doc: string, mode: 'rich' | 'source' = 'source') => {
  const view = new EditorView({
    parent: document.body,
    state: EditorState.create({ doc, extensions: [base, writeModeSetup(mode, rich)] })
  });
  views.push(view);
  return view;
};

describe('the write mode field', () => {
  it('Source installs none of Rich\'s extensions', () => {
    const baseline = EditorState.create({ doc: 'a', extensions: base });
    const source = EditorState.create({ doc: 'a', extensions: [base, writeModeSetup('source', rich)] });
    const richState = EditorState.create({ doc: 'a', extensions: [base, writeModeSetup('rich', rich)] });
    expect(sizes(source)).toEqual(sizes(baseline));
    expect(richCompartment.get(source)).toEqual([]);
    RICH_FIELDS.forEach((f) => { expect(source.field(f, false)).toBeUndefined(); expect(richState.field(f, false)).toBeDefined(); });
    expect(source.facet(richHostFacet)).not.toBe(fakeHost);
    expect(richState.facet(richHostFacet)).toBe(fakeHost);
    expect(sizes(richState)).not.toEqual(sizes(baseline));
    expect(writeModeOf(source)).toBe('source');
    expect(writeModeOf(richState)).toBe('rich');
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
    RICH_FIELDS.forEach((f) => { expect(view.state.field(f, false)).toBeDefined(); });
    expect(view.dom.querySelector('.cm-gutters')).not.toBeNull();
    expect(switchWriteMode(view, 'rich')).toBe(false);
    expect(switchWriteMode(view, 'source')).toBe(true);
    expect(richCompartment.get(view.state)).toEqual([]);
    RICH_FIELDS.forEach((f) => { expect(view.state.field(f, false)).toBeUndefined(); });
    expect(view.dom.querySelector('.cm-gutters')).toBeNull();
    expect(view.state.facet(richHostFacet)).not.toBe(fakeHost);
    expect(sizes(view.state)).toEqual(sizes(baseline));
  });

  it('Source draws no section band, card or rule; Rich does, and switching back takes them all away', () => {
    const text = '[section tone="soft"]\nInside.\n\n[cta label="Go"]\n[/section]\n';
    const drawnHere = (view: EditorView) => view.dom.querySelectorAll('.rich-band, .rich-band-end, .rich-section-line, .rich-card').length;
    const view = mount(text);
    expect(drawnHere(view)).toBe(0);
    switchWriteMode(view, 'rich');
    expect(view.dom.querySelectorAll('.rich-band')).toHaveLength(1);
    expect(view.dom.querySelectorAll('.rich-section-line')).toHaveLength(2);
    switchWriteMode(view, 'source');
    expect(drawnHere(view)).toBe(0);
    expect(view.state.doc.toString()).toBe(text);
  });

  it('going to Rich with the caret inside a bar line moves it to the bar, so the band is drawn; in the body it stays', () => {
    const text = 'Intro.\n\n[section tone="soft"]\nInside.\n[/section]\n';
    const view = mount(text);
    view.dispatch({ selection: { anchor: text.indexOf('tone') } });
    switchWriteMode(view, 'rich');
    expect(view.state.selection.main.head).toBe(text.indexOf('[section'));
    expect(view.dom.querySelectorAll('.rich-band')).toHaveLength(1);
    switchWriteMode(view, 'source');
    view.dispatch({ selection: { anchor: text.indexOf('[/section]') + 3 } });
    switchWriteMode(view, 'rich');
    expect(view.state.selection.main.head).toBe(text.indexOf('[/section]'));
    switchWriteMode(view, 'source');
    view.dispatch({ selection: { anchor: text.indexOf('side') } });
    switchWriteMode(view, 'rich');
    expect(view.state.selection.main.head).toBe(text.indexOf('side'));
    expect(view.state.doc.toString()).toBe(text);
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
    // No yMargin: the default 5px would drift the line down on every switch (seen in Chrome, RichEditorIT).
    expect(scroll).toHaveBeenCalledWith(0, { y: 'start', yMargin: 0 });
  });

  it('switching while composing does nothing', () => {
    const view = mount('a');
    Object.defineProperty(view, 'composing', { value: true });
    expect(switchWriteMode(view, 'rich')).toBe(false);
    expect(writeModeOf(view.state)).toBe('source');
  });
});
