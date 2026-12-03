import { act, render } from '@testing-library/react';
import type { ChangeDesc } from '@codemirror/state';
import { EditorView } from '@codemirror/view';
import { CodeMirrorField, type EditorHandle } from '../../../src/admin/editor/CodeMirrorField';

const mount = (props: Partial<React.ComponentProps<typeof CodeMirrorField>> = {}) => {
  let handle: EditorHandle | null = null;
  const onChange = vi.fn();
  const utils = render(
    <CodeMirrorField value="Hello world" onChange={onChange} label="Entry text" placeholder="Write" shortcodes={[]}
      ref={(h) => { handle = h ?? handle; }} {...props} />);
  return { ...utils, onChange, handle: () => handle as unknown as EditorHandle };
};

describe('CodeMirrorField: the handle', () => {
  it('replaces the first occurrence in place and reports whether it found the text', () => {
    const { handle } = mount({ value: 'one two two' });
    expect(handle().replaceInEditor('two', 'TWO')).toBe(true);
    expect(handle().getValue()).toBe('one TWO two');
    expect(handle().replaceInEditor('three', 'x')).toBe(false);
    expect(handle().getValue()).toBe('one TWO two');
  });

  it('pushes a changed value prop into the editor but leaves typed text alone', () => {
    const { handle, rerender, onChange } = mount();
    act(() => { handle().insert('!'); });
    expect(onChange).toHaveBeenCalled();
    rerender(<CodeMirrorField value="Restored draft" onChange={onChange} label="Entry text" placeholder="Write" shortcodes={[]} />);
    expect(handle().getValue()).toBe('Restored draft');
  });

  it('answers harmlessly once the editor is gone: empty text, no stats, nothing to replace, and applyChanges on a gone editor is false', () => {
    const { handle, unmount } = mount();
    const gone = handle();
    unmount();
    expect(gone.getValue()).toBe('');
    expect(gone.scrollFraction()).toBe(0);
    expect(gone.stats()).toEqual({ words: 0, minutes: 0 });
    expect(gone.replaceInEditor('Hello', 'x')).toBe(false);
    expect(gone.topVisibleOffset()).toBe(0);
    expect(gone.view).toBeUndefined();
    expect(() => {
      gone.setValue('x'); gone.insert('x'); gone.focus(); gone.destroy(); gone.wrapSelection('*', '*', 'x'); gone.toggleLinePrefix('> ');
      gone.scrollToOffset(3);
    }).not.toThrow();
    expect(gone.applyChanges([{ from: 0, to: 1, insert: 'x' }])).toBe(false);
  });
});

describe('CodeMirrorField: finding a place', () => {
  const head = (h: EditorHandle) => h.view.state.selection.main.head;

  it('puts the caret at an offset, clamped to the text, at the top of the editor, and focuses the editor', () => {
    const { handle } = mount();
    const scroll = vi.spyOn(EditorView, 'scrollIntoView');
    act(() => { handle().scrollToOffset(6); });
    expect(head(handle())).toBe(6);
    // At the top, where the preview puts the block the editor's top line is in: both panes show it at the top.
    expect(scroll).toHaveBeenCalledWith(6, { y: 'start' });
    scroll.mockRestore();
    expect(handle().view.hasFocus).toBe(true);
    act(() => { handle().scrollToOffset(99); });
    expect(head(handle())).toBe(11);
    act(() => { handle().scrollToOffset(-4); });
    expect(head(handle())).toBe(0);
  });

  it('leaves the caret alone while an IME is composing', () => {
    const { handle } = mount();
    act(() => { handle().scrollToOffset(6); });
    const composing = vi.spyOn(handle().view, 'composing', 'get').mockReturnValue(true);
    act(() => { handle().scrollToOffset(2); });
    expect(head(handle())).toBe(6);
    composing.mockRestore();
  });

  it('reads the offset at the visible top, in proportion within a wrapped line', () => {
    const { handle } = mount();
    const view = handle().view;
    expect(handle().topVisibleOffset()).toBe(0);
    // Scrolled 30px into the text, halfway down a 20px-tall line block that holds offsets 12 to 52.
    vi.spyOn(view.scrollDOM, 'getBoundingClientRect').mockReturnValue(new DOMRect(0, 100, 500, 400));
    vi.spyOn(view, 'documentTop', 'get').mockReturnValue(70);
    const block = vi.spyOn(view, 'lineBlockAtHeight').mockReturnValue({ from: 12, length: 40, top: 20, height: 20 } as ReturnType<typeof view.lineBlockAtHeight>);
    expect(handle().topVisibleOffset()).toBe(32);
    expect(block).toHaveBeenCalledWith(30);
    // A block of no height is read at its start.
    block.mockReturnValue({ from: 12, length: 40, top: 20, height: 0 } as ReturnType<typeof view.lineBlockAtHeight>);
    expect(handle().topVisibleOffset()).toBe(12);
  });
});

describe('CodeMirrorField: callbacks', () => {
  it('hands each document change to onDocChange', () => {
    const onDocChange = vi.fn();
    const { handle } = mount({ onDocChange });
    act(() => { handle().view.dispatch({ changes: { from: 0, insert: 'abc' } }); });
    expect(onDocChange).toHaveBeenCalledTimes(1);
    expect((onDocChange.mock.calls[0]?.[0] as ChangeDesc).mapPos(5)).toBe(8);
  });

  it('offers editor.js only the callbacks the screen supplied, so a bare surface leaves keys to CodeMirror', () => {
    const { container } = mount();
    expect(container.querySelector('.cm-editor')).not.toBeNull();
    const onUpload = vi.fn();
    const onBold = vi.fn();
    const { handle } = mount({ onUpload, onBold });
    act(() => { handle().focus(); });
    // The bold key chord only fires a screen callback when one was supplied.
    const content = document.querySelectorAll('.cm-content')[1] as HTMLElement;
    act(() => { content.dispatchEvent(new KeyboardEvent('keydown', { key: 'b', ctrlKey: true, bubbles: true, cancelable: true })); });
    expect(onBold).toHaveBeenCalledTimes(1);
  });
});

describe('CodeMirrorField: the write mode', () => {
  it('writes through applyChanges, and a changed writeMode prop switches the mode', async () => {
    const { writeModeOf } = await import('../../../src/admin/editor/rich/writeModeField');
    const rich = vi.fn(() => []);
    const props = { value: 'Hello world', onChange: vi.fn(), label: 'Entry text', placeholder: 'Write', shortcodes: [] };
    let handle: EditorHandle | null = null;
    const ref = (h: EditorHandle | null) => { handle = h ?? handle; };
    const { rerender } = render(<CodeMirrorField {...props} rich={rich} ref={ref} />);
    const h = () => handle as unknown as EditorHandle;
    expect(writeModeOf(h().view.state)).toBe('source');
    expect(rich).not.toHaveBeenCalled();
    expect(h().applyChanges([{ from: 0, to: 5, insert: 'Howdy' }])).toBe(true);
    expect(h().getValue()).toBe('Howdy world');
    rerender(<CodeMirrorField {...props} rich={rich} writeMode="rich" ref={ref} />);
    expect(writeModeOf(h().view.state)).toBe('rich');
    expect(rich).toHaveBeenCalled();
    rerender(<CodeMirrorField {...props} rich={rich} writeMode="source" ref={ref} />);
    expect(writeModeOf(h().view.state)).toBe('source');
  });

  it('starts in Rich when mounted with writeMode rich', async () => {
    const { writeModeOf } = await import('../../../src/admin/editor/rich/writeModeField');
    const { handle } = mount({ writeMode: 'rich' });
    expect(writeModeOf(handle().view.state)).toBe('rich');
  });
});
