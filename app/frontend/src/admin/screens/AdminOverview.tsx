import { useAnalyticsStatus, useDiscoveryStatus, useRevisionStats } from '../api/siteQueries';
import { useMeta } from '../api/queries';
import { ProblemBanner } from '../components/ProblemBanner';
import { PendingLine, QueryBoundary, retryOf } from '../components/QueryBoundary';
import { AnalyticsFacts, DiscoveryFacts, RevisionFacts } from '../components/siteStatus';
import { AppLink } from '../frame/AppLink';
import { PageTitle } from '../frame/PageTitle';
import { useT } from '../i18n/messages';
import { entryTarget } from '../routes/railTable';
import { visibleGroups } from '../routes/visibility';

/** The /v1/meta switches an operator can only change in the server's configuration, with the keys that name them (whole keys, so the bundle check sees them used). */
const FEATURES = [
  { feature: 'mailConfigured', label: 'overview.feature.mailConfigured', off: 'overview.feature.mailConfigured.off' },
  { feature: 'searchEnabled', label: 'overview.feature.searchEnabled', off: 'overview.feature.searchEnabled.off' },
  { feature: 'uploads', label: 'overview.feature.uploads', off: 'overview.feature.uploads.off' },
  { feature: 'analytics', label: 'overview.feature.analytics', off: 'overview.feature.analytics.off' },
  { feature: 'readerSignIn', label: 'overview.feature.readerSignIn', off: 'overview.feature.readerSignIn.off' }
] as const;

function Features() {
  const t = useT();
  const meta = useMeta();
  return (
    <section aria-labelledby="overviewFeatures">
      <h2 className="section-head" id="overviewFeatures">{t('overview.features')}</h2>
      <QueryBoundary query={meta}>
        {(site) => (
          <ul className="list-unstyled overview-features" aria-label={t('overview.features')}>
            {FEATURES.map(({ feature, label, off }) => {
              const on = site.features[feature];
              return (
                <li key={feature}>
                  <b>{t(label)}</b>{' '}
                  <span className="data">{on ? t('overview.on') : t('overview.off')}</span>
                  {on ? null : <span className="form-text d-block">{t(off)}</span>}
                </li>
              );
            })}
          </ul>
        )}
      </QueryBoundary>
    </section>
  );
}

function Status() {
  const t = useT();
  const discovery = useDiscoveryStatus();
  const analytics = useAnalyticsStatus();
  const revisions = useRevisionStats();
  return (
    <section aria-labelledby="overviewStatus">
      <h2 className="section-head" id="overviewStatus">{t('overview.status')}</h2>
      <div className="maintenance-op">
        <h3 className="rail-group-label">{t('maintenance.discovery.title')}</h3>
        <ProblemBanner error={discovery.error} onRetry={retryOf(discovery)} />
        <PendingLine query={discovery} />
        {discovery.data === undefined ? null : <DiscoveryFacts view={discovery.data} />}
      </div>
      <div className="maintenance-op">
        <h3 className="rail-group-label">{t('maintenance.revisions.title')}</h3>
        {revisions.isError ? <ProblemBanner errors={[t('maintenance.revisions.unreadable')]} /> : null}
        <PendingLine query={revisions} />
        {revisions.data === undefined ? null : <RevisionFacts view={revisions.data} />}
      </div>
      <div className="maintenance-op">
        <h3 className="rail-group-label">{t('maintenance.analytics.title')}</h3>
        <ProblemBanner error={analytics.error} onRetry={retryOf(analytics)} />
        <PendingLine query={analytics} />
        {analytics.data === undefined ? null : <AnalyticsFacts view={analytics.data} />}
      </div>
    </section>
  );
}

function Screens() {
  const t = useT();
  const groups = visibleGroups('admin', { globalAdmin: true, membership: null, features: {} });
  return (
    <section aria-labelledby="overviewScreens">
      <h2 className="section-head" id="overviewScreens">{t('overview.screens')}</h2>
      <ul className="list-unstyled">
        {groups.flatMap((group) => group.entries).map((entry) => (
          <li key={entry.id}><AppLink target={entryTarget(entry, undefined)}>{t(entry.messageKey)}</AppLink></li>
        ))}
      </ul>
    </section>
  );
}

/** `/admin`: the site admin's first screen. How the server is set up and how its background work is faring, and a way into each admin screen. */
export function AdminOverview() {
  const t = useT();
  return (
    <div id="admin-overview">
      <PageTitle>{t('tabbedmenu.admin')}</PageTitle>
      <Status />
      <Features />
      <Screens />
    </div>
  );
}
