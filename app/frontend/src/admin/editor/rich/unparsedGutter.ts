import { RangeSet, type EditorState, type Extension } from '@codemirror/state';
import { EditorView, GutterMarker, ViewPlugin, gutter, type ViewUpdate } from '@codemirror/view';
import type { CardScan } from './cardScan';
import { cardField } from './cardField';
import { cardScanField } from './cardScanField';
import { cardLabel } from './cardWidget';
import { richHostFacet } from './richHost';

const SVG = 'http://www.w3.org/2000/svg';

/** The warning triangle of the approved mock (Bootstrap Icons' exclamation-triangle). */
const WARN_PATHS = [
  'M7.938 2.016A.13.13 0 0 1 8.002 2a.13.13 0 0 1 .063.016.15.15 0 0 1 .054.057l6.857 11.667c.036.06.035.124.002.183a.2.2 0 0 1-.054.06.1.1 0 0 1-.066.017H1.146a.1.1 0 0 1-.066-.017.2.2 0 0 1-.054-.06.18.18 0 0 1 .002-.183L7.884 2.073a.15.15 0 0 1 .054-.057m1.044-.45a1.13 1.13 0 0 0-1.96 0L.165 13.233c-.457.778.091 1.767.98 1.767h13.713c.889 0 1.438-.99.98-1.767z',
  'M7.002 12a1 1 0 1 1 2 0 1 1 0 0 1-2 0M7.1 5.995a.905.905 0 1 1 1.8 0l-.35 3.507a.552.552 0 0 1-1.1 0z'
];

/** The marker on an unparsed opener's line: the existing `blockForm.unparsable` wording as its name and tooltip. */
class UnparsedMarker extends GutterMarker {
  constructor(readonly wording: string) {
    super();
  }

  override eq(other: GutterMarker): boolean {
    return other instanceof UnparsedMarker && other.wording === this.wording;
  }

  override toDOM(): Node {
    const span = document.createElement('span');
    span.className = 'rich-unparsed';
    span.setAttribute('role', 'img');
    span.setAttribute('title', this.wording);
    span.setAttribute('aria-label', this.wording);
    const svg = document.createElementNS(SVG, 'svg');
    svg.setAttribute('viewBox', '0 0 16 16');
    svg.setAttribute('aria-hidden', 'true');
    for (const d of WARN_PATHS) {
      const path = document.createElementNS(SVG, 'path');
      path.setAttribute('d', d);
      path.setAttribute('fill', 'currentColor');
      svg.append(path);
    }
    span.append(svg);
    return span;
  }
}

/** Markers per scan: the gutter asks on every update, and a scan only changes with the text. */
const cache = new WeakMap<CardScan, RangeSet<GutterMarker>>();

function markers(view: EditorView): RangeSet<GutterMarker> {
  const { scan } = view.state.field(cardField);
  let set = cache.get(scan);
  if (set === undefined) {
    const { t } = view.state.facet(richHostFacet);
    set = RangeSet.of(scan.unparsed.map((u) =>
      new UnparsedMarker(t('blockForm.unparsable', cardLabel(t, u.name))).range(view.state.doc.lineAt(u.from).from)), true);
    cache.set(scan, set);
  }
  return set;
}

/** The unparsed opener whose line holds the main caret, as that line's start and the words to say; null when none does. */
function unparsedUnderCaret(state: EditorState): { line: number; wording: string } | null {
  const scan = state.field(cardScanField, false);
  const { t } = state.facet(richHostFacet);
  const { head } = state.selection.main;
  for (const u of scan?.unparsed ?? []) {
    const line = state.doc.lineAt(u.from);
    if (line.from <= head && head <= line.to) return { line: line.from, wording: t('blockForm.unparsable', cardLabel(t, u.name)) };
  }
  return null;
}

/**
 * The gutter marker is aria-hidden (CodeMirror hides its gutters), so a screen reader never meets it: when the caret
 * arrives on an unparsed opener's line the same wording is announced, once per arrival (typing along the line, which
 * keeps the caret on it, says nothing more). Deferred a microtask (no dispatch inside an update); nothing while composing.
 */
const announceUnparsed = ViewPlugin.fromClass(class {
  line = -1;

  constructor(readonly view: EditorView) {}

  update(update: ViewUpdate): void {
    if (!update.selectionSet && !update.docChanged) return;
    const here = unparsedUnderCaret(update.state);
    const line = here?.line ?? -1;
    if (line === this.line) return;
    this.line = line;
    if (here === null || update.view.composing) return;
    const { wording } = here;
    queueMicrotask(() => {
      if (this.view.dom.isConnected && !this.view.composing) this.view.dispatch({ effects: EditorView.announce.of(wording) });
    });
  }
});

/** Rich's gutter: it holds only the unparsable-block marker; the announcer says the same to a screen reader. */
export function unparsedGutter(): Extension {
  return [gutter({ class: 'rich-gutter', markers }), announceUnparsed];
}
