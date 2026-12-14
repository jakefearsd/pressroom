import type { MediaView } from '../../api/media';

/** The admin thumbnail, as AdminUrls.mediaThumbnail builds it. */
export const thumbnailUrl = (file: MediaView): string => `${file.url ?? ''}?t=true`;

export const isImage = (file: Pick<MediaView, 'contentType'>): boolean => (file.contentType ?? '').startsWith('image/');

/** What the MediaFileEdit crop section needs: a JPEG or PNG the server stored dimensions for. */
export const isCroppable = (file: MediaView): boolean =>
  ['image/jpeg', 'image/png'].includes(file.contentType ?? '') && (file.width ?? 0) > 0 && (file.height ?? 0) > 0;

/** MediaFileAdd's formatSize: bytes up to GB, one decimal above bytes. */
export function formatSize(bytes: number): string {
  const units = ['B', 'KB', 'MB', 'GB'];
  let unit = 0;
  let size = bytes;
  while (size >= 1024 && unit < units.length - 1) {
    size /= 1024;
    unit++;
  }
  return `${unit === 0 ? String(size) : size.toFixed(1)} ${units[unit] ?? 'B'}`;
}

/** The library's route, optionally on a folder. */
export const libraryPath = (handle: string, directoryId?: string): string =>
  `/weblogs/${encodeURIComponent(handle)}/media${directoryId === undefined || directoryId === '' ? '' : `?dir=${encodeURIComponent(directoryId)}`}`;

/** One file's edit screen. */
export const mediaEditPath = (handle: string, id: string): string =>
  `/weblogs/${encodeURIComponent(handle)}/media/${encodeURIComponent(id)}`;

/** A new entry seeded from these media files: the React editor reads `mediaId` (what entryAddWithMediaFile.rol took as selectedImages). */
export const newEntryPath = (handle: string, mediaIds: Iterable<string>): string =>
  `/weblogs/${encodeURIComponent(handle)}/entries/new${[...mediaIds].map((id, i) => `${i === 0 ? '?' : '&'}mediaId=${encodeURIComponent(id)}`).join('')}`;

/** Splits a tags field on spaces and commas, as the edit form's do. */
export const splitTags = (value: string): string[] => value.split(/[\s,]+/).filter((tag) => tag !== '');

/** What a file is to the editor and the upload limit: the video, audio and captions files an author may upload. */
export type MediaKind = 'video' | 'audio' | 'captions';

const KIND_BY_TYPE: Readonly<Record<string, MediaKind>> = {
  'video/mp4': 'video', 'video/x-m4v': 'video', 'video/webm': 'video',
  'audio/mpeg': 'audio', 'audio/mp3': 'audio', 'audio/x-mp3': 'audio', 'audio/mp4': 'audio', 'audio/x-m4a': 'audio',
  'audio/m4a': 'audio', 'audio/ogg': 'audio', 'audio/x-vorbis+ogg': 'audio', 'audio/opus': 'audio', 'text/vtt': 'captions'
};
const KIND_BY_EXTENSION: Readonly<Record<string, MediaKind>> = {
  mp4: 'video', m4v: 'video', webm: 'video', mp3: 'audio', m4a: 'audio', ogg: 'audio', oga: 'audio', opus: 'audio', vtt: 'captions'
};
/** Stated types that say nothing about the content: the extension decides. */
const EXTENSION_DECIDES = ['application/octet-stream', 'application/ogg'];
/** What browsers commonly send for a .vtt: it makes a .vtt captions, never anything video or audio. */
const TEXT_PLAIN = 'text/plain';

/**
 * The kind of a file, as MediaKinds.kindOf decides it on the server (a hand mirror, pinned by tests): the
 * content type decides when it names a type we know; the extension decides only when the type is blank,
 * octet-stream or application/ogg, and text/plain on a .vtt is captions. Any other type (text/html,
 * application/pdf, text/plain on a video or audio name) is no kind, whatever the name says.
 */
export function mediaKindOf(contentType: string | null | undefined, fileName: string | null | undefined): MediaKind | null {
  const type = (contentType ?? '').split(';')[0]?.trim().toLowerCase() ?? '';
  const byType = KIND_BY_TYPE[type];
  if (byType !== undefined) return byType;
  const name = fileName ?? '';
  const dot = name.lastIndexOf('.');
  const byExtension = dot < 0 ? null : (KIND_BY_EXTENSION[name.slice(dot + 1).trim().toLowerCase()] ?? null);
  if (type === TEXT_PLAIN) return byExtension === 'captions' ? 'captions' : null;
  if (type !== '' && !EXTENSION_DECIDES.includes(type)) return null;
  return byExtension;
}
