import { describe, expect, it } from 'vitest';
import { ChangeSet } from '@codemirror/state';
import { mapRendered, previewScrollFor, previewTopFor, RenderSequence } from '../../../src/admin/editor/previewSync';

/** One change over a document of `length`: `insert` at `from`, replacing up to `to`. */
const change = (length: number, from: number, to: number, insert = '') => ChangeSet.of([{ from, to, insert }], length).desc;

describe('mapRendered', () => {
  it('an offset with no later changes is itself', () => {
    expect(mapRendered(7, null)).toBe(7);
    expect(mapRendered(7, ChangeSet.empty(20).desc)).toBe(7);
  });

  it('text inserted before an offset shifts it', () => {
    expect(mapRendered(10, change(20, 0, 0, 'abc'))).toBe(13);
  });

  it('text inserted after does not', () => {
    expect(mapRendered(10, change(20, 15, 15, 'abc'))).toBe(10);
  });

  it('an offset inside deleted text maps to the deletion point', () => {
    expect(mapRendered(10, change(20, 5, 15))).toBe(5);
  });

  it('an offset past the rendered text holds at its end rather than throwing', () => {
    expect(mapRendered(99, change(20, 0, 0, 'abc'))).toBe(23);
  });
});

describe('previewTopFor', () => {
  const anchors = [{ offset: 10, top: 100 }, { offset: 30, top: 500 }];

  it('previewTopFor interpolates between two anchors', () => {
    expect(previewTopFor(10, anchors, 1000, 50)).toBe(100);
    expect(previewTopFor(20, anchors, 1000, 50)).toBe(300);
    expect(previewTopFor(30, anchors, 1000, 50)).toBe(500);
  });

  it('clamps before the first and after the last', () => {
    // The map runs from the top of both panes, through the anchors, to both ends; outside it, it holds at the end.
    expect(previewTopFor(5, anchors, 1000, 50)).toBe(50);
    expect(previewTopFor(40, anchors, 1000, 50)).toBe(750);
    expect(previewTopFor(-3, anchors, 1000, 50)).toBe(0);
    expect(previewTopFor(80, anchors, 1000, 50)).toBe(1000);
  });

  it('skips an anchor that does not move down from the one before it, so the map never folds back', () => {
    // Columns side by side share a top; a block laid out above its predecessor would fold the map.
    const folded = [{ offset: 10, top: 100 }, { offset: 20, top: 100 }, { offset: 25, top: 50 }, { offset: 30, top: 500 }];
    expect(previewTopFor(20, folded, 1000, 50)).toBe(300);
  });

  it('returns null for fewer than two anchors', () => {
    expect(previewTopFor(5, [], 1000, 50)).toBeNull();
    expect(previewTopFor(5, [{ offset: 0, top: 0 }], 1000, 50)).toBeNull();
  });
});

describe('previewScrollFor', () => {
  const anchors = [{ offset: 10, top: 100 }, { offset: 30, top: 500 }];

  it('follows the editor\'s top line while the editor is short of its end', () => {
    expect(previewScrollFor({ offset: 20, length: 50, atEnd: false }, anchors, 1000)).toBe(300);
  });

  it('takes the preview to its end when the editor is scrolled to its end, so a tall last block can be reached', () => {
    expect(previewScrollFor({ offset: 20, length: 50, atEnd: true }, anchors, 1000)).toBe(1000);
  });

  it('leaves the fraction to it with fewer than two anchors, at the end too', () => {
    expect(previewScrollFor({ offset: 20, length: 50, atEnd: true }, [{ offset: 0, top: 0 }], 1000)).toBeNull();
    expect(previewScrollFor({ offset: 20, length: 50, atEnd: false }, [], 1000)).toBeNull();
  });
});

describe('RenderSequence', () => {
  it('numbers each render and shows the first answer', () => {
    const renders = new RenderSequence();
    const seq = renders.begin(10);
    expect(seq).toBe(1);
    expect(renders.shown).toBe(0);
    expect(renders.show(seq)).toBe(true);
    expect(renders.shown).toBe(1);
  });

  it('a response that arrives after a newer one is not posted', () => {
    const renders = new RenderSequence();
    const older = renders.begin(10);
    const newer = renders.begin(10);
    expect(renders.show(newer)).toBe(true);
    expect(renders.show(older)).toBe(false);
    expect(renders.shown).toBe(newer);
  });

  it('maps an offset of the render on screen through every change made since its text was read', () => {
    const renders = new RenderSequence();
    const seq = renders.begin(20);
    renders.change(change(20, 0, 0, 'abc'));
    expect(renders.show(seq)).toBe(true);
    renders.change(change(23, 0, 0, 'xy'));
    expect(renders.map(seq, 10)).toBe(15);
  });

  it('a render begun after a change does not count that change', () => {
    const renders = new RenderSequence();
    renders.begin(20);
    renders.change(change(20, 0, 0, 'abc'));
    const second = renders.begin(23);
    expect(renders.show(second)).toBe(true);
    expect(renders.map(second, 10)).toBe(10);
  });

  it('maps nothing for a render that is not the one on screen', () => {
    const renders = new RenderSequence();
    expect(renders.map(0, 3)).toBeNull();
    const first = renders.begin(20);
    renders.show(first);
    const second = renders.begin(20);
    renders.show(second);
    expect(renders.map(first, 3)).toBeNull();
    expect(renders.map(second, 3)).toBe(3);
  });

  it('maps nothing once a change does not fit the text a render was read from, rather than guessing', () => {
    const renders = new RenderSequence();
    const seq = renders.begin(20);
    renders.show(seq);
    renders.change(change(25, 0, 0, 'abc'));
    expect(renders.map(seq, 3)).toBeNull();
    renders.change(change(28, 0, 0, 'abc'));
    expect(renders.map(seq, 3)).toBeNull();
  });
});
