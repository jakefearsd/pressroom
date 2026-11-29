import { describe, expect, it } from 'vitest';
import { mediaInsertText } from '../../../src/admin/editor/mediaInsert';

type Input = Parameters<typeof mediaInsertText>[0];
const media = (id: string, name: string, contentType: string | null, isImage = false): Input =>
  ({ id, name, contentType: contentType ?? '', isImage });

describe('mediaInsertText', () => {
  it('imageBecomesAnImageShortcode', () => {
    expect(mediaInsertText(media('img1', 'a.jpg', 'image/jpeg', true))).toBe('[image id="img1"]');
  });

  it('aPdfBecomesAFileShortcode', () => {
    expect(mediaInsertText(media('pdf-1', 'cv.pdf', 'application/pdf'))).toBe('[file id="pdf-1"]');
  });

  it('anyNonImageBecomesAFileShortcode', () => {
    expect(mediaInsertText(media('d1', 'a.docx', 'application/vnd.openxmlformats'))).toBe('[file id="d1"]');
    expect(mediaInsertText(media('z1', 'a.zip', 'application/zip'))).toBe('[file id="z1"]');
    expect(mediaInsertText(media('n1', 'noext', null))).toBe('[file id="n1"]');
  });

  it('imageAndFileUnchanged', () => {
    // a type that merely looks like a medium is still a document: text/html named .mp4 is no video
    expect(mediaInsertText(media('h1', 'page.mp4', 'text/html'))).toBe('[file id="h1"]');
    expect(mediaInsertText(media('t1', 'clip.mp4', 'text/plain'))).toBe('[file id="t1"]');
    expect(mediaInsertText(media('i1', 'x.mp4', 'image/png', true))).toBe('[image id="i1"]');
  });

  it('videoFileInsertsVideoShortcode', () => {
    expect(mediaInsertText(media('v1', 'a.mp4', 'video/mp4'))).toBe('[video id="v1"]');
    expect(mediaInsertText(media('v2', 'a.webm', 'video/webm'))).toBe('[video id="v2"]');
    expect(mediaInsertText(media('v3', 'a.m4v', 'video/x-m4v'))).toBe('[video id="v3"]');
    expect(mediaInsertText(media('v4', 'a.mp4', 'Video/MP4; codecs=avc1'))).toBe('[video id="v4"]');
  });

  it('audioFileInsertsAudioShortcode', () => {
    expect(mediaInsertText(media('a1', 'a.mp3', 'audio/mpeg'))).toBe('[audio id="a1"]');
    expect(mediaInsertText(media('a2', 'a.m4a', 'audio/mp4'))).toBe('[audio id="a2"]');
    expect(mediaInsertText(media('a3', 'a.m4a', 'audio/x-m4a'))).toBe('[audio id="a3"]');
    expect(mediaInsertText(media('a4', 'a.ogg', 'audio/ogg'))).toBe('[audio id="a4"]');
    // what some systems send for Ogg Vorbis and Opus: aliases of audio/ogg, as MediaKinds has them
    expect(mediaInsertText(media('a5', 'a.ogg', 'audio/x-vorbis+ogg'))).toBe('[audio id="a5"]');
    expect(mediaInsertText(media('a6', 'a.bin', 'Audio/Opus; codecs=opus'))).toBe('[audio id="a6"]');
  });

  it('vttIsNotInsertable', () => {
    expect(mediaInsertText(media('c1', 'de.vtt', 'text/vtt'))).toBeNull();
    expect(mediaInsertText(media('c2', 'de.vtt', 'application/octet-stream'))).toBeNull();
    expect(mediaInsertText(media('c3', 'de.vtt', ''))).toBeNull();
    // what browsers commonly send for a .vtt: captions, as the server stores it (text/vtt)
    expect(mediaInsertText(media('c4', 'de.vtt', 'text/plain'))).toBeNull();
  });

  it('extensionFallbackWhenTypeMissing', () => {
    expect(mediaInsertText(media('v1', 'clip.MP4', ''))).toBe('[video id="v1"]');
    expect(mediaInsertText(media('v2', 'clip.webm', 'application/octet-stream'))).toBe('[video id="v2"]');
    expect(mediaInsertText(media('a1', 'song.opus', 'application/ogg'))).toBe('[audio id="a1"]');
    expect(mediaInsertText(media('a2', 'song.mp3', ''))).toBe('[audio id="a2"]');
    expect(mediaInsertText(media('n1', 'noext', ''))).toBe('[file id="n1"]');
  });

  it('unsafeIdStillThrows', () => {
    expect(() => mediaInsertText(media('a"b', 'x.pdf', 'application/pdf'))).toThrow(Error);
    expect(() => mediaInsertText(media('a]b', 'x.jpg', 'image/jpeg', true))).toThrow(Error);
    expect(() => mediaInsertText(media('a[b', 'x.mp4', 'video/mp4'))).toThrow(Error);
    expect(() => mediaInsertText(media('a"b', 'x.vtt', 'text/vtt'))).toThrow(Error);
  });
});
