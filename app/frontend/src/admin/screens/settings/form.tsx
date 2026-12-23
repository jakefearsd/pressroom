import type { ReactNode } from 'react';
import type { components } from '../../api/schema';
import { known } from '../siteLookLabels';
import type { SiteValues } from '../SiteLook';

type WeblogView = components['schemas']['WeblogView'];
type WeblogPatch = components['schemas']['WeblogPatch'];

/**
 * The form's values: everything as the controls hold it (text), so "blank" is one idea; the related blogs are
 * the ticked handles, kept in the order the server sends them (sorted), so an unchanged list compares equal.
 */
interface BaseValues {
  name: string; tagline: string; copyright: string; icon: string; about: string; emailAddress: string;
  entryDisplayCount: string; active: boolean; commentsEnabled: boolean; commentNotify: boolean;
  showMoreFromSite: boolean; shareRowEnabled: boolean; entryOrder: string; pageWidth: string;
  frontPage: string; privacyPage: string; locale: string; timeZone: string; newsletterListUuid: string; newsletterAuto: boolean; businessId: string;
  placeType: string; placeLocality: string; placeRegion: string; placeCountry: string;
  placeLat: string; placeLng: string; bookingUrl: string; customDomain: string; relatedBlogs: readonly string[];
}

/** The look fields ride in the same form state. */
export interface Values extends BaseValues, SiteValues {}

const text = (v: string | undefined): string => v ?? '';
const num = (v: number | undefined): string => (v === undefined ? '' : String(v));

export function valuesOf(w: WeblogView): Values {
  return {
    name: text(w.name), tagline: text(w.tagline), copyright: text(w.copyright), icon: text(w.icon),
    about: text(w.about), emailAddress: text(w.emailAddress), entryDisplayCount: num(w.entryDisplayCount),
    active: w.active ?? false, commentsEnabled: w.commentsEnabled ?? false, commentNotify: w.commentNotify ?? false,
    showMoreFromSite: w.showMoreFromSite ?? true, shareRowEnabled: w.shareRowEnabled ?? true,
    entryOrder: w.entryOrder === 'OLDEST' ? 'OLDEST' : 'NEWEST', pageWidth: w.pageWidth === 'STANDARD' ? 'STANDARD' : 'WIDE',
    frontPage: text(w.frontPage), privacyPage: text(w.privacyPage), locale: text(w.locale), timeZone: text(w.timeZone),
    newsletterListUuid: text(w.newsletterListUuid), newsletterAuto: w.newsletterAuto ?? false, businessId: text(w.businessId), placeType: text(w.placeType),
    placeLocality: text(w.placeLocality), placeRegion: text(w.placeRegion), placeCountry: text(w.placeCountry),
    placeLat: num(w.placeLat), placeLng: num(w.placeLng), bookingUrl: text(w.bookingUrl),
    customDomain: text(w.customDomain), relatedBlogs: [...(w.relatedBlogs ?? [])].sort(),
    sitePalette: known('sitePalette', w.sitePalette), siteTypePair: known('siteTypePair', w.siteTypePair),
    siteHeader: known('siteHeader', w.siteHeader), siteDensity: known('siteDensity', w.siteDensity),
    siteImages: known('siteImages', w.siteImages), siteLogo: text(w.siteLogo), favicon: text(w.favicon)
  };
}

/** Fields the API can remove: a changed value that is now blank goes in `clear`, never as "". */
const CLEARABLE = ['tagline', 'copyright', 'icon', 'about', 'newsletterListUuid', 'customDomain', 'placeLocality',
  'placeRegion', 'placeCountry', 'bookingUrl', 'businessId', 'frontPage', 'privacyPage', 'placeType', 'siteLogo',
  'favicon'] as const;
const PLAIN_TEXT = ['name', 'emailAddress', 'locale', 'timeZone', 'entryOrder', 'pageWidth', 'sitePalette',
  'siteTypePair', 'siteHeader', 'siteDensity', 'siteImages'] as const;
const FLAGS = ['active', 'commentsEnabled', 'commentNotify', 'showMoreFromSite', 'shareRowEnabled',
  'newsletterAuto'] as const;

/**
 * The PATCH for what changed, or null when nothing did. A blank that replaces a value is a
 * `clear` (the API's removal), so the form can empty a field as the JSP's POST did. Latitude and
 * longitude clear together; one without the other is sent as it stands and the API refuses it.
 */
export function buildPatch(before: Values, now: Values): WeblogPatch | null {
  const patch: Record<string, unknown> = {};
  const clear: string[] = [];
  for (const key of PLAIN_TEXT) {
    if (now[key] !== before[key]) {
      patch[key] = now[key];
    }
  }
  for (const key of FLAGS) {
    if (now[key] !== before[key]) {
      patch[key] = now[key];
    }
  }
  for (const key of CLEARABLE) {
    if (now[key] !== before[key]) {
      if (now[key].trim() === '') {
        clear.push(key);
      } else {
        patch[key] = now[key];
      }
    }
  }
  if (now.entryDisplayCount !== before.entryDisplayCount) {
    patch['entryDisplayCount'] = Number(now.entryDisplayCount);
  }
  if (now.placeLat !== before.placeLat || now.placeLng !== before.placeLng) {
    if (now.placeLat.trim() === '' && now.placeLng.trim() === '') {
      clear.push('placeLat', 'placeLng');
    } else {
      patch['placeLat'] = Number(now.placeLat);
      patch['placeLng'] = Number(now.placeLng);
    }
  }
  if (now.relatedBlogs.join('\n') !== before.relatedBlogs.join('\n')) {
    // The whole list replaces the stored one; [] removes them all (not a clear field).
    patch['relatedBlogs'] = [...now.relatedBlogs];
  }
  if (clear.length > 0) {
    patch['clear'] = clear;
  }
  return Object.keys(patch).length === 0 ? null : (patch as WeblogPatch);
}

export const idFor = (field: string): string => `weblog_bean_${field === 'frontPage' ? 'frontPageId' : field === 'privacyPage' ? 'privacyPageId' : field}`;
/**
 * What every section gets: the values and the one way to change them, `bind` (the props of a text or select
 * control: id/class from the field errors, name `bean.<key>`, value, onChange) and `field` (the refusal for a field).
 */
export interface SettingsFormApi {
  values: Values;
  set: <K extends keyof Values>(key: K, value: Values[K]) => void;
  bind: (key: keyof Values & string, baseClass?: string) => Record<string, unknown> & { value: string };
  field: (key: string) => ReactNode;
  /** The props that let a refusal mark and focus a checkbox: id, class and the ARIA pair. */
  flag: (key: keyof Values & string) => Record<string, unknown>;
}

export function Row({ id, label, children, help }: { id: string; label: string; children: ReactNode; help?: ReactNode }) {
  return (
    <div className="row mb-3">
      <label className="col-sm-3 col-form-label" htmlFor={id}>{label}</label>
      <div className="col-sm-9">{children}{help}</div>
    </div>
  );
}

/** `error` is the field's `flag` (form API) and feedback, for a box the server can refuse. */
export function Check({ checked, onChange, label, help, name, flag, error }: {
  checked: boolean; onChange: (v: boolean) => void; label: string; help?: string; name: string;
  flag?: Record<string, unknown>; error?: ReactNode;
}) {
  return (
    <div className="row mb-3">
      <div className="offset-sm-3 col-sm-9">
        <div className="form-check">
          <label className="form-check-label">
            <input type="checkbox" className="form-check-input" {...flag} name={name} checked={checked}
                   onChange={(e) => { onChange(e.target.checked); }} /> {label}
          </label>
        </div>
        {error}
        {help === undefined ? null : <div className="form-text">{help}</div>}
      </div>
    </div>
  );
}

