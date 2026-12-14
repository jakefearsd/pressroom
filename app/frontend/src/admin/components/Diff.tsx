import { useT } from '../i18n/messages';

const DIFF_COLOURS: Record<string, string> = {
  '+': 'color-mix(in srgb, var(--good) 15%, var(--surface))',
  '-': 'color-mix(in srgb, var(--bad) 15%, var(--surface))'
};

/** A unified diff, one block per line: added and removed lines tinted, the rest soft (as the JSP's modal). */
export function Diff({ text }: { text: string }) {
  const t = useT();
  if (text === '') {
    return <p className="revision-diff-same">{t('pageEdit.revisionSame')}</p>;
  }
  return (
    <pre style={{ whiteSpace: 'pre-wrap' }}>
      {text.split('\n').map((line, index) => {
        const sign = line.startsWith('+') && !line.startsWith('+++') ? '+'
          : line.startsWith('-') && !line.startsWith('---') ? '-' : ' ';
        const colour = DIFF_COLOURS[sign];
        return (
          <span key={index} className={sign === '+' ? 'diff-added' : sign === '-' ? 'diff-removed' : 'diff-same'}
                style={{ display: 'block', ...(colour === undefined ? { color: 'var(--ink-soft)' } : { backgroundColor: colour }) }}>
            {line}
          </span>
        );
      })}
    </pre>
  );
}
