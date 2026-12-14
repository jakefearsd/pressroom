import type { EditorHandle } from './CodeMirrorField';
import type { MediaChoice } from '../screens/media/MediaChooser';
import { mediaKindOf } from '../screens/media/shared';

/**
 * What the media chooser (and "new entry from media") puts in the text for a chosen file: an
 * [image] shortcode for an image, a [video] or [audio] shortcode for a video or audio file, and a
 * [file] shortcode for anything else (the card's title falls back to the file name). A captions
 * (.vtt) file is not insertable alone, since it only means something chosen in a video's form: null.
 * Ids are server-generated and never hold a quote or bracket; one that does cannot be written as an
 * attribute, so it is a programming error rather than something to escape.
 */
export function mediaInsertText(media: Pick<MediaChoice, 'id' | 'isImage' | 'contentType' | 'name'>): string | null {
  if (/["[\]]/.test(media.id)) {
    throw new Error(`A media id cannot be written into a shortcode: ${media.id}`);
  }
  if (media.isImage) return `[image id="${media.id}"]`;
  const kind = mediaKindOf(media.contentType, media.name);
  if (kind === 'captions') return null;
  return `[${kind ?? 'file'} id="${media.id}"]`;
}

/**
 * Puts what a chosen file stands for into the text at the caret. When there is nothing to insert (a captions file), a
 * slash-menu "/query" armed for this pick must not wait for the next insert, so it is disarmed.
 */
export function insertChosenMedia(editor: Pick<EditorHandle, 'insert' | 'replaceOnInsert'> | null, media: MediaChoice): void {
  const text = mediaInsertText(media);
  if (text !== null) {
    editor?.insert(text);
  } else {
    editor?.replaceOnInsert(null);
  }
}
