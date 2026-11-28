import { describe, expect, it } from 'vitest';
import { mediaInsertText } from '../../../src/admin/editor/mediaInsert';
import type { MediaChoice } from '../../../src/admin/screens/media/MediaChooser';

function choice(id: string, name: string, isImage: boolean): MediaChoice {
  return { id, name, url: `https://x/m/${id}`, isImage, file: {} as MediaChoice['file'] };
}

describe('mediaInsertText', () => {
  it('imageBecomesAnImageShortcode', () => {
    expect(mediaInsertText(choice('img1', 'a.jpg', true))).toBe('[image id="img1"]');
  });

  it('aPdfBecomesAFileShortcode', () => {
    expect(mediaInsertText(choice('pdf-1', 'cv.pdf', false))).toBe('[file id="pdf-1"]');
  });

  it('anyNonImageBecomesAFileShortcode', () => {
    expect(mediaInsertText(choice('d1', 'a.docx', false))).toBe('[file id="d1"]');
    expect(mediaInsertText(choice('z1', 'a.zip', false))).toBe('[file id="z1"]');
    const untyped: MediaChoice = { ...choice('n1', 'noext', false), file: { contentType: null } as unknown as MediaChoice['file'] };
    expect(mediaInsertText(untyped)).toBe('[file id="n1"]');
  });

  it('aQuoteInTheIdIsRefused', () => {
    expect(() => mediaInsertText(choice('a"b', 'x.pdf', false))).toThrow(Error);
    expect(() => mediaInsertText(choice('a]b', 'x.jpg', true))).toThrow(Error);
    expect(() => mediaInsertText(choice('a[b', 'x.jpg', true))).toThrow(Error);
  });
});
