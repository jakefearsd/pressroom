import { EditorState } from '@codemirror/state';
import { EditorView } from '@codemirror/view';
import { CardWidget } from '../../../../src/admin/editor/rich/cardWidget';
import type { MediaInfo, MediaLookup } from '../../../../src/admin/editor/rich/mediaLookup';
import { richExtensions } from '../../../../src/admin/editor/rich/richExtensions';
import { richHostFacet } from '../../../../src/admin/editor/rich/richHost';
import { writeModeSetup } from '../../../../src/admin/editor/rich/writeModeField';
import { createTranslate } from '../../../../src/admin/i18n/messages';
import { realMessages } from '../../support';

const t = createTranslate(realMessages);

/** A lookup over a fixed table: `known` answers peek at once, `later` only through load (each load awaits `gate`). */
function lookup(known: Record<string, MediaInfo>, later: Record<string, MediaInfo | null> = {}, gate: Promise<void> = Promise.resolve()) {
  const loads: string[] = [];
  const media: MediaLookup = {
    peek: (id) => known[id],
    load: async (id) => { loads.push(id); await gate; return later[id] ?? null; }
  };
  return { media, loads };
}

let views: EditorView[] = [];
afterEach(() => { views.forEach((v) => { v.destroy(); }); views = []; });

function mount(doc: string, media: MediaLookup = lookup({}).media): EditorView {
  const view = new EditorView({
    parent: document.body,
    state: EditorState.create({ doc, extensions: writeModeSetup('rich', () => richExtensions({ t, media, editCard: () => undefined, deleted: () => undefined, upload: () => undefined })) })
  });
  views.push(view);
  return view;
}

const card = (view: EditorView, name: string) => {
  const el = view.dom.querySelector<HTMLElement>(`.rich-card[data-block="${name}"]`);
  if (el === null) throw new Error(`no ${name} card`);
  return el;
};
const summary = (el: HTMLElement) => el.querySelector('.rich-card-summary')?.textContent;
const flush = () => new Promise((resolve) => { setTimeout(resolve, 0); });

describe('a card', () => {
  it('a card shows its label, summary and thumbnail', () => {
    const { media } = lookup({ m1: { name: 'harbour.jpg', thumbnailUrl: '/media/harbour.jpg?t=true' } });
    const view = mount('Intro\n\n[hero image="m1" side="left" action="Read more"]\nWelcome **home**\n[/hero]\n\nAfter\n', media);
    const hero = card(view, 'hero');
    expect(hero.getAttribute('role')).toBe('group');
    expect(hero.getAttribute('aria-label')).toBe('Hero banner');
    expect(hero.querySelector('.rich-card-label')?.textContent).toBe('Hero banner');
    expect(summary(hero)).toBe('Welcome **home** · Left of the text · Read more');
    const thumb = hero.querySelector<HTMLImageElement>('img.rich-card-thumb');
    expect(thumb?.getAttribute('src')).toBe('/media/harbour.jpg?t=true');
    expect(thumb?.getAttribute('alt')).toBe('');
    // The mock puts the thumbnail before the summary text.
    expect(hero.querySelector('.rich-card-body')?.firstElementChild).toBe(thumb);
    expect([...hero.querySelectorAll('.rich-card-actions button')].map((b) => b.getAttribute('data-action')))
      .toEqual(['edit', 'up', 'down', 'duplicate', 'delete', 'more', 'text', 'above']);
    expect(view.state.doc.toString()).toContain('[hero image="m1"');
    expect(hero.classList.contains('is-selected')).toBe(false);
    view.dispatch({ selection: { anchor: 0, head: view.state.doc.length } });
    expect(card(view, 'hero').classList.contains('is-selected')).toBe(true);
  });

  it('a container card counts its items, and a value with no message is shown as written, never as a key', () => {
    const view = mount('[timeline]\n[event title="Role" when="2020"]x[/event]\n[event title="Next"]y[/event]\n[/timeline]\n\n'
      + '[hero side="top"]\nHi\n[/hero]\n\n[faq]\n[q]Why?[/q]\n[a]Yes.[/a]\n[/faq]\n\n[map auto="Lisbon"][/map]\n\n[contact]\n');
    expect(summary(card(view, 'timeline'))).toBe('Items: 2 · Role, Next');
    expect(summary(card(view, 'hero'))).toBe('Hi · top');
    expect(summary(card(view, 'faq'))).toBe('Questions: 1');
    expect(summary(card(view, 'map'))).toBe('Lisbon');
    expect(summary(card(view, 'contact'))).toBe('');
    expect(view.dom.textContent).not.toContain('block.hero.side');
  });

  it('markup in a value is shown as text', () => {
    const view = mount('[cta label="<img src=x onerror=alert(1)>" href="/x"]\n');
    expect(document.querySelector('img[src="x"]')).toBeNull();
    expect(summary(card(view, 'cta'))).toBe('<img src=x onerror=alert(1)>');
  });

  it('a media id is never shown once the name is known', async () => {
    let open = (): void => undefined;
    const gate = new Promise<void>((resolve) => { open = resolve; });
    const { media, loads } = lookup({}, { m2: { name: 'cv.pdf', thumbnailUrl: null } }, gate);
    const view = mount('[file id="m2" title="CV"]\n', media);
    expect(summary(card(view, 'file'))).toBe('m2');
    open();
    await flush();
    expect(summary(card(view, 'file'))).toBe('cv.pdf');
    expect(loads).toEqual(['m2']);
    const known = mount('[file id="m3"]\n', lookup({ m3: { name: 'known.pdf', thumbnailUrl: null } }).media);
    expect(summary(card(known, 'file'))).toBe('known.pdf');
  });

  it('an unknown id stays the id', async () => {
    const { media } = lookup({}, { m9: null });
    const view = mount('[file id="m9"]\n\n[image id="m9"]\n', media);
    await flush();
    expect(summary(card(view, 'file'))).toBe('m9');
    expect(view.dom.querySelector('img.rich-card-thumb')).toBeNull();
    const failing: MediaLookup = { peek: () => undefined, load: () => Promise.reject(new Error('offline')) };
    const offline = mount('[audio id="m5"]\n', failing);
    await flush();
    expect(summary(card(offline, 'audio'))).toBe('m5');
  });

  it('a thumbnail shows only once its URL is known, and not after the card is gone', async () => {
    const { media } = lookup({}, { m1: { name: 'a.jpg', thumbnailUrl: '/a.jpg?t=true' }, m3: { name: 'p.jpg', thumbnailUrl: '/p.jpg?t=true' } });
    const view = mount('[image id="m1"]\n', media);
    expect(view.dom.querySelector('img.rich-card-thumb')).toBeNull();
    await flush();
    expect(view.dom.querySelector('img.rich-card-thumb')?.getAttribute('src')).toBe('/a.jpg?t=true');
    expect(view.dom.querySelector('.rich-card-body')?.firstElementChild?.className).toBe('rich-card-thumb');
    expect(summary(card(view, 'image'))).toBe('a.jpg');
    const gone = mount('[video id="m4" poster="m3"]\n', media);
    const old = card(gone, 'video');
    gone.dispatch({ changes: { from: 0, insert: 'x' } });
    await flush();
    expect(old.isConnected).toBe(false);
    expect(old.querySelector('img.rich-card-thumb')).toBeNull();
  });

  it('an unparsed opener has the gutter marker with the unparsable wording', () => {
    const view = mount('Text\n\n[cards]\n[card title="a"]x[/card]\n\nmid [timeline] line\n');
    const markers = view.dom.querySelectorAll<HTMLElement>('.cm-gutters span.rich-unparsed');
    expect(markers).toHaveLength(1);
    const wording = t('blockForm.unparsable', 'Cards');
    expect(markers[0]?.getAttribute('title')).toBe(wording);
    expect(markers[0]?.getAttribute('aria-label')).toBe(wording);
    expect(view.dom.querySelector('.rich-card')).toBeNull();
    view.dispatch({ selection: { anchor: 1 } });
    view.dispatch({ changes: { from: 0, insert: 'More ' } });
    expect(view.dom.querySelectorAll('.cm-gutters span.rich-unparsed')).toHaveLength(1);
    view.dispatch({ changes: { from: view.state.doc.length, insert: '[/cards]\n' } });
    expect(view.dom.querySelectorAll('.cm-gutters span.rich-unparsed')).toHaveLength(0);
  });

  it('a bundle without the card\'s keys shows the block name and the values, never a key', () => {
    const bare = { t: createTranslate({}), media: lookup({ m1: { name: 'doc.pdf', thumbnailUrl: null } }).media, editCard: () => undefined, deleted: () => undefined, upload: () => undefined };
    vi.spyOn(console, 'warn').mockImplementation(() => undefined);
    const view = new EditorView({
      parent: document.body,
      state: EditorState.create({ doc: '[posts count="4"]\n\n[image id="m1"]\n', extensions: richExtensions(bare) })
    });
    views.push(view);
    expect(card(view, 'posts').getAttribute('aria-label')).toBe('posts');
    expect(summary(card(view, 'posts'))).toBe('4');
    expect(summary(card(view, 'image'))).toBe('doc.pdf');
    expect(view.dom.querySelector('img.rich-card-thumb')).toBeNull();
    const odd = new CardWidget('cta', 'not a block', false).toDOM(view);
    expect(odd.querySelector('.rich-card-label')?.textContent).toBe('cta');
    expect(summary(odd)).toBe('');
    vi.restoreAllMocks();
  });

  it('without a host, Rich shows nothing and loads nothing', async () => {
    const none = EditorState.create({ doc: '' }).facet(richHostFacet);
    expect(none.t('shortcode.hero.label')).toBe('');
    expect(none.media.peek('m1')).toBeUndefined();
    expect(await none.media.load('m1')).toBeNull();
  });

  it('is equal by name, text and selected flag, and ignores its events', () => {
    const a = new CardWidget('cta', '[cta label="a"]', false);
    expect(a.eq(new CardWidget('cta', '[cta label="a"]', false))).toBe(true);
    expect(a.eq(new CardWidget('cta', '[cta label="b"]', false))).toBe(false);
    expect(a.eq(new CardWidget('cta', '[cta label="a"]', true))).toBe(false);
    expect(a.ignoreEvent()).toBe(true);
  });
});

describe('the theme', () => {
  it('gives no drawn card or bar a vertical margin, which CodeMirror\'s height map would not see (review minor 11)', () => {
    const view = mount('Intro\n\n[contact]\n\n[section tone="soft"]\nBody\n[/section]\n');
    for (const selector of ['.rich-card', '.rich-band', '.rich-band-end']) {
      const el = view.dom.querySelector<HTMLElement>(selector);
      if (el === null) throw new Error(`no ${selector}`);
      const style = getComputedStyle(el);
      expect([selector, style.marginTop || '0px', style.marginBottom || '0px']).toEqual([selector, '0px', '0px']);
    }
  });
});
