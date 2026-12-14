import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { Link, useParams } from 'react-router';
import { call } from '../../api/client';
import { useMeta } from '../../api/queries';
import { usePages, type PageView } from '../../api/pages';
import { RetentionTip, TrashTable } from '../../components/TrashTable';
import { DateTime } from '../../components/DateTime';
import { ProblemBanner } from '../../components/ProblemBanner';
import { useApi } from '../../context';
import { PageTitle } from '../../frame/PageTitle';
import { useT } from '../../i18n/messages';
import { Markup, markupArg } from '../../components/Markup';
import { isSiteSpace } from './urls';
import { invalidatePage, invalidatePages } from '../../api/invalidate';
import { PendingLine, retryOf } from '../../components/QueryBoundary';

const DAY_MS = 24 * 60 * 60 * 1000;

/**
 * The page trash (PagesTrash.jsp): restore a page as a draft, or delete it for good, with the
 * retention sentence and the date each page is deleted permanently (its trashed time plus the
 * page retention days from /v1/meta; a negative setting keeps pages until deleted by hand).
 */
export function PagesTrash() {
  const t = useT();
  const api = useApi();
  const queries = useQueryClient();
  const handle = useParams()['handle'] ?? '';
  const trashQuery = usePages(handle, 'TRASHED');
  const retention = useMeta().data?.pageTrashRetentionDays;
  const [messages, setMessages] = useState<string[]>([]);
  const [confirming, setConfirming] = useState<PageView | null>(null);

  const refresh = () => Promise.all([invalidatePages(queries, handle), invalidatePage(queries, handle)]);
  const restore = useMutation({
    mutationFn: async (page: PageView) => {
      await call(api.POST('/v1/weblogs/{handle}/pages/{id}/restore', { params: { path: { handle, id: page.id ?? '' } } }));
      return page;
    },
    onSuccess: async (page) => {
      setMessages([t('pages.trash.restored', page.slug ?? '')]);
      await refresh();
    }
  });
  const forever = useMutation({
    mutationFn: async (page: PageView) => {
      await call(api.POST('/v1/weblogs/{handle}/pages/{id}/delete-forever', { params: { path: { handle, id: page.id ?? '' } } }));
      return page;
    },
    onSuccess: async (page) => {
      setConfirming(null);
      setMessages([t('pages.trash.deletedForever', page.slug ?? '')]);
      await refresh();
    },
    onError: () => { setConfirming(null); }
  });

  const pages = trashQuery.data ?? [];
  const subtitle = isSiteSpace(handle) ? t('pages.trash.subtitle.site') : t('pages.trash.subtitle', markupArg(handle));

  return (
    <>
      <PageTitle>{t('pages.trash.title')}</PageTitle>
      <p className="subtitle"><Markup text={subtitle} /></p>
      <RetentionTip days={retention} forever={t('pages.trash.retention.forever')} nextSweep={t('pages.trash.retention.nextSweep')}
                    inDays={(days) => t('pages.trash.retention.days', days)} />
      <ProblemBanner messages={messages} error={trashQuery.error ?? restore.error ?? forever.error}
                     onRetry={retryOf(trashQuery)} />
      <div className="list-actions">
        <Link to=".." relative="path" className="btn btn-outline-secondary btn-sm">{t('pages.trash.backToPages')}</Link>
      </div>
      <div id="pages-trash-list-marker">
        <PendingLine query={trashQuery} />
        <TrashTable rows={pages} loaded={trashQuery.isSuccess} rowKey={(p) => p.id}
                    rowProps={(p) => ({ className: 'trashed-page-row', 'data-page-slug': p.slug })}
                    columns={[
                      { header: t('weblogPagesForm.slug'), className: 'data', cell: (p) => `/${p.slug ?? ''}` },
                      { header: t('weblogEdit.title'), cell: (p) => p.title },
                      { header: t('trash.column.trashed'), width: '15%', className: 'data', cell: (p) => <DateTime value={p.trashedAt} /> },
                      {
                        header: t('pages.trash.column.purged'), width: '20%', className: 'data',
                        cell: (p) => (retention === undefined ? null : retention >= 0 && p.trashedAt !== undefined
                          ? <DateTime value={new Date(p.trashedAt).getTime() + retention * DAY_MS} />
                          : t('pages.trash.keptForever'))
                      }
                    ]}
                    restoreLabel={t('pages.trash.restore')} restoreClass="page-restore-btn"
                    foreverLabel={t('pages.trash.deleteForever')} foreverClass="page-delete-forever-btn"
                    disabled={restore.isPending || forever.isPending}
                    onRestore={(p) => { restore.mutate(p); }} onDeleteForever={setConfirming}
                    emptyTitle={t('pages.trash.none.title')} emptyBody={t('pages.trash.none.body')}
                    confirming={confirming} confirmTitle={(p) => `${t('pages.trash.deleteForeverConfirm')}: '${p.title ?? ''}'?`}
                    confirmChildren={(p) => (p.strand === true ? <p>{t('pages.trash.deleteForeverStrandConfirm')}</p> : null)}
                    pending={forever.isPending} onConfirm={(p) => { forever.mutate(p); }} onCancel={() => { setConfirming(null); }} />
      </div>
    </>
  );
}
