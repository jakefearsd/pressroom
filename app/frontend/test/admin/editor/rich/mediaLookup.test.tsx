import { renderHook, waitFor } from '@testing-library/react';
import type { ReactNode } from 'react';
import { AppProviders } from '../../../../src/admin/context';
import { useMediaFile } from '../../../../src/admin/api/media';
import { useMediaLookup } from '../../../../src/admin/editor/rich/mediaLookup';
import { editorBoot } from '../../support';

const FILES: Record<string, unknown> = {
  '/weblogs/alpha/media/m1': { id: 'm1', name: 'harbour.jpg', url: '/alpha/mediaresource/m1', contentType: 'image/jpeg' },
  '/weblogs/alpha/media/m2': { id: 'm2', name: 'cv.pdf', url: '/alpha/mediaresource/m2', contentType: 'application/pdf' },
  '/weblogs/alpha/media/m3': { id: 'm3' }
};

/** A refusal the server answers before the file's own answer: [status, Retry-After] per path, used once each. */
type Refusals = Record<string, [number, string | null][]>;

function network(refusals: Refusals = {}) {
  const seen: string[] = [];
  const fetchImpl = ((input: Request | string) => {
    const request = typeof input === 'string' ? new Request(input) : input;
    const path = new URL(request.url).pathname.replace('/pressroom/api/v1', '');
    seen.push(path);
    const refusal = refusals[path]?.shift();
    if (refusal !== undefined) {
      const [status, retryAfter] = refusal;
      return Promise.resolve(new Response(JSON.stringify({ status, code: `http.${String(status)}`, detail: 'Refused.' }),
        { status, headers: { 'Content-Type': 'application/problem+json', ...(retryAfter === null ? {} : { 'Retry-After': retryAfter }) } }));
    }
    const body = FILES[path];
    return Promise.resolve(body === undefined
      ? new Response(JSON.stringify({ status: 404, code: 'media.notFound', detail: 'No such file.' }),
        { status: 404, headers: { 'Content-Type': 'application/problem+json' } })
      : new Response(JSON.stringify(body), { status: 200, headers: { 'Content-Type': 'application/json' } }));
  }) as typeof fetch;
  const wrapper = ({ children }: { children: ReactNode }) => <AppProviders boot={editorBoot} fetchImpl={fetchImpl}>{children}</AppProviders>;
  return { seen, wrapper };
}

describe('the media lookup', () => {
  it('peeks at nothing before a load, then answers from the cache useMediaFile shares', async () => {
    const net = network();
    const { result } = renderHook(() => ({ lookup: useMediaLookup('alpha'), file: useMediaFile('alpha', 'm2', false) }), { wrapper: net.wrapper });
    const media = result.current.lookup;
    expect(media.peek('m1')).toBeUndefined();
    expect(await media.load('m1')).toEqual({ name: 'harbour.jpg', thumbnailUrl: '/alpha/mediaresource/m1?t=true' });
    expect(media.peek('m1')).toEqual({ name: 'harbour.jpg', thumbnailUrl: '/alpha/mediaresource/m1?t=true' });
    expect(await media.load('m1')).toEqual({ name: 'harbour.jpg', thumbnailUrl: '/alpha/mediaresource/m1?t=true' });
    expect(net.seen).toEqual(['/weblogs/alpha/media/m1']);
    expect(await media.load('m2')).toEqual({ name: 'cv.pdf', thumbnailUrl: null });
    await waitFor(() => { expect(result.current.file.data?.name).toBe('cv.pdf'); });
    expect(await media.load('m3')).toEqual({ name: 'm3', thumbnailUrl: null });
    expect(await media.load('gone')).toBeNull();
    expect(media.peek('gone')).toBeNull();
    const asked = net.seen.length;
    expect(await media.load('gone')).toBeNull();
    expect(net.seen).toHaveLength(asked);
  });

  it('never asks the server for an id that is not media-id-shaped', async () => {
    const net = network();
    const { result } = renderHook(() => useMediaLookup('alpha'), { wrapper: net.wrapper });
    for (const id of ['.', '..', 'a/b', '', 'x?y', 'a'.repeat(65)]) {
      expect(result.current.peek(id)).toBeNull();
      expect(await result.current.load(id)).toBeNull();
    }
    expect(net.seen).toEqual([]);
  });

  it('only "no such file" (404, 410) is remembered as absent: a throttled, forbidden or failed read is asked again later (review I-7)', async () => {
    const net = network({
      '/weblogs/alpha/media/m1': [[429, '0']],
      '/weblogs/alpha/media/m2': [[403, null], [401, null], [503, null]],
      '/weblogs/alpha/media/old': [[410, null]]
    });
    const { result } = renderHook(() => useMediaLookup('alpha'), { wrapper: net.wrapper });
    const media = result.current;
    // A 429 is waited out and the same load ends with the name.
    expect(await media.load('m1')).toEqual({ name: 'harbour.jpg', thumbnailUrl: '/alpha/mediaresource/m1?t=true' });
    for (let i = 0; i < 3; i++) {
      expect(await media.load('m2')).toBeNull();
      expect(media.peek('m2')).toBeUndefined();
    }
    expect(await media.load('m2')).toEqual({ name: 'cv.pdf', thumbnailUrl: null });
    expect(await media.load('old')).toBeNull();
    expect(media.peek('old')).toBeNull();
  });
});

describe('the media lookup\'s budget (review I-7)', () => {
  /** A clock the test moves, and the timers the lookup set, run when the clock passes them. */
  function clock() {
    let time = 1_000_000;
    let timers: { at: number; run: () => void }[] = [];
    return {
      policy: { now: () => time, later: (run: () => void, ms: number) => { timers.push({ at: time + ms, run }); } },
      advance(ms: number) {
        time += ms;
        const due = timers.filter((t) => t.at <= time);
        timers = timers.filter((t) => t.at > time);
        due.forEach((t) => { t.run(); });
      }
    };
  }
  const flush = () => new Promise((r) => setTimeout(r, 20));

  it('fifty cards asking at once issue at most forty reads in a minute; the rest go when the minute has passed, each once', async () => {
    const net = network();
    const time = clock();
    const { result } = renderHook(() => useMediaLookup('alpha', time.policy), { wrapper: net.wrapper });
    const ids = Array.from({ length: 50 }, (_, i) => `x${String(i)}`);
    const loads = [...ids, ...ids].map((id) => result.current.load(id));
    await flush();
    expect(net.seen).toHaveLength(40);
    time.advance(59_000);
    await flush();
    expect(net.seen).toHaveLength(40);
    time.advance(1_000);
    await flush();
    expect(await Promise.all(loads)).toEqual(loads.map(() => null));
    expect(net.seen).toHaveLength(50);
    expect(new Set(net.seen).size).toBe(50);
  });

  it('after a 429 nothing is asked until its Retry-After (or a minute without one) has passed', async () => {
    const net = network({ '/weblogs/alpha/media/m1': [[429, '30']], '/weblogs/alpha/media/m2': [[429, null]] });
    const time = clock();
    const { result } = renderHook(() => useMediaLookup('alpha', time.policy), { wrapper: net.wrapper });
    const first = result.current.load('m1');
    await flush();
    const other = result.current.load('m3');
    await flush();
    expect(net.seen).toEqual(['/weblogs/alpha/media/m1']);
    expect(result.current.peek('m1')).toBeUndefined();
    time.advance(30_000);
    expect(await first).toEqual({ name: 'harbour.jpg', thumbnailUrl: '/alpha/mediaresource/m1?t=true' });
    expect(await other).toEqual({ name: 'm3', thumbnailUrl: null });
    const second = result.current.load('m2');
    await flush();
    time.advance(59_000);
    await flush();
    expect(net.seen.filter((p) => p.endsWith('/m2'))).toHaveLength(1);
    time.advance(1_000);
    expect(await second).toEqual({ name: 'cv.pdf', thumbnailUrl: null });
  });
});
