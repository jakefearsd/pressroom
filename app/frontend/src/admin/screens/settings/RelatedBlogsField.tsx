import { useT } from '../../i18n/messages';
import { idFor, type SettingsFormApi } from './form';

/** The most blogs one blog may name (WeblogSettingsRules.MAX_RELATED_BLOGS); the server refuses more. */
export const MAX_RELATED_BLOGS = 10;

/**
 * Related blogs (spec 2026-12-17-related-blogs, "Declaring related blogs"): one checkbox per blog the server
 * offers, by name, ticked when listed; the ticked handles are the value. Two blogs whose names match (ignoring
 * case) each show their handle as well, so they differ by sight and by accessible name. A listed blog the server
 * no longer offers (hidden or unlisted since) stays, by its handle and marked, until it is unticked and saved.
 * While the offer loads, or when it cannot be loaded, the listed blogs show by handle, ticked, and cannot change,
 * so a save meanwhile leaves the list alone. "More from the site" off, or a custom domain, leaves the list idle;
 * it keeps its value and says so.
 *
 * @param candidates what the server offers, undefined while it loads (or when it could not)
 * @param stored the list as last saved, so a no-longer-offered blog unticked before the save stays visible
 * @param error the server's refusal of the field, if any
 */
export function RelatedBlogsField({ form, candidates, unavailable, stored, error }: {
  form: SettingsFormApi; candidates: readonly { handle: string; name: string }[] | undefined; unavailable: boolean;
  stored: readonly string[]; error: string | undefined;
}) {
  const t = useT();
  const id = idFor('relatedBlogs');
  const chosen = form.values.relatedBlogs;
  const offered = candidates ?? [];
  const loaded = candidates !== undefined && !unavailable;
  const offeredHandles = new Set(offered.map((c) => c.handle));
  // Listed (as saved or as ticked) but not offered: hidden or unlisted since, or the offer is not known yet.
  const kept = [...new Set([...stored, ...chosen])].filter((h) => !offeredHandles.has(h)).sort();
  const nameKey = (name: string) => name.trim().toLocaleLowerCase();
  const nameCounts = new Map<string, number>();
  offered.forEach((c) => { nameCounts.set(nameKey(c.name), (nameCounts.get(nameKey(c.name)) ?? 0) + 1); });
  const labelOf = (c: { handle: string; name: string }) => ((nameCounts.get(nameKey(c.name)) ?? 0) > 1
    ? t('weblogSettings.relatedBlogs.nameAndHandle', c.name, c.handle) : c.name);
  const atLimit = chosen.length >= MAX_RELATED_BLOGS;
  const notes: [string, string][] = [];
  if (atLimit && loaded) {
    notes.push([`${id}-limit`, t('weblogSettings.relatedBlogs.atMost', MAX_RELATED_BLOGS)]);
  }
  if (!form.values.showMoreFromSite) {
    notes.push([`${id}-offMore`, t('weblogSettings.relatedBlogs.offMoreFromSite')]);
  }
  if (form.values.customDomain.trim() !== '') {
    notes.push([`${id}-offDomain`, t('weblogSettings.relatedBlogs.offCustomDomain')]);
  }
  const describedBy = [`${id}-help`, ...notes.map(([noteId]) => noteId), ...(error === undefined ? [] : [`${id}-error`])];

  const toggle = (handle: string, on: boolean) => {
    form.set('relatedBlogs', on ? [...chosen, handle].sort() : chosen.filter((h) => h !== handle));
  };
  const box = (handle: string, label: string, disabled: boolean) => {
    const boxId = `${id}-${handle}`;
    const checked = chosen.includes(handle);
    return (
      <div className="form-check" key={handle}>
        <input type="checkbox" className="form-check-input" id={boxId} name="bean.relatedBlogs" value={handle}
               checked={checked} disabled={disabled || (!checked && atLimit)}
               onChange={(e) => { toggle(handle, e.target.checked); }} />
        <label className="form-check-label" htmlFor={boxId}>{label}</label>
      </div>
    );
  };

  return (
    <fieldset className="row mb-3" id={id} tabIndex={-1} aria-describedby={describedBy.join(' ')}
              {...(error === undefined ? {} : { 'aria-invalid': true })}>
      <legend className="col-sm-3 col-form-label">{t('weblogSettings.relatedBlogs')}</legend>
      <div className="col-sm-9">
        {offered.map((c) => box(c.handle, labelOf(c), false))}
        {kept.map((h) => box(h, loaded ? t('weblogSettings.relatedBlogs.notShown', h) : h, !loaded))}
        {loaded && offered.length === 0 && kept.length === 0
          ? <div className="form-text">{t('weblogSettings.relatedBlogs.none')}</div> : null}
        <div className="form-text" id={`${id}-help`}>{t('weblogSettings.relatedBlogs.help')}</div>
        {notes.map(([noteId, text]) => <div className="form-text" id={noteId} key={noteId}>{text}</div>)}
        {error === undefined ? null : <div className="invalid-feedback d-block" id={`${id}-error`}>{error}</div>}
      </div>
    </fieldset>
  );
}
