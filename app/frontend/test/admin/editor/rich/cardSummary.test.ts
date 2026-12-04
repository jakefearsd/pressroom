import { scanCards } from '../../../../src/admin/editor/rich/cardScan';
import { summarizeCard } from '../../../../src/admin/editor/rich/cardSummary';

function summary(text: string) {
  const card = scanCards(text).cards[0];
  if (card === undefined) throw new Error(`not a card: ${text}`);
  return summarizeCard(text, card);
}
const t = (text: string) => ({ kind: 'text', text });
const msg = (key: string, ...args: string[]) => ({ kind: 'message', key, args });
const media = (id: string) => ({ kind: 'media', id });

describe('summarizeCard', () => {
  it('hero: first line, side, action, and the image as thumbnail', () => {
    const s = summary('[hero image="m1" side="left" action="Download Resume"]\n## Jake Fear\nMore\n[/hero]');
    expect(s.labelKey).toBe('shortcode.hero.label');
    expect(s.parts).toEqual([t('Jake Fear'), msg('block.hero.side.left'), t('Download Resume')]);
    expect(s.thumbnailId).toBe('m1');
  });

  it('hero: side defaults to right, markers and blank lines are skipped, no action no part', () => {
    expect(summary('[hero]\n\n- > 1. Hello\n[/hero]').parts).toEqual([t('Hello'), msg('block.hero.side.right')]);
    expect(summary('[hero]\n**Bold** start\n[/hero]').parts[0]).toEqual(t('**Bold** start'));
    expect(summary('[hero]\n \n[/hero]').parts).toEqual([msg('block.hero.side.right')]);
    expect(summary('[hero]\nx\n[/hero]').thumbnailId).toBeNull();
  });

  it('a long first line is cut to 80 characters with an ellipsis', () => {
    const long = 'a'.repeat(100);
    const s = summary(`[hero]\n${long}\n[/hero]`);
    expect(s.parts[0]).toEqual(t(`${'a'.repeat(80)}…`));
    expect(summary(`[hero]\n${'b'.repeat(80)}\n[/hero]`).parts[0]).toEqual(t('b'.repeat(80)));
  });

  it('the cut counts characters, never splitting an emoji or other astral character (review minor 14)', () => {
    const photos = '📷'.repeat(100);
    expect(summary(`[hero]\n${photos}\n[/hero]`).parts[0]).toEqual(t(`${'📷'.repeat(80)}…`));
    expect(summary(`[hero]\n${'📷'.repeat(80)}\n[/hero]`).parts[0]).toEqual(t('📷'.repeat(80)));
    expect(summary(`[hero]\n${'a'.repeat(79)}📷x\n[/hero]`).parts[0]).toEqual(t(`${'a'.repeat(79)}📷…`));
  });

  it('timeline with five events: the count and the first three titles', () => {
    const events = ['a', 'b', 'c', 'd', 'e'].map((n) => `[event title="${n}"]x[/event]`).join('\n');
    const s = summary(`[timeline]\n${events}\n[/timeline]`);
    expect(s.labelKey).toBe('shortcode.timeline.label');
    expect(s.parts).toEqual([msg('editor.card.items', '5'), t('a, b, c')]);
    expect(s.thumbnailId).toBeNull();
  });

  it('features and cards read their own child name; no title, no titles part', () => {
    expect(summary('[features]\n[feature title="One"]x[/feature]\n[feature title="Two"]y[/feature]\n[/features]').parts)
      .toEqual([msg('editor.card.items', '2'), t('One, Two')]);
    expect(summary('[cards]\n[card title="Z"]x[/card]\n[event title="no"]x[/event]\n[/cards]').parts)
      .toEqual([msg('editor.card.items', '1'), t('Z')]);
    expect(summary('[cards]\n[/cards]').parts).toEqual([msg('editor.card.items', '0')]);
  });

  it('posts: count (default 3), category and title when set', () => {
    expect(summary('[posts]').parts).toEqual([msg('editor.card.posts', '3')]);
    expect(summary('[posts count="5" category="Travel" title="Latest"]').parts)
      .toEqual([msg('editor.card.posts', '5'), t('Travel'), t('Latest')]);
  });

  it('file and audio name the file', () => {
    expect(summary('[file id="f1" title="T"]').parts).toEqual([media('f1')]);
    expect(summary('[audio id="a1"]\n[/audio]').parts).toEqual([media('a1')]);
    expect(summary('[audio]\n[/audio]').parts).toEqual([]);
  });

  it('a video by address shows the address; by id names the file and its poster is the thumbnail', () => {
    const byUrl = summary('[video url="https://youtu.be/x"]');
    expect(byUrl.parts).toEqual([t('https://youtu.be/x')]);
    expect(byUrl.thumbnailId).toBeNull();
    const byId = summary('[video id="v1" poster="p1"]');
    expect(byId.parts).toEqual([media('v1')]);
    expect(byId.thumbnailId).toBe('p1');
    expect(summary('[video]').parts).toEqual([]);
  });

  it('image names the file, which is also the thumbnail', () => {
    const s = summary('[image id="i1" caption="c"]');
    expect(s.parts).toEqual([media('i1')]);
    expect(s.thumbnailId).toBe('i1');
    expect(summary('[image]').thumbnailId).toBeNull();
  });

  it('gallery, cta, map, faq, contact, subscribe and subpages', () => {
    expect(summary('[gallery dir="Paris"]').parts).toEqual([t('Paris')]);
    expect(summary('[gallery]').parts).toEqual([]);
    expect(summary('[cta href="/x" label="Book"]').parts).toEqual([t('Book')]);
    expect(summary('[cta href="/x"]').parts).toEqual([]);
    expect(summary('[map auto="Trip"]\n[/map]').parts).toEqual([t('Trip')]);
    expect(summary('[map]\n[pin lat="1" lng="2"]\n[pin lat="3" lng="4"]\n[/map]').parts).toEqual([msg('editor.card.pins', '2')]);
    expect(summary('[faq]\n[q]A?[/q]\n[a]a[/a]\n[q]B?[/q]\n[a]b[/a]\n[/faq]').parts).toEqual([msg('editor.card.questions', '2')]);
    for (const tag of ['contact', 'subscribe', 'subpages']) {
      const s = summary(`[${tag}]`);
      expect(s.labelKey).toBe(`shortcode.${tag}.label`);
      expect(s.parts).toEqual([]);
    }
  });

  it('a value holding markup is a text part as written', () => {
    const label = '<img src=x onerror=alert(1)>';
    expect(summary(`[cta label="${label}"]`).parts).toEqual([t(label)]);
  });

  it('the last of a repeated attribute wins, as the server reads it', () => {
    expect(summary('[cta label="a" label="b"]').parts).toEqual([t('b')]);
  });
});
