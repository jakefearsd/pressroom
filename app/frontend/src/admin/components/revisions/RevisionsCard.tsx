import { useState, type ReactNode } from 'react';
import { useT } from '../../i18n/messages';
import { DateTime } from '../DateTime';
import { RevisionDiffModal } from './RevisionDiffModal';

export interface RevisionRow {
  id?: string | undefined;
  created?: string | undefined;
  creator?: string | undefined;
  note?: string | undefined;
  kept?: boolean | undefined;
}

interface Props {
  /** `entry` or `page`: the card is `#<kind>RevisionsCard`, its table `#<kind>RevisionsTable`. */
  kind: 'entry' | 'page';
  title: string;
  tip: string;
  revisions: readonly RevisionRow[];
  /** Restore and keep are disabled while true. */
  busy?: boolean;
  /** The body of the compare modal for one revision. */
  renderDiff: (revisionId: string) => ReactNode;
  onRestore: (id: string) => void;
  /** `keep` is the state asked for: true to keep the revision, false to release it. */
  onKeep: (id: string, keep: boolean) => void;
  /** Between the tip and the table (a problem banner). */
  children?: ReactNode;
}

/**
 * Every content-changing save leaves a revision: the list with compare (a modal), restore (itself
 * undoable) and keep/release (a kept revision is exempt from every retention limit). The entry and
 * the page editor both render this; they differ only in the diff they fetch and the mutations they run.
 */
export function RevisionsCard({ kind, title, tip, revisions, busy = false, renderDiff, onRestore, onKeep, children }: Props) {
  const t = useT();
  const [comparing, setComparing] = useState<string | null>(null);
  if (revisions.length === 0) {
    return null;
  }
  return (
    <div id={`${kind}RevisionsCard`} className="editor-box editor-rail-extra">
      <p className="rail-group-label">{title}</p>
      <p className="pagetip">{tip}</p>
      {children}
      <table className="table table-sm" id={`${kind}RevisionsTable`}>
        <tbody>
          {revisions.flatMap((r) => {
            const id = r.id ?? '';
            const kept = r.kept === true;
            return [
              <tr key={id}>
                <td><DateTime value={r.created} /></td>
                <td>{r.creator}</td>
                <td>
                  <button type="button" className="btn btn-link btn-sm revision-diff-button" onClick={() => { setComparing(id); }}>
                    {t('weblogEdit.revisionCompare')}
                  </button>
                </td>
                <td>
                  <button type="button" className="btn btn-outline-secondary btn-sm revision-restore-button" disabled={busy}
                          onClick={() => { onRestore(id); }}>
                    {t('weblogEdit.revisionRestore')}
                  </button>
                </td>
                <td>
                  {kept ? <><span className="status-pill revision-kept-marker">{t('weblogEdit.revisionKeptLabel')}</span>{' '}</> : null}
                  <button type="button" className="btn btn-link btn-sm revision-keep-button" disabled={busy}
                          onClick={() => { onKeep(id, !kept); }}>
                    {t(kept ? 'weblogEdit.revisionRelease' : 'weblogEdit.revisionKeep')}
                  </button>
                </td>
              </tr>,
              ...(r.note === undefined || r.note === '' ? [] : [
                <tr key={`${id}:note`} className="revision-note-row"><td colSpan={5} className="revision-note">{r.note}</td></tr>
              ])
            ];
          })}
        </tbody>
      </table>
      {comparing === null ? null : (
        <RevisionDiffModal onClose={() => { setComparing(null); }}>{renderDiff(comparing)}</RevisionDiffModal>
      )}
    </div>
  );
}
