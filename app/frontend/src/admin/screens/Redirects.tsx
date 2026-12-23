import { useMemo, useState } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { call } from '../api/client';
import { invalidateRedirects } from '../api/invalidate';
import { useRedirects, type RedirectView } from '../api/redirects';
import { ConfirmDialog } from '../components/ConfirmDialog';
import { DateTime } from '../components/DateTime';
import { EmptyState } from '../components/EmptyState';
import { FormDialog } from '../components/FormDialog';
import { Markup, markupArg } from '../components/Markup';
import { ProblemBanner } from '../components/ProblemBanner';
import { PendingLine, retryOf } from '../components/QueryBoundary';
import { useApi } from '../context';
import { ApiError } from '../api/problem';
import { FieldFeedback } from '../forms/FormProblem';
import { inFormWords, requiredProblem } from '../forms/formWords';
import { useFieldErrors } from '../forms/useFieldErrors';
import { PageTitle } from '../frame/PageTitle';
import { useT } from '../i18n/messages';
import { failureText } from '../lib/errors';
import { useBusy } from '../lib/useBusy';
import { useHandle } from './people/shared';

/** A weblog's redirect rules: list, add (source and target), remove. There is no edit verb. */
export function Redirects() {
  const t = useT();
  const handle = useHandle();
  const rules = useRedirects(handle);
  const queries = useQueryClient();
  const [adding, setAdding] = useState(false);
  const [removing, setRemoving] = useState<RedirectView | null>(null);
  const [messages, setMessages] = useState<string[]>([]);
  const list = rules.data ?? [];

  const added = (source: string) => {
    setAdding(false);
    setMessages([t('redirects.added', source)]);
    void invalidateRedirects(queries, handle);
  };
  const removed = (source: string) => {
    setRemoving(null);
    setMessages([t('redirects.removed', source)]);
    void invalidateRedirects(queries, handle);
  };
  const openAdd = () => { setMessages([]); setAdding(true); };

  return (
    <div id="redirects-screen">
      <PageTitle>{t('redirects.title')}</PageTitle>
      <p className="subtitle"><Markup text={t('redirects.subtitle', markupArg(handle))} /></p>
      <ProblemBanner messages={messages} error={rules.error} onRetry={retryOf(rules)} />
      <p className="pagetip">{t('redirects.tip')}</p>
      {list.length > 0 ? (
        <div className="list-actions">
          <button type="button" id="addRedirectButton" className="btn btn-primary btn-sm" onClick={openAdd}>{t('redirects.add')}</button>
        </div>
      ) : null}
      <PendingLine query={rules} />
      {list.length > 0 ? (
        <div className="table-responsive">
          <table id="redirect-table" className="pressroomtable table table-striped" width="100%">
            <thead>
              <tr className="pressroomtable">
                <th scope="col">{t('redirects.source')}</th>
                <th scope="col">{t('redirects.target')}</th>
                <th scope="col">{t('redirects.origin')}</th>
                <th scope="col">{t('redirects.hits')}</th>
                <th scope="col">{t('redirects.lastHit')}</th>
                <th scope="col" className="row-actions"><span className="visually-hidden">{t('mainPage.actions')}</span></th>
              </tr>
            </thead>
            <tbody>
              {list.map((rule) => (
                <tr key={rule.id} data-redirect-id={rule.id}>
                  <td><code>{rule.source}</code></td>
                  <td><code>{rule.target}</code></td>
                  <td>{rule.origin === 'SLUG_HISTORY' ? t('redirects.origin.slugHistory') : t('redirects.origin.manual')}</td>
                  <td>{rule.hitCount ?? 0}</td>
                  <td>{rule.lastHitAt === undefined ? t('redirects.never') : <DateTime value={rule.lastHitAt} />}</td>
                  <td className="row-actions">
                    <button type="button" className="row-action row-action-danger redirect-delete-btn"
                            aria-label={`${t('redirects.remove')}: ${rule.source ?? ''}`}
                            onClick={() => { setMessages([]); setRemoving(rule); }}>
                      <span className="bi bi-trash" aria-hidden="true" />
                    </button>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      ) : null}
      {rules.data !== undefined && list.length === 0 ? (
        <EmptyState title={t('redirects.empty.title')} body={t('redirects.empty.body')}>
          <button type="button" id="addRedirectButton" className="btn btn-primary" onClick={openAdd}>{t('redirects.empty.action')}</button>
        </EmptyState>
      ) : null}
      {adding ? <AddDialog handle={handle} onAdded={added} onCancel={() => { setAdding(false); }} /> : null}
      {removing === null ? null : (
        <RemoveDialog handle={handle} rule={removing} onRemoved={removed} onCancel={() => { setRemoving(null); }} />
      )}
    </div>
  );
}

const IDS = { source: 'redirect_source', target: 'redirect_target' } as const;

function AddDialog({ handle, onAdded, onCancel }: { handle: string; onAdded: (source: string) => void; onCancel: () => void }) {
  const t = useT();
  const api = useApi();
  const [source, setSource] = useState('');
  const [target, setTarget] = useState('');
  const [refusal, setRefusal] = useState<unknown>(null);
  const saving = useBusy();
  const error = useMemo(() => {
    const path = t('redirects.error.path');
    return inFormWords(refusal, t, { source: t('redirects.source'), target: t('redirects.target') }, {
      'redirect.pathNotRelative': path, 'redirect.pathHasQuery': path, 'redirect.pathHasBackslash': path, 'redirect.pathHasControlCharacters': path,
      'redirect.targetIsSource': t('redirects.error.targetIsSource'), 'redirect.sourceInUse': t('redirects.error.sourceInUse'),
      'redirect.sourceIsTarget': t('redirects.error.sourceIsTarget'), 'redirect.targetRedirected': t('redirects.error.targetRedirected')
    });
  }, [refusal, t]);
  const fields = useFieldErrors(error, (field) => (field === 'source' || field === 'target' ? IDS[field] : field));

  const save = () => saving.once(async () => {
    const missing = requiredProblem(t, [['source', t('redirects.source'), source], ['target', t('redirects.target'), target]]);
    setRefusal(missing);
    if (missing !== null) {
      return;
    }
    try {
      const made = await call(api.POST('/v1/weblogs/{handle}/redirects', {
        params: { path: { handle } }, body: { source: source.trim(), target: target.trim() }
      }));
      onAdded(made.source ?? source.trim());
    } catch (failure) {
      setRefusal(failure);
    }
  });

  // A refusal of a path is said under it; the footer keeps what concerns neither.
  const besideItsField = error instanceof ApiError && (fields.invalid('source') || fields.invalid('target'));

  const field = (key: 'source' | 'target', label: string, help: string, value: string, set: (v: string) => void) => (
    <div className="row mb-3">
      <label className="col-sm-3 col-form-label" htmlFor={IDS[key]}>{label}</label>
      <div className="col-sm-9">
        <input type="text" name={key} maxLength={255} {...fields.props(key, 'form-control')} {...fields.describedBy(key, `${IDS[key]}_help`)} value={value}
               onChange={(event) => { set(event.target.value); }}
               onKeyDown={(event) => { if (event.key === 'Enter') { event.preventDefault(); void save(); } }} />
        <FieldFeedback id={IDS[key]} message={fields.message(key)} />
        <div className="form-text" id={`${IDS[key]}_help`}>{help}</div>
      </div>
    </div>
  );

  return (
    <FormDialog title={t('redirects.add.title')} saveLabel={t('generic.save')} pending={saving.busy}
                onSave={() => { void save(); }} onCancel={onCancel}
                note={error === null || besideItsField ? undefined : <p id="feedback-area-add" role="alert" style={{ color: 'var(--bad)' }}>{failureText(error)}</p>}>
      <form id="redirectAddForm" className="form-stacked" onSubmit={(event) => { event.preventDefault(); }}>
        {field('source', t('redirects.source'), t('redirects.add.sourceHelp'), source, setSource)}
        {field('target', t('redirects.target'), t('redirects.add.targetHelp'), target, setTarget)}
      </form>
    </FormDialog>
  );
}

function RemoveDialog({ handle, rule, onRemoved, onCancel }: {
  handle: string; rule: RedirectView; onRemoved: (source: string) => void; onCancel: () => void;
}) {
  const t = useT();
  const api = useApi();
  const [error, setError] = useState<unknown>(null);
  const removing = useBusy();
  const remove = () => removing.once(async () => {
    setError(null);
    try {
      await call(api.DELETE('/v1/weblogs/{handle}/redirects/{id}', { params: { path: { handle, id: rule.id ?? '' } } }));
      onRemoved(rule.source ?? '');
    } catch (failure) {
      setError(failure);
    }
  });

  return (
    <ConfirmDialog title={t('redirects.removeConfirm', rule.source ?? '')} confirmLabel={t('redirects.remove')}
                   pending={removing.busy} onConfirm={() => { void remove(); }} onCancel={onCancel}>
      {error === null ? null : <p className="text-danger" role="alert">{failureText(error)}</p>}
    </ConfirmDialog>
  );
}
