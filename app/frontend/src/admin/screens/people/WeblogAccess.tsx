import { useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { Link } from 'react-router';
import { call } from '../../api/client';
import { invalidateMemberships } from '../../api/invalidate';
import { useAccounts } from '../../api/peopleQueries';
import { useMe } from '../../api/queries';
import { useAllWeblogs } from '../../api/siteQueries';
import { ConfirmDialog } from '../../components/ConfirmDialog';
import { PendingLine, retryOf } from '../../components/QueryBoundary';
import { ProblemBanner } from '../../components/ProblemBanner';
import { useApi } from '../../context';
import { useT } from '../../i18n/messages';
import { useAction } from '../../lib/useAction';
import { handover, holdersOf, mayTakeOver, type Holder, type Others } from './accounts';

function Names({ holders }: { holders: Holder[] }) {
  return (
    <>
      {holders.map(({ account }, index) => (
        <span key={account.userName}>
          {index === 0 ? '' : ', '}
          <Link to={`/admin/${account.kind === 'AGENT' ? 'agents' : 'users'}/${encodeURIComponent(account.userName)}`}>{account.userName}</Link>
        </span>
      ))}
    </>
  );
}

/**
 * The Weblogs tab of Admin -> Users: who runs each weblog, and handing any number of them to one person at once,
 * with the other administrators kept, made authors or taken off. The question names every change before it is made.
 */
export function WeblogAccess({ account }: { account: string | undefined }) {
  const t = useT();
  const api = useApi();
  const queries = useQueryClient();
  const accounts = useAccounts();
  const weblogs = useAllWeblogs();
  const me = useMe();
  const [selected, setSelected] = useState<ReadonlySet<string>>(new Set());
  const [picked, setPicked] = useState(account);
  const [others, setOthers] = useState<Others>('KEEP');
  const [confirming, setConfirming] = useState(false);
  const [messages, setMessages] = useState<string[]>([]);
  const save = useAction(async (userName: string, handles: string[], what: Others) => {
    await call(api.POST('/v1/admin/users/{userName}/weblogs/take-over', {
      params: { path: { userName } }, body: { handles, others: what }
    }));
    await invalidateMemberships(queries);
  });

  // The accounts' own failure is the screen's to say.
  if (weblogs.data === undefined || accounts.data === undefined) {
    return (
      <>
        <ProblemBanner error={weblogs.error} onRetry={retryOf(weblogs)} />
        <PendingLine query={weblogs.data === undefined ? weblogs : accounts} />
      </>
    );
  }
  const everybody = accounts.data.items;
  const rows = weblogs.data.items.flatMap((w) => (w.handle === undefined ? [] : [{ handle: w.handle, name: w.name ?? w.handle }]))
    .sort((a, b) => a.name.localeCompare(b.name));
  // A weblog deleted since it was ticked is no longer there to hand over.
  const handles = rows.map((w) => w.handle).filter((handle) => selected.has(handle));
  const people = everybody.filter(mayTakeOver);
  const chosen = [picked, me.data?.userName, people[0]?.userName].find((name) => people.some((a) => a.userName === name));
  const change = handover(everybody, handles, chosen ?? '', others);

  const toggle = (handle: string) => {
    const next = new Set(selected);
    if (!next.delete(handle)) {
      next.add(handle);
    }
    setSelected(next);
  };
  const ask = (event: React.FormEvent) => {
    event.preventDefault();
    save.reset();
    setMessages([]);
    if (change.gains.length === 0 && change.loses.length === 0) {
      setMessages([t('weblogAccess.nothing')]);
    } else {
      setConfirming(true);
    }
  };
  const apply = async (userName: string) => {
    const outcome = await save.run(userName, handles, others);
    setConfirming(false);
    if (outcome.ok) {
      setSelected(new Set());
      setMessages([t('weblogAccess.done', userName)]);
    }
  };

  return (
    <section id="weblogAccess">
      <ProblemBanner messages={messages} error={save.error} />
      <p className="form-text">{t('weblogAccess.intro')}</p>

      <form className="d-flex flex-wrap align-items-end gap-2 mb-3" id="handoverForm" onSubmit={ask}>
        <div>
          <label htmlFor="handoverAccount" className="form-label">{t('weblogAccess.account')}</label>
          <select className="form-select" id="handoverAccount" value={chosen} onChange={(event) => { setPicked(event.target.value); }}>
            {people.map((a) => <option key={a.userName} value={a.userName}>{a.userName}</option>)}
          </select>
        </div>
        <div>
          <label htmlFor="handoverOthers" className="form-label">{t('weblogAccess.others')}</label>
          <select className="form-select" id="handoverOthers" value={others}
                  onChange={(event) => { setOthers(event.target.value as Others); }}>
            <option value="KEEP">{t('weblogAccess.others.keep')}</option>
            <option value="AUTHOR">{t('weblogAccess.others.author')}</option>
            <option value="REMOVE">{t('weblogAccess.others.remove')}</option>
          </select>
        </div>
        <button type="submit" className="btn btn-primary" id="handoverButton"
                disabled={handles.length === 0 || chosen === undefined || save.pending}>{t('weblogAccess.apply')}</button>
        <span className="form-text" id="handoverCount" aria-live="polite">
          {handles.length === 0 ? t('weblogAccess.selectFirst') : t('selection.count', handles.length)}
        </span>
      </form>

      <div className="table-responsive">
        <table className="pressroomtable table" id="weblogAccessTable">
          <thead>
            <tr>
              <th scope="col">
                <input type="checkbox" className="form-check-input" id="weblogAccessAll" aria-label={t('weblogAccess.selectAll')}
                       checked={rows.length > 0 && handles.length === rows.length}
                       onChange={(event) => { setSelected(new Set(event.target.checked ? rows.map((w) => w.handle) : [])); }} />
              </th>
              <th scope="col">{t('userWeblogs.weblog')}</th>
              <th scope="col">{t('weblogAccess.admins')}</th>
              <th scope="col">{t('weblogAccess.members')}</th>
            </tr>
          </thead>
          <tbody>
            {rows.map((weblog) => {
              const holders = holdersOf(everybody, weblog.handle);
              const admins = holders.filter((h) => h.permission === 'ADMIN');
              return (
                <tr key={weblog.handle} data-weblog={weblog.handle}>
                  <td>
                    <input type="checkbox" className="form-check-input" checked={selected.has(weblog.handle)}
                           aria-label={t('weblogAccess.select', weblog.name)} onChange={() => { toggle(weblog.handle); }} />
                  </td>
                  <td>
                    <Link to={`/weblogs/${encodeURIComponent(weblog.handle)}`}>{weblog.name}</Link>
                    <br /><span className="data">{weblog.handle}</span>
                  </td>
                  <td>
                    <Names holders={admins} />
                    {admins.some((h) => h.account.enabled && h.account.kind === 'PERSON') ? null
                      : <div className="account-note">{t('weblogAccess.noAdmin')}</div>}
                  </td>
                  <td><Names holders={holders.filter((h) => h.permission !== 'ADMIN')} /></td>
                </tr>
              );
            })}
          </tbody>
        </table>
      </div>

      {!confirming || chosen === undefined ? null : (
        <ConfirmDialog title={t('weblogAccess.confirm', chosen)} confirmLabel={t('weblogAccess.apply')}
                       tone={change.loses.length === 0 ? 'primary' : 'danger'} pending={save.pending}
                       onCancel={() => { setConfirming(false); }} onConfirm={() => { void apply(chosen); }}>
          <ul>
            {change.gains.length === 0 ? null : <li>{t('weblogAccess.confirm.gains', chosen, change.gains.join(', '))}</li>}
            {change.loses.map((other) => (
              <li key={other.userName}>
                {t(others === 'REMOVE' ? 'weblogAccess.confirm.removed' : 'weblogAccess.confirm.author', other.userName, other.handles.join(', '))}
              </li>
            ))}
          </ul>
        </ConfirmDialog>
      )}
    </section>
  );
}
