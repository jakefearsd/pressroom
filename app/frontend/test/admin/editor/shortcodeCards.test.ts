import { INSERT_ORDER, SHORTCODE_CARDS } from '../../../src/admin/editor/shortcodeCards';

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

  it('subpagesCardInsertsTheBareTagWithNoForm', () => {
    const names = SHORTCODE_CARDS.map((c) => c.name);
    expect(names.indexOf('subpages')).toBe(names.indexOf('posts') + 1);
    const card = SHORTCODE_CARDS.find((c) => c.name === 'subpages');
    expect(card?.snippet).toBe('[subpages]');
    expect(card?.labelKey).toBe('shortcode.subpages.label');
    expect(card?.schema).toBeUndefined();
    expect(card?.hasForm ?? false).toBe(false);
    expect(card?.usesMediaChooser).toBe(false);
  });

  it('every card has a group', () => {
    for (const card of SHORTCODE_CARDS) {
      expect(['blocks', 'content']).toContain(card.group);
    }
    const blocks = SHORTCODE_CARDS.filter((c) => c.group === 'blocks').map((c) => c.name);
    expect(blocks.sort()).toEqual(['cards', 'features', 'hero', 'posts', 'section', 'subpages', 'timeline']);
  });

  it('the Insert menu order and the cards name the same shortcodes, each once', () => {
    const ordered = [...INSERT_ORDER.blocks, ...INSERT_ORDER.content];
    const names = SHORTCODE_CARDS.map((c) => c.name);
    expect(new Set(ordered).size).toBe(ordered.length);
    expect([...ordered].sort()).toEqual([...names].sort());
    for (const card of SHORTCODE_CARDS) {
      expect(INSERT_ORDER[card.group]).toContain(card.name);
    }
  });
});
