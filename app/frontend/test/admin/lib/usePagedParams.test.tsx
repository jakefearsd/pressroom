import { renderHook } from '@testing-library/react';
import { MemoryRouter } from 'react-router';
import type { ReactNode } from 'react';
import { usePagedParams } from '../../../src/admin/lib/usePagedParams';

const at = (url: string) => ({ children }: { children: ReactNode }) => <MemoryRouter initialEntries={[url]}>{children}</MemoryRouter>;

describe('usePagedParams', () => {
  it('reads the offset, 0 when missing, negative or not a number', () => {
    expect(renderHook(() => usePagedParams('/x'), { wrapper: at('/x?offset=60') }).result.current.offset).toBe(60);
    expect(renderHook(() => usePagedParams('/x'), { wrapper: at('/x') }).result.current.offset).toBe(0);
    expect(renderHook(() => usePagedParams('/x'), { wrapper: at('/x?offset=-3') }).result.current.offset).toBe(0);
    expect(renderHook(() => usePagedParams('/x'), { wrapper: at('/x?offset=abc') }).result.current.offset).toBe(0);
  });

  it('builds links that keep the other parameters and drop the offset at 0', () => {
    const { result } = renderHook(() => usePagedParams('/x'), { wrapper: at('/x?status=DRAFT&offset=30') });
    expect(result.current.hrefFor(60)).toBe('/x?status=DRAFT&offset=60');
    expect(result.current.hrefFor(0)).toBe('/x?status=DRAFT');
    const bare = renderHook(() => usePagedParams('/x'), { wrapper: at('/x?offset=30') });
    expect(bare.result.current.hrefFor(0)).toBe('/x');
  });

  it('a page-numbered list keeps its page parameter: offset is page times size', () => {
    const { result } = renderHook(() => usePagedParams('/inbox', { param: 'page', size: 25 }), { wrapper: at('/inbox?page=2') });
    expect(result.current.offset).toBe(50);
    expect(result.current.hrefFor(75)).toBe('/inbox?page=3');
    expect(result.current.hrefFor(0)).toBe('/inbox');
  });
});
