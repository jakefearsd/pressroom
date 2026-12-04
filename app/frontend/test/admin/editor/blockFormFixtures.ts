import { readFileSync } from 'node:fs';
import { fireEvent, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { API, server } from './harness';

/** The shared block-form fixtures and the helpers the form tests (blockForms.test.tsx, rich/richCardForms.test.tsx) read them with. */
export interface FixtureItem { lead: string; values: Record<string, string>; extras: [string, string][]; }
export interface Fixture {
  note: string; block: string; values: Record<string, string>; extras: [string, string][];
  items?: FixtureItem[]; tail?: string; text: string;
}
export const fixtures: Fixture[] = JSON.parse(readFileSync('../src/test/resources/shortcodes/block-forms.json', 'utf8'));

/** The English label of each field, as the form shows it (block.<block>.<field>, block.<block>.<child>.<field>). */
export const LABELS: Record<string, string> = {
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
export const CARD_LABELS: Record<string, string> = {
  hero: 'Hero banner', features: 'Feature columns', cards: 'Cards', timeline: 'Timeline', posts: 'Latest posts', section: 'Section',
  file: 'Document download', video: 'Video', audio: 'Audio'
};
export const CHILD_LABELS: Record<string, string> = { feature: 'Feature', card: 'Card', event: 'Event' };
/** What the chooser of a field filtered by kind offers (the fixtures' ids m1/m2 are a video, an audio file and a captions file there). */
export const CHOOSER_NAMES: Record<string, string> = { 'video.id': 'clip.mp4', 'audio.id': 'song.mp3', 'video.captions': 'de.vtt' };
/** The fixtures' media ids, offered by the chooser under these names. */
export const FILE_NAMES: Record<string, string> = { m1: 'm1.jpg', m2: 'm2.pdf', m3: 'm3.jpg', img1: 'a.jpg', doc1: 'guide.pdf' };

export function fixtureMedia() {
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

export const field = (scope: HTMLElement, key: string) => within(scope).getByLabelText(LABELS[key] ?? key) as HTMLInputElement;
export const setField = (scope: HTMLElement, key: string, value: string) => { fireEvent.change(field(scope, key), { target: { value } }); };
export const mediaGroup = (scope: HTMLElement, key: string) => within(scope).getByRole('group', { name: LABELS[key] });

/** A video's empty caption that does not apply (the address's once a file is chosen, the file's once an address is given): not shown. */
export const hiddenCaption = (f: Fixture, name: string): boolean => f.block === 'video' && (f.values[name] ?? '') === ''
  && ((name === 'caption' && (f.values['id'] ?? '') !== '') || (name === 'body' && (f.values['url'] ?? '') !== ''));

export const rows = (scope: HTMLElement) => within(scope).getAllByRole('listitem').map((li) => li.querySelector('.block-item-title')?.textContent);
export const save = (scope: HTMLElement) => userEvent.click(within(scope).getByRole('button', { name: 'Save' }));
