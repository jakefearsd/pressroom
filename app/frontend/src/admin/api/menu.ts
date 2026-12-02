import { useQuery } from '@tanstack/react-query';
import { useApi } from '../context';
import { call } from './client';
import type { components } from './schema';

export type Menu = components['schemas']['Menu'];
export type MenuItem = components['schemas']['MenuItem'];

/** The blog's menu, in order. Idle when `enabled` is false (the site space has none). */
export function useMenu(handle: string, enabled = true) {
  const api = useApi();
  return useQuery({
    enabled,
    queryKey: ['menu', handle],
    queryFn: () => call(api.GET('/v1/weblogs/{handle}/menu', { params: { path: { handle } } }))
  });
}
