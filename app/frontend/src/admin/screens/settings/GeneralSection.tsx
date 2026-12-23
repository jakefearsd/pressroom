import type { ReactNode } from 'react';
import { useCopy } from '../../lib/useCopy';
import { useBoot } from '../../context';
import { useT } from '../../i18n/messages';
import { Check, Row, idFor, type SettingsFormApi } from './form';

/**
 * Identity and behaviour of the weblog: address, title, tagline, copyright, contact, paging, switches, ordering and
 * width. `relatedBlogs` (the related-blogs field, or nothing on the site space) follows "more from the site", which
 * it depends on.
 */
export function GeneralSection({ form, absolute, maxEntries, relatedBlogs }: {
  form: SettingsFormApi; absolute: string | undefined; maxEntries: number | undefined; relatedBlogs?: ReactNode;
}) {
  const t = useT();
  const { contextPath } = useBoot();
  const { copy, copied, note: copyNote } = useCopy();
  return (
    <>
      <h2 className="section-head" id="settings-general">{t('websiteSettings.generalSettings')}</h2>
      {absolute === undefined ? null : (
      <div className="row mb-3">
        <span className="col-sm-3 col-form-label">{t('websiteSettings.weblogUrl')}</span>
        <div className="col-sm-9">
          <a id="weblogAbsoluteUrl" href={absolute} target="_blank" rel="noopener noreferrer">{absolute}</a>{' '}
          <button className={`btn btn-secondary btn-sm clipbutton${copied() ? ' copied' : ''}`} type="button"
                  aria-label={t('generic.copyToClipboard')}
                  onClick={() => { copy(absolute); }}>
            <img src={`${contextPath}/pressroom-ui/images/clippy.svg`} alt="" style={{ width: '0.9em', height: '0.9em' }} />
          </button>
          {copyNote}
        </div>
      </div>
      )}

      <Row id={idFor('name')} label={t('websiteSettings.websiteTitle')}>
        <input type="text" size={30} maxLength={255} {...form.bind('name')} />{form.field('name')}
      </Row>
      <Row id={idFor('tagline')} label={t('generic.tagline')}>
        <input type="text" size={30} maxLength={255} {...form.bind('tagline')} />{form.field('tagline')}
      </Row>
      <Row id={idFor('copyright')} label={t('websiteSettings.copyright')}
           help={<div className="form-text">{t('websiteSettings.copyright.tip')}</div>}>
        <input type="text" size={30} maxLength={255} {...form.bind('copyright')} />{form.field('copyright')}
      </Row>
      <Row id={idFor('icon')} label={t('websiteSettings.icon')}>
        <input type="text" size={30} maxLength={255} {...form.bind('icon')} />{form.field('icon')}
      </Row>
      <Row id={idFor('about')} label={t('websiteSettings.about')}>
        <textarea rows={3} cols={40} {...form.bind('about')} />{form.field('about')}
      </Row>
      <Row id={idFor('emailAddress')} label={t('websiteSettings.emailAddress')}>
        <input type="email" size={30} maxLength={255} {...form.bind('emailAddress')} />{form.field('emailAddress')}
      </Row>
      <Row id={idFor('entryDisplayCount')} label={t('websiteSettings.entryDisplayCount')}
           help={maxEntries === undefined ? undefined
             : <div className="form-text">{t('websiteSettings.entryDisplayCount.tip', maxEntries)}</div>}>
        <input type="number" min={1} max={maxEntries} size={4} {...form.bind('entryDisplayCount')} />{form.field('entryDisplayCount')}
      </Row>

      <Check name="bean.active" checked={form.values.active} onChange={(v) => { form.set('active', v); }} label={t('websiteSettings.active')} />
      <Check name="bean.commentsEnabled" checked={form.values.commentsEnabled} onChange={(v) => { form.set('commentsEnabled', v); }}
             label={t('weblogSettings.commentsEnabled')} />
      <Check name="bean.commentNotify" checked={form.values.commentNotify} onChange={(v) => { form.set('commentNotify', v); }}
             label={t('weblogSettings.commentNotify')} />
      <Check name="bean.showMoreFromSite" checked={form.values.showMoreFromSite} onChange={(v) => { form.set('showMoreFromSite', v); }}
             label={t('weblogSettings.showMoreFromSite')} help={t('weblogSettings.showMoreFromSite.help')} />
      {relatedBlogs}
      <Check name="bean.shareRowEnabled" checked={form.values.shareRowEnabled} onChange={(v) => { form.set('shareRowEnabled', v); }}
             label={t('weblogSettings.shareRowEnabled')} help={t('weblogSettings.shareRowEnabled.help')} />

      <Row id={idFor('entryOrder')} label={t('weblogSettings.entryOrder')}
           help={<div className="form-text">{t('weblogSettings.entryOrder.help')}</div>}>
        <select {...form.bind('entryOrder', 'form-select')}>
          <option value="NEWEST">{t('weblogSettings.entryOrder.newest')}</option>
          <option value="OLDEST">{t('weblogSettings.entryOrder.oldest')}</option>
        </select>{form.field('entryOrder')}
      </Row>
      <Row id={idFor('pageWidth')} label={t('weblogSettings.pageWidth')}
           help={<div className="form-text">{t('weblogSettings.pageWidth.help')}</div>}>
        <select {...form.bind('pageWidth', 'form-select')}>
          <option value="WIDE">{t('weblogSettings.pageWidth.wide')}</option>
          <option value="STANDARD">{t('weblogSettings.pageWidth.standard')}</option>
        </select>{form.field('pageWidth')}
      </Row>
    </>
  );
}
