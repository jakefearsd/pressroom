import { useEntrySeoChecks } from '../api/audit';
import { ProblemBanner } from '../components/ProblemBanner';
import { useT } from '../i18n/messages';

/**
 * "SEO checks" in the entry rail: asks the server for every check on the saved entry (body included) when the
 * writer presses Run checks, and lists each finding's message and severity. Nothing runs on open, and the answer
 * is for the text as last saved, so the card says so and drops it when `version` (the saved entry's hash and stamp) moves.
 */
export function SeoChecksCard({ handle, entryId, version }: { handle: string; entryId: string; version: string }) {
  const t = useT();
  const checks = useEntrySeoChecks(handle, entryId, version);
  const findings = checks.data?.findings;
  const running = checks.isFetching;
  return (
    <section id="entrySeoChecks" className="editor-box" aria-labelledby="entrySeoChecksTitle">
      <p id="entrySeoChecksTitle" className="rail-group-label">{t('editor.seo.title')}</p>
      <p className="pagetip">{t('editor.seo.tip')}</p>
      <ProblemBanner error={checks.error} />
      {findings === undefined ? null : findings.length === 0 ? (
        <p className="seo-checks-clean">{t('editor.seo.clean')}</p>
      ) : (
        <ul className="list-unstyled seo-checks-list">
          {findings.map((finding) => (
            <li key={`${finding.code ?? ''}:${finding.message ?? ''}`} className={`seo-finding seo-finding-${finding.severity ?? 'info'}`}>
              <span className="status-pill">{t(finding.severity === 'warning' ? 'audit.severity.warning' : 'audit.severity.info')}</span>{' '}
              {finding.message}
            </li>
          ))}
        </ul>
      )}
      <button type="button" className="btn btn-outline-secondary btn-sm" disabled={running}
              onClick={() => { void checks.refetch(); }}>
        {running ? t('editor.seo.running') : checks.data === undefined ? t('editor.seo.run') : t('editor.seo.again')}
      </button>
    </section>
  );
}
