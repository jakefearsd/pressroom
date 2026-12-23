import { useState } from 'react';
import { Link } from 'react-router';
import { DateTime } from '../../components/DateTime';
import { useT, type Translate } from '../../i18n/messages';
import { useAccounts, type AccountOverview } from '../../api/peopleQueries';
import { groupOf, IDLE_DAYS, notesOn, reachOf } from './accounts';
import { roleLabel } from './tokens';

/** How many weblogs a line names before it counts the rest. */
const NAMED = 4;

/** What signs the account in, as words: an agent has tokens only. */
export function signInWords(account: AccountOverview, provider: string, t: Translate): string {
  const tokens = account.tokens.length === 0 ? [] : [t('userList.signIn.tokens', account.tokens.length)];
  if (account.kind === 'AGENT') {
    return tokens[0] ?? t('userList.signIn.noToken');
  }
  const ways = [
    ...(account.password ? [t('userList.signIn.password')] : []),
    ...(account.publicSignIn ? [provider] : []),
    ...(account.staffSignIn ? [t('userList.signIn.staff')] : [])
  ];
  return [...(ways.length === 0 ? [t('userList.signIn.none')] : ways), ...tokens].join(' \u00B7 ');
}

/** What the account can manage, as words. */
export function reachWords(account: AccountOverview, t: Translate): string {
  const reach = reachOf(account);
  switch (reach.kind) {
    case 'all': return t('userList.reach.all');
    case 'disabled': return t('userList.reach.disabled');
    case 'comments': return t('userList.reach.comments');
    case 'noToken': return t('userList.reach.noToken');
    case 'none': return t('userList.reach.none');
    case 'weblogs': return [...reach.handles.slice(0, NAMED),
      ...(reach.handles.length > NAMED ? [t('userList.reach.more', reach.handles.length - NAMED)] : [])].join(', ');
  }
}

/** What is worth an administrator's look, one line each. */
export function AccountNotes({ account }: { account: AccountOverview }) {
  const t = useT();
  const [now] = useState(() => Date.now());
  return (
    <>
      {notesOn(account, now).map((note) => {
        const text = note.kind === 'tokenForever' ? t('userList.note.tokenForever', note.label)
          : note.kind === 'agentAdmin' ? t('userList.note.agentAdmin')
            : note.kind === 'adminNoPassword' ? t('userList.note.adminNoPassword') : t('userList.note.idle', IDLE_DAYS);
        return <div className="account-note" key={text}>{text}</div>;
      })}
    </>
  );
}

function groupWord(account: AccountOverview, t: Translate): string {
  switch (groupOf(account)) {
    case 'admins': return t('userList.role.siteAdmin');
    case 'authors': return t('userList.role.author');
    case 'agents': return t('userList.kind.agent');
    case 'readers': return t('userList.role.reader');
  }
}

/** The top of an account's page: what it is, how it gets in and what it can manage. Nothing until that is known. */
export function AccountSummary({ userName }: { userName: string }) {
  const t = useT();
  const accounts = useAccounts();
  const account = accounts.data?.items.find((a) => a.userName === userName);
  if (account === undefined) {
    return null;
  }
  const provider = accounts.data?.publicSignInLabel ?? '';
  return (
    <section id="accountSummary" className="account-summary">
      <p>
        {t('accountSummary.line', groupWord(account, t), signInWords(account, provider, t), reachWords(account, t))}
      </p>
      <p className="form-text">
        {account.created === undefined ? null : <>{t('accountSummary.created')} <DateTime value={account.created} />. </>}
        {t('userList.column.lastActive')}: {account.lastActive === undefined ? t('userList.lastActive.never') : <DateTime value={account.lastActive} />}.
      </p>
      <AccountNotes account={account} />
      {account.kind === 'AGENT' || account.tokens.length === 0 ? null : (
        <ul className="form-text" id="accountTokens">
          {account.tokens.map((token) => (
            <li key={token.id}>
              {t('accountSummary.token', token.label ?? '', roleLabel(token.scopeRole, t), token.scopeWeblog ?? t('apiTokens.weblog.all'))}
              {' '}{t('apiTokens.expiry')}: {token.expiresAt === undefined ? t('apiTokens.expiry.never') : <DateTime value={token.expiresAt} />}
            </li>
          ))}
        </ul>
      )}
      {account.tokens.length === 0 ? null : <p className="form-text"><Link to="/admin/tokens">{t('accountSummary.tokens.manage')}</Link></p>}
    </section>
  );
}
