import { act, screen } from '@testing-library/react';
import { createMemoryRouter, Link, Outlet, RouterProvider } from 'react-router';
import { ScrollMemory } from '../../../src/admin/frame/ScrollMemory';
import { renderInApp } from '../support';

/** The document's height, which jsdom does not lay out: how far down the fake window can be scrolled. */
let reach: number;
let grown: (() => void)[];

const scrollTo = (y: number) => { act(() => { window.scrollTo(0, y); window.dispatchEvent(new Event('scroll')); }); };

beforeEach(() => {
  reach = 5000;
  grown = [];
  let y = 0;
  vi.stubGlobal('scrollY', 0);
  Object.defineProperty(window, 'scrollY', { configurable: true, get: () => y });
  vi.spyOn(window, 'scrollTo').mockImplementation(((...args: unknown[]) => {
    const top = typeof args[0] === 'object' ? (args[0] as ScrollToOptions).top ?? 0 : Number(args[1]);
    y = Math.min(reach, Math.max(0, top));
  }) as typeof window.scrollTo);
  vi.stubGlobal('ResizeObserver', class {
    constructor(callback: () => void) { this.callback = callback; }
    private readonly callback: () => void;
    observe() { grown.push(this.callback); }
    disconnect() { grown = grown.filter((g) => g !== this.callback); }
  });
});
afterEach(() => { vi.restoreAllMocks(); vi.unstubAllGlobals(); delete (window as { scrollY?: number }).scrollY; });

function open(at = '/') {
  const router = createMemoryRouter([{
    element: <><ScrollMemory /><Outlet /></>,
    children: [
      { path: '/', element: <><p>home</p><Link to="/list">list</Link></> },
      { path: '/list', element: <p>list</p> },
      { path: '/entry', element: <><p>entry</p><h2 id="comments">Comments</h2></> }
    ]
  }], { initialEntries: [at] });
  renderInApp(<RouterProvider router={router} />);
  return (to: string | number) => act(async () => { await router.navigate(to as string); });
}

describe('ScrollMemory', () => {
  it('starts a new screen at its top', async () => {
    const go = open('/list');
    scrollTo(1800);
    await go('/entry');
    expect(screen.getByText('entry')).toBeInTheDocument();
    expect(window.scrollY).toBe(0);
  });

  it('puts Back where the list was left, and Forward too', async () => {
    const go = open('/list');
    scrollTo(1800);
    await go('/entry');
    scrollTo(300);
    await go(-1);
    expect(window.scrollY).toBe(1800);
    await go(1);
    expect(window.scrollY).toBe(300);
  });

  it('waits for a list that is still loading, and gives up once the person scrolls', async () => {
    const go = open('/list');
    scrollTo(1800);
    await go('/entry');
    reach = 100;
    await go(-1);
    expect(window.scrollY).toBe(100);
    reach = 5000;
    act(() => { grown.forEach((g) => { g(); }); });
    expect(window.scrollY).toBe(1800);
    expect(grown).toEqual([]);

    await go(1);
    reach = 100;
    await go(-1);
    act(() => { window.dispatchEvent(new Event('wheel')); });
    expect(grown).toEqual([]);
  });

  it('leaves the window alone when only the filter in the address changes', async () => {
    const go = open('/list');
    scrollTo(700);
    await go('/list?status=DRAFT');
    expect(window.scrollY).toBe(700);
    await go('/entry');
    await go(-1);
    expect(window.scrollY).toBe(700);
  });

  it('goes to the element a link names', async () => {
    const seen: string[] = [];
    Element.prototype.scrollIntoView = function (this: Element) { seen.push(this.id); };
    try {
      const go = open('/list');
      scrollTo(700);
      await go('/entry#comments');
      expect(seen).toEqual(['comments']);
    } finally {
      delete (Element.prototype as { scrollIntoView?: unknown }).scrollIntoView;
    }
  });

  it('takes the restoring over from the browser, and hands it back when the tab leaves the app', () => {
    open('/list');
    expect(window.history.scrollRestoration).toBe('manual');
    window.dispatchEvent(new Event('pagehide'));
    expect(window.history.scrollRestoration).toBe('auto');
    window.dispatchEvent(new Event('pageshow'));
    expect(window.history.scrollRestoration).toBe('manual');
  });
});
