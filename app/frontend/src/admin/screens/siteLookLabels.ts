import type { components } from '../api/schema';

type WeblogView = components['schemas']['WeblogView'];
export type Palette = NonNullable<WeblogView['sitePalette']>;
export type TypePair = NonNullable<WeblogView['siteTypePair']>;
export type Header = NonNullable<WeblogView['siteHeader']>;
export type Density = NonNullable<WeblogView['siteDensity']>;
export type Images = NonNullable<WeblogView['siteImages']>;

/** The five closed lists of the site look, as API fields. */
export type ListField = 'sitePalette' | 'siteTypePair' | 'siteHeader' | 'siteDensity' | 'siteImages';

/*
 * Keyed on the generated unions: a value added to a Java enum is a tsc error here until it is
 * labelled. Each value is a whole message key (all eight bundles carry them).
 */
const PALETTE_LABELS: Record<Palette, string> = {
  CHALK: 'weblogSettings.site.palette.chalk', HARBOR: 'weblogSettings.site.palette.harbor',
  LINEN: 'weblogSettings.site.palette.linen', SAGE: 'weblogSettings.site.palette.sage',
  PLUM: 'weblogSettings.site.palette.plum', NEWSPRINT: 'weblogSettings.site.palette.newsprint',
  SLATE: 'weblogSettings.site.palette.slate', EMBER: 'weblogSettings.site.palette.ember'
};
const TYPE_PAIR_LABELS: Record<TypePair, string> = {
  SYSTEM: 'weblogSettings.site.typePair.system', STUDIO: 'weblogSettings.site.typePair.studio',
  EDITORIAL: 'weblogSettings.site.typePair.editorial', PLEX: 'weblogSettings.site.typePair.plex',
  GALLERY: 'weblogSettings.site.typePair.gallery', WARM: 'weblogSettings.site.typePair.warm'
};
const HEADER_LABELS: Record<Header, string> = {
  INLINE: 'weblogSettings.site.header.inline', CENTRED: 'weblogSettings.site.header.centred',
  MINIMAL: 'weblogSettings.site.header.minimal'
};
const DENSITY_LABELS: Record<Density, string> = {
  COMFORTABLE: 'weblogSettings.site.density.comfortable', COMPACT: 'weblogSettings.site.density.compact'
};
const IMAGE_LABELS: Record<Images, string> = {
  ROUNDED: 'weblogSettings.site.images.rounded', SQUARE: 'weblogSettings.site.images.square'
};

export const PALETTES = Object.keys(PALETTE_LABELS) as Palette[];
export const TYPE_PAIRS = Object.keys(TYPE_PAIR_LABELS) as TypePair[];
export const HEADERS = Object.keys(HEADER_LABELS) as Header[];
export const DENSITIES = Object.keys(DENSITY_LABELS) as Density[];
export const IMAGES = Object.keys(IMAGE_LABELS) as Images[];

const LABELS: Record<ListField, Record<string, string>> = {
  sitePalette: PALETTE_LABELS, siteTypePair: TYPE_PAIR_LABELS, siteHeader: HEADER_LABELS,
  siteDensity: DENSITY_LABELS, siteImages: IMAGE_LABELS
};

/** The message key that names `value` in the list behind `field`. */
export const labelKey = (field: ListField, value: string): string => LABELS[field][value] ?? '';

export const DEFAULTS: Record<ListField, string> = {
  sitePalette: 'CHALK', siteTypePair: 'SYSTEM', siteHeader: 'INLINE', siteDensity: 'COMFORTABLE', siteImages: 'ROUNDED'
};

/** A value from the server if it is one we can label, else the list's default (never an unlabelled option). */
export const known = (field: ListField, value: string | undefined): string =>
  value !== undefined && value in LABELS[field] ? value : DEFAULTS[field];
