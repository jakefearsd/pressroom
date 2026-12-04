import { markdown } from '@codemirror/lang-markdown';
import { EditorState } from '@codemirror/state';
import { EditorView } from '@codemirror/view';
import { richExtensions } from '../../../../src/admin/editor/rich/richExtensions';
import { writeModeSetup } from '../../../../src/admin/editor/rich/writeModeField';

const requests = vi.hoisted(() => ({ n: 0 }));
vi.mock('@codemirror/language', async (original) => {
  const actual = await original<typeof import('@codemirror/language')>();
  return { ...actual, ensureSyntaxTree: (...args: Parameters<typeof actual.ensureSyntaxTree>) => { requests.n += 1; return actual.ensureSyntaxTree(...args); } };
});

const host = { t: (key: string) => key, media: { peek: () => undefined, load: () => Promise.resolve(null) }, editCard: () => undefined, deleted: () => undefined, upload: () => undefined };
const doc = (cards: number) => Array.from({ length: cards }, (_, i) => `Paragraph ${String(i)}.\n\n[contact]`).join('\n\n');

let view: EditorView | null = null;
afterEach(() => { view?.destroy(); view = null; });
const mount = (cards: number) => {
  view = new EditorView({
    parent: document.body,
    state: EditorState.create({ doc: doc(cards), extensions: [markdown(), writeModeSetup('rich', () => richExtensions(host))] })
  });
  return view;
};
/** Until the editor's own measure pass (a frame) and the widgets' after-draw microtasks have run. */
const settle = async () => {
  await new Promise<void>((resolve) => { requestAnimationFrame(() => { resolve(); }); });
  await new Promise<void>((resolve) => { queueMicrotask(resolve); });
};

describe('the card buttons\' enabled state reads the syntax tree once per update', () => {
  it.each([3, 40])('with %i cards drawn: at most one tree request when they are drawn and one per structural edit', async (cards) => {
    requests.n = 0;
    const v = mount(cards);
    await settle();
    // CodeMirror draws the viewport's cards only (jsdom has no layout: a handful).
    expect(v.dom.querySelectorAll('.rich-card').length).toBeGreaterThan(2);
    expect(requests.n).toBeLessThanOrEqual(1);

    requests.n = 0;
    v.dispatch({ changes: { from: v.state.doc.length, insert: '\n\nAn added paragraph.' } });
    await settle();
    expect(requests.n).toBeLessThanOrEqual(1);
    // Every card's state is still right.
    const first = v.dom.querySelector<HTMLButtonElement>('.rich-card [data-action="up"]');
    expect(first?.disabled).toBe(false);
  });

  it('typing inside a paragraph asks for no tree at all', async () => {
    const v = mount(10);
    await settle();
    requests.n = 0;
    v.dispatch({ changes: { from: 3, insert: 'x' } });
    await settle();
    expect(requests.n).toBe(0);
  });
});
