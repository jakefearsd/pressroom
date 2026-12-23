import { useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { Link } from 'react-router';
import { call } from '../../api/client';
import { PendingLine, retryFailed } from '../../components/QueryBoundary';
import { ProblemBanner } from '../../components/ProblemBanner';
import { useApi } from '../../context';
import { useT } from '../../i18n/messages';
import { useMeta } from '../../api/queries';
import { useAccounts, useUserWeblogs } from '../../api/peopleQueries';
import { useAllWeblogs } from '../../api/siteQueries';
import { useAction } from '../../lib/useAction';
import { invalidateMemberships } from '../../api/invalidate';
import { mayTakeOver } from './accounts';

type Level = 'ADMIN' | 'POST' | 'EDIT_DRAFT' | 'NONE';

/** The Members page's levels and labels. */
function LevelOptions() {
  const t = useT();
  return (
    <>
      <option value="ADMIN">{t('memberPermissions.administrator')}</option>
      <option value="POST">{t('memberPermissions.author')}</option>
      <option value="EDIT_DRAFT">{t('memberPermissions.limited')}</option>
      <option value="NONE">{t('userWeblogs.none')}</option>
    </>
  );
}

/**
 * The Weblogs section of an account's page, person or agent: every weblog with the account's level on it, changed one by
 * one or all together and saved at once. The save is all or nothing, so a refusal leaves the table as it was typed.
 *
 * `onDirty` tells the page of unsaved levels: a router holds one leave prompt, and it is the page's.
 */
export function UserWeblogs({ userName, onDirty }: { userName: string; onDirty: (dirty: boolean) => void }) {
  const t = useT();
  const api = useApi();
  const queries = useQueryClient();
  const memberships = useUserWeblogs(userName);
  const meta = useMeta();
  const everyWeblog = useAllWeblogs();
  const account = useAccounts().data?.items.find((a) => a.userName === userName);
  const [edits, setEdits] = useState<Record<string, Level>>({});
  const [all, setAll] = useState<Level>('ADMIN');
  const [messages, setMessages] = useState<string[]>([]);
  const save = useAction(async (changes: { handle: string; permission: Level }[]) => {
    await call(api.PATCH('/v1/admin/users/{userName}/weblogs', { params: { path: { userName } }, body: { changes } }));
    await invalidateMemberships(queries);
  });

  const held = new Map((memberships.data ?? []).map((m) => [m.handle, m.permission as Level]));
  const stored = (handle: string): Level => held.get(handle) ?? 'NONE';
  const rows = (everyWeblog.data?.items ?? []).flatMap((w) => (w.handle === undefined ? [] : [{ handle: w.handle, name: w.name ?? w.handle }]))
    .sort((a, b) => a.name.localeCompare(b.name));
  const changes = rows.flatMap(({ handle }) => {
    const level = edits[handle];
    return level === undefined || level === stored(handle) ? [] : [{ handle, permission: level }];
  });
  const dirty = changes.length > 0;
  useEffect(() => { onDirty(dirty); }, [dirty, onDirty]);

  // Nobody new comes in while group blogging is off; what is there can still be lowered or taken away.
  const open = (handle: string) => meta.data?.features.groupBlogging === true || held.has(handle);
  const submit = async (event: React.FormEvent) => {
    event.preventDefault();
    setMessages([]);
    if ((await save.run(changes)).ok) {
      setEdits({});
      setMessages([t('userWeblogs.saved')]);
    }
  };
  const loaded = memberships.data !== undefined && everyWeblog.data !== undefined && meta.data !== undefined;
  const reader = account !== undefined && !account.writer && !account.siteAdmin && held.size === 0;

  return (
    <section id="userWeblogsSection" className="mt-4">
      <h2 className="section-head">{t('userAdmin.userWeblogs')}</h2>
      <ProblemBanner messages={messages} error={save.error} />
      <ProblemBanner error={memberships.error ?? everyWeblog.error}
                     {...(loaded ? {} : { onRetry: retryFailed(memberships, everyWeblog) })} />
      {!loaded ? <PendingLine query={memberships.data === undefined ? memberships : everyWeblog} /> : reader ? (
        <p className="form-text" id="userWeblogsReader">{t('userWeblogs.reader')}</p>
      ) : (
        <form id="userWeblogsForm" onSubmit={(event) => { void submit(event); }}>
          {account?.siteAdmin === true && account.kind === 'PERSON'
            ? <p className="form-text" id="userWeblogsSiteAdmin">{t('userWeblogs.siteAdmin')}</p> : null}
          {meta.data?.features.groupBlogging === true ? null
            : <p className="form-text" id="userWeblogsGroupBloggingOff">{t('userWeblogs.groupBloggingOff')}</p>}
          <div className="d-flex flex-wrap align-items-end gap-2 mb-3">
            <div>
              <label htmlFor="userWeblogsAll" className="form-label">{t('userWeblogs.setAll')}</label>
              <select className="form-select" id="userWeblogsAll" value={all} onChange={(event) => { setAll(event.target.value as Level); }}>
                <LevelOptions />
              </select>
            </div>
            <button type="button" className="btn btn-secondary" id="userWeblogsSetAll" disabled={save.pending}
                    onClick={() => { setEdits(Object.fromEntries(rows.filter((w) => open(w.handle)).map((w) => [w.handle, all]))); }}>
              {t('userWeblogs.setAll.apply')}
            </button>
            {account !== undefined && mayTakeOver(account) ? (
              <Link id="userWeblogsTakeOver" to={`/admin/users?${new URLSearchParams({ view: 'weblogs', account: userName }).toString()}`}>
                {t('userWeblogs.takeOver')}
              </Link>
            ) : null}
          </div>
          <div className="table-responsive">
            <table className="pressroomtable table" id="userWeblogsTable">
              <thead>
                <tr>
                  <th scope="col">{t('generic.name')}</th>
                  <th scope="col">{t('userWeblogs.level')}</th>
                </tr>
              </thead>
              <tbody>
                {rows.map(({ handle, name }) => (
                  <tr key={handle}>
                    <td>
                      <Link to={`/weblogs/${encodeURIComponent(handle)}`}>{name}</Link>
                      {' '}<span className="data">{handle}</span>
                    </td>
                    <td>
                      <select className="form-select form-select-sm" id={`level-${handle}`} aria-label={t('userWeblogs.levelOn', name)}
                              value={edits[handle] ?? stored(handle)} disabled={!open(handle) || save.pending}
                              onChange={(event) => { setEdits({ ...edits, [handle]: event.target.value as Level }); }}>
                        <LevelOptions />
                      </select>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          <button type="submit" className="btn btn-primary" id="userWeblogsSave" disabled={!dirty || save.pending}>
            {t('userWeblogs.save')}
          </button>
        </form>
      )}
    </section>
  );
}
