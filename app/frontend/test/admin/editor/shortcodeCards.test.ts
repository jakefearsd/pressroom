import { SHORTCODE_CARDS } from '../../../src/admin/editor/shortcodeCards';

describe('shortcode cards', () => {
  it('insertMenuListsVideoAndAudioCardsWithForms', () => {
    const names = SHORTCODE_CARDS.map((c) => c.name);
    expect(names).toContain('video');
    expect(names).toContain('audio');
    expect(names.indexOf('audio')).toBe(names.indexOf('video') + 1);
    for (const name of ['video', 'audio']) {
      const card = SHORTCODE_CARDS.find((c) => c.name === name);
      expect(card?.hasForm).toBe(true);
      expect(card?.schema).toBeDefined();
      expect(card?.usesMediaChooser).toBe(false);
      expect(card?.labelKey).toBe(`shortcode.${name}.label`);
    }
    expect(SHORTCODE_CARDS.find((c) => c.name === 'video')?.snippet).toBe('[video id="media-id"]');
    expect(SHORTCODE_CARDS.find((c) => c.name === 'audio')?.snippet).toBe('[audio id="media-id"]');
  });
});
