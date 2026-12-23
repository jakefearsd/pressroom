import { useRef, useState, type ReactNode } from 'react';
import { ApiError } from '../api/problem';
import { useT } from '../i18n/messages';
import { lineDiff } from '../lib/lineDiff';
import { useReveal } from '../lib/reveal';
import { Diff } from './Diff';

/** The two texts a Compare sets side by side: what the server holds now, and what the author has on screen. */
export interface ConflictTexts {
  theirs: string;
  mine: string;
}

interface Props {
  /** The line that says what happened; defaults to "This was changed elsewhere since you opened it." */
  message?: ReactNode;
  /** Discard what is on screen (and any local draft) and show the server's copy. */
  onLoadTheirs: () => void;
  /** Send the author's version again against the server's current state. */
  onOverwrite: () => void;
  /** Reads the server's current text; when given, a Compare button shows it against the author's as a diff. */
  compare?: () => Promise<ConflictTexts>;
  /** An action is under way: the buttons wait. */
  busy?: boolean;
}

/**
 * The answer to a stale write (a 409 the server raised because the thing was changed after it was opened),
 * shown in place of the generic error banner. The owner screen supplies what each action does; the panel
 * only offers them: Load theirs, Compare (when `compare` is given) and Save mine anyway.
 */
export function ConflictPanel({ message, onLoadTheirs, onOverwrite, compare, busy = false }: Props) {
  const t = useT();
  const box = useReveal<HTMLDivElement>();
  const [view, setView] = useState<{ state: 'loading' } | { state: 'failed' } | { state: 'ready'; diff: string } | null>(null);
  // Which Compare the answer belongs to: Hide moves it on, so a late answer is dropped.
  const request = useRef(0);
  const toggle = () => {
    const mine = ++request.current;
    if (view !== null) {
      setView(null);
      return;
    }
    setView({ state: 'loading' });
    compare?.().then(
      (texts) => { if (request.current === mine) { setView({ state: 'ready', diff: lineDiff(texts.theirs, texts.mine) }); } },
      () => { if (request.current === mine) { setView({ state: 'failed' }); } }
    );
  };
  return (
    <div ref={box} id="conflict" className="alert alert-danger conflict-panel" role="alert">
      <p className="conflict-message">{message ?? t('conflict.message')}</p>
      <div className="d-flex flex-wrap gap-2">
        <button type="button" className="btn btn-secondary btn-sm" disabled={busy} onClick={onLoadTheirs}>{t('conflict.loadTheirs')}</button>
        {compare === undefined ? null : (
          <button type="button" className="btn btn-secondary btn-sm" disabled={busy} onClick={toggle}>
            {t(view === null ? 'conflict.compare' : 'conflict.hideCompare')}
          </button>
        )}
        <button type="button" className="btn btn-outline-secondary btn-sm" disabled={busy} onClick={onOverwrite}>{t('conflict.overwrite')}</button>
      </div>
      {view === null ? null : (
        <div className="conflict-compare mt-2">
          {view.state === 'loading' ? <p>{t('conflict.comparing')}</p> : null}
          {view.state === 'failed' ? <p>{t('conflict.compareFailed')}</p> : null}
          {view.state === 'ready' ? (
            <>
              <p className="form-text">{t('conflict.compareKey')}</p>
              <Diff text={view.diff} headers={false} />
            </>
          ) : null}
        </div>
      )}
    </div>
  );
}

/** The server's current content hash when `error` is the given stale-write refusal (entry.changed / page.changed); otherwise undefined. */
export function conflictHash(error: unknown, code: 'entry.changed' | 'page.changed'): string | undefined {
  return error instanceof ApiError && error.status === 409 && error.code === code ? error.currentContentHash : undefined;
}

/** The whole-object saves (a weblog's settings, its menu, a template, the stylesheet) that answer a stale `expectedVersion`. */
export type VersionConflict = 'weblog.changed' | 'menu.changed' | 'template.changed' | 'stylesheet.changed';

/** The server's current version when `error` is the given stale whole-object save; otherwise undefined. */
export function conflictVersion(error: unknown, code: VersionConflict): string | undefined {
  return error instanceof ApiError && error.status === 409 && error.code === code ? error.currentVersion : undefined;
}
