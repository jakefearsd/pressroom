import { act, renderHook } from '@testing-library/react';
import { useFeedback } from '../../../src/admin/lib/useFeedback';

describe('useFeedback', () => {
  it('starts empty and reset clears all three', () => {
    const { result } = renderHook(() => useFeedback());
    expect(result.current.messages).toEqual([]);
    expect(result.current.errors).toEqual([]);
    expect(result.current.problem).toBeNull();
    act(() => { result.current.setMessages(['a']); result.current.setErrors(['b']); result.current.setProblem(new Error('c')); });
    expect(result.current.banner).toEqual({ messages: ['a'], errors: ['b'], error: expect.any(Error) });
    act(() => { result.current.reset(); });
    expect(result.current.messages).toEqual([]);
    expect(result.current.errors).toEqual([]);
    expect(result.current.problem).toBeNull();
  });

  it('run clears the old feedback first and resolves to the call\'s value', async () => {
    const { result } = renderHook(() => useFeedback());
    act(() => { result.current.setMessages(['old']); result.current.setProblem(new Error('old')); });
    let value: string | undefined;
    await act(async () => { value = await result.current.run(() => Promise.resolve('done')); });
    expect(value).toBe('done');
    expect(result.current.messages).toEqual([]);
    expect(result.current.problem).toBeNull();
  });

  it('run keeps a failure as the problem and resolves undefined', async () => {
    const { result } = renderHook(() => useFeedback());
    const failure = new Error('refused');
    let value: string | undefined = 'unset';
    await act(async () => { value = await result.current.run(() => Promise.reject(failure)); });
    expect(value).toBeUndefined();
    expect(result.current.problem).toBe(failure);
  });
});
