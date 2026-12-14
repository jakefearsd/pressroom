import { useQueryClient } from '@tanstack/react-query';
import { call } from '../api/client';
import { invalidateComments } from '../api/invalidate';
import { useApi } from '../context';
import { useT } from '../i18n/messages';
import { failureText } from './errors';

type Named = { id?: string | undefined; authorUserName?: string | undefined };

/**
 * The calls both comment screens make on a reader comment (the weblog's list and the cross-blog queue),
 * and the line either shows for one that failed. Every write is followed by `refresh`: the queue, the
 * weblog's own list and the menu counts (rail badge, home row) all follow a moderation.
 */
export function useCommentActions() {
  const t = useT();
  const api = useApi();
  const queries = useQueryClient();
  return {
    setStatus: (handle: string, id: string, status: 'PUBLISHED' | 'HIDDEN') =>
      call(api.PATCH('/v1/weblogs/{handle}/comments/{id}', { params: { path: { handle, id } }, body: { status } })),
    remove: (handle: string, id: string) =>
      call(api.DELETE('/v1/weblogs/{handle}/comments/{id}', { params: { path: { handle, id } } })),
    reply: (handle: string, id: string, body: string) =>
      call(api.POST('/v1/weblogs/{handle}/comments/{id}/replies', { params: { path: { handle, id } }, body: { body } })),
    refresh: (handle: string) => invalidateComments(queries, handle),
    /** "writer: what went wrong", the per-item error line. */
    failureLine: (comment: Named, failure: unknown) => t('bulk.itemFailed', comment.authorUserName ?? comment.id ?? '', failureText(failure))
  };
}
