import type { MediaChoice } from '../screens/media/MediaChooser';

/**
 * What the media chooser (and "new entry from media") puts in the text for a chosen file: an
 * [image] shortcode for an image and a [file] shortcode for anything else (the card's title falls
 * back to the file name). Ids
 * are server-generated and never hold a quote or bracket; one that does cannot be written as an
 * attribute, so it is a programming error rather than something to escape.
 */
export function mediaInsertText(media: Pick<MediaChoice, 'id' | 'isImage'>): string {
  if (/["[\]]/.test(media.id)) {
    throw new Error(`A media id cannot be written into a shortcode: ${media.id}`);
  }
  return `[${media.isImage ? 'image' : 'file'} id="${media.id}"]`;
}
