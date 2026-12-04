import { EditorState } from '@codemirror/state';
import { EditorView } from '@codemirror/view';
import { focusCard } from '../../../../src/admin/editor/rich/cardFocus';
import { richExtensions } from '../../../../src/admin/editor/rich/richExtensions';

const host = {
  t: (key: string) => key, media: { peek: () => undefined, load: () => Promise.resolve(null) },
  editCard: () => undefined, deleted: () => undefined, upload: () => undefined
};
/** What requestMeasure takes (CodeMirror does not export the type). */
type Request = NonNullable<Parameters<EditorView['requestMeasure']>[0]>;

const DOC = 'Intro.\n\n[contact]\n\nEnd';
const FROM = DOC.indexOf('[contact]');

let views: EditorView[] = [];
afterEach(() => { views.forEach((v) => { v.destroy(); }); views = []; vi.restoreAllMocks(); });

/** A view whose card is not drawn yet (as one outside the rendered viewport): the root lookup finds nothing until `draw()`. */
function undrawn() {
  const view = new EditorView({ parent: document.body, state: EditorState.create({ doc: DOC, extensions: richExtensions(host) }) });
  views.push(view);
  const real = view.contentDOM.querySelectorAll.bind(view.contentDOM);
  let drawn = false;
  vi.spyOn(view.contentDOM, 'querySelectorAll').mockImplementation(((selector: string) =>
    (drawn ? real(selector) : real('.no-such-thing'))) as typeof view.contentDOM.querySelectorAll);
  const requests: Request[] = [];
  vi.spyOn(view, 'requestMeasure').mockImplementation(((request?: Request) => { if (request !== undefined) requests.push(request); }) as typeof view.requestMeasure);
  const measure = () => {
    const pending = requests.splice(0);
    for (const r of pending) r.write?.(r.read(view), view);
  };
  return { view, requests, measure, draw: () => { drawn = true; } };
}
const root = () => document.querySelector<HTMLElement>('.rich-card');

describe('focusing a card that is not drawn yet (review I-1, fix 4)', () => {
  it('moves the caret, answers false, and focuses the card once a later measure has drawn it', () => {
    const { view, measure, draw } = undrawn();
    expect(focusCard(view, FROM)).toBe(false);
    expect(view.state.selection.main.head).toBe(FROM);
    measure();
    expect(document.activeElement).not.toBe(root());
    draw();
    measure();
    expect(document.activeElement).toBe(root());
  });

  it('gives up after a few measures, and never acts once the caret has moved or focus has left the editor', () => {
    const first = undrawn();
    focusCard(first.view, FROM);
    first.measure();
    first.measure();
    first.measure();
    expect(first.requests).toHaveLength(0);

    const moved = undrawn();
    focusCard(moved.view, FROM);
    moved.view.dispatch({ selection: { anchor: 0 } });
    moved.draw();
    moved.measure();
    expect(document.activeElement).not.toBe(root());

    const away = undrawn();
    const input = document.createElement('input');
    document.body.append(input);
    focusCard(away.view, FROM);
    input.focus();
    away.draw();
    away.measure();
    expect(document.activeElement).toBe(input);
    input.remove();
  });
});

describe('the focus rule never chases its own dispatch (re-review N-2)', () => {
  it('with no root to focus, one selection change looks the root up a small, fixed number of times, and stops', async () => {
    const view = new EditorView({ parent: document.body, state: EditorState.create({ doc: DOC, extensions: richExtensions(host) }) });
    views.push(view);
    const real = view.contentDOM.querySelectorAll.bind(view.contentDOM);
    let lookups = 0;
    // Never a root (as a card not drawn): but after 200 lookups the real one, so a loop ends and the test can report it.
    vi.spyOn(view.contentDOM, 'querySelectorAll').mockImplementation(((selector: string) => {
      lookups += 1;
      return lookups > 200 ? real(selector) : real('.no-such-thing');
    }) as typeof view.contentDOM.querySelectorAll);
    vi.spyOn(view, 'requestMeasure').mockImplementation((() => undefined) as typeof view.requestMeasure);
    view.focus();
    expect(document.activeElement).toBe(view.contentDOM);
    view.dispatch({ selection: { anchor: FROM } });
    for (let i = 0; i < 50; i++) await Promise.resolve();
    await new Promise((r) => setTimeout(r, 0));
    expect(lookups).toBeGreaterThan(0);
    expect(lookups).toBeLessThanOrEqual(3);
    // A dispatch that changes nothing arms nothing.
    const before = lookups;
    view.dispatch({ selection: { anchor: FROM } });
    for (let i = 0; i < 20; i++) await Promise.resolve();
    expect(lookups).toBe(before);
  });
});
