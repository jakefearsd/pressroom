/**
 * The words for each SEO gap code the audit reports (`EntrySeoChecks` for the entries list, `SeoBody` for the
 * body checks a single entry's audit adds). The API types a code as a bare string, so the union is kept here:
 * `audit.test.tsx` fails when a code in the Java sources has no entry, and a code this table does not
 * know is shown as the code itself (`audit.gap.unknown`), never hidden.
 */
export const GAP_LABEL_KEYS = {
  missing_search_description: 'audit.gap.missing_search_description',
  missing_meta_title: 'audit.gap.missing_meta_title',
  missing_featured_image: 'audit.gap.missing_featured_image',
  noindex: 'audit.gap.noindex',
  search_description_long: 'audit.gap.search_description_long',
  search_description_short: 'audit.gap.search_description_short',
  search_description_cut: 'audit.gap.search_description_cut',
  meta_title_cut: 'audit.gap.meta_title_cut',
  title_long: 'audit.gap.title_long',
  title_duplicate: 'audit.gap.title_duplicate',
  search_description_duplicate: 'audit.gap.search_description_duplicate',
  body_h1: 'audit.gap.body_h1',
  heading_skip: 'audit.gap.heading_skip',
  image_alt_missing: 'audit.gap.image_alt_missing',
  fragment_link_broken: 'audit.gap.fragment_link_broken',
  image_not_responsive: 'audit.gap.image_not_responsive',
  image_hotlinked: 'audit.gap.image_hotlinked',
  entry_link_broken: 'audit.gap.entry_link_broken'
} as const satisfies Record<string, string>;

export type GapCode = keyof typeof GAP_LABEL_KEYS;

/** The sentence for a gap code, or the "Other: code" line for one this build has no words for. */
export function gapWords(t: (key: string, ...args: string[]) => string, code: string): string {
  const key = (GAP_LABEL_KEYS as Readonly<Record<string, string>>)[code];
  return key === undefined ? t('audit.gap.unknown', code) : t(key);
}
