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

function network() {
  const seen: string[] = [];
  const fetchImpl = ((input: Request | string) => {
    const request = typeof input === 'string' ? new Request(input) : input;
    const path = new URL(request.url).pathname.replace('/pressroom/api/v1', '');
    seen.push(path);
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
});
