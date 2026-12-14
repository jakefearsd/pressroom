import { useT } from '../../i18n/messages';
import { Row, idFor, type SettingsFormApi } from './form';

/** Locale and time zone. */
export function LanguageSection({ form, locales, timeZones }: {
  form: SettingsFormApi; locales: readonly { id?: string | undefined; name?: string | undefined }[]; timeZones: readonly string[];
}) {
  const t = useT();
  return (
    <>
      <h2 className="section-head" id="settings-language">{t('websiteSettings.languageSettings')}</h2>
  <Row id={idFor('locale')} label={t('createWebsite.locale')}>
        <select {...form.bind('locale', 'form-select')}>
          {(locales ?? []).map((l) => <option key={l.id} value={l.id}>{l.name}</option>)}
        </select>{form.field('locale')}
      </Row>
      <Row id={idFor('timeZone')} label={t('createWebsite.timezone')}>
        <select {...form.bind('timeZone', 'form-select')}>
          {(timeZones ?? []).map((z) => <option key={z} value={z}>{z}</option>)}
        </select>{form.field('timeZone')}
      </Row>
    </>
  );
}
