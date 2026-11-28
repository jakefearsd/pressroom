import { useState, type ReactNode } from 'react';
import { Link } from 'react-router';
import { useMediaFile } from '../api/media';
import { useT } from '../i18n/messages';
import { DENSITIES, HEADERS, IMAGES, PALETTES, TYPE_PAIRS, labelKey, type ListField } from './siteLookLabels';
import { MediaChooser } from './media/MediaChooser';

/** The site look as the form holds it: the five list values (enum names), the logo's and the favicon's media ids ('' for none). */
export interface SiteValues {
  sitePalette: string; siteTypePair: string; siteHeader: string; siteDensity: string; siteImages: string; siteLogo: string; favicon: string;
}

type ControlProps = { id?: string; className?: string; 'aria-invalid'?: true };

interface Props {
  values: SiteValues;
  onChange: (field: keyof SiteValues, value: string) => void;
  handle: string;
  /** The saved theme id; the look shows only on the Site theme, which the note says. */
  theme: string | undefined;
  /** The screen's id, class and aria-invalid for a field (the server's refusal lands on it). */
  fieldProps?: (field: keyof SiteValues, baseClass: string) => ControlProps;
  /** The screen's message for a refused field. */
  feedback?: (field: keyof SiteValues) => ReactNode;
}

const LISTS: ReadonlyArray<readonly [ListField, string, readonly string[]]> = [
  ['sitePalette', 'weblogSettings.site.palette', PALETTES],
  ['siteTypePair', 'weblogSettings.site.typePair', TYPE_PAIRS],
  ['siteHeader', 'weblogSettings.site.header', HEADERS],
  ['siteDensity', 'weblogSettings.site.density', DENSITIES],
  ['siteImages', 'weblogSettings.site.images', IMAGES]
];

const plain = (field: string, base: string): ControlProps => ({ id: `site_${field}`, className: base });

/** The "Site look" section of the settings screen: five named choices and a logo. */
export function SiteLook({ values, onChange, handle, theme, fieldProps = plain, feedback = () => null }: Props) {
  const t = useT();
  const [choosing, setChoosing] = useState<'siteLogo' | 'favicon' | null>(null);
  const logo = useMediaFile(handle, values.siteLogo, values.siteLogo !== '');
  const favicon = useMediaFile(handle, values.favicon, values.favicon !== '');
  const logoControl = fieldProps('siteLogo', 'btn btn-secondary btn-sm');
  const faviconControl = fieldProps('favicon', 'btn btn-secondary btn-sm');
  return (
    <>
      <div className="row mb-3">
        <div className="offset-sm-3 col-sm-9">
          <div className="form-text">{t('weblogSettings.site.help')}</div>
          {theme === 'site' ? null : (
            <div className="form-text" id="site-look-not-on-site">
              {t('weblogSettings.site.notOnSite')}{' '}
              <Link to={`/weblogs/${encodeURIComponent(handle)}/theme`}>{t('weblogSettings.site.themeLink')}</Link>
            </div>
          )}
        </div>
      </div>
      {LISTS.map(([field, key, list]) => {
        const props = fieldProps(field, 'form-select');
        return (
          <div className="row mb-3" key={field}>
            <label className="col-sm-3 col-form-label" htmlFor={props.id}>{t(key)}</label>
            <div className="col-sm-9">
              <select {...props} name={`bean.${field}`} value={values[field]}
                      onChange={(e) => { onChange(field, e.target.value); }}>
                {list.map((v) => <option key={v} value={v}>{t(labelKey(field, v))}</option>)}
              </select>{feedback(field)}
            </div>
          </div>
        );
      })}
      <div className="row mb-3" role="group" aria-labelledby="site_logo_label">
        <span className="col-sm-3 col-form-label" id="site_logo_label">{t('weblogSettings.site.logo')}</span>
        <div className="col-sm-9">
          {values.siteLogo === '' || logo.data?.url === undefined ? null : (
            <div className="mb-2">
              <img id="site_logo_preview" src={logo.data.url} alt="" style={{ maxHeight: '64px', maxWidth: '240px' }} />
            </div>
          )}
          <button type="button" {...logoControl} onClick={() => { setChoosing('siteLogo'); }}>
            {t('weblogEdit.chooseImage')}
          </button>
          {values.siteLogo === '' ? null : (
            <button type="button" className="btn btn-outline-danger btn-sm" id="site_logo_remove"
                    onClick={() => { onChange('siteLogo', ''); }}>
              {t('weblogSettings.site.logo.remove')}
            </button>
          )}
          <div className="form-text">{t('weblogSettings.site.logo.help')}</div>
          {feedback('siteLogo')}
        </div>
      </div>
      <div className="row mb-3" role="group" aria-labelledby="site_favicon_label">
        <span className="col-sm-3 col-form-label" id="site_favicon_label">{t('weblogSettings.site.favicon')}</span>
        <div className="col-sm-9">
          {values.favicon === '' || favicon.data?.url === undefined ? null : (
            <div className="mb-2">
              <img id="site_favicon_preview" src={favicon.data.url} alt="" style={{ maxHeight: '32px', maxWidth: '32px' }} />
            </div>
          )}
          <button type="button" {...faviconControl} onClick={() => { setChoosing('favicon'); }}>
            {t('weblogSettings.site.favicon.choose')}
          </button>
          {values.favicon === '' ? null : (
            <button type="button" className="btn btn-outline-danger btn-sm" id="site_favicon_remove"
                    onClick={() => { onChange('favicon', ''); }}>
              {t('weblogSettings.site.favicon.remove')}
            </button>
          )}
          <div className="form-text">{t('weblogSettings.site.favicon.help')}</div>
          {feedback('favicon')}
        </div>
      </div>
      {choosing === null ? null : (
        <MediaChooser handle={handle} imagesOnly
                      onSelect={(media) => { onChange(choosing, media.id); setChoosing(null); }}
                      onCancel={() => { setChoosing(null); }} />
      )}
    </>
  );
}
