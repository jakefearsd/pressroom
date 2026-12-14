import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useState, type FormEvent } from 'react';
import { useLeavePrompt } from '../../lib/useLeavePrompt';
import { call } from '../../api/client';
import { useStylesheet, useStylesheetActions, type StylesheetView } from '../../api/people';
import { ConflictPanel, conflictVersion } from '../../components/ConflictPanel';
import { ConfirmDialog } from '../../components/ConfirmDialog';
import { Markup } from '../../components/Markup';
import { ProblemBanner } from '../../components/ProblemBanner';
import { useApi } from '../../context';
import { useFieldErrors } from '../../forms/useFieldErrors';
import { PageTitle } from '../../frame/PageTitle';
import { useT } from '../../i18n/messages';
import { DraftBar } from '../../session/DraftBar';
import { useDraftKeeper } from '../../session/useDraftKeeper';
import { bannerError, useHandle } from '../people/shared';
import { PendingLine, retryOf } from '../../components/QueryBoundary';

export function Stylesheet() {
  const handle = useHandle();
  return <StylesheetBody handle={handle} />;
}

type Pending = 'revert' | 'delete' | null;

function StylesheetBody({ handle }: { handle: string }) {
  const t = useT();
  const query = useStylesheet(handle);
  const actions = useStylesheetActions(handle);
  const [notice, setNotice] = useState<string[]>([]);
  const [pending, setPending] = useState<Pending>(null);
  const view = query.data;

  // A stale save is the editor's conflict panel, never the generic banner.
  const saveError = conflictVersion(actions.save.error, 'stylesheet.changed') === undefined ? actions.save.error : null;
  const failure = saveError ?? actions.copy.error ?? actions.revert.error ?? actions.remove.error ?? query.error;
  const say = (key: string) => { setNotice([t(key)]); };
  /** A new action starts clean: an old refusal must not hide the new one. */
  const clear = () => {
    setNotice([]);
    actions.save.reset();
    actions.copy.reset();
    actions.revert.reset();
    actions.remove.reset();
  };

  const run = (which: Exclude<Pending, null>) => {
    setPending(null);
    clear();
    if (which === 'revert') {
      actions.revert.mutate(undefined, { onSuccess: () => { say('stylesheetEdit.revert.success'); } });
    } else {
      actions.remove.mutate(undefined, { onSuccess: () => { say('stylesheetEdit.default.success'); } });
    }
  };

  return (
    <>
      <PageTitle>{t('stylesheetEdit.title')}</PageTitle>
      <ProblemBanner messages={notice} error={bannerError(failure)} onRetry={retryOf(query)} />
      <PendingLine query={query} />
      <p className="subtitle">{t('stylesheetEdit.subtitle')}</p>
      {view === undefined ? null : view.exists ? (
        <>
          <Markup text={t('stylesheetEdit.youCanCustomize')} />
          <StylesheetEditor key={view.lastModified ?? 'new'} handle={handle} view={view} save={actions.save}
                            onAsk={setPending} onSaved={() => { say('stylesheetEdit.save.success'); }}
                            onSaving={clear} onLoaded={() => { say('conflict.loaded'); }} />
        </>
      ) : !view.customTheme ? (
        view.sharedThemeStylesheet ? (
          <>
            <Markup text={t('stylesheetEdit.sharedThemeWithStylesheet')} />
            <button type="button" className="btn btn-primary" disabled={actions.copy.isPending}
                    onClick={() => {
                      clear();
                      actions.copy.mutate(undefined, { onSuccess: () => { say('stylesheetEdit.create.success'); } });
                    }}>
              {t('stylesheetEdit.copyStylesheet')}
            </button>
          </>
        ) : <Markup text={t('stylesheetEdit.sharedThemeNoStylesheetSupport')} />
      ) : <p><Markup text={t('stylesheetEdit.customThemeNoStylesheet')} /></p>}
      {pending === null ? null : (
        <ConfirmDialog title={t(pending === 'revert' ? 'stylesheetEdit.confirmRevert' : 'stylesheetEdit.confirmDelete')}
                       confirmLabel={t(pending === 'revert' ? 'stylesheetEdit.revert' : 'stylesheetEdit.delete')}
                       onConfirm={() => { run(pending); }} onCancel={() => { setPending(null); }} />
      )}
    </>
  );
}

function StylesheetEditor({ handle, view, save, onAsk, onSaved, onSaving, onLoaded }: {
  handle: string; view: StylesheetView; save: ReturnType<typeof useStylesheetActions>['save']; onAsk: (what: 'revert' | 'delete') => void; onSaved: () => void; onSaving: () => void; onLoaded: () => void;
}) {
  const t = useT();
  const api = useApi();
  const queries = useQueryClient();
  const [contents, setContents] = useState(view.contents ?? '');
  const [baseline, setBaseline] = useState(contents);
  // The version the CSS was read with; a save sends it, so it is refused if someone changed the CSS since.
  const [version, setVersion] = useState(view.version);
  const readTheirs = () => call(api.GET('/v1/weblogs/{handle}/stylesheet', { params: { path: { handle } } }));
  // Discards what is typed (and the local draft) and shows the CSS as it is stored now.
  const loadTheirs = useMutation({
    mutationFn: readTheirs,
    onSuccess: (theirs) => {
      save.reset();
      keeper.clear();
      queries.setQueryData(['stylesheet', handle], theirs);
      setContents(theirs.contents ?? '');
      setBaseline(theirs.contents ?? '');
      setVersion(theirs.version);
      onLoaded();
    }
  });
  const leave = useLeavePrompt(contents !== baseline);
  const keeper = useDraftKeeper(`stylesheet:${handle}`, contents);
  const stale = conflictVersion(save.error, 'stylesheet.changed');
  const fields = useFieldErrors(stale === undefined ? save.error : null, () => 'stylesheet_contentsStandard');

  const send = (expectedVersion: string | undefined) => {
    const sent = contents;
    save.mutate(expectedVersion === undefined ? { contents: sent } : { contents: sent, expectedVersion }, {
      onSuccess: (stored) => { keeper.clear(); setBaseline(sent); setVersion(stored.version); onSaved(); }
    });
  };

  const submit = (event: FormEvent) => {
    event.preventDefault();
    onSaving();
    send(version);
  };

  return (
    <>
      <ProblemBanner error={loadTheirs.error} />
      {stale === undefined ? null : (
        <ConflictPanel message={t('conflict.stylesheet')} busy={save.isPending || loadTheirs.isPending}
                       onLoadTheirs={() => { loadTheirs.mutate(); }}
                       compare={async () => ({ theirs: (await readTheirs()).contents ?? '', mine: contents })}
                       onOverwrite={() => { send(stale); }} />
      )}
    <form id="stylesheetEditForm" onSubmit={submit}>
      {leave.dialog}
      <DraftBar keeper={keeper} onRestore={setContents} />
      <div className="mb-3">
        <label htmlFor="stylesheet_contentsStandard" className="form-label">{t('stylesheetEdit.source')}</label>
        <textarea rows={30} cols={80} spellCheck={false} value={contents}
                  onChange={(e) => { setContents(e.target.value); }}
                  {...fields.props('contents', 'form-control')} id="stylesheet_contentsStandard" name="contentsStandard" />
      </div>
      <button type="submit" className="btn btn-primary" disabled={save.isPending}>{t('generic.save')}</button>
      {view.customTheme ? null : (
        <>
          {' '}
          <button type="button" className="btn btn-secondary" onClick={() => { onAsk('revert'); }}>
            {t('stylesheetEdit.revert')}
          </button>
        </>
      )}
      {view.sharedThemeStylesheet ? (
        <>
          {' '}
          <button type="button" className="btn btn-danger" onClick={() => { onAsk('delete'); }}>
            {t('stylesheetEdit.delete')}
          </button>
        </>
      ) : null}
    </form>
    </>
  );
}
