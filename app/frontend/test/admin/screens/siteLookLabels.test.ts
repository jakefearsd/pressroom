import { DENSITIES, HEADERS, IMAGES, PALETTES, TYPE_PAIRS, known, labelKey } from '../../../src/admin/screens/siteLookLabels';
import { realMessages } from '../support';

describe('siteLookLabels', () => {
  it('lists the values in the order the API documents them', () => {
    expect(PALETTES).toEqual(['CHALK', 'HARBOR', 'LINEN', 'SAGE', 'PLUM', 'NEWSPRINT', 'SLATE', 'EMBER']);
    expect(TYPE_PAIRS).toEqual(['SYSTEM', 'STUDIO', 'EDITORIAL', 'PLEX', 'GALLERY', 'WARM']);
    expect(HEADERS).toEqual(['INLINE', 'CENTRED', 'MINIMAL']);
    expect(DENSITIES).toEqual(['COMFORTABLE', 'COMPACT']);
    expect(IMAGES).toEqual(['ROUNDED', 'SQUARE']);
  });

  it('labels an unlisted value with nothing, and an unknown server value falls back to the default', () => {
    expect(labelKey('sitePalette', 'MAUVE')).toBe('');
    expect(known('sitePalette', undefined)).toBe('CHALK');
    expect(known('siteHeader', 'CENTRED')).toBe('CENTRED');
  });

  it('everyValueHasALabelKeyInTheBundle', () => {
    const all = [...PALETTES.map((v) => labelKey('sitePalette', v)), ...TYPE_PAIRS.map((v) => labelKey('siteTypePair', v)),
      ...HEADERS.map((v) => labelKey('siteHeader', v)), ...DENSITIES.map((v) => labelKey('siteDensity', v)),
      ...IMAGES.map((v) => labelKey('siteImages', v))];
    expect(all).toHaveLength(21);
    for (const key of all) {
      expect(realMessages[key], key).toBeTruthy();
    }
  });
});
