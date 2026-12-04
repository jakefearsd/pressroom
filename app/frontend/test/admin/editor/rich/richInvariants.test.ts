import { createElement } from 'react';
import { render } from '@testing-library/react';
import { EditorView } from '@codemirror/view';
import { findNext, SearchQuery, setSearchQuery } from '@codemirror/search';
import { CodeMirrorField } from '../../../../src/admin/editor/CodeMirrorField';
import { create } from '../../../../src/editor.js';
import { richExtensions } from '../../../../src/admin/editor/rich/richExtensions';
import { switchWriteMode, writeModeSetup } from '../../../../src/admin/editor/rich/writeModeField';
import { createTranslate } from '../../../../src/admin/i18n/messages';
import { realMessages } from '../../support';
import { loadCorpus } from './corpusLoader';

const host = {
  t: createTranslate(realMessages),
  media: { peek: (id: string) => ({ name: `${id}.jpg`, thumbnailUrl: `/${id}.jpg?t=true` }), load: () => Promise.resolve(null) },
  editCard: () => undefined,
  deleted: () => undefined, upload: () => undefined
};

/** A drawn card or section bar: each is one position the keys step onto and past. */
const STOPS = '.rich-card, .rich-band, .rich-band-end';
const isStop = (el: Element | null) => el !== null && el.matches(STOPS);

describe('the Rich no-op invariant', () => {
  it('no corpus document changes when Rich is toggled, the caret visits every line start and end, and every card body and bar is clicked', () => {
    let clicked = 0;
    let bars = 0;
    for (const doc of loadCorpus()) {
      let changes = 0;
      const textarea = document.createElement('textarea');
      textarea.value = doc.text;
      document.body.append(textarea);
      const editor = create({
        textarea,
        extensions: [
          writeModeSetup('rich', () => richExtensions(host)),
          EditorView.updateListener.of((u) => { if (u.docChanged) changes += 1; })
        ]
      });
      const view = editor.view;
      switchWriteMode(view, 'source');
      switchWriteMode(view, 'rich');
      for (let n = 1; n <= view.state.doc.lines; n++) {
        const line = view.state.doc.line(n);
        view.dispatch({ selection: { anchor: line.from }, userEvent: 'select' });
        view.dispatch({ selection: { anchor: line.to }, userEvent: 'select' });
      }
      // Every arrow key from every line start and end, on a line and (focused) on each card and bar; none writes.
      const press = (target: HTMLElement, key: string) => {
        target.dispatchEvent(new KeyboardEvent('keydown', { key, bubbles: true, cancelable: true }));
      };
      for (let n = 1; n <= view.state.doc.lines; n++) {
        const line = view.state.doc.line(n);
        for (const at of [line.from, line.to]) {
          for (const key of ['ArrowDown', 'ArrowUp', 'ArrowLeft', 'ArrowRight']) {
            view.dispatch({ selection: { anchor: at } });
            press(view.contentDOM, key);
            // A card or bar focused by the key is stepped past again before the next one starts.
            if (isStop(document.activeElement)) press(document.activeElement as HTMLElement, 'ArrowDown');
          }
        }
      }
      for (const root of view.dom.querySelectorAll<HTMLElement>(STOPS)) {
        for (const key of ['ArrowDown', 'ArrowUp', 'ArrowLeft', 'ArrowRight']) {
          root.focus();
          press(root, key);
        }
      }
      view.dispatch({ selection: { anchor: 0, head: view.state.doc.length }, userEvent: 'select' });
      view.dispatch({ effects: setSearchQuery.of(new SearchQuery({ search: 'the', caseSensitive: false })) });
      findNext(view);
      view.dispatch({ selection: { anchor: 0 }, userEvent: 'select' });
      bars += view.dom.querySelectorAll('.rich-band, .rich-band-end').length;
      for (const summary of view.dom.querySelectorAll('.rich-card-summary, .rich-band > .rich-card-label, .rich-band-end > .rich-card-label')) {
        summary.dispatchEvent(new MouseEvent('mousedown', { bubbles: true, cancelable: true, button: 0 }));
        summary.dispatchEvent(new MouseEvent('mouseup', { bubbles: true, cancelable: true, button: 0 }));
        summary.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true, button: 0 }));
        clicked += 1;
      }
      expect({ doc: doc.name, changes }).toEqual({ doc: doc.name, changes: 0 });
      expect({ doc: doc.name, text: editor.getValue() }).toEqual({ doc: doc.name, text: doc.text });
      expect(textarea.value).toBe(doc.text);
      editor.destroy();
      textarea.remove();
    }
    // Not vacuous: the corpus draws cards and bands, and each one was clicked.
    expect(clicked).toBeGreaterThan(15);
    expect(bars).toBeGreaterThan(8);
  }, 60_000);
});

describe('Rich through the editor field', () => {
  it('draws cards while the page seams read and write the whole text', () => {
    const text = 'Intro\n\n[cta label="Go" href="/go"]\n\nAfter\n';
    const onChange = vi.fn();
    const { container, unmount } = render(createElement(CodeMirrorField, {
      value: text, onChange, label: 'Entry text', placeholder: 'Write', shortcodes: [], writeMode: 'rich', rich: () => richExtensions(host)
    }));
    const seam = window as unknown as { pressroomGetEntryText: () => string; pressroomSetEntryText: (t: string) => void };
    expect(container.querySelector('.rich-card[data-block="cta"]')).not.toBeNull();
    expect(seam.pressroomGetEntryText()).toBe(text);
    seam.pressroomSetEntryText('[hero]\nHi\n[/hero]\n');
    expect(seam.pressroomGetEntryText()).toBe('[hero]\nHi\n[/hero]\n');
    expect(container.querySelector('.rich-card[data-block="hero"]')).not.toBeNull();
    expect(onChange).toHaveBeenLastCalledWith('[hero]\nHi\n[/hero]\n');
    unmount();
  });
});
