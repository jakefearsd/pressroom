import { act, render } from '@testing-library/react';
import { useRef } from 'react';
import { useSurfaceTop } from '../../../src/admin/editor/useSurfaceTop';

let observers: Array<{ cb: () => void; observe: ReturnType<typeof vi.fn>; disconnect: ReturnType<typeof vi.fn> }> = [];

function Probe({ margin }: { margin?: number }) {
  const ref = useRef<HTMLDivElement>(null);
  useSurfaceTop(ref, margin);
  return <div ref={ref} data-testid="surface" />;
}

const above = (el: HTMLElement) => el.style.getPropertyValue('--editor-above-surface');

describe('useSurfaceTop', () => {
  let top = 200;
  beforeEach(() => {
    top = 200;
    observers = [];
    vi.stubGlobal('ResizeObserver', class {
      observe = vi.fn();
      disconnect = vi.fn();
      constructor(cb: () => void) { observers.push({ cb, observe: this.observe, disconnect: this.disconnect }); }
    });
    vi.spyOn(HTMLElement.prototype, 'getBoundingClientRect').mockImplementation(() => ({ top } as DOMRect));
    Object.defineProperty(window, 'scrollY', { value: 50, configurable: true });
  });
  afterEach(() => { vi.restoreAllMocks(); vi.unstubAllGlobals(); });

  it('sets the variable from the document top plus the bottom margin, and follows a resize', () => {
    const { getByTestId } = render(<Probe />);
    const el = getByTestId('surface');
    expect(above(el)).toBe('274px');
    top = 120;
    act(() => { window.dispatchEvent(new Event('resize')); });
    expect(above(el)).toBe('194px');
  });

  it('follows a change of the layout above it, observed on the body', () => {
    const { getByTestId } = render(<Probe margin={10} />);
    const el = getByTestId('surface');
    expect(above(el)).toBe('260px');
    expect(observers[0]?.observe).toHaveBeenCalledWith(document.body);
    top = 300;
    act(() => { observers[0]?.cb(); });
    expect(above(el)).toBe('360px');
  });

  it('releases the listener and the observer on unmount', () => {
    const remove = vi.spyOn(window, 'removeEventListener');
    const { unmount } = render(<Probe />);
    unmount();
    expect(observers[0]?.disconnect).toHaveBeenCalled();
    expect(remove.mock.calls.some(([type]) => type === 'resize')).toBe(true);
  });
});
