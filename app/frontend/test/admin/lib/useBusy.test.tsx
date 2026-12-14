import { act, renderHook } from '@testing-library/react';
import { useBusy } from '../../../src/admin/lib/useBusy';

describe('useBusy', () => {
  it('runs one call at a time: a second start while one runs does nothing', async () => {
    const { result } = renderHook(() => useBusy());
    let release: () => void = () => undefined;
    const calls = vi.fn(() => new Promise<string>((done) => { release = () => { done('ok'); }; }));
    let first: Promise<string | undefined> = Promise.resolve(undefined);
    let second: Promise<string | undefined> = Promise.resolve('unset');
    act(() => { first = result.current.once(calls); second = result.current.once(calls); });
    expect(result.current.busy).toBe(true);
    expect(await second).toBeUndefined();
    await act(async () => { release(); await first; });
    expect(await first).toBe('ok');
    expect(calls).toHaveBeenCalledTimes(1);
    expect(result.current.busy).toBe(false);
  });

  it('is free again after a failure', async () => {
    const { result } = renderHook(() => useBusy());
    await act(async () => { await result.current.once(() => Promise.reject(new Error('no'))).catch(() => undefined); });
    expect(result.current.busy).toBe(false);
    expect(await result.current.once(() => Promise.resolve(1))).toBe(1);
  });
});
