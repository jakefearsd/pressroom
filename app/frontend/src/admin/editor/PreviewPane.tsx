import { useEffect, useImperativeHandle, useLayoutEffect, useRef, useState, type Ref } from 'react';
import type { ChangeDesc } from '@codemirror/state';
import { useLatest } from './useLatest';
import { call } from '../api/client';
import { useApi, useBoot } from '../context';
import { useT } from '../i18n/messages';
import { DEVICE_WIDTH, type PreviewWidth } from './previewSettings';
import { fitBox, frameBox } from './previewScale';
import { previewScrollFor, RenderSequence, type Anchor, type EditorPlace } from './previewSync';

export const PREVIEW_DEBOUNCE_MS = 400;

export interface PreviewHandle {
  /**
   * Scrolls the preview to follow the editor: the block at the editor's top line to the frame's top, interpolated
   * between the marked blocks; by the editor's scroll fraction while fewer than two marks are on screen.
   */
  scroll(): void;
  /** A change to the editor's text, so offsets from a render of older text can be carried into today's. */
  docChanged(change: ChangeDesc): void;
}

interface Props {
  handle: string;
  /** The saved entry (or page) being edited; absent for a new one (previews a scratch row). */
  entryId: string | undefined;
  /** What is being written: an entry (the default) or a static page, which has its own preview routes and shell. */
  kind?: 'entry' | 'page';
  /** A page's title, shown above its text in the page shell; an entry's shell has no title and is sent none. */
  title?: string;
  /** The editor's current text. */
  text: string;
  /**
   * The editor's document as it is now, read when a render starts; `text` when absent. The prop follows the editor
   * only once React commits, while document changes are composed as they happen, so the text a render is of must
   * come from the document they apply to.
   */
  currentText?: () => string;
  /** Whether the pane is on screen: nothing is rendered while the author is only writing. */
  visible: boolean;
  /** The device the page is laid out as: Phone and Desktop are previewSettings.DEVICE_WIDTH CSS pixels wide, scaled down to the pane; Fit is the pane's own width, 1:1. */
  width: PreviewWidth;
  scrollFraction: () => number;
  /**
   * Where the editor is (its top line's offset, its length, whether it is at its end), for scrolling by block, else
   * by fraction. Absent while the editor is hidden (Full), and null while its text fits it without scrolling: then
   * nothing places the preview (a fill sends no place, a fresh measure or a scroll sends nothing), so the frame keeps
   * its own scroll and the author's place in a short page.
   */
  editorTop?: () => EditorPlace | null;
  /** A click in the preview, at the offset in today's text of the marked block that holds it. */
  onSourceClick?: (offset: number) => void;
  ref?: Ref<PreviewHandle>;
}

const finite = (value: unknown): number | null => (typeof value === 'number' && Number.isFinite(value) ? value : null);

/** The anchors a shell reported, keeping only well-formed ones. */
function anchorList(value: unknown): Anchor[] {
  if (!Array.isArray(value)) {
    return [];
  }
  return value.flatMap((item: unknown) => {
    const { offset, top } = (item ?? {}) as { offset?: unknown; top?: unknown };
    const o = finite(offset);
    const t = finite(top);
    return o === null || t === null ? [] : [{ offset: o, top: t }];
  });
}

/**
 * The weblog's own theme around one empty article: the shell the preview posts server HTML into (PreviewServlet
 * ?shell=true). A page's shell (&kind=page) is laid out like the theme's page, with the page title above the article.
 */
export function previewShellUrl(contextPath: string, handle: string, kind: 'entry' | 'page' = 'entry'): string {
  const shell = `${contextPath}/pressroom-ui/authoring/preview/${encodeURIComponent(handle)}/?shell=true`;
  return kind === 'page' ? `${shell}&kind=page` : shell;
}

/**
 * The live preview, as EditorScript.jsp built it: the server renders the Markdown (only it can
 * expand [gallery] and [map]), and the HTML is posted into a sandboxed iframe of the weblog's
 * theme, so prose is shown set the way it will publish. At most one render is in flight; edits
 * made meanwhile collapse into one follow-up, so a slow render never paints over a newer one.
 * The HTML never enters this document, so nothing here needs dangerouslySetInnerHTML.
 *
 * The server marks each block with the offset of its source (sourceMarks), and the shell reports where the marked
 * blocks sit and which one a click landed in. Those offsets are into the text of one render, numbered when its text
 * was read (RenderSequence); the edits made since are composed, so a click finds its source in today's text.
 */
export function PreviewPane({
  handle, entryId, kind = 'entry', title, text, currentText, visible, width, scrollFraction, editorTop, onSourceClick, ref
}: Props) {
  const t = useT();
  const api = useApi();
  const { contextPath } = useBoot();
  const frame = useRef<HTMLIFrameElement>(null);
  const pane = useRef<HTMLDivElement>(null);
  const [paneSize, setPaneSize] = useState({ width: 0, height: 0 });
  const ready = useRef(false);
  const inflight = useRef(false);
  const pending = useRef(false);
  const latest = useLatest({ text, currentText, title, scrollFraction, editorTop, onSourceClick, entryId });
  const renders = useRef(new RenderSequence());
  /** Where the marked blocks of the render on screen sit, as the shell last measured them. */
  const anchors = useRef<{ seq: number; anchors: readonly Anchor[]; height: number } | null>(null);

  const post = (message: Record<string, unknown>) => {
    frame.current?.contentWindow?.postMessage(message, window.location.origin);
  };

  /** Where the editor is, or null when nothing should place the preview: the editor is hidden, or cannot scroll. */
  const editorPlace = (): EditorPlace | null => latest.current.editorTop?.() ?? null;

  /** The frame's scrollTop for the editor at `place`, from the anchors of the render on screen; null without them. */
  const editorBlockTop = (place: EditorPlace): number | null => {
    const measured = anchors.current;
    if (measured === null) {
      return null;
    }
    const mapped: Anchor[] = [];
    for (const anchor of measured.anchors) {
      // Null once another render is on screen, or once the edits since this one are unknown.
      const today = renders.current.map(measured.seq, anchor.offset);
      if (today === null) {
        return null;
      }
      mapped.push({ offset: today, top: anchor.top });
    }
    return previewScrollFor(place, mapped, measured.height);
  };

  const push = useLatest(async (): Promise<void> => {
    if (!ready.current) {
      return;
    }
    if (inflight.current) {
      pending.current = true;
      return;
    }
    inflight.current = true;
    const { text: prop, currentText: read, title: heading, entryId: id, scrollFraction: fraction } = latest.current;
    const current = read === undefined ? prop : read();
    const seq = renders.current.begin(current.length);
    try {
      const body = { text: current, sourceMarks: true };
      const view = kind === 'page'
        ? (id === undefined
          ? await call(api.POST('/v1/weblogs/{handle}/pages/preview', { params: { path: { handle } }, body }))
          : await call(api.POST('/v1/weblogs/{handle}/pages/{id}/preview', { params: { path: { handle, id } }, body })))
        : id === undefined
        ? await call(api.POST('/v1/weblogs/{handle}/entries/preview', { params: { path: { handle } }, body }))
        : await call(api.POST('/v1/weblogs/{handle}/entries/{id}/preview', { params: { path: { handle, id } }, body }));
      // Where the blocks of the render on screen put the editor's top line, read before this render replaces it: the
      // new one opens there rather than at the fraction, so a render while typing does not jump and come back. With
      // the editor hidden or unable to scroll, no place: the frame stays where the author left it.
      const at = editorPlace();
      const top = at === null ? null : editorBlockTop(at);
      const place = at === null ? {} : top === null ? { scroll: fraction() } : { top };
      // The title is sent only when there is one to show (a page); an entry's message is what it always was.
      if (renders.current.show(seq)) {
        post({ type: 'pressroom-preview', seq, html: view.html ?? '', ...place, ...(heading === undefined ? {} : { title: heading }) });
      }
    } catch {
      if (renders.current.show(seq)) {
        post({ type: 'pressroom-preview', seq, html: `<p class="pressroom-preview-error">${t('weblogEdit.previewFailed')}</p>` });
      }
    } finally {
      inflight.current = false;
      if (pending.current) {
        pending.current = false;
        void push.current();
      }
    }
  });

  // The block at the editor's top line goes to the frame's top; the fraction, as before, while there is no map.
  // `byBlockOnly` is a fresh measure of a render the fill already scrolled by fraction: only a block top improves it.
  const follow = useLatest((byBlockOnly: boolean): void => {
    const at = editorPlace();
    if (!ready.current || at === null) {
      return;
    }
    const { scrollFraction: fraction } = latest.current;
    const top = editorBlockTop(at);
    if (top !== null) {
      post({ type: 'pressroom-preview-scroll', top });
    } else if (!byBlockOnly) {
      post({ type: 'pressroom-preview-scroll', scroll: fraction() });
    }
  });

  useImperativeHandle(ref, () => ({
    scroll() { follow.current(false); },
    docChanged(change) { renders.current.change(change); }
  }), [follow]);

  useEffect(() => {
    const onMessage = (event: MessageEvent) => {
      // The origin alone cannot tell this tab's shell from another's: only our own frame may speak.
      if (event.origin !== window.location.origin || event.source !== frame.current?.contentWindow) {
        return;
      }
      const data = event.data as { type?: unknown; seq?: unknown; offset?: unknown; anchors?: unknown; height?: unknown } | null;
      if (data === null || typeof data !== 'object') {
        return;
      }
      if (data.type === 'pressroom-preview-ready') {
        ready.current = true;
        void push.current();
      } else if (data.type === 'pressroom-preview-anchors' && data.seq === renders.current.shown) {
        anchors.current = { seq: data.seq, anchors: anchorList(data.anchors), height: finite(data.height) ?? 0 };
        follow.current(true);
      } else if (data.type === 'pressroom-preview-click' && typeof data.seq === 'number') {
        // A click on an older render than the one on screen names text that is no longer where it says.
        const offset = finite(data.offset);
        const at = offset === null ? null : renders.current.map(data.seq, offset);
        if (at !== null) {
          latest.current.onSourceClick?.(at);
        }
      }
    };
    window.addEventListener('message', onMessage);
    return () => { window.removeEventListener('message', onMessage); };
  }, [push, follow, latest]);

  // Hiding the pane unmounts the frame: the one shown next is a new document, which has said nothing yet.
  useEffect(() => {
    if (!visible) {
      ready.current = false;
    }
  }, [visible]);

  useEffect(() => {
    if (!visible) {
      return undefined;
    }
    const timer = setTimeout(() => { void push.current(); }, PREVIEW_DEBOUNCE_MS);
    return () => { clearTimeout(timer); };
  }, [text, title, visible, push]);

  // The frame is laid out at the device width and scaled down to the pane; the pane's own size is what is observed.
  useLayoutEffect(() => {
    const el = pane.current;
    if (el === null) {
      return undefined;
    }
    const measure = () => {
      const { width: w, height: h } = el.getBoundingClientRect();
      setPaneSize((old) => (old.width === w && old.height === h ? old : { width: w, height: h }));
    };
    measure();
    // Every browser has it; jsdom does not, and there the pane simply keeps its first measure.
    const observer = typeof ResizeObserver === 'undefined' ? null : new ResizeObserver(measure);
    observer?.observe(el);
    return () => { observer?.disconnect(); };
  }, [visible]);

  if (!visible) {
    return null;
  }
  const box = width === 'fit'
    ? fitBox(paneSize.width, paneSize.height)
    : { width: DEVICE_WIDTH[width], ...frameBox(DEVICE_WIDTH[width], paneSize.width, paneSize.height) };
  return (
    <div ref={pane} className="editor-preview-pane" id="editorPreviewPane" aria-live="polite">
      <div className="editor-preview-stage">
      {/* allow-same-origin is required: without it the frame's origin is opaque and both sides refuse its messages. */}
      <iframe ref={frame} title={t('editor.preview')} sandbox="allow-scripts allow-same-origin"
              src={previewShellUrl(contextPath, handle, kind)}
              style={{ width: box.width, height: box.frameHeight, transform: `scale(${String(box.scale)})`, transformOrigin: '0 0', marginLeft: box.left }} />
      </div>
    </div>
  );
}
