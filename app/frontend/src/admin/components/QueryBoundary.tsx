import type { ReactNode } from 'react';
import type { UseQueryResult } from '@tanstack/react-query';
import { useT } from '../i18n/messages';
import { ProblemBanner } from './ProblemBanner';

/** The quiet line a screen shows while the data it is made of is on its way (its own markers stay off it). */
export function LoadingLine() {
  const t = useT();
  return <p className="query-loading" aria-live="polite">{t('query.loading')}</p>;
}

interface Props<T> {
  /** The screen's primary query. */
  query: Pick<UseQueryResult<T>, 'data' | 'error' | 'refetch'>;
  /** The screen, built once there is data. */
  children: (data: T) => ReactNode;
}

/**
 * The one answer to "the primary query is not there yet": a loading line while it is pending, the problem with a
 * Try again button when it failed (Try again refetches), and the screen once the data is in. A refetch that fails
 * while data is cached leaves the screen up. A screen's own markup, ids and classes stay inside `children`.
 */
export function QueryBoundary<T>({ query, children }: Props<T>) {
  if (query.data !== undefined) {
    return <>{children(query.data)}</>;
  }
  if (query.error !== null) {
    return <ProblemBanner error={query.error} onRetry={() => { void query.refetch(); }} />;
  }
  return <LoadingLine />;
}

/**
 * For a screen that lays its own page out around a list: the loading line in the list's place while the first answer is
 * on the way, nothing once it failed (the screen's banner says why) or arrived.
 */
export function PendingLine({ query }: { query: Pick<UseQueryResult, 'data' | 'error'> }) {
  return query.data === undefined && query.error === null ? <LoadingLine /> : null;
}

/** The `onRetry` for a banner showing a failed first read: Try again refetches; with data on screen there is none. */
export function retryOf(query: Pick<UseQueryResult, 'data' | 'refetch'>): (() => void) | undefined {
  return query.data === undefined ? () => { void query.refetch(); } : undefined;
}

/** {@link retryOf} for a screen made of several reads: Try again asks again for the ones that failed. */
export function retryFailed(...queries: Pick<UseQueryResult, 'error' | 'refetch'>[]): () => void {
  return () => { queries.filter((q) => q.error !== null).forEach((q) => { void q.refetch(); }); };
}

/** True while none of the reads failed and one is still without data (the loading line belongs on screen). */
export function stillLoading(...queries: Pick<UseQueryResult, 'data' | 'error'>[]): boolean {
  return queries.every((q) => q.error === null) && queries.some((q) => q.data === undefined);
}
