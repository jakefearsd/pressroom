import { EditorState } from '@codemirror/state';
import { EditorView } from '@codemirror/view';
import { deleteCharBackward, history, undo, undoDepth, redo } from '@codemirror/commands';
import { findNext, openSearchPanel, replaceNext, SearchQuery, setSearchQuery } from '@codemirror/search';
import { create, type PressroomEditor } from '../../../../src/editor.js';
import { richExtensions } from '../../../../src/admin/editor/rich/richExtensions';
import { showAsText, shownAsTextField } from '../../../../src/admin/editor/rich/shownAsText';
import { setWriteModeEffect, switchWriteMode, writeModeSetup } from '../../../../src/admin/editor/rich/writeModeField';
import { createTranslate } from '../../../../src/admin/i18n/messages';
import { realMessages } from '../../support';

const host = { t: createTranslate(realMessages), media: { peek: () => undefined, load: () => Promise.resolve(null) }, editCard: () => undefined, deleted: () => undefined, upload: () => undefined };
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
    // The caret on the opener's line start (as Edit as text puts it), so the caret rule does not show it again.
    view.dispatch({ selection: { anchor: HERO.from }, effects: showAsText.of(HERO) });
    expect(shown(view)).toEqual([HERO]);
    view.dispatch({ effects: setWriteModeEffect.of('rich') });
    expect(shown(view)).toEqual([]);
    view.dispatch({ selection: { anchor: HERO.from }, effects: showAsText.of(HERO) });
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
    // Undo puts the caret back strictly inside the hero, so the caret rule shows it as text again (fix round 1:
    // this pinned [] before, and the caret then sat hidden inside a drawn card).
    undo(view);
    expect(view.state.doc.toString()).toBe(DOC);
    expect(shown(view)).toEqual([HERO]);
    // An undo whose caret lands outside the block brings no range back: the set is not in the history.
    view.dispatch({ selection: { anchor: 0 } });
    view.dispatch({ changes: { from: 0, insert: 'Z' }, selection: { anchor: 1 } });
    undo(view);
    expect(view.state.selection.main.head).toBe(0);
    expect(shown(view)).toEqual([]);
    view.destroy();
  });

  it('the caret is never hidden inside a drawn card: undo back into a hero shows it, and Backspace deletes one character', () => {
    const view = new EditorView({ state: EditorState.create({ doc: DOC, extensions: [history(), richExtensions(host)] }), parent: document.body });
    // Edit as text, type in the body, click elsewhere: the range leaves and the card is drawn again.
    view.dispatch({ selection: { anchor: HERO.from }, effects: showAsText.of(HERO) });
    view.dispatch({ selection: { anchor: HERO.from + 10 } });
    view.dispatch({ changes: { from: HERO.from + 10, insert: 'X' }, selection: { anchor: HERO.from + 11 }, userEvent: 'input.type' });
    view.dispatch({ selection: { anchor: 1 }, userEvent: 'select' });
    expect(heroCard(view)).not.toBeNull();
    undo(view);
    expect(view.state.doc.toString()).toBe(DOC);
    const head = view.state.selection.main.head;
    expect(head).toBeGreaterThan(HERO.from);
    expect(head).toBeLessThan(HERO.to);
    expect(heroCard(view)).toBeNull();
    expect(shown(view)).toEqual([HERO]);
    deleteCharBackward(view);
    expect(view.state.doc.toString()).toBe(DOC.slice(0, head - 1) + DOC.slice(head));
    view.destroy();
  });

  it('a card made longer than its shown range by an edit stays text while the caret is inside it', () => {
    const doc = '[hero]\nOne\n[/hero]\n\nTwo\n[/hero]\n\nEnd\n';
    const view = mount(doc);
    const first = { from: 0, to: doc.indexOf('[/hero]') + 7 };
    expect(heroCard(view)).not.toBeNull();
    view.dispatch({ selection: { anchor: 8 }, effects: showAsText.of(first) });
    // Delete the first closer: the hero now closes at the second one, past the shown range.
    const closer = doc.indexOf('[/hero]');
    view.dispatch({ changes: { from: closer, to: closer + 7 }, selection: { anchor: closer } });
    const text = view.state.doc.toString();
    const two = text.indexOf('Two') + 1;
    view.dispatch({ selection: { anchor: two }, userEvent: 'select' });
    expect(heroCard(view)).toBeNull();
    expect(shown(view)).toEqual([{ from: 0, to: text.indexOf('[/hero]') + 7 }]);
    view.dispatch({ selection: { anchor: text.indexOf('End') }, userEvent: 'select' });
    expect(heroCard(view)).not.toBeNull();
  });

  it('an emptied shown range does not hide the card that now starts at its offset', () => {
    const doc = 'A\n\n[cta label="a"]\n[cta label="b"]\n';
    const view = mount(doc);
    const first = { from: doc.indexOf('[cta'), to: doc.indexOf('[cta') + 15 };
    view.dispatch({ selection: { anchor: first.from }, effects: showAsText.of(first) });
    view.dispatch({ changes: { from: first.from, to: first.to + 1 }, selection: { anchor: first.from } });
    expect(view.state.doc.toString()).toBe('A\n\n[cta label="b"]\n');
    expect(shown(view)).toEqual([]);
    expect(view.dom.querySelectorAll('.rich-card[data-block=cta]')).toHaveLength(1);
  });

  it('replace moves on to a match inside a card and shows that card as text', () => {
    const view = mount();
    openSearchPanel(view);
    view.dispatch({ effects: setSearchQuery.of(new SearchQuery({ search: 'line|dawn', regexp: true, replace: 'x' })) });
    findNext(view);
    expect(view.state.selection.main.from).toBe(DOC.indexOf('line'));
    expect(heroCard(view)).not.toBeNull();
    replaceNext(view);
    const text = view.state.doc.toString();
    expect(text.startsWith('Intro x\n')).toBe(true);
    expect(view.state.selection.main.from).toBe(text.indexOf('dawn'));
    expect(heroCard(view)).toBeNull();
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

  it('a find match that is exactly a whole card shows the card as text while it holds the match (review minor 12)', () => {
    const doc = 'Intro\n\n[contact]\n\nEnd\n';
    const view = mount(doc);
    const contact = () => view.dom.querySelector('.rich-card[data-block=contact]');
    expect(contact()).not.toBeNull();
    openSearchPanel(view);
    view.dispatch({ effects: setSearchQuery.of(new SearchQuery({ search: '[contact]' })) });
    findNext(view);
    expect(view.state.selection.main.from).toBe(doc.indexOf('[contact]'));
    expect(view.state.selection.main.to).toBe(doc.indexOf('[contact]') + 9);
    expect(contact()).toBeNull();
    // A selection over the whole card made any other way (a drag, Shift+arrows) leaves it drawn, selected.
    view.dispatch({ selection: { anchor: 0 } });
    expect(contact()).not.toBeNull();
    view.dispatch({ selection: { anchor: doc.indexOf('[contact]'), head: doc.indexOf('[contact]') + 9 }, userEvent: 'select' });
    expect(contact()).not.toBeNull();
    expect(view.state.doc.toString()).toBe(doc);
  });
});
