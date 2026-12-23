import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useEffect, useMemo, useState, type FormEvent } from 'react';
import { Link, useParams } from 'react-router';
import { call } from '../api/client';
import { ApiError } from '../api/problem';
import { useMeta, useRelatedBlogCandidates, useWeblog, useWeblogBusinesses, useWeblogOptions, useWeblogPages } from '../api/queries';
import type { components } from '../api/schema';
import { ConflictPanel, conflictVersion } from '../components/ConflictPanel';
import { ProblemBanner } from '../components/ProblemBanner';
import { Rich, escapeArg } from '../components/Rich';
import { useApi, useBoot } from '../context';
import { FieldFeedback, FormProblem } from '../forms/FormProblem';
import { inFormWords } from '../forms/formWords';
import { useFieldErrors } from '../forms/useFieldErrors';
import { PageTitle } from '../frame/PageTitle';
import { useT } from '../i18n/messages';
import { BusinessSection } from './settings/BusinessSection';
import { CustomDomainSection } from './settings/CustomDomainSection';
import { FrontDoorFields } from './settings/FrontDoorFields';
import { GeneralSection } from './settings/GeneralSection';
import { buildPatch, idFor, valuesOf, type SettingsFormApi, type Values } from './settings/form';
import { LanguageSection } from './settings/LanguageSection';
import { LookSection } from './settings/LookSection';
import { NewsletterSection } from './settings/NewsletterSection';
import { RelatedBlogsField } from './settings/RelatedBlogsField';
import { useLeavePrompt } from '../lib/useLeavePrompt';
import { invalidateMe, invalidateWeblogList } from '../api/invalidate';
import { PendingLine, retryOf } from '../components/QueryBoundary';

/*
 * Message keys built at run time, listed whole for MessageKeyTest:
 * websiteSettings.subscribeForm.on, websiteSettings.subscribeForm.offNoList,
 * websiteSettings.subscribeForm.offNotConfigured, websiteSettings.placeLat.invalid,
 * websiteSettings.placeLng.invalid.
 */
type WeblogView = components['schemas']['WeblogView'];
type WeblogPatch = components['schemas']['WeblogPatch'];

export { buildPatch, valuesOf };

const SECTIONS = [['settings-general', 'websiteSettings.generalSettings'],
  ['settings-sitelook', 'weblogSettings.site.title'],
  ['settings-language', 'websiteSettings.languageSettings'],
  ['settings-newsletter', 'websiteSettings.newsletterSettings'],
  ['settings-business', 'websiteSettings.businessSettings'],
  ['settings-customdomain', 'websiteSettings.customDomainSettings']] as const;

/** Highlights the section whose heading is in the top 30% of the viewport (an IntersectionObserver, if there is one). */
function useCurrentSection(): string {
  const [current, setCurrent] = useState<string>(SECTIONS[0][0]);
  useEffect(() => {
    if (typeof IntersectionObserver === 'undefined') {
      return undefined;
    }
    const inBand = new Map<string, boolean>();
    const observer = new IntersectionObserver((entries) => {
      for (const entry of entries) {
        inBand.set(entry.target.id, entry.isIntersecting);
      }
      const first = SECTIONS.find(([id]) => inBand.get(id) === true);
      if (first !== undefined) {
        setCurrent(first[0]);
      }
    }, { rootMargin: '0px 0px -70% 0px' });
    for (const [id] of SECTIONS) {
      const head = document.getElementById(id);
      if (head !== null) {
        observer.observe(head);
      }
    }
    return () => { observer.disconnect(); };
  }, []);
  return current;
}

/** The website settings screen: WeblogConfig.jsp on /api/v1 (PATCH sends only what changed). */
export function WeblogSettings() {
  const t = useT();
  const handle = useParams()['handle'];
  const weblog = useWeblog(handle);
  return (
    <>
      <PageTitle>{t('websiteSettings.title')}</PageTitle>
      {weblog.error !== null ? <ProblemBanner error={weblog.error} onRetry={retryOf(weblog)} /> : null}
      <PendingLine query={weblog} />
      {weblog.data !== undefined && handle !== undefined
        ? <SettingsForm key={handle} handle={handle} weblog={weblog.data} /> : null}
    </>
  );
}

function SettingsForm({ handle, weblog }: { handle: string; weblog: WeblogView }) {
  const t = useT();
  const api = useApi();
  const boot = useBoot();
  const queries = useQueryClient();
  const meta = useMeta();
  const options = useWeblogOptions();
  const pages = useWeblogPages(handle === boot.site.siteSpaceHandle ? undefined : handle);
  const businesses = useWeblogBusinesses(handle);
  // The site space is not a blog: it names no related blogs, so it asks for none.
  const relatedCandidates = useRelatedBlogCandidates(handle === boot.site.siteSpaceHandle ? undefined : handle);
  const [saved, setSaved] = useState<WeblogView>(weblog);
  const [values, setValues] = useState<Values>(() => valuesOf(weblog));
  const [message, setMessage] = useState<string[]>([]);
  const [local, setLocal] = useState<ApiError | null>(null);
  const section = useCurrentSection();

  const save = useMutation({
    mutationFn: (patch: WeblogPatch) => call(api.PATCH('/v1/weblogs/{handle}', {
      params: { path: { handle } }, body: patch
    })),
    onSuccess: (view) => {
      setSaved(view);
      setValues(valuesOf(view));
      setMessage([t('websiteSettings.savedChanges')]);
      queries.setQueryData(['weblog', handle], view);
      void invalidateMe(queries);
      void invalidateWeblogList(queries);
    },
    onError: () => { setMessage([]); }
  });

  // A stale save: re-read the weblog and show it, dropping what was typed.
  const loadTheirs = useMutation({
    mutationFn: () => call(api.GET('/v1/weblogs/{handle}', { params: { path: { handle } } })),
    onSuccess: (view) => {
      save.reset();
      setLocal(null);
      setSaved(view);
      setValues(valuesOf(view));
      setMessage([t('conflict.loaded')]);
      queries.setQueryData(['weblog', handle], view);
    }
  });

  const leave = useLeavePrompt(buildPatch(valuesOf(saved), values) !== null);
  const error = useMemo(() => local ?? inFormWords(save.error ?? loadTheirs.error, t, { name: t('websiteSettings.websiteTitle') },
    {
      'email.invalid': t('personForm.error.email'), 'newsletterAuto.noList': t('websiteSettings.newsletterAuto.noList'),
      'newsletterAuto.notConfigured': t('websiteSettings.newsletterAuto.notConfigured'),
      'newsletterAuto.noPostalAddress': t('websiteSettings.newsletterAuto.noAddress')
    }), [local, save.error, loadTheirs.error, t]);
  const currentVersion = conflictVersion(error, 'weblog.changed');
  const fields = useFieldErrors(error, idFor);
  const set = <K extends keyof Values>(key: K, value: Values[K]) => { setValues((v) => ({ ...v, [key]: value })); };
  const form: SettingsFormApi = {
    values,
    set,
    bind: (key, baseClass = 'form-control') => ({
      ...fields.props(key, baseClass),
      ...fields.describedBy(key),
      name: `bean.${key}`,
      value: values[key] as string,
      onChange: (e: { target: { value: string } }) => { set(key, e.target.value as never); }
    }),
    flag: (key) => fields.props(key, 'form-check-input'),
    field: (key) => <FieldFeedback id={idFor(key)} message={fields.message(key)} />
  };

  const businessList = businesses.data?.items;
  const businessesUnavailable = businesses.isError;
  const frontPages = (pages.data ?? []).filter((p) => p.status === 'PUBLISHED');
  const frontPagesUnavailable = pages.isError;
  // A failed re-read keeps the list it had; only a list never loaded is unavailable.
  const relatedUnavailable = relatedCandidates.isError && relatedCandidates.data === undefined;
  // A chosen page that is a draft or in the trash is still the setting (the footer falls back meanwhile):
  // show it, marked, rather than a select that claims "none" while the stored value says otherwise.
  // A page in the trash is not in the live page list at all: it is marked as such, never shown by its raw id.
  // Undefined: nothing to mark (none chosen, a published page, or the list not loaded yet).
  const stalePrivacy = pages.data === undefined || values.privacyPage === ''
    || frontPages.some((p) => p.id === values.privacyPage)
    ? undefined : pages.data.find((p) => p.id === values.privacyPage)?.title ?? null;
  // The address readers reach the weblog at is the server's to say (custom domain, virtual host, site url).
  const absolute = saved.absoluteUrl;
  // The site space is the hidden weblog for the site's own pages: it has no front door to choose.
  const siteSpace = handle === boot.site.siteSpaceHandle;
  const maxEntries = meta.data?.maxEntriesPerPage;

  // The version the form was read with rides along (omitted only when the server sent none), so a save over
  // someone else's change is refused instead of overwriting it; Save mine anyway sends the stored one.
  const send = (patch: WeblogPatch, expectedVersion: string | undefined) => {
    save.mutate(expectedVersion === undefined ? patch : { ...patch, expectedVersion });
  };

  const submit = (event: FormEvent) => {
    event.preventDefault();
    setLocal(null);
    setMessage([]);
    const lat = values.placeLat.trim();
    const lng = values.placeLng.trim();
    // Not a number is a refusal of its own, caught here: Number('x') would reach the API as null.
    for (const [key, raw] of [['placeLat', lat], ['placeLng', lng]] as const) {
      if (raw !== '' && Number.isNaN(Number(raw))) {
        setLocal(new ApiError(400, `${key}.invalid`, '', [{ field: key, message: t(`websiteSettings.${key}.invalid`) }]));
        return;
      }
    }
    const patch = buildPatch(valuesOf(saved), values);
    if (patch === null) {
      // Nothing to send, and nothing refused now: an earlier refusal no longer describes the form.
      save.reset();
      setMessage([t('websiteSettings.savedChanges')]);
      return;
    }
    send(patch, saved.version);
  };

  // What readers get is about the stored blog, never about what is typed but not yet saved.
  const subscribeNote = t(`websiteSettings.subscribeForm.${saved.subscribeForm ?? 'offNoList'}`);

  return (
    <>
      {leave.dialog}
      <p className="subtitle"><Rich text={t('websiteSettings.subtitle', escapeArg(handle))} /></p>
      {message.length > 0 ? <ProblemBanner messages={message} /> : null}
      {currentVersion === undefined
        ? <FormProblem error={error} controls={(f) => document.getElementById(idFor(f)) !== null} />
        : (
          <ConflictPanel message={t('conflict.weblog')} busy={save.isPending || loadTheirs.isPending}
                         onLoadTheirs={() => { loadTheirs.mutate(); }}
                         onOverwrite={() => {
                           const patch = buildPatch(valuesOf(saved), values);
                           if (patch === null) {
                             // My edits equal the stored values: nothing to overwrite with, so the conflict is over.
                             save.reset();
                             setLocal(null);
                           } else {
                             send(patch, currentVersion);
                           }
                         }} />
        )}
      {businessesUnavailable ? <ProblemBanner errors={[t('websiteSettings.business.listUnavailable')]} /> : null}
      {!siteSpace && frontPagesUnavailable ? <ProblemBanner errors={[t('weblogSettings.frontDoor.unavailable')]} /> : null}
      {!siteSpace && relatedUnavailable
        ? <ProblemBanner errors={[t('weblogSettings.relatedBlogs.listUnavailable')]} /> : null}
      <form className="settings-grid form-stacked" onSubmit={submit} noValidate>
        <div>
          <GeneralSection form={form} absolute={absolute} maxEntries={maxEntries} relatedBlogs={siteSpace ? null : (
            <RelatedBlogsField form={form} candidates={relatedCandidates.data} unavailable={relatedUnavailable}
                               stored={saved.relatedBlogs ?? []} error={fields.message('relatedBlogs')} />
          )} />
          {siteSpace || frontPagesUnavailable ? null : <FrontDoorFields form={form} frontPages={frontPages} stalePrivacy={stalePrivacy} />}
          <LookSection form={form} handle={handle} theme={saved.theme} fieldProps={(key, base) => fields.props(key, base)} />
          <LanguageSection form={form} locales={options.data?.locales ?? []} timeZones={options.data?.timeZones ?? []} />
          <NewsletterSection form={form} note={subscribeNote} />
          <BusinessSection form={form} businesses={businessList ?? []} unavailable={businessesUnavailable} />
          <CustomDomainSection form={form} customDomain={saved.customDomain} outsideZone={saved.customDomainOutsideCertZone === true} />
        </div>

        <aside className="settings-rail">
          <div className="rail-box settings-rail-index">
            <h2 className="section-head">{t('websiteSettings.sections')}</h2>
            <nav className="section-index" id="settingsSectionIndex" aria-label={t('websiteSettings.sections')}>
              {SECTIONS.map(([id, key]) => (
                <a key={id} href={`#${id}`} className={section === id ? 'is-current' : undefined}>{t(key)}</a>
              ))}
            </nav>
          </div>
          <div className="rail-box">
            <button type="submit" className="btn btn-primary w-100" disabled={save.isPending}>
              {t('websiteSettings.button.update')}
            </button>
          </div>
          <div className="rail-box">
            <Link className="delete-link" to={`/weblogs/${encodeURIComponent(handle)}/remove`}>
              {t('websiteSettings.button.remove')}
            </Link>
          </div>
        </aside>
      </form>
    </>
  );
}
