import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { call } from '../../api/client';
import { usePageRevisions, type PageView } from '../../api/pages';
import { Diff } from '../../components/Diff';
import { ProblemBanner } from '../../components/ProblemBanner';
import { RevisionsCard } from '../../components/revisions/RevisionsCard';
import { useApi } from '../../context';
import { useT } from '../../i18n/messages';
import { invalidatePageRevisions } from '../../api/invalidate';

/** The page's compare body: the server's diff of one revision against the page as stored. */
function DiffBody({ handle, pageId, revisionId }: { handle: string; pageId: string; revisionId: string }) {
  const t = useT();
  const api = useApi();
  const diff = useQuery({
    queryKey: ['page-revision', handle, pageId, revisionId],
    queryFn: () => call(api.GET('/v1/weblogs/{handle}/pages/{id}/revisions/{revisionId}',
      { params: { path: { handle, id: pageId, revisionId } } })),
    staleTime: 0
  });
  return (
    <>
      {diff.isPending ? t('weblogEdit.previewLoading') : null}
      {diff.isError ? t('weblogEdit.previewFailed') : null}
      {diff.isSuccess ? <Diff text={diff.data.diff ?? ''} /> : null}
    </>
  );
}

/**
 * The saved page's revisions (`#pageRevisionsCard`): compare, restore (guarded by the text
 * the editor was loaded with), and keep or release. `onRestored` gets the page as restored; the
 * editor reloads from it, so it also says "restored" (this panel is rebuilt by then).
 */
export function RevisionsPanel({ handle, page, dirty, onRestored }: {
  handle: string; page: PageView; dirty: boolean; onRestored: (page: PageView) => void;
}) {
  const t = useT();
  const api = useApi();
  const queries = useQueryClient();
  const pageId = page.id ?? '';
  const revisions = usePageRevisions(handle, pageId);
  const [messages, setMessages] = useState<string[]>([]);
  const path = (revisionId: string) => ({ params: { path: { handle, id: pageId, revisionId } } });
  const refresh = () => invalidatePageRevisions(queries, handle, pageId);

  const restore = useMutation({
    mutationFn: (revisionId: string) => call(api.POST('/v1/weblogs/{handle}/pages/{id}/revisions/{revisionId}/restore', {
      ...path(revisionId), body: { expectedContentHash: page.contentHash ?? '' }
    })),
    onSuccess: async (restored) => {
      await refresh();
      onRestored(restored);
    }
  });
  const keep = useMutation({
    mutationFn: ({ revisionId, kept }: { revisionId: string; kept: boolean }) => call(api.POST(
      kept ? '/v1/weblogs/{handle}/pages/{id}/revisions/{revisionId}/unkeep'
        : '/v1/weblogs/{handle}/pages/{id}/revisions/{revisionId}/keep', path(revisionId))),
    onSuccess: async (summary) => {
      setMessages([summary.kept === true ? t('weblogEdit.revisionKept') : t('weblogEdit.revisionUnkept')]);
      await refresh();
    }
  });

  return (
    <RevisionsCard kind="page" title={t('pageEdit.revisions')} tip={t('pageEdit.revisionsTip')} revisions={revisions.data ?? []}
                   renderDiff={(id) => <DiffBody handle={handle} pageId={pageId} revisionId={id} />}
                   onRestore={(id) => { restore.mutate(id); }} confirmRestore={dirty}
                   onKeep={(id, wanted) => { keep.mutate({ revisionId: id, kept: !wanted }); }}>
      <ProblemBanner messages={messages} error={restore.error ?? keep.error} />
    </RevisionsCard>
  );
}
