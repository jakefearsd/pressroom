import { useState } from 'react';
import { useParams } from 'react-router';
import { useQueryClient } from '@tanstack/react-query';
import { call } from '../api/client';
import { useMeta } from '../api/queries';
import { useTrash, type EntryView } from '../api/listQueries';
import { BulkProgress } from '../components/BulkProgress';
import { ConfirmDialog } from '../components/ConfirmDialog';
import { RetentionTip, TrashTable } from '../components/TrashTable';
import { useBusy } from '../lib/useBusy';
import { DateTime } from '../components/DateTime';
import { ProblemBanner } from '../components/ProblemBanner';
import { Markup, markupArg } from '../components/Markup';
import { useApi } from '../context';
import { PageTitle } from '../frame/PageTitle';
import { useT } from '../i18n/messages';
import { useBulk } from '../lib/bulk';
import { failureText } from '../lib/errors';
import { useFeedback } from '../lib/useFeedback';
import { invalidateEntries } from '../api/invalidate';
import { PendingLine, retryOf } from '../components/QueryBoundary';

function titleOf(entry: EntryView): string {
  return entry.title !== undefined && entry.title !== '' ? entry.title : (entry.anchor ?? entry.id ?? '');
}

/**
 * The entry trash (Trash.jsp): restore, delete forever and empty trash. Emptying runs
 * delete-forever per entry (spec A6) and reports the ones it could not remove in place.
 */
export function Trash() {
  const t = useT();
  const api = useApi();
  const queries = useQueryClient();
  const handle = useParams()['handle'] ?? '';
  const trash = useTrash(handle);
  const retention = useMeta().data?.trashRetentionDays;
  const feedback = useFeedback();
  const [forever, setForever] = useState<EntryView | null>(null);
  const [confirmEmpty, setConfirmEmpty] = useState(false);
  const bulk = useBulk<EntryView>();
  const entries = trash.data ?? [];

  const path = (entry: EntryView) => ({ params: { path: { handle, id: entry.id ?? '' } } });
  const refresh = () => invalidateEntries(queries, handle);

  // One call at a time: every row button disables while one runs, and a dialog's confirm waits for its answer.
  const acting = useBusy();
  const restore = (entry: EntryView) => acting.once(() => feedback.run(async () => {
    await call(api.POST('/v1/weblogs/{handle}/entries/{id}/restore', path(entry)));
    feedback.setMessages([t('trash.restored', titleOf(entry))]);
    await refresh();
  }));

  const deleteForever = (entry: EntryView) => acting.once(async () => {
    await feedback.run(async () => {
      await call(api.POST('/v1/weblogs/{handle}/entries/{id}/delete-forever', path(entry)));
      feedback.setMessages([t('trash.deletedForever', titleOf(entry))]);
      await refresh();
    });
    setForever(null);
  });

  const empty = () => acting.once(async () => {
    feedback.reset();
    const outcome = await bulk.run(entries, (entry) => call(api.POST('/v1/weblogs/{handle}/entries/{id}/delete-forever', path(entry))));
    feedback.setMessages(outcome.ok > 0 ? [t('trash.emptied', outcome.ok)] : []);
    feedback.setErrors(outcome.failed.map((f) => t('bulk.itemFailed', titleOf(f.item), failureText(f.error))));
    setConfirmEmpty(false);
    await refresh();
  });

  return (
    <>
      <PageTitle>{t('trash.title')}</PageTitle>
      <p className="subtitle"><Markup text={t('trash.subtitle', markupArg(handle))} /></p>
      <RetentionTip days={retention} forever={t('trash.retention.forever')} nextSweep={t('trash.retention.nextSweep')}
                    inDays={(days) => t('trash.retention.days', days)} />
      <div id="trash-list-marker">
        <ProblemBanner {...feedback.banner} error={feedback.problem ?? trash.error} onRetry={retryOf(trash)} />
        <BulkProgress progress={bulk.progress} />
        {trash.data === undefined ? <PendingLine query={trash} /> : (
          <TrashTable rows={entries} loaded rowKey={(entry) => entry.id}
                      columns={[
                        { header: t('trash.column.title'), cell: titleOf },
                        { header: t('trash.column.trashed'), width: '15%', className: 'data', cell: (entry) => <DateTime value={entry.trashedAt} /> },
                        { header: t('trash.column.category'), width: '15%', cell: (entry) => entry.category }
                      ]}
                      restoreLabel={t('trash.restore')} foreverLabel={t('trash.deleteForever')}
                      disabled={bulk.progress !== null || acting.busy}
                      onRestore={(entry) => { void restore(entry); }} onDeleteForever={setForever}
                      emptyTitle={t('trash.none.title')} emptyBody={t('trash.none.body')}
                      confirming={forever} confirmTitle={() => t('trash.deleteForeverConfirm')}
                      pending={acting.busy} onConfirm={(entry) => { void deleteForever(entry); }} onCancel={() => { setForever(null); }}>
            <div className="d-flex justify-content-end mb-3">
              <button type="button" className="btn btn-danger" disabled={bulk.progress !== null || acting.busy}
                      onClick={() => { setConfirmEmpty(true); }}>
                {t('trash.empty')}
              </button>
            </div>
          </TrashTable>
        )}
      </div>
      {confirmEmpty ? (
        <ConfirmDialog title={t('trash.emptyConfirm', entries.length)} confirmLabel={t('trash.empty')}
                       pending={acting.busy} onConfirm={() => { void empty(); }} onCancel={() => { setConfirmEmpty(false); }} />
      ) : null}
    </>
  );
}
