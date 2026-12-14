import { useQuery } from '@tanstack/react-query';
import { useApi } from '../context';
import { call } from './client';
import type { components } from './schema';

export type SeoAudit = components['schemas']['SeoAudit'];
export type SeoGap = components['schemas']['SeoGap'];
export type SeoFinding = components['schemas']['SeoFinding'];
export type MediaAudit = components['schemas']['MediaAudit'];

/** Entries per page of the SEO audit. */
export const AUDIT_PAGE = 30;

/*
 * The audits are derived from entries and media, so their keys sit under `entries` and `media` and every entry or
 * media write (`invalidateEntries`, `invalidateMedia`) drops them with the lists they were built from.
 */

/** One page of the entries with an SEO gap (published entries; the server's default). */
export function useSeoAudit(handle: string, offset: number) {
  const api = useApi();
  return useQuery({
    queryKey: ['entries', handle, 'audit', 'seo', offset],
    queryFn: () => call(api.GET('/v1/weblogs/{handle}/audit/seo', {
      params: { path: { handle }, query: { offset, limit: AUDIT_PAGE } }
    }))
  });
}

/** Every media file without alt text. `enabled` holds the read back until its tab is open. */
export function useMediaAudit(handle: string, enabled = true) {
  const api = useApi();
  return useQuery({
    queryKey: ['media', handle, 'audit'],
    enabled,
    queryFn: () => call(api.GET('/v1/weblogs/{handle}/audit/media', { params: { path: { handle } } }))
  });
}

/**
 * One entry's full checks, body included. Run on demand (`refetch`), never on mount, and never kept: the findings
 * describe the text as saved when they were asked for, so `version` (the saved entry's hash and stamp) is part of
 * the key: a save moves it and the old findings are no longer the card's.
 */
export function useEntrySeoChecks(handle: string, id: string, version: string) {
  const api = useApi();
  return useQuery({
    queryKey: ['entries', handle, 'audit-entry', id, version],
    enabled: false,
    gcTime: 0,
    retry: false,
    queryFn: () => call(api.GET('/v1/weblogs/{handle}/audit/seo/entries/{id}', { params: { path: { handle, id } } }))
  });
}
