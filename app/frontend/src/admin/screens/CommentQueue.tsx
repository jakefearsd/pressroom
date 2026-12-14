import { useState } from 'react';
import { Link } from 'react-router';
import { COMMENTS_PAGE, useCommentQueue, type QueueComment } from '../api/listQueries';
import { ConfirmDialog } from '../components/ConfirmDialog';
import { CommentTable } from '../components/CommentTable';
import { EmptyState } from '../components/EmptyState';
import { Pager } from '../components/Pager';
import { ProblemBanner } from '../components/ProblemBanner';
import { PageTitle } from '../frame/PageTitle';
import { useT } from '../i18n/messages';
import { useBusy } from '../lib/useBusy';
import { useCommentActions } from '../lib/useCommentActions';
import { useFeedback } from '../lib/useFeedback';
import { usePagedParams } from '../lib/usePagedParams';
import { PendingLine, retryOf } from '../components/QueryBoundary';

/** The comments waiting for approval on every blog the caller may moderate, with the blog named on each row. */
export function CommentQueue() {
  const t = useT();
  const { offset, hrefFor } = usePagedParams('/comments');
  const list = useCommentQueue('PENDING', offset);
  const feedback = useFeedback();
  const actions = useCommentActions();
  const [deleting, setDeleting] = useState<QueueComment | null>(null);
  const acting = useBusy();

  // The queue, the blog's own list and the menu counts (rail badge, home row) follow every moderation.
  const act = (c: QueueComment, run: (handle: string, id: string) => Promise<unknown>, doneKey: string) => acting.once(async () => {
    const handle = c.weblog.handle;
    feedback.reset();
    try {
      await run(handle, c.id ?? '');
      feedback.setMessages([t(doneKey, 1)]);
    } catch (failure) {
      feedback.setErrors([actions.failureLine(c, failure)]);
    }
    await actions.refresh(handle);
  });

  const items = list.data?.items ?? [];
  return (
    <>
      <PageTitle>{t('commentQueue.title')}</PageTitle>
      <div id="comment-queue-marker">
        <ProblemBanner messages={feedback.messages} errors={feedback.errors} error={list.error} onRetry={retryOf(list)} />
        {list.data === undefined ? <PendingLine query={list} /> : items.length === 0 ? (
          <>
            <Pager offset={offset} limit={COMMENTS_PAGE} hasMore={false} hrefFor={hrefFor} />
            <EmptyState title={t('comments.none')} body={t('commentQueue.none')} />
          </>
        ) : (
          <>
            <Pager offset={offset} limit={COMMENTS_PAGE} hasMore={list.data.hasMore} hrefFor={hrefFor} />
            <CommentTable comments={items} rowKey={(c) => `${c.weblog.handle}/${c.id ?? ''}`}
                          entryHref={(c) => `/weblogs/${encodeURIComponent(c.weblog.handle)}/entries/${encodeURIComponent(c.entryId ?? '')}`}
                          blog={(c) => <Link to={`/weblogs/${encodeURIComponent(c.weblog.handle)}/comments?status=PENDING`}>{c.weblog.name}</Link>}
                          renderActions={(c) => (
                            <>
                              <button type="button" className="btn btn-outline-primary btn-sm" disabled={acting.busy}
                                      onClick={() => { void act(c, (h, id) => actions.setStatus(h, id, 'PUBLISHED'), 'comments.approved'); }}>
                                {t('comments.approve')}
                              </button>
                              <button type="button" className="btn btn-outline-secondary btn-sm" disabled={acting.busy}
                                      onClick={() => { void act(c, (h, id) => actions.setStatus(h, id, 'HIDDEN'), 'comments.hidden'); }}>
                                {t('comments.hide')}
                              </button>
                              <button type="button" className="btn btn-outline-danger btn-sm" disabled={acting.busy}
                                      onClick={() => { setDeleting(c); }}>
                                {t('comments.delete')}
                              </button>
                            </>
                          )} />
            <Pager offset={offset} limit={COMMENTS_PAGE} hasMore={list.data.hasMore} hrefFor={hrefFor} />
          </>
        )}
      </div>
      {deleting === null ? null : (
        <ConfirmDialog title={t('comments.deleteOne.confirm')} confirmLabel={t('comments.delete')}
                       onConfirm={() => { const target = deleting; setDeleting(null); void act(target, actions.remove, 'comments.deleted'); }}
                       onCancel={() => { setDeleting(null); }} />
      )}
    </>
  );
}
