import { useQueryClient } from '@tanstack/react-query';
import { useMemo, useState } from 'react';
import { useLeavePrompt } from '../../lib/useLeavePrompt';
import { Link, useNavigate } from 'react-router';
import { flashState } from '../../session/flash';
import { call } from '../../api/client';
import { ApiError } from '../../api/problem';
import { PasswordField } from '../../components/PasswordFields';
import { LoadingLine, retryFailed, stillLoading } from '../../components/QueryBoundary';
import { ProblemBanner } from '../../components/ProblemBanner';
import { useApi } from '../../context';
import { FieldFeedback, FormProblem } from '../../forms/FormProblem';
import { requiredProblem } from '../../forms/formWords';
import { useFieldErrors } from '../../forms/useFieldErrors';
import { PageTitle } from '../../frame/PageTitle';
import { useT, type Translate } from '../../i18n/messages';
import { useWeblogOptions } from '../../api/queries';
import { useProfile } from '../../api/peopleQueries';
import { useAction } from '../../lib/useAction';
import { browserStorage, countsMyVisits, setCountMyVisits } from '../../lib/staffDevice';
import { ConnectedSignIn, SignInResult } from './ConnectedSignIn';
import { inPersonWords } from './problemText';
import { invalidateMe, invalidateProfile } from '../../api/invalidate';

/** Request field -> control id (the JSP's). */
const CONTROL: Record<string, string> = { newPassword: 'passwordText' };
const controlId = (field: string) => CONTROL[field] ?? field;
/** The fields whose refusal is said beside their control: all this form has. */
const EXPLAINED: ReadonlySet<string> = new Set(['screenName', 'fullName', 'emailAddress', 'currentPassword', 'newPassword', 'passwordConfirm', 'locale', 'timeZone']);

/** A wrong current password sits on its field in the JSP's words; the SSO refusal is the JSP's too. */
function profileProblem(error: unknown, t: Translate): unknown {
  if (!(error instanceof ApiError)) {
    return error;
  }
  if (error.code === 'profile.currentPasswordWrong') {
    return new ApiError(error.status, error.code, '', [{ field: 'currentPassword', message: t('yourProfile.error.currentPassword') }]);
  }
  if (error.code === 'request.throttled') {
    return new ApiError(error.status, error.code, t('yourProfile.error.tooManyAttempts'), []);
  }
  return error.code === 'user.ssoBound'
    ? new ApiError(error.status, error.code, t('userSettings.error.ssoPassword'), error.fieldErrors) : inPersonWords(error, t);
}

/** Your profile (Profile.jsp): name, email, password, locale and time zone of the signed-in account. */
export function Profile() {
  const t = useT();
  const profile = useProfile();
  const options = useWeblogOptions();
  return (
    <>
      <PageTitle>{t('yourProfile.title')}</PageTitle>
      <SignInResult />
      {profile.data === undefined || options.data === undefined
        ? (
          <>
            <ProblemBanner error={profile.error ?? options.error} onRetry={retryFailed(profile, options)} />
            {stillLoading(profile, options) ? <LoadingLine /> : null}
          </>
        )
        : <ProfileForm profile={profile.data} options={options.data} />}
    </>
  );
}

function ProfileForm({ profile, options }: {
  profile: NonNullable<ReturnType<typeof useProfile>['data']>;
  options: NonNullable<ReturnType<typeof useWeblogOptions>['data']>;
}) {
  const t = useT();
  const api = useApi();
  const queries = useQueryClient();
  const navigate = useNavigate();
  const [form, setForm] = useState({
    screenName: profile.screenName ?? '', fullName: profile.fullName ?? '', emailAddress: profile.emailAddress ?? '',
    locale: profile.locale ?? '', timeZone: profile.timeZone ?? '', currentPassword: '', passwordText: '', passwordConfirm: ''
  });
  const [baseline] = useState(() => JSON.stringify(form));
  const leave = useLeavePrompt(JSON.stringify(form) !== baseline);
  // What the form refuses by itself, before a call: a missing field, or passwords that differ.
  const [unready, setUnready] = useState<ApiError | null>(null);
  const save = useAction(async () => {
    // The call a person can get wrong (the current password) goes first: a refusal then leaves the profile as it was.
    if (form.passwordText !== '') {
      await call(api.PUT('/v1/me/password', { body: { currentPassword: form.currentPassword, newPassword: form.passwordText } }));
    }
    await call(api.PATCH('/v1/me/profile', {
      body: { screenName: form.screenName, fullName: form.fullName, emailAddress: form.emailAddress,
        locale: form.locale, timeZone: form.timeZone }
    }));
    await invalidateProfile(queries);
    await invalidateMe(queries);
  });
  const error = useMemo(() => unready ?? profileProblem(save.error, t), [unready, save.error, t]);
  const fields = useFieldErrors(error, controlId);
  const set = (key: keyof typeof form, value: string) => { setForm((f) => ({ ...f, [key]: value })); };

  const submit = async () => {
    if (form.passwordText !== '' && form.passwordText !== form.passwordConfirm) {
      setUnready(new ApiError(400, 'client.passwordsNotSame', '', [{ field: 'passwordConfirm', message: t('yourProfile.passwordsNotSame') }]));
      return;
    }
    const missing = requiredProblem(t, [
      ['screenName', t('userSettings.screenname'), form.screenName],
      ['fullName', t('userSettings.fullname'), form.fullName],
      ['emailAddress', t('userSettings.email'), form.emailAddress]
    ]);
    setUnready(missing);
    if (missing !== null) {
      return;
    }
    if ((await save.run()).ok) {
      // The JSP redirected to the main menu (now the app home) with its "changes saved" message.
      leave.allowNext();
      void navigate('/', { state: flashState(t('generic.changes.saved')) });
    }
  };

  const row = (field: 'screenName' | 'fullName' | 'emailAddress', label: string, extra: { autoFocus?: boolean; max: number }) => (
    <div className="row mb-3">
      <label className="col-sm-3 col-form-label" htmlFor={field}>{label}</label>
      <div className="col-sm-9">
        <input type="text" {...fields.props(field, 'form-control')} name={field} maxLength={extra.max} value={form[field]}
               {...(extra.autoFocus === true ? { autoFocus: true } : {})} {...fields.describedBy(field)}
               onChange={(event) => { set(field, event.target.value); }} />
        <FieldFeedback id={field} message={fields.message(field)} />
      </div>
    </div>
  );

  return (
    <>
      {leave.dialog}
      <FormProblem error={error} controls={(field) => EXPLAINED.has(field)} />
      <p className="subtitle">{t('yourProfile.subtitle')}</p>
      <form className="form-stacked" noValidate onSubmit={(event) => { event.preventDefault(); void submit(); }}>
        <div className="row mb-3">
          <label className="col-sm-3 col-form-label" htmlFor="userName">{t('userSettings.username')}</label>
          <div className="col-sm-9">
            <input type="text" className="form-control" id="userName" name="userName" maxLength={30} readOnly
                   value={profile.userName} />
          </div>
        </div>
        {row('screenName', t('userSettings.screenname'), { autoFocus: true, max: 30 })}
        {row('fullName', t('userSettings.fullname'), { max: 255 })}
        {row('emailAddress', t('userSettings.email'), { max: 255 })}

        {profile.sso ? null : (
          <>
        <div className="row mb-3">
          <label className="col-sm-3 col-form-label" htmlFor="currentPassword">{t('yourProfile.currentPassword')}</label>
          <div className="col-sm-9">
            <PasswordField id="currentPassword" value={form.currentPassword} autoComplete="current-password"
                           problem={fields.message('currentPassword')} onChange={(v) => { set('currentPassword', v); }} />
            <div className="form-text" id="currentPasswordTip">{t('yourProfile.currentPassword.tip')}</div>
          </div>
        </div>
        <div className="row mb-3">
          <label className="col-sm-3 col-form-label" htmlFor="passwordText">{t('userSettings.password')}</label>
          <div className="col-sm-9">
            <PasswordField id="passwordText" value={form.passwordText} autoComplete="new-password"
                           problem={fields.message('newPassword')} onChange={(v) => { set('passwordText', v); }} />
          </div>
        </div>
        <div className="row mb-3">
          <label className="col-sm-3 col-form-label" htmlFor="passwordConfirm">{t('userSettings.passwordConfirm')}</label>
          <div className="col-sm-9">
            <PasswordField id="passwordConfirm" value={form.passwordConfirm} autoComplete="new-password"
                           matchWith={form.passwordText} problem={fields.message('passwordConfirm')}
                           onChange={(v) => { set('passwordConfirm', v); }} />
          </div>
        </div>
          </>
        )}

        <div className="row mb-3">
          <label className="col-sm-3 col-form-label" htmlFor="locale">{t('userSettings.locale')}</label>
          <div className="col-sm-9">
            <select {...fields.props('locale', 'form-select')} name="locale" value={form.locale}
                    onChange={(event) => { set('locale', event.target.value); }}>
              {options.locales.map((l) => <option key={l.id} value={l.id}>{l.name}</option>)}
            </select>
            <FieldFeedback id="locale" message={fields.message('locale')} />
          </div>
        </div>
        <div className="row mb-3">
          <label className="col-sm-3 col-form-label" htmlFor="timeZone">{t('userSettings.timeZone')}</label>
          <div className="col-sm-9">
            <select {...fields.props('timeZone', 'form-select')} name="timeZone" value={form.timeZone}
                    onChange={(event) => { set('timeZone', event.target.value); }}>
              {options.timeZones.map((z) => <option key={z} value={z}>{z}</option>)}
            </select>
            <FieldFeedback id="timeZone" message={fields.message('timeZone')} />
          </div>
        </div>

        <button type="submit" id="saveButton" className="btn btn-primary" disabled={save.pending}>{t('generic.save')}</button>
        {' '}<Link className="btn btn-secondary" to="/">{t('generic.cancel')}</Link>
      </form>

      <ConnectedSignIn />
      <CountMyVisits />

      <p className="mt-4">
        <Link to="/profile/tokens" id="profileTokensLink">{t('apiTokens.profile.link')}</Link>
      </p>
    </>
  );
}

/**
 * SA-42: a signed-in browser is left out of Umami (lib/staffDevice). This
 * switch counts it again, for this browser only; it is not part of the form,
 * so it takes effect at once and calls no API.
 */
function CountMyVisits() {
  const t = useT();
  const [counted, setCounted] = useState(() => countsMyVisits(browserStorage(window)));
  const [kept, setKept] = useState(true);
  return (
    <div className="form-check mt-4">
      <input type="checkbox" className="form-check-input" id="countMyVisits" checked={counted}
             aria-describedby="countMyVisitsTip"
             onChange={(event) => {
               const stored = setCountMyVisits(browserStorage(window), event.target.checked);
               setKept(stored);
               if (stored) {
                 setCounted(event.target.checked);
               }
             }} />
      <label className="form-check-label" htmlFor="countMyVisits">{t('yourProfile.countMyVisits')}</label>
      <div className="form-text" id="countMyVisitsTip">{t('yourProfile.countMyVisits.tip')}</div>
      {kept ? null : <div className="form-text text-danger" role="alert">{t('yourProfile.countMyVisits.failed')}</div>}
    </div>
  );
}
