import { ChangeSet, type ChangeDesc } from '@codemirror/state';

/** Where a marked block of the preview starts: its source offset, and its top in the frame's own (unscaled) pixels. */
export interface Anchor {
  offset: number;
  top: number;
}

/**
 * The offset in today's text of an offset in the text that was rendered. A position inside text deleted since
 * maps to where the deletion was; one past the rendered text holds at its end.
 */
export function mapRendered(offset: number, since: ChangeDesc | null): number {
  if (since === null) {
    return offset;
  }
  return since.mapPos(Math.min(Math.max(0, offset), since.length), 1);
}

/**
 * Preview scrollTop for an editor position, interpolating between the anchors around it; null when there are fewer
 * than two anchors. The map runs from the top of both panes (0, 0) through the anchors to both ends
 * (docLength, previewHeight), the shape of Wikantik's scrollSync: an anchor is kept only where both coordinates move
 * on from the last one kept, so columns side by side, or a block laid out above its predecessor, cannot fold the map
 * back on itself. Outside the map the answer holds at its end.
 */
export function previewTopFor(editorOffset: number, anchors: readonly Anchor[], previewHeight: number, docLength: number): number | null {
  if (anchors.length < 2) {
    return null;
  }
  const points: Anchor[] = [{ offset: 0, top: 0 }];
  for (const point of [...anchors, { offset: docLength, top: previewHeight }]) {
    const last = points[points.length - 1] as Anchor;
    if (point.offset > last.offset && point.top > last.top) {
      points.push(point);
    }
  }
  const first = points[0] as Anchor;
  if (editorOffset <= first.offset) {
    return first.top;
  }
  for (let i = 1; i < points.length; i++) {
    const a = points[i - 1] as Anchor;
    const b = points[i] as Anchor;
    if (editorOffset < b.offset) {
      return a.top + ((editorOffset - a.offset) / (b.offset - a.offset)) * (b.top - a.top);
    }
  }
  return (points[points.length - 1] as Anchor).top;
}

/** Where the editor is: the offset at its top line, its text's length, and whether it is scrolled to its end. */
export interface EditorPlace {
  offset: number;
  length: number;
  atEnd?: boolean;
}

/**
 * Preview scrollTop for where the editor is: by block (previewTopFor), except that an editor scrolled to its end
 * takes the preview to its end. The editor's top line stops short of the last block once the editor can scroll no
 * further, so without this a tall last block could never be reached. Null with fewer than two anchors.
 */
export function previewScrollFor(editor: EditorPlace, anchors: readonly Anchor[], previewHeight: number): number | null {
  if (anchors.length < 2) {
    return null;
  }
  return editor.atEnd === true ? previewHeight : previewTopFor(editor.offset, anchors, previewHeight, editor.length);
}

/**
 * The renders of one preview: each request is numbered when its text is read, only an answer newer than the one on
 * screen is shown, and every document change made since a render's text was read is composed for it, so an offset
 * the preview reports can be carried into today's text. A change that does not fit the text a render was read from
 * (the editor and the read text disagreed) leaves that render unmappable: its offsets are refused, never guessed.
 */
export class RenderSequence {
  private last = 0;
  private onScreen = 0;
  /** Per render in flight or on screen: the changes since its text was read; null once they are unknown. */
  private readonly since = new Map<number, ChangeDesc | null>();

  /** The seq of the render on screen; 0 before any. */
  get shown(): number {
    return this.onScreen;
  }

  /** A render starts over a text of `length`: its seq, and nothing changed since yet. */
  begin(length: number): number {
    this.last += 1;
    this.since.set(this.last, ChangeSet.empty(length).desc);
    return this.last;
  }

  /** A document change, composed into what has changed since each render's text. */
  change(change: ChangeDesc): void {
    for (const [seq, since] of this.since) {
      this.since.set(seq, since !== null && since.newLength === change.length ? since.composeDesc(change) : null);
    }
  }

  /** Render `seq` answered: true when it is newer than the one on screen, and it is then the one on screen. */
  show(seq: number): boolean {
    if (seq <= this.onScreen || !this.since.has(seq)) {
      this.since.delete(seq);
      return false;
    }
    this.since.delete(this.onScreen);
    this.onScreen = seq;
    return true;
  }

  /** The offset in today's text of an offset in render `seq`; null unless it is the render on screen and mappable. */
  map(seq: number, offset: number): number | null {
    const since = seq === this.onScreen ? this.since.get(seq) : undefined;
    return since === undefined || since === null ? null : mapRendered(offset, since);
  }
}
