import { EditorState, Transaction } from '@codemirror/state';
import { EditorView } from '@codemirror/view';
import { history, undo } from '@codemirror/commands';
import { applyChanges } from '../../../../src/admin/editor/rich/applyChanges';

let views: EditorView[] = [];
afterEach(() => { views.forEach((v) => { v.destroy(); }); views = []; });

function mount(doc: string, readOnly = false, onUpdate?: (docChanged: boolean) => void): EditorView {
  const view = new EditorView({
    parent: document.body,
    state: EditorState.create({
      doc,
      extensions: [history(), EditorState.readOnly.of(readOnly),
        EditorView.updateListener.of((u) => { onUpdate?.(u.docChanged); })]
    })
  });
  views.push(view);
  return view;
}
const text = (v: EditorView) => v.state.doc.toString();
const type = (v: EditorView, at: number, s: string) => { v.dispatch({ changes: { from: at, insert: s }, userEvent: 'input.type' }); };

describe('applyChanges', () => {
  it('applies sorted changes in one transaction', () => {
    const calls: boolean[] = [];
    const a = mount('0123456789');
    const inOrder = applyChanges(a, [{ from: 1, to: 2, insert: 'A' }, { from: 5, to: 7, insert: 'B' }]);
    const b = mount('0123456789', false, (d) => calls.push(d));
    calls.length = 0;
    const shuffled = applyChanges(b, [{ from: 5, to: 7, insert: 'B' }, { from: 1, to: 2, insert: 'A' }]);
    expect(inOrder && shuffled).toBe(true);
    expect(text(b)).toBe(text(a));
    expect(text(b)).toBe('0A234B789');
    expect(calls).toEqual([true]);
  });

  it('clamps to the document', () => {
    const v = mount('abc');
    expect(applyChanges(v, [{ from: -5, to: 999, insert: 'x' }])).toBe(true);
    expect(text(v)).toBe('x');
  });

  it('is one undo step, never merged with typing before or after', () => {
    const v = mount('');
    type(v, 0, 'a');
    expect(applyChanges(v, [{ from: 1, to: 1, insert: 'XY' }])).toBe(true);
    type(v, 3, 'b');
    expect(text(v)).toBe('aXYb');
    undo(v);
    expect(text(v)).toBe('aXY');
    undo(v);
    expect(text(v)).toBe('a');
  });

  it('allows touching changes', () => {
    const v = mount('abcd');
    expect(applyChanges(v, [{ from: 2, to: 4, insert: 'Z' }, { from: 0, to: 2, insert: 'Y' }])).toBe(true);
    expect(text(v)).toBe('YZ');
  });

  it('refuses read-only', () => {
    const v = mount('abc', true);
    expect(applyChanges(v, [{ from: 0, to: 1, insert: 'x' }])).toBe(false);
    expect(text(v)).toBe('abc');
  });

  it('refuses while composing', () => {
    const v = mount('abc');
    Object.defineProperty(v, 'composing', { value: true });
    expect(applyChanges(v, [{ from: 0, to: 1, insert: 'x' }])).toBe(false);
    expect(text(v)).toBe('abc');
  });

  it('refuses overlapping changes, after clamping', () => {
    const v = mount('abcdef');
    expect(applyChanges(v, [{ from: 0, to: 3, insert: 'x' }, { from: 2, to: 4, insert: 'y' }])).toBe(false);
    expect(applyChanges(v, [{ from: 4, to: 99, insert: 'x' }, { from: 5, to: 200, insert: 'y' }])).toBe(false);
    expect(text(v)).toBe('abcdef');
  });

  it('refuses an empty list', () => {
    const v = mount('abc');
    expect(applyChanges(v, [])).toBe(false);
  });

  it('sets the selection it is given, in the new document', () => {
    const v = mount('abc');
    expect(applyChanges(v, [{ from: 0, to: 0, insert: 'XX' }], { selection: { anchor: 1, head: 4 } })).toBe(true);
    expect(v.state.selection.main.anchor).toBe(1);
    expect(v.state.selection.main.head).toBe(4);
    expect(applyChanges(v, [{ from: 0, to: 0, insert: 'Q' }], { selection: { anchor: 2 } })).toBe(true);
    expect(v.state.selection.main.head).toBe(2);
  });

  it('tags the transaction input.rich by default, or the given userEvent, and scrolls only when asked', () => {
    const seen: { event: string | undefined; scroll: boolean }[] = [];
    const v = new EditorView({
      parent: document.body,
      state: EditorState.create({
        doc: 'abc',
        extensions: [history(), EditorView.updateListener.of((u) => {
          const tr = u.transactions[0];
          if (tr !== undefined) seen.push({ event: tr.annotation(Transaction.userEvent), scroll: tr.scrollIntoView });
        })]
      })
    });
    views.push(v);
    applyChanges(v, [{ from: 0, to: 0, insert: 'x' }]);
    applyChanges(v, [{ from: 0, to: 0, insert: 'y' }], { userEvent: 'input.custom', scrollIntoView: true });
    expect(seen).toEqual([{ event: 'input.rich', scroll: false }, { event: 'input.custom', scroll: true }]);
  });
});
