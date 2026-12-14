import { useT } from '../../i18n/messages';
import { Row, idFor, type SettingsFormApi } from './form';

/** The listmonk list the subscribe form posts to, and what readers get meanwhile. */
export function NewsletterSection({ form, note }: { form: SettingsFormApi; note: string }) {
  const t = useT();
  return (
    <>
      <h2 className="section-head" id="settings-newsletter">{t('websiteSettings.newsletterSettings')}</h2>
  <Row id={idFor('newsletterListUuid')} label={t('websiteSettings.newsletterListUuid')}
           help={(
             <>
               <div className="form-text">{t('websiteSettings.newsletterListUuid.tip')}</div>
               <div className="form-text" id="subscribe-form-status">{note}</div>
             </>
           )}>
        <input type="text" size={40} maxLength={64} {...form.bind('newsletterListUuid')} />{form.field('newsletterListUuid')}
      </Row>
    </>
  );
}
