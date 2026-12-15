import { useEffect, useState } from 'react';
import { RevisionsCard as SharedRevisionsCard, type RevisionRow } from '../components/revisions/RevisionsCard';
import { useT } from '../i18n/messages';

export type { RevisionRow };

export interface RevisionDiff {
  /** Unified diff of the revision's text against the current text ('' when the same). */
  text: string;
  title: { before: string; after: string };
  summary: { before: string; after: string };
}

function lineKind(line: string): 'diff-added' | 'diff-removed' | 'diff-same' {
  return line.startsWith('+') ? 'diff-added' : line.startsWith('-') ? 'diff-removed' : 'diff-same';
}

/** The lines of a unified diff worth showing: hunks without the ---/+++ file header. */
export function diffLines(unified: string): string[] {
  return unified.split('\n').filter((l, i) => !(i < 2 && (l.startsWith('---') || l.startsWith('+++'))) && l !== '');
}

/** A diff line as the JSP's pre showed it: "+ added", "- removed", "  same" (a hunk header stays as written). */
function shown(line: string): string {
  const mark = line.charAt(0);
  return mark === '+' || mark === '-' || mark === ' ' ? `${mark === ' ' ? ' ' : mark} ${line.slice(1)}` : `  ${line}`;
}

function Section({ label, lines }: { label: string; lines: string[] }) {
  return (
    <>
      <p className="rail-group-label">{label}</p>
      <pre>
        {lines.map((line, i) => <span key={`${String(i)}:${line}`} className={lineKind(line)}>{`${shown(line)}\n`}</span>)}
      </pre>
    </>
  );
}

const changed = (side: { before: string; after: string }) => (side.before === side.after ? [] : [`-${side.before}`, `+${side.after}`]);

interface Props {
  revisions: readonly RevisionRow[];
  busy: boolean;
  onDiff: (id: string) => Promise<RevisionDiff>;
  onRestore: (id: string) => void;
  /** Unsaved edits a restore would replace: it asks first. */
  dirty: boolean;
  onKeep: (id: string, kept: boolean) => void;
}

/** The entry's compare body: asks the editor for the server-computed diff against the entry as stored. */
function EntryDiff({ id, onDiff }: { id: string; onDiff: (id: string) => Promise<RevisionDiff> }) {
  const t = useT();
  const [diff, setDiff] = useState<{ state: 'loading' } | { state: 'failed' } | { state: 'ready'; value: RevisionDiff }>({ state: 'loading' });
  useEffect(() => {
    let live = true;
    onDiff(id).then(
      (value) => { if (live) { setDiff({ state: 'ready', value }); } },
      () => { if (live) { setDiff({ state: 'failed' }); } }
    );
    return () => { live = false; };
    // eslint-disable-next-line react-hooks/exhaustive-deps -- one request per compared revision, whatever the host re-renders
  }, [id]);
  return (
    <>
      {diff.state === 'loading' ? t('weblogEdit.previewLoading') : null}
      {diff.state === 'failed' ? t('weblogEdit.previewFailed') : null}
      {diff.state === 'ready' ? <DiffBody value={diff.value} /> : null}
    </>
  );
}

/** The entry editor's revisions card: the shared list over the entry's diff. */
export function RevisionsCard({ revisions, busy, onDiff, onRestore, dirty, onKeep }: Props) {
  const t = useT();
  return (
    <SharedRevisionsCard kind="entry" title={t('weblogEdit.revisions')} tip={t('weblogEdit.revisionsTip')} revisions={revisions}
                         busy={busy} renderDiff={(id) => <EntryDiff id={id} onDiff={onDiff} />} onRestore={onRestore} confirmRestore={dirty} onKeep={onKeep} />
  );
}

function DiffBody({ value }: { value: RevisionDiff }) {
  const t = useT();
  const title = changed(value.title);
  const summary = changed(value.summary);
  const content = diffLines(value.text);
  if (title.length === 0 && summary.length === 0 && content.length === 0) {
    return <div className="revision-diff"><p className="revision-diff-same">{t('weblogEdit.revisionSame')}</p></div>;
  }
  return (
    <div className="revision-diff">
      {title.length === 0 ? null : <Section label={t('weblogEdit.title')} lines={title} />}
      {summary.length === 0 ? null : <Section label={t('weblogEdit.summary')} lines={summary} />}
      {content.length === 0 ? null : <Section label={t('weblogEdit.content')} lines={content} />}
    </div>
  );
}
