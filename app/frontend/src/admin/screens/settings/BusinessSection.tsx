import { useT } from '../../i18n/messages';
import { Row, idFor, type SettingsFormApi } from './form';

/** The business the weblog belongs to, and the place data the structured markup carries. */
export function BusinessSection({ form, businesses, unavailable }: {
  form: SettingsFormApi; businesses: readonly { id?: string | undefined; name?: string | undefined }[]; unavailable: boolean;
}) {
  const t = useT();
  return (
    <>
      <h2 className="section-head" id="settings-business">{t('websiteSettings.businessSettings')}</h2>
  <Row id={idFor('businessId')} label={t('websiteSettings.business')}
           help={<div className="form-text">{t('websiteSettings.business.tip')}</div>}>
        {unavailable ? (
          <select id={idFor('businessId')} className="form-select" disabled>
            <option>{form.values.businessId === '' ? t('websiteSettings.business.none') : t('websiteSettings.business.kept')}</option>
          </select>
        ) : (
          <select {...form.bind('businessId', 'form-select')}>
            <option value="">{t('websiteSettings.business.none')}</option>
            {businesses.map((b) => <option key={b.id} value={b.id}>{b.name}</option>)}
          </select>
        )}{form.field('businessId')}
      </Row>
      <Row id={idFor('placeType')} label={t('websiteSettings.placeType')}
           help={<div className="form-text">{t('websiteSettings.placeType.tip')}</div>}>
        <select {...form.bind('placeType', 'form-select')}>
          <option value="">{t('websiteSettings.placeType.none')}</option>
          <option value="LodgingBusiness">{t('websiteSettings.placeType.lodging')}</option>
        </select>{form.field('placeType')}
      </Row>
      <Row id={idFor('placeLocality')} label={t('websiteSettings.placeLocality')}>
        <input type="text" size={40} maxLength={128} {...form.bind('placeLocality')} />{form.field('placeLocality')}
      </Row>
      <Row id={idFor('placeRegion')} label={t('websiteSettings.placeRegion')}>
        <input type="text" size={40} maxLength={128} {...form.bind('placeRegion')} />{form.field('placeRegion')}
      </Row>
      <Row id={idFor('placeCountry')} label={t('websiteSettings.placeCountry')}
           help={<div className="form-text">{t('websiteSettings.placeCountry.tip')}</div>}>
        <input type="text" size={4} maxLength={2} {...form.bind('placeCountry')} />{form.field('placeCountry')}
      </Row>
      <Row id={idFor('placeLat')} label={t('websiteSettings.placeLat')}>
        <input type="text" size={40} maxLength={16} {...form.bind('placeLat')} />{form.field('placeLat')}
      </Row>
      <Row id={idFor('placeLng')} label={t('websiteSettings.placeLng')}>
        <input type="text" size={40} maxLength={16} {...form.bind('placeLng')} />{form.field('placeLng')}
      </Row>
      <Row id={idFor('bookingUrl')} label={t('websiteSettings.bookingUrl')}
           help={<div className="form-text">{t('websiteSettings.bookingUrl.tip')}</div>}>
        <input type="text" size={40} maxLength={255} {...form.bind('bookingUrl')} />{form.field('bookingUrl')}
      </Row>
    </>
  );
}
