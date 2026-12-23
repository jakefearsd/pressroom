import { useState } from 'react';
import { Link, useSearchParams } from 'react-router';
import { DateTime } from '../../components/DateTime';
import { EmptyState } from '../../components/EmptyState';
import { ProblemBanner } from '../../components/ProblemBanner';
import { useT } from '../../i18n/messages';
import { PageTitle } from '../../frame/PageTitle';
import { useAccounts, type AccountOverview } from '../../api/peopleQueries';
import { PendingLine, retryOf } from '../../components/QueryBoundary';
import { AccountNotes, reachWords, signInWords } from './AccountFacts';
import { groupOf, GROUPS, matching, notesOn, reachOf, type Group } from './accounts';
import { WeblogAccess } from './WeblogAccess';

/** Readers sign themselves up, so there may be many: this many are listed until the rest is asked for. */
export const READERS_SHOWN = 50;

type Tab = 'all' | 'people' | 'agents' | 'weblogs';
const TABS: readonly (readonly [Tab, string])[] = [
  ['all', 'userList.tab.all'], ['people', 'userList.tab.people'], ['agents', 'userList.tab.agents'], ['weblogs', 'userList.tab.weblogs']
];
const GROUP_TITLE: Record<Group, string> = {
  admins: 'userList.group.admins', authors: 'userList.group.authors', agents: 'userList.group.agents', readers: 'userList.group.readers'
};

function tabOf(params: URLSearchParams): Tab {
  const kind = params.get('kind');
  return params.get('view') === 'weblogs' ? 'weblogs' : kind === 'people' || kind === 'agents' ? kind : 'all';
}

function tabQuery(tab: Tab, q: string): Record<string, string> {
  return tab === 'weblogs' ? { view: 'weblogs' } : { ...(tab === 'all' ? {} : { kind: tab }), ...(q === '' ? {} : { q }) };
}

function AccountRow({ account, provider }: { account: AccountOverview; provider: string }) {
  const t = useT();
  const agent = account.kind === 'AGENT';
  const [now] = useState(() => Date.now());
  const noted = notesOn(account, now).length > 0;
  return (
    <>
      <tr {...(noted ? { className: 'account-noted' } : {})}>
        <td>
          <Link to={`/admin/${agent ? 'agents' : 'users'}/${encodeURIComponent(account.userName)}`}
                data-username={account.userName}>{account.screenName ?? account.userName}</Link>
          {account.enabled ? null : <>{' '}<span className="status-pill status-disabled">{t('userList.status.disabled')}</span></>}
          <br /><span className="data">{account.userName}</span>
        </td>
        <td>{signInWords(account, provider, t)}</td>
        <td>
          {reachWords(account, t)}
          {reachOf(account).kind === 'all' && account.weblogs.length > 0
            ? <div className="entry-meta">{t('userList.reach.member', account.weblogs.length)}</div> : null}
        </td>
        <td className="data">
          {account.lastActive === undefined
            ? <span className="text-muted">{t('userList.lastActive.never')}</span>
            : <DateTime value={account.lastActive} />}
        </td>
      </tr>
      {noted ? <tr data-notes-on={account.userName}><td colSpan={4}><AccountNotes account={account} /></td></tr> : null}
    </>
  );
}

/** The accounts by what they can do, administrators first. */
function AccountTable({ rows, provider }: { rows: AccountOverview[]; provider: string }) {
  const t = useT();
  const [everyReader, setEveryReader] = useState(false);
  return (
    <div className="table-responsive">
      <table className="pressroomtable table" id="userListTable">
        <thead>
          <tr>
            <th scope="col">{t('userList.column.account')}</th>
            <th scope="col">{t('userList.column.signIn')}</th>
            <th scope="col">{t('userList.column.reach')}</th>
            <th scope="col">{t('userList.column.lastActive')}</th>
          </tr>
        </thead>
        {GROUPS.map((group) => {
          const members = rows.filter((a) => groupOf(a) === group);
          const shown = group === 'readers' && !everyReader ? members.slice(0, READERS_SHOWN) : members;
          return members.length === 0 ? null : (
            <tbody key={group} id={`userListGroup-${group}`}>
              <tr className="account-group">
                <th scope="rowgroup" colSpan={4}>{t(GROUP_TITLE[group])} <span className="data">{members.length}</span></th>
              </tr>
              {shown.map((account) => <AccountRow key={account.userName} account={account} provider={provider} />)}
              {shown.length === members.length ? null : (
                <tr>
                  <td colSpan={4}>
                    <button type="button" className="btn btn-link p-0" id="userListAllReaders"
                            onClick={() => { setEveryReader(true); }}>{t('userList.readers.showAll', members.length)}</button>
                  </td>
                </tr>
              )}
            </tbody>
          );
        })}
      </table>
    </div>
  );
}

/**
 * Admin -> Users: every account by what it can do, with how it signs in, what it can manage and what needs a look;
 * and, on the Weblogs tab, who runs each weblog and handing weblogs over.
 */
export function UserList() {
  const t = useT();
  const [params, setParams] = useSearchParams();
  const tab = tabOf(params);
  const q = params.get('q') ?? '';
  const accounts = useAccounts();
  const rows = accounts.data === undefined || tab === 'weblogs' ? []
    : matching(accounts.data.items, tab === 'all' ? undefined : tab, q);

  return (
    <div id="userListPage">
      <PageTitle>{t('userAdmin.title.searchUser')}</PageTitle>
      <ProblemBanner error={accounts.error} onRetry={retryOf(accounts)} />
      <p className="subtitle">{t('userList.subtitle')}</p>

      <div className="d-flex flex-wrap gap-2 mb-3">
        <Link className="btn btn-primary btn-sm" id="newPersonLink" to="/admin/users/new">{t('userList.newPerson')}</Link>
        <Link className="btn btn-secondary btn-sm" id="newAgentLink" to="/admin/agents/new">{t('userList.newAgent')}</Link>
      </div>

      <nav className="nav nav-tabs mb-3" aria-label={t('userList.tabs')}>
        {TABS.map(([to, title]) => {
          const query = new URLSearchParams(tabQuery(to, q)).toString();
          return (
            <Link key={to} className={`nav-link${to === tab ? ' active' : ''}`}
                  id={`userListTab${to.charAt(0).toUpperCase()}${to.slice(1)}`}
                  to={`/admin/users${query === '' ? '' : `?${query}`}`}
                  {...(to === tab ? { 'aria-current': 'page' as const } : {})}>{t(title)}</Link>
          );
        })}
      </nav>

      {tab === 'weblogs' ? <WeblogAccess account={params.get('account') ?? undefined} /> : (
        <>
          <form className="d-flex flex-wrap gap-2 mb-3" id="userListFilterForm" key={q}
                onSubmit={(event) => {
                  event.preventDefault();
                  setParams(tabQuery(tab, String(new FormData(event.currentTarget).get('q') ?? '').trim()));
                }}>
            <label htmlFor="userListFilter" className="visually-hidden">{t('userList.filter')}</label>
            <input type="search" className="form-control" id="userListFilter" name="q" defaultValue={q}
                   placeholder={t('userList.filter')} />
            <button type="submit" className="btn btn-secondary" id="userListFilterSubmit">{t('userList.filter.apply')}</button>
          </form>

          {accounts.data === undefined ? <PendingLine query={accounts} />
            : rows.length > 0 ? <AccountTable rows={rows} provider={accounts.data.publicSignInLabel} />
              : <EmptyState title={t('userList.empty.title')} body={t('userList.empty.body')} />}
        </>
      )}
    </div>
  );
}
