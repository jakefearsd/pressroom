import { useEffect, useRef, type RefObject } from 'react';
import { flushSync } from 'react-dom';
import type { ChangeDesc } from '@codemirror/state';
import type { EditorHandle } from './CodeMirrorField';
import type { PreviewHandle } from './PreviewPane';
import type { PreviewSettings } from './previewSettings';
import type { EditorPlace } from './previewSync';

export interface PreviewWiring {
  preview: RefObject<PreviewHandle | null>;
  /** Null in Full, and while the text fits the editor (today's editorPlace). */
  editorTop: (() => EditorPlace | null) | undefined;
  findSource: (offset: number) => void;
  onDocChange: (change: ChangeDesc) => void;
}

/** What the editor surface wires between the CodeMirror editor and the preview pane. */
export function usePreviewWiring({ editor, settings, choose }: {
  editor: RefObject<EditorHandle | null>;
  settings: PreviewSettings;
  choose: (next: PreviewSettings) => void;
}): PreviewWiring {
  const { place, width } = settings;
  const preview = useRef<PreviewHandle>(null);

  // Editor scroll drives the preview's, one message per animation frame.
  useEffect(() => {
    const view = editor.current?.view;
    if (place === 'off' || view === undefined) {
      return undefined;
    }
    let queued = false;
    const onScroll = () => {
      if (queued) {
        return;
      }
      queued = true;
      window.requestAnimationFrame(() => {
        queued = false;
        preview.current?.scroll();
      });
    };
    view.scrollDOM.addEventListener('scroll', onScroll);
    return () => { view.scrollDOM.removeEventListener('scroll', onScroll); };
  }, [place, editor]);

  // Where the editor is, for the preview to follow by block: only in Side, since in Full the editor is hidden and has
  // no top line (it would read as the top, and every fresh measure of the frame would scroll the preview back up).
  // Null while the text fits the editor: its top is then always 0, and following it would pin a short page's preview
  // to the top on every render, wherever the author had scrolled the frame.
  const editorPlace = () => {
    const scroller = editor.current?.view?.scrollDOM;
    const max = scroller === undefined ? 0 : scroller.scrollHeight - scroller.clientHeight;
    if (max <= 0) {
      return null;
    }
    return {
      offset: editor.current?.topVisibleOffset() ?? 0,
      length: editor.current?.view?.state.doc.length ?? 0,
      atEnd: scroller !== undefined && scroller.scrollTop >= max - 1
    };
  };

  // A click in the preview focuses the card holding its source (Rich), or puts the caret on it. In Full the write pane is shown first (synchronously, so
  // the editor is laid out before it scrolls), since a caret in a hidden editor is no use to anyone.
  const findSource = (offset: number) => {
    if (place === 'full') {
      flushSync(() => { choose({ place: 'side', width }); });
    }
    // In Rich a card holding the offset takes focus as a unit; anywhere else the caret goes to the source, as in Source.
    if (editor.current?.focusCardAt(offset) !== true) {
      editor.current?.scrollToOffset(offset);
    }
  };

  return {
    preview,
    editorTop: place === 'side' ? editorPlace : undefined,
    findSource,
    onDocChange: (change) => { preview.current?.docChanged(change); }
  };
}
