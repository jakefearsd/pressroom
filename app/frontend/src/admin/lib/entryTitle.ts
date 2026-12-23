import type { components } from '../api/schema';

/** What a list calls an entry: its title, or for an untitled one its address, or its id. */
export function entryTitle(entry: Pick<components['schemas']['EntryView'], 'title' | 'anchor' | 'id'>): string {
  return entry.title !== undefined && entry.title !== '' ? entry.title : (entry.anchor ?? entry.id ?? '');
}
