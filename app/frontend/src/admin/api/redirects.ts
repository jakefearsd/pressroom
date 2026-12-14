import { useQuery } from '@tanstack/react-query';
import { useApi } from '../context';
import { call } from './client';
import type { components } from './schema';

export type RedirectView = components['schemas']['RedirectView'];

/** A weblog's redirect rules (the list is not paged). Writes go through the screen and `invalidateRedirects`. */
export function useRedirects(handle: string) {
  const api = useApi();
  return useQuery({
    queryKey: ['redirects', handle],
    queryFn: () => call(api.GET('/v1/weblogs/{handle}/redirects', { params: { path: { handle } } }))
  });
}
