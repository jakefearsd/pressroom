import { EditorSelection, EditorState, type Extension } from '@codemirror/state';
import { EditorView } from '@codemirror/view';
import {
  deleteCharBackward, deleteCharForward, deleteGroupBackward, deleteGroupForward, deleteLineBoundaryBackward,
  deleteLineBoundaryForward, history, redo, undo
} from '@codemirror/commands';
import { markdown, markdownLanguage } from '@codemirror/lang-markdown';
import { openSearchPanel, replaceAll, SearchQuery, setSearchQuery } from '@codemirror/search';
import { applyChanges } from '../../../../src/admin/editor/rich/applyChanges';
import { scanCards, sectionBars, type CardSpec } from '../../../../src/admin/editor/rich/cardScan';
import { richExtensions } from '../../../../src/admin/editor/rich/richExtensions';
import { showAsText } from '../../../../src/admin/editor/rich/shownAsText';
import { createTranslate } from '../../../../src/admin/i18n/messages';
import { realMessages } from '../../support';

const host = {
  t: createTranslate(realMessages), media: { peek: () => undefined, load: () => Promise.resolve(null) },
  editCard: () => undefined, deleted: () => undefined, upload: () => undefined
};
const extensions: Extension = [history(), markdown({ base: markdownLanguage }), richExtensions(host)];

let views: EditorView[] = [];
afterEach(() => { views.forEach((v) => { v.destroy(); }); views = []; });

function mount(doc: string, anchor = 0, head = anchor): EditorView {
  const view = new EditorView({ parent: document.body, state: EditorState.create({ doc, selection: { anchor, head }, extensions }) });
  views.push(view);
  return view;
}
const text = (view: EditorView) => view.state.doc.toString();
const caret = (view: EditorView) => view.state.selection.main.head;
/** What CodeMirror dispatches for typed (or pasted, dropped, composed) text at the caret. */
function input(view: EditorView, insert: string, userEvent = 'input.type') {
  const { from, to } = view.state.selection.main;
  view.dispatch({ changes: { from, to, insert }, selection: { anchor: from + insert.length }, userEvent });
}
const spec = (doc: string, name: string): CardSpec => {
  const found = scanCards(doc).cards.find((c) => c.name === name);
  if (found === undefined) throw new Error(`no ${name}`);
  return found;
};

const CONTACT = '[contact]';
const AROUND = `Intro.\n\n${CONTACT}\n\nEnd`;
const SECTION = 'Intro.\n\n[section tone="soft"]\nBody\n[/section]\n\nEnd';

describe('the edge guard: an edit at a drawn block\'s edge never changes its hidden text (review I-1)', () => {
  it('a character typed at a card\'s first or last position starts a paragraph after it, the caret in it', () => {
    const c = spec(AROUND, 'contact');
    for (const at of [c.from, c.to]) {
      const view = mount(AROUND, at);
      input(view, 'x');
      expect(text(view)).toBe(`Intro.\n\n${CONTACT}\n\nx\n\nEnd`);
      expect(caret(view)).toBe(`Intro.\n\n${CONTACT}\n\nx`.length);
      input(view, 'y');
      expect(text(view)).toBe(`Intro.\n\n${CONTACT}\n\nxy\n\nEnd`);
    }
  });

  it('a card-first page: a letter at position 0 does not glue onto the tag', () => {
    const doc = '[hero side="right"]\nWelcome\n[/hero]\n\nPara';
    const view = mount(doc, 0);
    input(view, 'x');
    expect(text(view)).toBe('[hero side="right"]\nWelcome\n[/hero]\n\nx\n\nPara');
  });

  it('a paste or a drop at the edge goes after the card too; a composition there is dropped, never rewritten', () => {
    const c = spec(AROUND, 'contact');
    const pasted = mount(AROUND, c.from);
    input(pasted, 'Line one\r\nLine two', 'input.paste');
    expect(text(pasted)).toBe(`Intro.\n\n${CONTACT}\n\nLine one\nLine two\n\nEnd`);
    // Text that ends in a line break leaves the card whole on its own line: that is the author's paste, kept.
    const above = mount(AROUND, c.from);
    input(above, 'Line one\n', 'input.paste');
    expect(text(above)).toBe(`Intro.\n\nLine one\n${CONTACT}\n\nEnd`);
    const dropped = mount(AROUND, c.to);
    input(dropped, 'dropped', 'input.drop');
    expect(text(dropped)).toBe(`Intro.\n\n${CONTACT}\n\ndropped\n\nEnd`);
    const composed = mount(AROUND, c.to);
    input(composed, 'あ', 'input.type.compose');
    expect(text(composed)).toBe(AROUND);
  });

  it('a blank typed at the edge writes nothing; a line break there only moves the block, its text whole', () => {
    const c = spec(AROUND, 'contact');
    const blank = mount(AROUND, c.from);
    input(blank, ' ');
    expect(text(blank)).toBe(AROUND);
    const above = mount(AROUND, c.from);
    input(above, '\n');
    expect(text(above)).toBe(`Intro.\n\n\n${CONTACT}\n\nEnd`);
    const below = mount(AROUND, c.to);
    input(below, '\n');
    expect(text(below)).toBe(`Intro.\n\n${CONTACT}\n\n\nEnd`);
  });

  it('on a section\'s bars: typing on the top bar starts the body, on the closing bar a paragraph after the section', () => {
    const section = spec(SECTION, 'section');
    const bars = sectionBars(EditorState.create({ doc: SECTION }).doc, section);
    if (bars === null) throw new Error('no bars');
    const top = mount(SECTION, bars.top.to);
    input(top, 'x');
    expect(text(top)).toBe('Intro.\n\n[section tone="soft"]\n\nx\n\nBody\n[/section]\n\nEnd');
    const end = mount(SECTION, bars.end.from);
    input(end, 'x');
    expect(text(end)).toBe('Intro.\n\n[section tone="soft"]\nBody\n[/section]\n\nx\n\nEnd');
  });

  it('no delete from a caret, with any modifier, removes or joins a drawn card or bar', () => {
    const c = spec(AROUND, 'contact');
    const section = spec(SECTION, 'section');
    const bars = sectionBars(EditorState.create({ doc: SECTION }).doc, section);
    if (bars === null) throw new Error('no bars');
    const commands = [deleteCharBackward, deleteCharForward, deleteGroupBackward, deleteGroupForward, deleteLineBoundaryBackward, deleteLineBoundaryForward];
    const cases: [string, number][] = [
      [AROUND, c.to], [AROUND, c.from], [SECTION, bars.top.to], [SECTION, bars.top.from], [SECTION, bars.top.to + 1],
      [SECTION, bars.end.from], [SECTION, bars.end.to], [SECTION, bars.end.from - 1]
    ];
    for (const [doc, at] of cases) {
      for (const command of commands) {
        const view = mount(doc, at);
        command(view);
        const after = text(view);
        // Whatever the key did to the text around it, the block's own lines are still there, whole.
        if (doc === AROUND) {
          expect({ at, command: command.name, kept: after.includes(`\n${CONTACT}\n`) || after.startsWith(`${CONTACT}\n`) })
            .toEqual({ at, command: command.name, kept: true });
        } else {
          expect({ at, command: command.name, kept: after.includes('\n[section tone="soft"]\n') && after.includes('\n[/section]\n') })
            .toEqual({ at, command: command.name, kept: true });
        }
      }
    }
  });

  it('a Backspace at a card\'s start with a blank line above takes the blank line (the card stays whole); with text above it does nothing', () => {
    const c = spec(AROUND, 'contact');
    const blankAbove = mount(AROUND, c.from);
    deleteCharBackward(blankAbove);
    expect(text(blankAbove)).toBe(`Intro.\n${CONTACT}\n\nEnd`);
    const tight = `Intro.\n${CONTACT}\n\nEnd`;
    const textAbove = mount(tight, spec(tight, 'contact').from);
    deleteCharBackward(textAbove);
    expect(text(textAbove)).toBe(tight);
  });

  it('a selection over a whole card is deleted, typed over and cut as in Source (spec 2.5)', () => {
    const c = spec(AROUND, 'contact');
    const deleted = mount(AROUND, c.from - 2, c.to + 2);
    deleteCharBackward(deleted);
    expect(text(deleted)).toBe('Intro.End');
    const typed = mount(AROUND, 0, AROUND.length);
    input(typed, 'New');
    expect(text(typed)).toBe('New');
    const cut = mount(AROUND, c.from, c.to);
    cut.dispatch({ changes: { from: c.from, to: c.to }, userEvent: 'delete.cut' });
    expect(text(cut)).toBe('Intro.\n\n\n\nEnd');
  });

  it('a selection that takes a section\'s opener but not its closer is refused (the closer would be orphaned)', () => {
    const into = SECTION.indexOf('Body') + 2;
    const view = mount(SECTION, 3, into);
    deleteCharBackward(view);
    expect(text(view)).toBe(SECTION);
    // The whole section, selected, goes as in Source.
    const whole = mount(SECTION, 3, SECTION.indexOf('End'));
    deleteCharBackward(whole);
    expect(text(whole)).toBe('IntEnd');
  });

  it('a selection ending at a card\'s first position does not join the text before it onto the tag', () => {
    const c = spec(AROUND, 'contact');
    const view = mount(AROUND, 2, c.from);
    deleteCharBackward(view);
    expect(text(view)).toBe(AROUND);
  });

  it('leaves card actions, undo and redo, whole-text replacements and blocks shown as text alone', () => {
    const c = spec(AROUND, 'contact');
    const view = mount(AROUND, c.from);
    // A card action is a Rich write.
    expect(applyChanges(view, [{ from: c.from, to: c.to, insert: '[subpages]' }])).toBe(true);
    expect(text(view)).toBe('Intro.\n\n[subpages]\n\nEnd');
    undo(view);
    expect(text(view)).toBe(AROUND);
    redo(view);
    expect(text(view)).toBe('Intro.\n\n[subpages]\n\nEnd');
    // The seam's setValue replaces everything.
    view.dispatch({ changes: { from: 0, to: view.state.doc.length, insert: AROUND } });
    expect(text(view)).toBe(AROUND);
    // Shown as text, the tag is ordinary text: typing at its start is the author's own.
    view.dispatch({ selection: EditorSelection.cursor(c.from), effects: showAsText.of({ from: c.from, to: c.to }) });
    input(view, 'x');
    expect(text(view)).toBe(`Intro.\n\nx${CONTACT}\n\nEnd`);
  });

  it('typing elsewhere, beside a card but not on its edge, is untouched', () => {
    const c = spec(AROUND, 'contact');
    const before = mount(AROUND, c.from - 1);
    input(before, 'x');
    expect(text(before)).toBe(`Intro.\nx\n${CONTACT}\n\nEnd`);
    const after = mount(AROUND, c.to + 1);
    input(after, 'y');
    expect(text(after)).toBe(`Intro.\n\n${CONTACT}\ny\nEnd`);
  });

  it('find\'s Replace all is the author\'s instruction: a match inside a drawn card changes with the rest, in one undo step (re-review N-1)', () => {
    const doc = 'A photo here.\n\n[cta href="https://example.com" label="photo"]\n\nAnother photo.';
    const view = mount(doc, 0);
    const label = () => view.dom.querySelector('.rich-card[data-block="cta"] .rich-card-summary')?.textContent;
    expect(label()).toBe('photo');
    openSearchPanel(view);
    view.dispatch({ effects: setSearchQuery.of(new SearchQuery({ search: 'photo', replace: 'picture' })) });
    expect(replaceAll(view)).toBe(true);
    expect(text(view)).toBe('A picture here.\n\n[cta href="https://example.com" label="picture"]\n\nAnother picture.');
    expect(label()).toBe('picture');
    undo(view);
    expect(text(view)).toBe(doc);
  });
});
