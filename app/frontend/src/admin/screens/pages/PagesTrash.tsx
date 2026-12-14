import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { Link, useParams } from 'react-router';
import { call } from '../../api/client';
import { useMeta } from '../../api/queries';
import { usePages, type PageView } from '../../api/pages';
import { ConfirmDialog } from '../../components/ConfirmDialog';
import { DateTime } from '../../components/DateTime';
import { EmptyState } from '../../components/EmptyState';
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
      {retention === undefined ? null : (
        <p className="pagetip">
          {retention < 0 ? t('pages.trash.retention.forever')
            : retention === 0 ? t('pages.trash.retention.nextSweep') : t('pages.trash.retention.days', retention)}
        </p>
      )}
      <ProblemBanner messages={messages} error={trashQuery.error ?? restore.error ?? forever.error}
                     onRetry={retryOf(trashQuery)} />
      <div className="list-actions">
        <Link to=".." relative="path" className="btn btn-outline-secondary btn-sm">{t('pages.trash.backToPages')}</Link>
      </div>
      <div id="pages-trash-list-marker">
        <PendingLine query={trashQuery} />
        {pages.length > 0 ? (
          <div className="table-responsive">
            <table className="pressroomtable table table-striped" width="100%">
              <thead>
                <tr>
                  <th scope="col" className="pressroomtable">{t('weblogPagesForm.slug')}</th>
                  <th scope="col" className="pressroomtable">{t('weblogEdit.title')}</th>
                  <th scope="col" className="pressroomtable" style={{ width: '15%' }}>{t('trash.column.trashed')}</th>
                  <th scope="col" className="pressroomtable" style={{ width: '20%' }}>{t('pages.trash.column.purged')}</th>
                  <th scope="col" className="pressroomtable" style={{ width: '10%' }}><span className="visually-hidden">{t('mainPage.actions')}</span></th>
                  <th scope="col" className="pressroomtable" style={{ width: '10%' }}><span className="visually-hidden">{t('mainPage.actions')}</span></th>
                </tr>
              </thead>
              <tbody>
                {pages.map((p) => (
                  <tr key={p.id} className="trashed-page-row" data-page-slug={p.slug}>
                    <td className="data">{`/${p.slug ?? ''}`}</td>
                    <td>{p.title}</td>
                    <td className="data"><DateTime value={p.trashedAt} /></td>
                    <td className="data">
                      {retention === undefined ? null : retention >= 0 && p.trashedAt !== undefined
                        ? <DateTime value={new Date(p.trashedAt).getTime() + retention * DAY_MS} />
                        : t('pages.trash.keptForever')}
                    </td>
                    <td>
                      <button type="button" className="btn btn-outline-secondary btn-sm page-restore-btn"
                              disabled={restore.isPending || forever.isPending} onClick={() => { restore.mutate(p); }}>
                        {t('pages.trash.restore')}
                      </button>
                    </td>
                    <td>
                      <button type="button" className="btn btn-link p-0 align-baseline border-0 text-danger page-delete-forever-btn"
                              disabled={restore.isPending || forever.isPending} onClick={() => { setConfirming(p); }}>
                        {t('pages.trash.deleteForever')}
                      </button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        ) : trashQuery.isSuccess ? (
          <EmptyState title={t('pages.trash.none.title')} body={t('pages.trash.none.body')} />
        ) : null}
      </div>
      {confirming === null ? null : (
        <ConfirmDialog
          title={`${t('pages.trash.deleteForeverConfirm')}: '${confirming.title ?? ''}'?`}
          confirmLabel={t('pages.trash.deleteForever')}
          pending={forever.isPending}
          onConfirm={() => { forever.mutate(confirming); }}
          onCancel={() => { setConfirming(null); }}>
          {confirming.strand === true ? <p>{t('pages.trash.deleteForeverStrandConfirm')}</p> : null}
        </ConfirmDialog>
      )}
    </>
  );
}
