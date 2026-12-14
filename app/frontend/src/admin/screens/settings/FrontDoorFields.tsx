import { useT } from '../../i18n/messages';
import { Row, idFor, type SettingsFormApi } from './form';

interface PageRow { id?: string | undefined; title?: string | undefined }

/** The front door and the privacy page: published pages to choose from (a chosen draft or trashed page stays shown, marked). */
export function FrontDoorFields({ form, frontPages, stalePrivacy }: {
  form: SettingsFormApi; frontPages: readonly PageRow[]; stalePrivacy: string | null | undefined;
}) {
  const t = useT();
  return (
    <>
      <Row id={idFor('frontPage')} label={t('weblogSettings.frontDoor')}
           help={<div className="form-text">{t('weblogSettings.frontDoor.help')}</div>}>
        <select {...form.bind('frontPage', 'form-select')}>
          <option value="">{t('weblogSettings.frontDoor.postList')}</option>
          {frontPages.map((p) => <option key={p.id} value={p.id}>{p.title}</option>)}
        </select>{form.field('frontPage')}
      </Row>
      <Row id={idFor('privacyPage')} label={t('weblogSettings.privacyPage')}
           help={<div className="form-text">{t('weblogSettings.privacyPage.help')}</div>}>
        <select {...form.bind('privacyPage', 'form-select')}>
          <option value="">{t('weblogSettings.privacyPage.none')}</option>
          {stalePrivacy === undefined ? null : (
            <option value={form.values.privacyPage}>
              {stalePrivacy === null ? t('weblogSettings.privacyPage.trashed')
                : t('weblogSettings.privacyPage.stale', stalePrivacy)}
            </option>
          )}
          {frontPages.map((p) => <option key={p.id} value={p.id}>{p.title}</option>)}
        </select>{form.field('privacyPage')}
      </Row>
    </>
  );
}
