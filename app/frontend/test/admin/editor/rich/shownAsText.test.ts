import { EditorState } from '@codemirror/state';
import { EditorView } from '@codemirror/view';
import { history, undo, undoDepth, redo } from '@codemirror/commands';
import { findNext, openSearchPanel, SearchQuery, setSearchQuery } from '@codemirror/search';
import { create, type PressroomEditor } from '../../../../src/editor.js';
import { richExtensions } from '../../../../src/admin/editor/rich/richExtensions';
import { showAsText, shownAsTextField } from '../../../../src/admin/editor/rich/shownAsText';
import { setWriteModeEffect, switchWriteMode, writeModeSetup } from '../../../../src/admin/editor/rich/writeModeField';
import { createTranslate } from '../../../../src/admin/i18n/messages';
import { realMessages } from '../../support';

const host = { t: createTranslate(realMessages), media: { peek: () => undefined, load: () => Promise.resolve(null) } };
const DOC = 'Intro line\n\n[hero]\nThe harbour at dawn\n[/hero]\n\nThe harbour in prose\n';
const HERO = { from: DOC.indexOf('[hero]'), to: DOC.indexOf('[/hero]') + 7 };

let editors: PressroomEditor[] = [];
afterEach(() => { editors.forEach((e) => { e.destroy(); }); editors = []; document.body.innerHTML = ''; });

function mount(doc: string = DOC): EditorView {
  const textarea = document.createElement('textarea');
  textarea.value = doc;
  document.body.append(textarea);
  const editor = create({ textarea, extensions: [writeModeSetup('rich', () => richExtensions(host))] });
  editors.push(editor);
  return editor.view;
}

const shown = (view: EditorView) => view.state.field(shownAsTextField, false);
const heroCard = (view: EditorView) => view.dom.querySelector('.rich-card[data-block=hero]');
const showHero = (view: EditorView) => {
  view.dispatch({ selection: { anchor: HERO.from + 8 }, effects: showAsText.of(HERO) });
};

describe('shown as text', () => {
  it('a range maps through edits before it', () => {
    const view = mount();
    showHero(view);
    expect(shown(view)).toEqual([HERO]);
    expect(heroCard(view)).toBeNull();
    view.dispatch({ changes: { from: 0, insert: 'New ' } });
    expect(shown(view)).toEqual([{ from: HERO.from + 4, to: HERO.to + 4 }]);
    view.dispatch({ changes: { from: HERO.from + 4 + 7, insert: 'Still ' } });
    expect(shown(view)).toEqual([{ from: HERO.from + 4, to: HERO.to + 10 }]);
    expect(heroCard(view)).toBeNull();
  });

  it('leaves when the selection leaves', () => {
    const view = mount();
    showHero(view);
    view.dispatch({ selection: { anchor: HERO.to } });
    expect(shown(view)).toEqual([HERO]);
    view.dispatch({ selection: { anchor: 1 } });
    expect(shown(view)).toEqual([]);
    expect(heroCard(view)).not.toBeNull();
  });

  it('clears on a mode switch', () => {
    const view = mount();
    showHero(view);
    view.dispatch({ effects: setWriteModeEffect.of('rich') });
    expect(shown(view)).toEqual([]);
    showHero(view);
    switchWriteMode(view, 'source');
    expect(shown(view)).toBeUndefined();
    switchWriteMode(view, 'rich');
    expect(shown(view)).toEqual([]);
    expect(heroCard(view)).not.toBeNull();
  });

  it('is not undone', () => {
    const state0 = EditorState.create({ doc: DOC, extensions: [history(), richExtensions(host)] });
    const view = new EditorView({ state: state0, parent: document.body });
    const depth = undoDepth(view.state);
    showHero(view);
    expect(undoDepth(view.state)).toBe(depth);
    view.dispatch({ changes: { from: HERO.from + 7, insert: 'Bright ' }, selection: { anchor: HERO.from + 14 } });
    expect(shown(view)).toEqual([{ from: HERO.from, to: HERO.to + 7 }]);
    undo(view);
    expect(view.state.doc.toString()).toBe(DOC);
    expect(shown(view)).toEqual([HERO]);
    redo(view);
    view.dispatch({ selection: { anchor: 0 } });
    expect(shown(view)).toEqual([]);
    undo(view);
    expect(view.state.doc.toString()).toBe(DOC);
    expect(shown(view)).toEqual([]);
    view.destroy();
  });

  it('find shows the matched card as text and gives it back when the match moves on', () => {
    const view = mount();
    expect(heroCard(view)).not.toBeNull();
    openSearchPanel(view);
    view.dispatch({ effects: setSearchQuery.of(new SearchQuery({ search: 'harbour' })) });
    findNext(view);
    expect(view.state.selection.main.from).toBe(DOC.indexOf('harbour'));
    expect(heroCard(view)).toBeNull();
    findNext(view);
    expect(view.state.selection.main.from).toBe(DOC.lastIndexOf('harbour'));
    expect(heroCard(view)).not.toBeNull();
    expect(shown(view)).toEqual([]);
    expect(view.state.doc.toString()).toBe(DOC);
  });
});
