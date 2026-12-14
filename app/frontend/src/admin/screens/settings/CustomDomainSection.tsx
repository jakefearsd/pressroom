import { useT } from '../../i18n/messages';
import { Row, idFor, type SettingsFormApi } from './form';

/** The custom domain, with the link to it and the certificate-zone warning. */
export function CustomDomainSection({ form, customDomain, outsideZone }: { form: SettingsFormApi; customDomain: string | undefined; outsideZone: boolean }) {
  const t = useT();
  return (
    <>
      <h2 className="section-head" id="settings-customdomain">{t('websiteSettings.customDomainSettings')}</h2>
  <Row id={idFor('customDomain')} label={t('websiteSettings.customDomain')}
           help={(
             <>
               <div className="form-text">{t('websiteSettings.customDomain.tip')}</div>
               {(customDomain ?? '') === '' ? null : (
                 <div className="form-text">
                   <a href={`https://${customDomain ?? ''}/`} target="_blank" rel="noopener noreferrer">
                     {`https://${customDomain ?? ''}/`}
                   </a>
                 </div>
               )}
               {outsideZone
                 ? <div className="form-text text-warning">{t('websiteSettings.customDomain.outsideZone')}</div> : null}
             </>
           )}>
        <input type="text" size={40} maxLength={255} {...form.bind('customDomain')} />{form.field('customDomain')}
      </Row>
    </>
  );
}
