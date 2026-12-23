import { useQueryClient } from '@tanstack/react-query';
import { useEffect, useMemo, useState } from 'react';
import { useSearchParams } from 'react-router';
import { call } from '../../api/client';
import { invalidateSignIns } from '../../api/invalidate';
import { useSignIns } from '../../api/peopleQueries';
import { ConfirmDialog } from '../../components/ConfirmDialog';
import { ProblemBanner } from '../../components/ProblemBanner';
import { retryFailed } from '../../components/QueryBoundary';
import { useApi, useBoot } from '../../context';
import { useT, type Translate } from '../../i18n/messages';
import { leaveFor } from '../../lib/leaveFor';
import { useAction } from '../../lib/useAction';

const PARAMETER = 'signin';

/** What connecting came to, in the words for it; undefined for anything the server never sends. */
function outcome(result: string | null, t: Translate): { ok: boolean; lines: string[] } | undefined {
  switch (result) {
    case 'connected': return { ok: true, lines: [t('yourProfile.signIn.result.connected')] };
    case 'merged': return { ok: true, lines: [t('yourProfile.signIn.result.merged')] };
    case 'taken': return { ok: false, lines: [t('yourProfile.signIn.result.taken')] };
    case 'failed': return { ok: false, lines: [t('yourProfile.signIn.result.failed')] };
    default: return undefined;
  }
}

/**
 * How connecting ended, from the address it came back to. Read once and then taken out of the
 * address, so that a reload or a bookmark does not say it again.
 */
export function SignInResult() {
  const t = useT();
  const [search, setSearch] = useSearchParams();
  const [result] = useState(() => search.get(PARAMETER));
  const present = search.has(PARAMETER);
  useEffect(() => {
    if (present) {
      setSearch((now) => {
        now.delete(PARAMETER);
        return now;
      }, { replace: true });
    }
  }, [present, setSearch]);
  const ended = useMemo(() => outcome(result, t), [result, t]);
  if (ended === undefined) {
    return null;
  }
  return ended.ok ? <ProblemBanner messages={ended.lines} /> : <ProblemBanner errors={ended.lines} />;
}

/**
 * The provider sign-in a password account may use as well: the staff one for an administrator, the
 * public one for anyone else, as the server decides. Connecting leaves for the provider, once the server has
 * let this session start: a link alone would let any other page start it.
 */
export function ConnectedSignIn() {
  const t = useT();
  const api = useApi();
  const queries = useQueryClient();
  const { contextPath } = useBoot();
  const signIns = useSignIns();
  const [asking, setAsking] = useState(false);
  const offered = signIns.data?.offered;
  const connect = useAction(async () => {
    await call(api.POST('/v1/me/sign-ins'));
    leaveFor(`${contextPath}/pressroom-ui/sso/start?connect=1`);
  });
  const disconnect = useAction(async () => {
    if (offered) {
      await call(api.DELETE('/v1/me/sign-ins/{kind}', { params: { path: { kind: offered } } }));
    }
    await invalidateSignIns(queries);
  });
  if (signIns.data === undefined) {
    return signIns.error ? <ProblemBanner error={signIns.error} onRetry={retryFailed(signIns)} /> : null;
  }
  if (!offered) {
    return null;
  }
  const staff = offered === 'staff';
  const provider = signIns.data.label ?? '';
  return (
    <section className="mt-4" aria-labelledby="signInHeading">
      <h2 className="section-head" id="signInHeading">{t('yourProfile.signIn.title')}</h2>
      <ProblemBanner error={connect.error ?? disconnect.error} />
      {signIns.data.connected ? (
        <>
          <p>{staff ? t('yourProfile.signIn.staff.connected') : t('yourProfile.signIn.public.connected', provider)}</p>
          <button type="button" className="btn btn-secondary" id="disconnectSignIn" onClick={() => { setAsking(true); }}>
            {t('yourProfile.signIn.disconnect')}
          </button>
        </>
      ) : (
        <>
          <p className="form-text" id="signInMergeNotice">{t('yourProfile.signIn.mergeNotice')}</p>
          <button type="button" className="btn btn-secondary" id="connectSignIn" aria-describedby="signInMergeNotice"
                  disabled={connect.pending} onClick={() => { void connect.run(); }}>
            {staff ? t('yourProfile.signIn.staff.connect') : t('yourProfile.signIn.public.connect', provider)}
          </button>
        </>
      )}
      {asking ? (
        <ConfirmDialog confirmLabel={t('yourProfile.signIn.disconnect')} pending={disconnect.pending}
                       title={staff ? t('yourProfile.signIn.staff.disconnect.confirm')
                         : t('yourProfile.signIn.public.disconnect.confirm', provider)}
                       onCancel={() => { setAsking(false); }}
                       onConfirm={() => { void disconnect.run().then(() => { setAsking(false); }); }}>
          {signIns.data.disconnectsStaff ? <p>{t('yourProfile.signIn.disconnect.staffToo')}</p> : null}
          {signIns.data.disconnectsPublic ? <p>{t('yourProfile.signIn.disconnect.publicToo')}</p> : null}
          {t('yourProfile.signIn.disconnect.detail')}
        </ConfirmDialog>
      ) : null}
    </section>
  );
}
