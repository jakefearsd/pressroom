import type { useRevisionStats, DiscoveryStatus, AnalyticsStatus } from '../api/siteQueries';
import { useT, type Translate } from '../i18n/messages';
import { DateTime } from './DateTime';

/**
 * The status read-outs the Maintenance operations and the site admin overview both show: what discovery, analytics and
 * the revision store report, as plain facts. Maintenance adds its action buttons around them; the overview adds none.
 */

type RevisionStats = NonNullable<ReturnType<typeof useRevisionStats>['data']>;

/** The sentence for a discovery run's state. */
export function discoveryStateText(t: Translate, state: string | undefined): string {
  switch (state) {
    case 'DISABLED': return t('maintenance.discovery.state.DISABLED');
    case 'OK': return t('maintenance.discovery.state.OK');
    case 'FAILED': return t('maintenance.discovery.state.FAILED');
    default: return t('maintenance.discovery.state.NEVER');
  }
}

export function DiscoveryFacts({ view }: { view: DiscoveryStatus }) {
  const t = useT();
  return (
    <>
      <p>{discoveryStateText(t, view.state)}</p>
      <dl>
        {view.lastAttempt === undefined ? null : (
          <>
            <dt>{t('maintenance.discovery.lastAttempt')}</dt>
            <dd><DateTime value={view.lastAttempt} /></dd>
          </>
        )}
        {view.lastSuccess === undefined ? null : (
          <>
            <dt>{t('maintenance.discovery.lastSuccess')}</dt>
            <dd><DateTime value={view.lastSuccess} /></dd>
          </>
        )}
        {view.state === 'OK' || view.state === 'FAILED' ? (
          <>
            <dt>{t('maintenance.discovery.countsLabel')}</dt>
            <dd>{t('maintenance.discovery.counts', view.scoredEntries, view.candidates)}</dd>
          </>
        ) : null}
        {view.lastError === undefined || view.lastError === '' ? null : (
          <>
            <dt>{t('maintenance.discovery.lastError')}</dt>
            <dd>{view.lastError}</dd>
          </>
        )}
      </dl>
    </>
  );
}

function reachable(t: Translate, value: boolean | undefined): string {
  if (value === undefined) {
    return t('maintenance.analytics.reachable.unknown');
  }
  return value ? t('maintenance.analytics.reachable.yes') : t('maintenance.analytics.reachable.no');
}

export function AnalyticsFacts({ view }: { view: AnalyticsStatus }) {
  const t = useT();
  if (!view.configured) {
    return <p>{t('maintenance.analytics.off')}</p>;
  }
  return (
    <>
      <p>{t('maintenance.analytics.registered', view.registered, view.total)}</p>
      <dl>
        <dt>{t('maintenance.analytics.reachable')}</dt>
        <dd>{reachable(t, view.reachable)}</dd>
        <dt>{t('maintenance.analytics.lastRead')}</dt>
        <dd>{view.lastRead === undefined ? t('maintenance.analytics.neverRead') : <DateTime value={view.lastRead} />}</dd>
        {view.lastReadError === undefined || view.lastReadError === '' ? null : (
          <>
            <dt>{t('maintenance.analytics.lastReadError')}</dt>
            <dd>{view.lastReadError}</dd>
          </>
        )}
      </dl>
      {view.failures.length === 0 ? null : (
        <>
          <h3>{t('maintenance.analytics.failures')}</h3>
          <ul>
            {view.failures.map((f) => (
              <li key={f.handle}>{f.handle}: {f.error} (<DateTime value={f.at} />)</li>
            ))}
          </ul>
        </>
      )}
    </>
  );
}

export function RevisionFacts({ view }: { view: RevisionStats }) {
  const t = useT();
  const next = view.nextSweep;
  return (
    <>
      <dl>
        <dt>{t('maintenance.revisions.posts')}</dt>
        <dd>{view.entryRevisions}</dd>
        <dt>{t('maintenance.revisions.pages')}</dt>
        <dd>{view.pageRevisions}</dd>
        <dt>{t('maintenance.revisions.kept')}</dt>
        <dd>{view.kept}</dd>
        <dt>{t('maintenance.revisions.size')}</dt>
        <dd>{t('maintenance.revisions.sizeValue', new Intl.NumberFormat('en-US').format(Math.floor((view.approximateBytes ?? 0) / 1024)))}</dd>
        {view.oldest === undefined ? null : (
          <>
            <dt>{t('maintenance.revisions.oldest')}</dt>
            <dd><DateTime value={view.oldest} /></dd>
          </>
        )}
        <dt>{t('maintenance.revisions.lastSweep')}</dt>
        <dd>
          {view.lastSweep?.at === undefined ? t('maintenance.revisions.lastSweepNone') : (
            <>
              <DateTime value={view.lastSweep.at} />, {t('maintenance.revisions.lastSweepValue', view.lastSweep.total ?? 0)}
            </>
          )}
        </dd>
        <dt>{t('maintenance.revisions.nextSweep')}</dt>
        <dd className="maintenance-revisions-next">{next?.total ?? 0}</dd>
      </dl>
      {next?.incomplete === true ? <p className="pagetip">{t('maintenance.revisions.nextSweepIncomplete')}</p> : null}
      {next?.ceilingUnmeetable === true ? <p className="pagetip">{t('maintenance.revisions.unmeetable')}</p> : null}
      {view.largest === undefined || view.largest.length === 0 ? null : (
        <>
          <h3>{t('maintenance.revisions.largest')}</h3>
          <ul>
            {view.largest.map((item) => (
              <li key={`${String(item.kind)}:${String(item.id)}`}>
                {item.revisions}: {item.title} ({item.kind === 'PAGE' ? t('maintenance.revisions.kind.PAGE') : t('maintenance.revisions.kind.ENTRY')})
              </li>
            ))}
          </ul>
        </>
      )}
    </>
  );
}
