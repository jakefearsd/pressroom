import { useMemo, useState, type FormEvent } from 'react';
import type { ApiError } from '../../api/problem';
import { useMemberActions, useMembers, type MemberPermission, type MemberView } from '../../api/people';
import { useMeta } from '../../api/queries';
import { runBulk } from '../../lib/bulk';
import { useLeavePrompt } from '../../lib/useLeavePrompt';
import { ConfirmDialog } from '../../components/ConfirmDialog';
import { EmptyState } from '../../components/EmptyState';
import { Markup, markupArg } from '../../components/Markup';
import { ProblemBanner } from '../../components/ProblemBanner';
import { FieldFeedback, FormProblem } from '../../forms/FormProblem';
import { inFormWords, requiredProblem } from '../../forms/formWords';
import { useFieldErrors } from '../../forms/useFieldErrors';
import { PageTitle } from '../../frame/PageTitle';
import { useBoot } from '../../context';
import { useT } from '../../i18n/messages';
import { failureLine, useHandle } from '../people/shared';
import { PendingLine, retryOf } from '../../components/QueryBoundary';

type Choice = MemberPermission | 'REMOVE';

/** The table's house order: Administrator, Author, Limited. */
const LEVELS: readonly { value: MemberPermission; key: string }[] = [
  { value: 'ADMIN', key: 'memberPermissions.administrator' },
  { value: 'POST', key: 'memberPermissions.author' },
  { value: 'EDIT_DRAFT', key: 'memberPermissions.limited' }
];

export function Members() {
  const handle = useHandle();
  // Keyed: what was picked for one weblog's members is not another's.
  return <MembersBody key={handle} handle={handle} />;
}

function MembersBody({ handle }: { handle: string }) {
  const t = useT();
  const { user } = useBoot();
  const meta = useMeta();
  const members = useMembers(handle);
  const actions = useMemberActions(handle);
  const [userName, setUserName] = useState('');
  const [permission, setPermission] = useState<MemberPermission>('POST');
  const [picked, setPicked] = useState<Readonly<Record<string, Choice>>>({});
  const [confirming, setConfirming] = useState(false);
  const [notice, setNotice] = useState<string[]>([]);
  const [problems, setProblems] = useState<string[]>([]);
  const [saving, setSaving] = useState(false);
  const [unready, setUnready] = useState<ApiError | null>(null);
  const grantError = useMemo(() => unready ?? inFormWords(actions.grant.error, t, { userName: t('memberPermissions.userName') }),
    [unready, actions.grant.error, t]);
  const fields = useFieldErrors(grantError, (field) => (field === 'userName' ? 'grantUserName' : 'grantPermission'));

  const rows = members.data ?? [];
  const choiceOf = (m: MemberView): Choice => picked[m.userName] ?? m.permission;
  const changes = rows.filter((m) => choiceOf(m) !== m.permission);
  const removing = changes.filter((m) => picked[m.userName] === 'REMOVE');
  const leave = useLeavePrompt(changes.length > 0);
  const groupBlogging = meta.data?.features.groupBlogging === true;

  const grant = (event: FormEvent) => {
    event.preventDefault();
    setNotice([]);
    setProblems([]);
    const missing = requiredProblem(t, [['userName', t('memberPermissions.userName'), userName]]);
    setUnready(missing);
    if (missing !== null) {
      return;
    }
    const name = userName.trim();
    const already = rows.some((m) => m.userName === name);
    actions.grant.mutate({ userName: name, permission, already }, {
      onSuccess: (made) => {
        setUserName('');
        // What was picked for them in the table is overtaken by the level just set.
        setPicked((p) => Object.fromEntries(Object.entries(p).filter(([picked]) => picked !== made.userName)));
        const level = t(LEVELS.find((l) => l.value === made.permission)?.key ?? 'memberPermissions.limited');
        setNotice([t(already ? 'memberPermissions.memberLevelSet' : 'memberPermissions.memberAdded', made.userName, level)]);
      }
    });
  };

  const submit = (event: FormEvent) => {
    event.preventDefault();
    if (removing.length > 0) {
      setConfirming(true);
    } else {
      void saveAll();
    }
  };

  const saveAll = async () => {
    setConfirming(false);
    setNotice([]);
    setProblems([]);
    setUnready(null);
    if (changes.length === 0) {
      setNotice([t('memberPermissions.noneChanged')]);
      return;
    }
    const remaining = rows.filter((m) => choiceOf(m) === 'ADMIN');
    if (remaining.length === 0) {
      setProblems([t('memberPermissions.oneAdminRequired')]);
      return;
    }
    actions.grant.reset();
    setSaving(true);
    const failures: string[] = [];
    // Promotions to admin first: demoting the old admin before the new one exists would trip the last-admin rule.
    const phases = [changes.filter((m) => picked[m.userName] === 'ADMIN'), changes.filter((m) => picked[m.userName] !== 'ADMIN')];
    const done = { removed: 0, changed: 0 };
    for (const phase of phases) {
      const failed = await runBulk(phase, async (m) => {
        const to = picked[m.userName];
        if (to === 'REMOVE') {
          await actions.remove(m.userName);
          done.removed++;
        } else if (to !== undefined) {
          await actions.change(m.userName, to);
          done.changed++;
        }
      });
      failures.push(...failed.map((f) => failureLine(f.item.userName, f.error)));
    }
    await actions.refresh();
    setPicked({});
    setSaving(false);
    const said: string[] = [];
    if (done.removed > 0) {
      said.push(t('memberPermissions.membersRemoved', String(done.removed)));
    }
    if (done.changed > 0) {
      said.push(t('memberPermissions.membersChanged', String(done.changed)));
    }
    setNotice(said);
    setProblems(failures);
  };

  return (
    <>
      {leave.dialog}
      <PageTitle>{t('memberPermissions.title')}</PageTitle>
      <ProblemBanner messages={notice} errors={problems} error={members.error} onRetry={retryOf(members)} />
      <FormProblem error={grantError} controls={(field) => field === 'userName'} />
      <PendingLine query={members} />
      <p className="subtitle"><Markup text={t('memberPermissions.subtitle', markupArg(handle))} /></p>
      <p>{t('memberPermissions.description')}</p>

      {groupBlogging ? (
        <form className="d-flex flex-wrap align-items-end gap-2 mb-4" noValidate onSubmit={grant}>
          <div>
            <label htmlFor="grantUserName" className="form-label">{t('memberPermissions.userName')}</label>
            <input type="text" size={30} maxLength={255} value={userName} required
                   onChange={(e) => { setUserName(e.target.value); }}
                   {...fields.props('userName', 'form-control')} {...fields.describedBy('userName', 'grantUserName_help')} name="userName" />
          </div>
          <div>
            <label htmlFor="grantPermission" className="form-label">{t('yourWebsites.permission')}</label>
            <select value={permission} onChange={(e) => { setPermission(e.target.value as MemberPermission); }}
                    {...fields.props('permission', 'form-select')} name="permissionString">
              {LEVELS.map((level) => <option key={level.value} value={level.value}>{t(level.key)}</option>)}
            </select>
          </div>
          <button type="submit" className="btn btn-secondary" disabled={actions.grant.isPending}>
            {t('memberPermissions.add')}
          </button>
          {/* On lines of their own under the row, so the three controls keep one baseline. */}
          <FieldFeedback id="grantUserName" message={fields.message('userName')} />
          <div className="form-text w-100 mt-0" id="grantUserName_help">{t('memberPermissions.userName.help')}</div>
        </form>
      ) : null}

      <form id="memberPermissionsForm" onSubmit={submit}>
        {members.data !== undefined && rows.length === 0 ? (
          <EmptyState title={t('empty.members.title')} body={t('empty.members.body')} />
        ) : null}
        {rows.length > 0 ? (
          <>
            <div className="table-responsive">
              <table className="pressroomtable table table-striped">
                <thead>
                  <tr>
                    <th scope="col" className="pressroomtable" style={{ width: '20%' }}>{t('memberPermissions.userName')}</th>
                    {LEVELS.map((level) => (
                      <th key={level.value} scope="col" className="pressroomtable" style={{ width: '20%' }}>{t(level.key)}</th>
                    ))}
                    <th scope="col" className="pressroomtable" style={{ width: '20%' }}>{t('memberPermissions.remove')}</th>
                  </tr>
                </thead>
                <tbody>
                  {rows.map((m) => {
                    const self = m.userName === user.userName;
                    const options: { value: Choice; key: string; locked: boolean }[] = [
                      ...LEVELS.map((level) => ({ ...level, locked: self && level.value !== 'ADMIN' })),
                      { value: 'REMOVE', key: 'memberPermissions.remove', locked: self }
                    ];
                    return (
                      <tr key={m.userName}>
                        <td className="pressroomtable">
                          <span className="bi bi-person" aria-hidden="true" /> {m.userName}
                        </td>
                        {options.map((o) => (
                          <td key={o.value} className="pressroomtable">
                            <input type="radio" name={`perm-${m.userName}`} value={o.value} disabled={o.locked}
                                   checked={choiceOf(m) === o.value}
                                   aria-label={`${t(o.key)}: ${m.userName}`}
                                   onChange={() => { setPicked((p) => ({ ...p, [m.userName]: o.value })); }} />
                          </td>
                        ))}
                      </tr>
                    );
                  })}
                </tbody>
              </table>
            </div>
            <div className="control">
              <button type="submit" className="btn btn-primary" disabled={saving}>{t('generic.save')}</button>
            </div>
          </>
        ) : null}
      </form>
      {confirming ? (
        <ConfirmDialog title={t('memberPermissions.confirmRemove')} confirmLabel={t('memberPermissions.remove')}
                       onConfirm={() => { void saveAll(); }} onCancel={() => { setConfirming(false); }}>
          <ul className="mb-0">{removing.map((m) => <li key={m.userName}>{m.userName}</li>)}</ul>
        </ConfirmDialog>
      ) : null}
    </>
  );
}
