import { readFileSync } from 'node:fs';
import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { undo } from '@codemirror/commands';
import { http, HttpResponse } from 'msw';
import { BLOCK_SCHEMAS } from '../../../src/admin/editor/blockSchemas';
import { API, cm, open, resetState, server, state } from './harness';

beforeAll(() => { server.listen({ onUnhandledFrame: 'error' }); });
afterEach(() => { server.resetHandlers(); });
afterAll(() => { server.close(); });
beforeEach(() => { resetState(); window.localStorage.clear(); });

interface FixtureItem { lead: string; values: Record<string, string>; extras: [string, string][]; }
interface Fixture {
  note: string; block: string; values: Record<string, string>; extras: [string, string][];
  items?: FixtureItem[]; tail?: string; text: string;
}
const fixtures: Fixture[] = JSON.parse(readFileSync('../src/test/resources/shortcodes/block-forms.json', 'utf8'));

/** The English label of each field, as the form shows it (block.<block>.<field>, block.<block>.<child>.<field>). */
const LABELS: Record<string, string> = {
  'hero.image': 'Image', 'hero.side': 'Image position', 'hero.action': 'Button text', 'hero.href': 'Button link',
  'hero.file': 'Button file', 'hero.body': 'Text',
  'features.columns': 'Columns', 'feature.icon': 'Icon', 'feature.image': 'Image', 'feature.title': 'Title', 'feature.body': 'Text',
  'cards.style': 'Layout', 'card.image': 'Image', 'card.title': 'Title', 'card.href': 'Link', 'card.body': 'Text',
  'event.when': 'When', 'event.title': 'Title', 'event.place': 'Where', 'event.body': 'Text',
  'posts.count': 'How many', 'posts.category': 'Category', 'posts.title': 'Heading',
  'section.tone': 'Background',
  'file.id': 'File', 'file.title': 'Title',
  'video.id': 'Video file', 'video.poster': 'Poster image', 'video.captions': 'Captions file',
  'video.lang': 'Captions language', 'video.label': 'Captions label', 'video.url': 'YouTube or Vimeo address',
  'video.caption': 'Caption for a YouTube or Vimeo address', 'video.body': 'Caption', 'audio.id': 'Audio file', 'audio.body': 'Caption'
};
const CARD_LABELS: Record<string, string> = {
  hero: 'Hero banner', features: 'Feature columns', cards: 'Cards', timeline: 'Timeline', posts: 'Latest posts', section: 'Section',
  file: 'Document download', video: 'Video', audio: 'Audio'
};
const CHILD_LABELS: Record<string, string> = { feature: 'Feature', card: 'Card', event: 'Event' };
/** What the chooser of a field filtered by kind offers (the fixtures' ids m1/m2 are a video, an audio file and a captions file there). */
const CHOOSER_NAMES: Record<string, string> = { 'video.id': 'clip.mp4', 'audio.id': 'song.mp3', 'video.captions': 'de.vtt' };
/** The fixtures' media ids, offered by the chooser under these names. */
const FILE_NAMES: Record<string, string> = { m1: 'm1.jpg', m2: 'm2.pdf', m3: 'm3.jpg', img1: 'a.jpg', doc1: 'guide.pdf' };

function fixtureMedia() {
  const files = [
    { id: 'm1', name: 'm1.jpg', contentType: 'image/jpeg', length: 1, url: 'https://x/m1', directory: 'd1' },
    { id: 'm2', name: 'm2.pdf', contentType: 'application/pdf', length: 1, url: 'https://x/m2', directory: 'd1' },
    { id: 'm3', name: 'm3.jpg', contentType: 'image/jpeg', length: 1, url: 'https://x/m3', directory: 'd1' }
  ];
  // What a chooser filtered by kind lists: the server's coarse type search, which the chooser narrows by content type.
  const clip = { id: 'm1', name: 'clip.mp4', contentType: 'video/mp4', length: 1, url: 'https://x/m1', directory: 'd1' };
  const song = { id: 'm1', name: 'song.mp3', contentType: 'audio/mpeg', length: 1, url: 'https://x/m1', directory: 'd1' };
  const captions = { id: 'm2', name: 'de.vtt', contentType: 'text/vtt', length: 1, url: 'https://x/m2', directory: 'd1' };
  server.use(
    http.get(`${API}/weblogs/:handle/media`, ({ request }) => {
      const type = new URL(request.url).searchParams.get('type');
      const items = type === 'image' ? files.filter((f) => f.contentType.startsWith('image/'))
        : type === 'video' ? [clip] : type === 'audio' ? [song] : type === 'captions' ? [captions] : files;
      return HttpResponse.json({ items, offset: 0, limit: 200, hasMore: false });
    }),
    http.get(`${API}/weblogs/:handle/media/:id`, ({ params }) => {
      const file = files.find((f) => f.id === params['id']);
      return file === undefined ? HttpResponse.json({ code: 'media.notFound', detail: 'No such file.' }, { status: 404 })
        : HttpResponse.json(file);
    })
  );
}

const click = (name: string | RegExp) => userEvent.click(screen.getByRole('button', { name }));
const doc = () => cm().state.doc.toString();
const setDoc = (text: string, caret = text.length) => act(async () => {
  cm().dispatch({ changes: { from: 0, to: cm().state.doc.length, insert: text }, selection: { anchor: caret } });
});
const ready = () => screen.findByDisplayValue('Rome trip');
const dialogs = () => screen.queryAllByRole('dialog');
/** The dialog on top (a child form or the chooser opens above the block form). */
const top = () => {
  const all = dialogs();
  const last = all[all.length - 1];
  if (last === undefined) throw new Error('no dialog open');
  return last;
};
const status = () => document.getElementById('editorStatusAlerts') as HTMLElement;

async function openEditor(text: string, caret?: number) {
  state.entry['text'] = '';
  open('/weblogs/alpha/entries/e1');
  await ready();
  await setDoc(text, caret);
}

async function insertBlock(block: string) {
  await click('Insert');
  const menu = document.querySelector('#shortcodeInsertMenu .dropdown-menu') as HTMLElement;
  await userEvent.click(within(menu).getByRole('menuitem', { name: CARD_LABELS[block] }));
  return screen.findByRole('dialog', { name: `Insert ${CARD_LABELS[block] ?? ''}` });
}

const field = (scope: HTMLElement, key: string) => within(scope).getByLabelText(LABELS[key] ?? key) as HTMLInputElement;
const setField = (scope: HTMLElement, key: string, value: string) => { fireEvent.change(field(scope, key), { target: { value } }); };
const mediaGroup = (scope: HTMLElement, key: string) => within(scope).getByRole('group', { name: LABELS[key] });

async function chooseFile(scope: HTMLElement, key: string, id: string) {
  const group = mediaGroup(scope, key);
  await userEvent.click(within(group).getByRole('button', { name: /^(Choose|Change)/ }));
  const chooser = await screen.findByRole('dialog', { name: 'Choose an image' });
  await userEvent.click(await within(chooser).findByLabelText(CHOOSER_NAMES[key] ?? FILE_NAMES[id] ?? id, { selector: '.mediaObject' }));
  await waitFor(() => { expect(screen.queryByRole('dialog', { name: 'Choose an image' })).toBeNull(); });
}

/** Fills a form (block or child) from fixture values; media fields go through the chooser. */
async function fill(scope: HTMLElement, schemaName: string, values: Record<string, string>) {
  const schema = BLOCK_SCHEMAS[schemaName]?.fields
    ?? Object.values(BLOCK_SCHEMAS).find((b) => b.child?.name === schemaName)?.child?.fields ?? [];
  for (const f of schema) {
    const value = values[f.name];
    if (value === undefined || f.kind === 'opaque') continue;
    if (f.kind === 'media') await chooseFile(scope, `${schemaName}.${f.name}`, value);
    else setField(scope, `${schemaName}.${f.name}`, value);
  }
}

/** A video's empty caption that does not apply (the address's once a file is chosen, the file's once an address is given): not shown. */
const hiddenCaption = (f: Fixture, name: string): boolean => f.block === 'video' && (f.values[name] ?? '') === ''
  && ((name === 'caption' && (f.values['id'] ?? '') !== '') || (name === 'body' && (f.values['url'] ?? '') !== ''));

const rows = (scope: HTMLElement) => within(scope).getAllByRole('listitem').map((li) => li.querySelector('.block-item-title')?.textContent);
const save = (scope: HTMLElement) => userEvent.click(within(scope).getByRole('button', { name: 'Save' }));
const cancelDialog = (scope: HTMLElement) => userEvent.click(within(scope).getByRole('button', { name: 'Cancel' }));

describe('block forms: Insert', () => {
  it('choosing a block in the Insert menu opens its form, and saving writes the shortcode at the cursor', async () => {
    await openEditor('Before.\n\nAfter.', 'Before.\n'.length);
    const form = await insertBlock('hero');
    setField(form, 'hero.body', 'Welcome to the studio.\nPortraits and weddings.');
    await chooseFile(form, 'hero.image', 'img1');
    expect(within(mediaGroup(form, 'hero.image')).getByText('a.jpg')).toBeInTheDocument();
    await save(form);
    expect(dialogs()).toHaveLength(0);
    expect(doc()).toBe('Before.\n[hero image="img1" side="right"]\nWelcome to the studio.\nPortraits and weddings.\n[/hero]\nAfter.');
    await waitFor(() => { expect(document.activeElement).toBe(document.querySelector('.cm-content')); });
  });

  // What the form can say: no unknown attributes, children one per line, no section body, and every choice
  // that has a default named (a choice with a default offers no blank).
  const expressible = fixtures.filter((f) => f.extras.length === 0 && f.block !== 'section'
    && (f.items ?? []).every((i) => i.lead === '\n' && i.extras.length === 0) && (f.tail ?? '\n') === '\n'
    && (BLOCK_SCHEMAS[f.block]?.fields ?? []).every((s) => s.kind !== 'choice' || s.defaultValue === undefined || s.name in f.values));

  it.each(expressible.map((f) => [f.block, f.note, f] as const))(
    'the %s Insert form produces the text the shared fixture says it should (%s)', async (_block, _note, f) => {
      fixtureMedia();
      await openEditor('');
      const form = await insertBlock(f.block);
      // A number with a default starts on it; the fixture leaving it out means cleared.
      for (const fs of BLOCK_SCHEMAS[f.block]?.fields ?? []) {
        if (fs.defaultValue !== undefined && f.values[fs.name] === undefined) setField(form, `${f.block}.${fs.name}`, '');
      }
      await fill(form, f.block, f.values);
      for (const item of f.items ?? []) {
        const child = BLOCK_SCHEMAS[f.block]?.child?.name ?? '';
        await click(`Add ${CHILD_LABELS[child] ?? ''}`);
        const childForm = top();
        await fill(childForm, child, item.values);
        await save(childForm);
      }
      await save(form);
      expect(doc()).toBe(f.text);
    });

  it('every block has a form-expressible fixture or its own Insert case below', () => {
    expect(new Set(expressible.map((f) => f.block))).toEqual(new Set(['hero', 'timeline', 'posts', 'file', 'video', 'audio']));
  });

  it('the features and cards Insert forms write their children in the order added', async () => {
    fixtureMedia();
    await openEditor('');
    let form = await insertBlock('features');
    setField(form, 'features.columns', '2');
    await click('Add Feature');
    await fill(top(), 'feature', { icon: 'star', image: 'm3', title: 'First', body: 'Line one\n\nLine two' });
    await save(top());
    await click('Add Feature');
    await fill(top(), 'feature', { title: 'Second' });
    await save(top());
    expect(rows(form)).toEqual(['First', 'Second']);
    await save(form);
    expect(doc()).toBe('[features columns="2"]\n[feature icon="star" image="m3" title="First"]\nLine one\n\nLine two\n[/feature]'
      + '\n[feature title="Second"][/feature]\n[/features]');

    await setDoc('');
    form = await insertBlock('cards');
    await click('Add Card');
    await fill(top(), 'card', { title: 'About', href: '/about', body: 'Who we are.' });
    await save(top());
    await save(form);
    expect(doc()).toBe('[cards style="list"]\n[card title="About" href="/about"]Who we are.[/card]\n[/cards]');
  });

  // A blank section body renders nothing (the tag stays as text on the page), so Insert writes the
  // snippet's placeholder line, the shared fixture's text, which the Java side renders as a band.
  it('the section Insert form writes the placeholder line as the body, as the shared fixture says', async () => {
    const fixture = fixtures.find((f) => f.block === 'section' && f.note.startsWith('the section Insert form'));
    await openEditor('');
    const form = await insertBlock('section');
    expect(within(form).queryByLabelText('Text')).toBeNull();
    setField(form, 'section.tone', fixture?.values['tone'] ?? '');
    await save(form);
    expect(doc()).toBe(fixture?.text);
  });

  it('the Insert menu still inserts the non-block snippets and opens the chooser for image', async () => {
    await openEditor('');
    await click('Insert');
    await userEvent.click(screen.getByRole('menuitem', { name: 'Photo gallery' }));
    expect(doc()).toBe('[gallery dir="default" row="320"]');
    expect(dialogs()).toHaveLength(0);
    await click('Insert');
    await userEvent.click(screen.getByRole('menuitem', { name: 'Image…' }));
    expect(await screen.findByRole('dialog', { name: 'Choose an image' })).toBeInTheDocument();
  });
});

describe('block forms: video and audio', () => {
  const offered = () => [...document.querySelectorAll('.mediaObject')].map((m) => m.getAttribute('aria-label'));

  it('each media field of the video form opens a chooser filtered to what it takes', async () => {
    fixtureMedia();
    await openEditor('');
    const form = await insertBlock('video');
    for (const [key, expected] of [['video.id', ['clip.mp4']], ['video.poster', ['m1.jpg', 'm3.jpg']], ['video.captions', ['de.vtt']]] as const) {
      await userEvent.click(within(mediaGroup(form, key)).getByRole('button', { name: /^Choose/ }));
      const chooser = await screen.findByRole('dialog', { name: 'Choose an image' });
      await waitFor(() => { expect(within(chooser).getAllByLabelText(/./, { selector: '.mediaObject' }).length).toBeGreaterThan(0); });
      expect(offered()).toEqual(expected);
      await userEvent.click(within(chooser).getByRole('button', { name: 'Cancel' }));
    }
  });

  it('the audio form offers audio files only', async () => {
    fixtureMedia();
    await openEditor('');
    const form = await insertBlock('audio');
    await userEvent.click(within(mediaGroup(form, 'audio.id')).getByRole('button', { name: /^Choose/ }));
    await screen.findByRole('dialog', { name: 'Choose an image' });
    await waitFor(() => { expect(offered()).toEqual(['song.mp3']); });
  });

  it('a video or audio file with no caption is written without a closer', async () => {
    fixtureMedia();
    await openEditor('');
    const video = await insertBlock('video');
    await chooseFile(video, 'video.id', 'm1');
    await save(video);
    expect(doc()).toBe('[video id="m1"]');

    await setDoc('');
    const audio = await insertBlock('audio');
    await chooseFile(audio, 'audio.id', 'm1');
    await save(audio);
    expect(doc()).toBe('[audio id="m1"]');
  });

  it('the video form shows only the caption that applies once a file or an address is given', async () => {
    fixtureMedia();
    await openEditor('');
    const label = (key: string) => within(top()).queryByLabelText(LABELS[key] ?? key);
    let form = await insertBlock('video');
    expect(label('video.caption')).not.toBeNull();
    expect(label('video.body')).not.toBeNull();

    // a file: its caption is the body; the address's caption goes
    await chooseFile(form, 'video.id', 'm1');
    expect(label('video.caption')).toBeNull();
    expect(label('video.body')).not.toBeNull();
    await cancelDialog(form);

    // an address: its caption is the attribute; the file's goes
    form = await insertBlock('video');
    setField(form, 'video.url', 'https://youtu.be/dQw4w9WgXcQ');
    expect(label('video.body')).toBeNull();
    expect(label('video.caption')).not.toBeNull();
    await cancelDialog(form);

    // a caption already written stays in sight, whichever applies, so it is never dropped unseen
    await setDoc('[video url="https://youtu.be/dQw4w9WgXcQ"]Written for a file[/video]', 0);
    await click('Edit block');
    form = await screen.findByRole('dialog', { name: 'Edit Video' });
    expect(within(form).getByLabelText(LABELS['video.body'] ?? '')).toHaveValue('Written for a file');
  });

  it('a bare video cannot be saved: it needs a file or a YouTube or Vimeo address', async () => {
    await openEditor('');
    const form = await insertBlock('video');
    await save(form);
    expect(within(form).getByText('Choose a video file or enter a YouTube or Vimeo address.')).toBeInTheDocument();
    expect(dialogs()).toHaveLength(1);
    expect(doc()).toBe('');
    setField(form, 'video.url', 'https://youtu.be/dQw4w9WgXcQ');
    await save(form);
    expect(doc()).toBe('[video url="https://youtu.be/dQw4w9WgXcQ"]');
  });

  it('the video form says YouTube and Vimeo addresses work, and that the caption below is for a file', async () => {
    await openEditor('');
    const form = await insertBlock('video');
    expect(within(form).getByText(/Choose a video file you uploaded, or paste a YouTube or Vimeo address/)).toBeInTheDocument();
    expect(within(form).getByLabelText('YouTube or Vimeo address')).toHaveAccessibleDescription(/instead of a video file/);
  });

  it('captionsFieldHelpNudgesWithoutBlocking', async () => {
    fixtureMedia();
    await openEditor('');
    const form = await insertBlock('video');
    expect(within(mediaGroup(form, 'video.captions')).getByText(/Captions help viewers who cannot hear/)).toBeInTheDocument();
    await chooseFile(form, 'video.id', 'm1');
    await save(form);
    expect(dialogs()).toHaveLength(0);
    expect(doc()).toBe('[video id="m1"]');
  });

  it('a hand-typed attribute the form does not know (autoplay) survives, and the form never writes one itself', async () => {
    fixtureMedia();
    const typed = '[video id="m1" autoplay="yes"][/video]';
    await openEditor(typed, 3);
    await click('Edit block');
    const form = await screen.findByRole('dialog', { name: 'Edit Video' });
    setField(form, 'video.lang', 'de');
    await save(form);
    expect(doc()).toBe('[video id="m1" lang="de" autoplay="yes"]');
    await setDoc('');
    const fresh = await insertBlock('video');
    setField(fresh, 'video.url', 'https://vimeo.com/76979871');
    await save(fresh);
    expect(doc()).not.toContain('autoplay');
  });
});

describe('block forms: Edit block', () => {
  it.each(fixtures.map((f) => [f.block, f.note, f] as const))(
    'Edit block on a %s reopens the form with every value (%s), and Save writes the same text back', async (_b, _n, f) => {
      fixtureMedia();
      const before = 'Intro paragraph.\n\n';
      await openEditor(`${before}${f.text}\n\nClosing words.`, before.length + 2);
      await click('Edit block');
      const form = await screen.findByRole('dialog', { name: `Edit ${CARD_LABELS[f.block] ?? ''}` });
      for (const fs of BLOCK_SCHEMAS[f.block]?.fields ?? []) {
        const value = f.values[fs.name] ?? '';
        if (fs.kind === 'opaque') continue;
        if (fs.kind === 'media') {
          const group = mediaGroup(form, `${f.block}.${fs.name}`);
          if (value === '') expect(within(group).getByRole('button', { name: 'Choose…' })).toBeInTheDocument();
          else expect(await within(group).findByText(FILE_NAMES[value] ?? value)).toBeInTheDocument();
        } else if (hiddenCaption(f, fs.name)) {
          expect(within(form).queryByLabelText(LABELS[`${f.block}.${fs.name}`] ?? fs.name)).toBeNull();
        } else {
          expect(field(form, `${f.block}.${fs.name}`).value).toBe(value);
        }
      }
      if (f.items !== undefined) expect(rows(form)).toEqual(f.items.map((i) => i.values['title']));
      await save(form);
      expect(doc()).toBe(`${before}${f.text}\n\nClosing words.`);
    });

  it('a form save is one undo step', async () => {
    fixtureMedia();
    const hero = fixtures.find((f) => f.block === 'hero') as Fixture;
    const original = `Intro paragraph.\n\n${hero.text}\n\nClosing words.`;
    await openEditor(original, 'Intro paragraph.\n\n'.length + 2);
    await click('Edit block');
    const form = await screen.findByRole('dialog', { name: 'Edit Hero banner' });
    setField(form, 'hero.action', 'Changed button');
    await save(form);
    expect(doc()).toContain('Changed button');
    expect(doc()).not.toBe(original);
    act(() => { undo(cm()); });
    expect(doc()).toBe(original);
  });

  const cards = fixtures.find((f) => f.block === 'cards') as Fixture;

  it('Edit block on a card inside cards opens the card\'s form; Save rewrites only that card\'s text', async () => {
    const at = cards.text.indexOf('[card title="Second"]') + 3;
    await openEditor(cards.text, at);
    await click('Edit block');
    const form = await screen.findByRole('dialog', { name: 'Edit Card' });
    expect(field(form, 'card.title').value).toBe('Second');
    setField(form, 'card.title', 'Zweite');
    setField(form, 'card.body', 'Neu.');
    await save(form);
    expect(doc()).toBe(cards.text.replace('[card title="Second"][/card]', '[card title="Zweite"]Neu.[/card]'));
  });

  it('the cards form lists children by title and reorders them', async () => {
    await openEditor(cards.text, 2);
    await click('Edit block');
    const form = await screen.findByRole('dialog', { name: 'Edit Cards' });
    expect(rows(form)).toEqual(['First', 'Second']);
    const [first] = within(form).getAllByRole('listitem');
    expect(within(first as HTMLElement).getByRole('button', { name: 'Move up' })).toBeDisabled();
    await userEvent.click(within(first as HTMLElement).getByRole('button', { name: 'Move down' }));
    expect(rows(form)).toEqual(['Second', 'First']);
    const second = within(form).getAllByRole('listitem')[1] as HTMLElement;
    expect(within(second).getByRole('button', { name: 'Move down' })).toBeDisabled();
    await userEvent.click(within(second).getByRole('button', { name: 'Move up' }));
    await userEvent.click(within(within(form).getAllByRole('listitem')[0] as HTMLElement).getByRole('button', { name: 'Move down' }));
    await save(form);
    expect(doc()).toBe('[cards style="grid" data-x="1"]\nbetween\n[card title="Second"][/card]'
      + '\n[card title="First" href="/about"]Describe it.[/card]\n[/cards]');
  });

  it('the cards form edits a child in a second dialog and writes the result back to the item', async () => {
    await openEditor(cards.text, 2);
    await click('Edit block');
    const form = await screen.findByRole('dialog', { name: 'Edit Cards' });
    await userEvent.click(within(within(form).getAllByRole('listitem')[0] as HTMLElement).getByRole('button', { name: 'Edit' }));
    const child = await screen.findByRole('dialog', { name: 'Edit Card' });
    expect(field(child, 'card.href').value).toBe('/about');
    setField(child, 'card.title', 'Erste');
    await save(child);
    expect(dialogs()).toHaveLength(1);
    expect(rows(form)).toEqual(['Erste', 'Second']);
    // A child form cancelled writes nothing back.
    await userEvent.click(within(within(form).getAllByRole('listitem')[1] as HTMLElement).getByRole('button', { name: 'Edit' }));
    setField(top(), 'card.title', 'Discarded');
    await userEvent.click(within(top()).getByRole('button', { name: 'Cancel' }));
    expect(rows(form)).toEqual(['Erste', 'Second']);
    await save(form);
    expect(doc()).toBe(cards.text.replace('title="First"', 'title="Erste"'));
  });

  it('removing a child keeps the prose that stood before it, and a child without a title is listed as Untitled', async () => {
    const text = '[cards]\nIntro prose\n[card title="Gone"][/card]\n[card href="/x"][/card]\n[card title="Last"][/card]\n[/cards]';
    await openEditor(text, 2);
    await click('Edit block');
    const form = await screen.findByRole('dialog', { name: 'Edit Cards' });
    expect(rows(form)).toEqual(['Gone', 'Untitled', 'Last']);
    const removeFirst = () => userEvent.click(within(within(form).getAllByRole('listitem')[0] as HTMLElement).getByRole('button', { name: 'Remove' }));
    await removeFirst();
    expect(rows(form)).toEqual(['Untitled', 'Last']);
    await removeFirst();
    await removeFirst();
    expect(within(form).queryAllByRole('listitem')).toHaveLength(0);
    await click('Add Card');
    setField(top(), 'card.title', 'New');
    await save(top());
    await save(form);
    // The prose moved to the text after the last child; a new child goes after the existing ones.
    expect(doc()).toBe('[cards]\n[card title="New"][/card]\nIntro prose\n[/cards]');
  });

  it('unknown attributes and unmodelled child text survive an edit through the form', async () => {
    const hero = fixtures[2] as Fixture;
    await openEditor(`${hero.text}\n${cards.text}`, 2);
    await click('Edit block');
    let form = await screen.findByRole('dialog', { name: 'Edit Hero banner' });
    setField(form, 'hero.action', 'Write to us');
    await save(form);
    const heroAfter = hero.text.replace('action=\'Say "hi"\'', 'action="Write to us"');
    expect(doc()).toBe(`${heroAfter}\n${cards.text}`);

    await act(async () => { cm().dispatch({ selection: { anchor: heroAfter.length + 3 } }); });
    await click('Edit block');
    form = await screen.findByRole('dialog', { name: 'Edit Cards' });
    setField(form, 'cards.style', 'large');
    await save(form);
    expect(doc()).toBe(`${heroAfter}\n${cards.text.replace('style="grid"', 'style="large"')}`);
  });

  it('Edit block with the caret between a container\'s children opens the container\'s form', async () => {
    await openEditor(cards.text, cards.text.indexOf('between') + 2);
    await click('Edit block');
    expect(await screen.findByRole('dialog', { name: 'Edit Cards' })).toBeInTheDocument();
  });

  it('a choice the source holds outside the listed values is shown and must be changed before Save', async () => {
    const text = '[hero side="up"]Hello[/hero]';
    await openEditor(text, 2);
    await click('Edit block');
    const form = await screen.findByRole('dialog', { name: 'Edit Hero banner' });
    expect(field(form, 'hero.side').value).toBe('up');
    await save(form);
    expect(within(form).getByText('Pick one of the listed values.')).toBeInTheDocument();
    expect(doc()).toBe(text);
    setField(form, 'hero.side', 'left');
    await save(form);
    expect(doc()).toBe('[hero side="left"]Hello[/hero]');
  });

  it('removes a chosen file, and names a file the library no longer has by its id', async () => {
    fixtureMedia();
    const text = '[hero image="m1" file="gone"]Hello[/hero]';
    await openEditor(text, 2);
    await click('Edit block');
    const form = await screen.findByRole('dialog', { name: 'Edit Hero banner' });
    const image = mediaGroup(form, 'hero.image');
    expect(await within(image).findByText('m1.jpg')).toBeInTheDocument();
    expect(within(image).getByRole('button', { name: 'Change…' })).toBeInTheDocument();
    expect(within(mediaGroup(form, 'hero.file')).getByText('gone')).toBeInTheDocument();
    await userEvent.click(within(image).getByRole('button', { name: 'Remove' }));
    expect(within(image).getByRole('button', { name: 'Choose…' })).toBeInTheDocument();
    await save(form);
    expect(doc()).toBe('[hero file="gone"]Hello[/hero]');
  });
});

describe('block forms: refusals leave the text alone', () => {
  it('a required field blocks Save with a message', async () => {
    await openEditor('Keep me.');
    const form = await insertBlock('hero');
    await save(form);
    expect(dialogs()).toHaveLength(1);
    const body = field(form, 'hero.body');
    expect(body).toHaveAttribute('aria-invalid', 'true');
    expect(within(form).getByText('Fill this in.')).toBeInTheDocument();
    expect(doc()).toBe('Keep me.');
    setField(form, 'hero.body', 'Now filled.');
    expect(within(form).queryByText('Fill this in.')).toBeNull();
  });

  it('a container needs at least one child, and each child its title', async () => {
    await openEditor('[timeline]\n[event when="2020"][/event]\n[/timeline]', 2);
    await click('Edit block');
    const form = await screen.findByRole('dialog', { name: 'Edit Timeline' });
    await save(form);
    expect(within(within(form).getAllByRole('listitem')[0] as HTMLElement).getByText('Title: Fill this in.')).toBeInTheDocument();
    await userEvent.click(within(form).getByRole('button', { name: 'Remove' }));
    await save(form);
    expect(within(form).getByText('Add at least one.')).toBeInTheDocument();
    await click('Add Event');
    const child = top();
    await save(child);
    expect(within(child).getByText('Fill this in.')).toBeInTheDocument();
    setField(child, 'event.title', 'Started');
    await save(child);
    await save(form);
    expect(doc()).toBe('[timeline]\n[event title="Started"][/event]\n[/timeline]');
  });

  it('a number outside its range blocks Save with the range', async () => {
    await openEditor('');
    const form = await insertBlock('posts');
    setField(form, 'posts.count', '99');
    await save(form);
    expect(within(form).getByText('Enter a whole number from 1 to 12.')).toBeInTheDocument();
    expect(doc()).toBe('');
  });

  it('editBlockOutsideABlockDoesNothingVisibleToTheText', async () => {
    const text = 'Just prose, and an [image id="img1"] that is no block.';
    await openEditor(text, 3);
    await click('Edit block');
    expect(within(status()).getByText('Put the cursor inside a page block to edit it.')).toBeInTheDocument();
    await act(async () => { cm().dispatch({ selection: { anchor: text.indexOf('image') } }); });
    await click('Edit block');
    expect(dialogs()).toHaveLength(0);
    expect(doc()).toBe(text);
  });

  it('anUnclosedBlockIsLeftAloneWithANotice', async () => {
    const text = '[cards style="grid"]\n[card title="One"]Body[/card]\nno closer here';
    await openEditor(text, 2);
    await click('Edit block');
    expect(within(status()).getByText(/This Cards block cannot be read/)).toBeInTheDocument();
    expect(dialogs()).toHaveLength(0);
    expect(doc()).toBe(text);
  });

  it('a value holding both quote kinds shows the quote message and does not write', async () => {
    await openEditor('');
    const form = await insertBlock('hero');
    setField(form, 'hero.body', 'Hi');
    setField(form, 'hero.action', 'Say "hi", it\'s free');
    await save(form);
    expect(within(form).getByText('Use only one kind of quotation mark here, double or single, not both.')).toBeInTheDocument();
    expect(field(form, 'hero.action')).toHaveAttribute('aria-invalid', 'true');
    expect(doc()).toBe('');
  });

  it('a child value holding both quote kinds is refused beside the child', async () => {
    await openEditor('[cards]\n[card title="One"][/card]\n[/cards]', 2);
    await click('Edit block');
    const form = await screen.findByRole('dialog', { name: 'Edit Cards' });
    await userEvent.click(within(form).getByRole('button', { name: 'Edit' }));
    setField(top(), 'card.href', '/a"b\'c');
    await save(top());
    expect(within(top()).getByText('Use only one kind of quotation mark here, double or single, not both.')).toBeInTheDocument();
    expect(dialogs()).toHaveLength(2);
  });

  it('an unknown attribute holding both quote kinds is refused in the form and not written', async () => {
    const text = '[posts data-x=a"b\'c"\'\']';
    await openEditor(text, 2);
    await click('Edit block');
    const form = await screen.findByRole('dialog', { name: 'Edit Latest posts' });
    await save(form);
    expect(within(form).getByText(/data-x/)).toBeInTheDocument();
    expect(doc()).toBe(text);
  });

  it('Cancel leaves the document untouched and returns focus to the editor', async () => {
    await openEditor('[hero]Hello[/hero]', 2);
    await click('Edit block');
    const form = await screen.findByRole('dialog', { name: 'Edit Hero banner' });
    setField(form, 'hero.body', 'Changed');
    await userEvent.click(within(form).getByRole('button', { name: 'Cancel' }));
    expect(dialogs()).toHaveLength(0);
    expect(doc()).toBe('[hero]Hello[/hero]');
    await waitFor(() => { expect(document.activeElement).toBe(document.querySelector('.cm-content')); });

    await insertBlock('hero');
    await userEvent.keyboard('{Escape}');
    expect(dialogs()).toHaveLength(0);
    expect(doc()).toBe('[hero]Hello[/hero]');
  });

  it('Enter in a field neither closes the form nor writes', async () => {
    await openEditor('Keep me.');
    const form = await insertBlock('posts');
    fireEvent.submit(form.querySelector('form') as HTMLFormElement);
    expect(dialogs()).toHaveLength(1);
    expect(doc()).toBe('Keep me.');
  });

  it('typing in a field keeps the focus in that field', async () => {
    await openEditor('');
    const form = await insertBlock('hero');
    const body = field(form, 'hero.body');
    await userEvent.click(body);
    await userEvent.keyboard('Hello there');
    expect(body.value).toBe('Hello there');
    expect(document.activeElement).toBe(body);
  });

  it('Escape closes only the dialog on top', async () => {
    await openEditor('[cards]\n[card title="One"][/card]\n[/cards]', 2);
    await click('Edit block');
    const form = await screen.findByRole('dialog', { name: 'Edit Cards' });
    await userEvent.click(within(form).getByRole('button', { name: 'Edit' }));
    await screen.findByRole('dialog', { name: 'Edit Card' });
    await userEvent.click(within(mediaGroup(top(), 'card.image')).getByRole('button', { name: 'Choose…' }));
    await screen.findByRole('dialog', { name: 'Choose an image' });
    await userEvent.keyboard('{Escape}');
    expect(dialogs()).toHaveLength(2);
    expect(screen.getByRole('dialog', { name: 'Edit Card' })).toBeInTheDocument();
    await userEvent.keyboard('{Escape}');
    expect(dialogs()).toHaveLength(1);
    await userEvent.keyboard('{Escape}');
    expect(dialogs()).toHaveLength(0);
  });

  it('a form whose block changed underneath it writes nothing and says so', async () => {
    await openEditor('[hero]Hello[/hero]', 2);
    await click('Edit block');
    const form = await screen.findByRole('dialog', { name: 'Edit Hero banner' });
    await act(async () => { (window as unknown as { pressroomSetEntryText: (t: string) => void }).pressroomSetEntryText('Replaced'); });
    await save(form);
    expect(doc()).toBe('Replaced');
    expect(within(status()).getByText('The text changed while the form was open, so nothing was written.')).toBeInTheDocument();
  });

  it('the image field offers images only, a file field offers every file', async () => {
    await openEditor('');
    const form = await insertBlock('hero');
    await userEvent.click(within(mediaGroup(form, 'hero.image')).getByRole('button', { name: 'Choose…' }));
    let chooser = await screen.findByRole('dialog', { name: 'Choose an image' });
    expect(await within(chooser).findByLabelText('a.jpg', { selector: '.mediaObject' })).toBeInTheDocument();
    expect(within(chooser).queryByLabelText('guide.pdf', { selector: '.mediaObject' })).toBeNull();
    await userEvent.click(within(chooser).getByRole('button', { name: 'Cancel' }));
    await userEvent.click(within(mediaGroup(form, 'hero.file')).getByRole('button', { name: 'Choose…' }));
    chooser = await screen.findByRole('dialog', { name: 'Choose an image' });
    expect(await within(chooser).findByLabelText('guide.pdf', { selector: '.mediaObject' })).toBeInTheDocument();
  });

  it('the file Insert form offers every file, not only images, and writes id and title', async () => {
    fixtureMedia();
    await openEditor('');
    const form = await insertBlock('file');
    await userEvent.click(within(mediaGroup(form, 'file.id')).getByRole('button', { name: 'Choose…' }));
    const chooser = await screen.findByRole('dialog', { name: 'Choose an image' });
    expect(await within(chooser).findByLabelText('m2.pdf', { selector: '.mediaObject' })).toBeInTheDocument();
    await userEvent.click(within(chooser).getByLabelText('m2.pdf', { selector: '.mediaObject' }));
    setField(form, 'file.title', 'CV');
    await save(form);
    expect(doc()).toBe('[file id="m2" title="CV"]');
  });

  it('the icon field offers the icon names', async () => {
    await openEditor('[features]\n[feature title="A"][/feature]\n[/features]', 12);
    await click('Edit block');
    const form = await screen.findByRole('dialog', { name: 'Edit Feature' });
    const icon = field(form, 'feature.icon');
    const list = document.getElementById(icon.getAttribute('list') ?? '') as HTMLDataListElement;
    expect([...list.options].map((o) => o.value)).toContain('camera');
  });
});

describe('block forms: what a writer is told', () => {
  it('a link field says what it takes, and a link the page would drop blocks Save with a message', async () => {
    await openEditor('');
    const form = await insertBlock('hero');
    setField(form, 'hero.body', 'Hello');
    setField(form, 'hero.action', 'Call us');
    const href = field(form, 'hero.href');
    const hint = document.getElementById(href.getAttribute('aria-describedby')?.split(' ')[0] ?? '');
    expect(hint?.textContent).toContain('mailto:');
    setField(form, 'hero.href', 'tel:+15551234567');
    await save(form);
    expect(doc()).toBe('');
    expect(href).toHaveAttribute('aria-invalid', 'true');
    expect(within(form).getByText(/phone links, tel:, are not supported/)).toBeInTheDocument();
    setField(form, 'hero.href', '/about');
    await save(form);
    expect(doc()).toBe('[hero side="right" action="Call us" href="/about"]Hello[/hero]');
  });

  it('an icon name outside the set blocks Save', async () => {
    await openEditor('[features]\n[feature title="A" icon="kamera"][/feature]\n[/features]', 12);
    await click('Edit block');
    const form = await screen.findByRole('dialog', { name: 'Edit Feature' });
    await save(form);
    expect(within(form).getByText('Pick an icon from the list.')).toBeInTheDocument();
    setField(form, 'feature.icon', 'camera');
    await save(form);
    expect(doc()).toBe('[features]\n[feature icon="camera" title="A"][/feature]\n[/features]');
  });

  it('a failed Save moves the focus to the first marked field and says so in a live region', async () => {
    await openEditor('');
    const form = await insertBlock('posts');
    setField(form, 'posts.count', '40');
    setField(form, 'posts.category', 'travel');
    await save(form);
    await waitFor(() => { expect(document.activeElement).toBe(field(form, 'posts.count')); });
    expect(within(form).getByRole('status')).toHaveTextContent('Check the marked fields.');
    expect(doc()).toBe('');
  });

  it('a media field that fails validation is marked and described on its button', async () => {
    const image = BLOCK_SCHEMAS['hero']?.fields.find((f) => f.name === 'image');
    if (image === undefined) throw new Error('no hero image field');
    image.required = true;
    try {
      await openEditor('');
      const form = await insertBlock('hero');
      setField(form, 'hero.body', 'Hello');
      await save(form);
      const choose = within(mediaGroup(form, 'hero.image')).getByRole('button', { name: 'Choose…' });
      expect(choose).toHaveAttribute('aria-invalid', 'true');
      expect(document.getElementById(choose.getAttribute('aria-describedby') ?? '')).toHaveTextContent('Fill this in.');
      await waitFor(() => { expect(document.activeElement).toBe(choose); });
    } finally {
      image.required = false;
    }
  });

  it('choice values are shown in words, and the stored value is unchanged', async () => {
    await openEditor('');
    const form = await insertBlock('hero');
    const side = field(form, 'hero.side') as unknown as HTMLSelectElement;
    expect([...side.options].map((o) => o.textContent)).toEqual(['Right of the text', 'Left of the text', 'Behind the text']);
    await cancelDialog(form);
    const cards = await insertBlock('cards');
    const style = field(cards, 'cards.style') as unknown as HTMLSelectElement;
    expect([...style.options].map((o) => o.textContent)).toEqual(['List', 'Grid', 'Large']);
    await cancelDialog(cards);
    const section = await insertBlock('section');
    const tone = field(section, 'section.tone') as unknown as HTMLSelectElement;
    expect([...tone.options].map((o) => [o.value, o.textContent])).toEqual([['', ''], ['soft', 'Soft'], ['strong', 'Strong'], ['accent', 'Accent']]);
  });

  it('a container with text between its items says so, and one click removes that text', async () => {
    const cards = fixtures.find((f) => f.block === 'cards') as Fixture;
    await openEditor(cards.text, 2);
    await click('Edit block');
    const form = await screen.findByRole('dialog', { name: 'Edit Cards' });
    expect(within(form).getByText(/Text between the items won’t appear on the page/)).toBeInTheDocument();
    await userEvent.click(within(form).getByRole('button', { name: 'Remove that text' }));
    expect(within(form).queryByText(/Text between the items/)).toBeNull();
    await save(form);
    expect(doc()).toBe(cards.text.replace('\nbetween\n', '\n'));
  });

  it('a container whose items stand alone shows no such notice', async () => {
    const timeline = fixtures.find((f) => f.block === 'timeline') as Fixture;
    await openEditor(timeline.text, 2);
    await click('Edit block');
    const form = await screen.findByRole('dialog', { name: 'Edit Timeline' });
    expect(within(form).queryByText(/Text between the items/)).toBeNull();
  });

  it('the focus is in the form when it opens', async () => {
    await openEditor('');
    const form = await insertBlock('hero');
    await waitFor(() => { expect(form.contains(document.activeElement)).toBe(true); });
  });

  it('typing before the block while its form is open shifts its text: nothing is written, and the notice says why', async () => {
    const text = 'Intro.\n\n[hero side="left"]Hi[/hero]';
    await openEditor(text, text.indexOf('Hi'));
    await click('Edit block');
    const form = await screen.findByRole('dialog', { name: 'Edit Hero banner' });
    await act(async () => { cm().dispatch({ changes: { from: 0, insert: 'New first line. ' } }); });
    setField(form, 'hero.body', 'Changed');
    await save(form);
    expect(doc()).toBe(`New first line. ${text}`);
    expect(within(status()).getByText('The text changed while the form was open, so nothing was written.')).toBeInTheDocument();
  });
});
