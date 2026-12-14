import { useT } from '../i18n/messages';

/** A unified diff, one block per line: added and removed lines tinted, the rest soft (as the JSP's modal). */
export function Diff({ text, headers = true }: { text: string; /** Lines before the first hunk may be `---`/`+++` file headers (a revisions diff); off for a generated diff, where they are content. */ headers?: boolean }) {
  const t = useT();
  if (text === '') {
    return <p className="revision-diff-same">{t('pageEdit.revisionSame')}</p>;
  }
  const lines = text.split('\n');
  const firstHunk = lines.findIndex((l) => l.startsWith('@@'));
  const hunkStart = Math.max(firstHunk, 0);
  return (
    <pre className="diff-lines">
      {lines.map((line, index) => {
        // Only the `---`/`+++` lines before the first hunk are file headers; a changed line may itself start `--` or `++`.
        const header = headers && index < hunkStart && (line.startsWith('---') || line.startsWith('+++'));
        const sign = header ? ' ' : line.startsWith('+') ? '+' : line.startsWith('-') ? '-' : ' ';
        return (
          <span key={index} className={sign === '+' ? 'diff-added' : sign === '-' ? 'diff-removed' : 'diff-same'}>
            {line}
          </span>
        );
      })}
    </pre>
  );
}
