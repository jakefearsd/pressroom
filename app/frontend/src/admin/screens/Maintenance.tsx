import { useState, type ReactNode } from 'react';
import { useMeta } from '../api/queries';
import {
  useAllWeblogs, useAnalyticsStatus, useDiscoveryStatus, useRefreshDiscovery, useRevisionStats, useSiteAction,
  useSweepRevisions, useSyncAnalytics, type SiteAction
} from '../api/siteQueries';
import { ConfirmDialog } from '../components/ConfirmDialog';
import { ProblemBanner } from '../components/ProblemBanner';
import { AnalyticsFacts, DiscoveryFacts, RevisionFacts, discoveryStateText } from '../components/siteStatus';
import { PageTitle } from '../frame/PageTitle';
import { useT } from '../i18n/messages';
import { PendingLine, retryOf } from '../components/QueryBoundary';

interface Outcome {
  messages: string[];
  errors: string[];
  error?: unknown;
}

const NONE: Outcome = { messages: [], errors: [] };

/** A bordered operation row: its heading and body, then the button the JSP put in its own form. */
function Operation({ className, title, children }: { className: string; title?: string; children: ReactNode }) {
  return (
    <div className={`maintenance-op ${className}`.trim()}>
      {title === undefined ? null : <h2 className="section-head">{title}</h2>}
      {children}
    </div>
  );
}

function DiscoverySection({ report }: { report: (outcome: Outcome) => void }) {
  const t = useT();
  const status = useDiscoveryStatus();
  const refresh = useRefreshDiscovery();
  const view = status.data;
  const stateText = (state: string | undefined) => discoveryStateText(t, state);
  const run = () => {
    report(NONE);
    refresh.mutate(undefined, {
      onSuccess: (after) => {
        if (after.state === 'OK') {
          report({ ...NONE, messages: [t('maintenance.discovery.refreshed')] });
        } else if (after.state === 'FAILED') {
          report({ ...NONE, errors: [t('maintenance.discovery.refreshFailed', String(after.lastError))] });
        } else {
          report({ ...NONE, messages: [stateText(after.state)] });
        }
      },
      onError: (error) => { report({ ...NONE, error }); }
    });
  };
  if (view === undefined) {
    return (
      <>
        <ProblemBanner error={status.error} onRetry={retryOf(status)} />
        <PendingLine query={status} />
      </>
    );
  }
  return (
    <Operation className="maintenance-discovery" title={t('maintenance.discovery.title')}>
      <DiscoveryFacts view={view} />
      <button type="button" className="btn btn-secondary" disabled={refresh.isPending} onClick={run}>
        {refresh.isPending ? t('maintenance.discovery.refreshing') : t('maintenance.discovery.refresh')}
      </button>
    </Operation>
  );
}

function AnalyticsSection({ report }: { report: (outcome: Outcome) => void }) {
  const t = useT();
  const status = useAnalyticsStatus();
  const sync = useSyncAnalytics();
  const view = status.data;
  if (view === undefined) {
    return (
      <>
        <ProblemBanner error={status.error} onRetry={retryOf(status)} />
        <PendingLine query={status} />
      </>
    );
  }
  const run = () => {
    report(NONE);
    sync.mutate(undefined, {
      onSuccess: () => { report({ ...NONE, messages: [t('maintenance.analytics.syncRequested')] }); },
      onError: (error) => { report({ ...NONE, error }); }
    });
  };
  return (
    <Operation className="maintenance-analytics" title={t('maintenance.analytics.title')}>
      <AnalyticsFacts view={view} />
      {view.configured ? (
        <button type="button" className="btn btn-secondary" disabled={sync.isPending} onClick={run}>
          {sync.isPending ? t('maintenance.analytics.syncing') : t('maintenance.analytics.sync')}
        </button>
      ) : null}
    </Operation>
  );
}

function RevisionsSection({ report }: { report: (outcome: Outcome) => void }) {
  const t = useT();
  const stats = useRevisionStats();
  const sweep = useSweepRevisions();
  const [asked, setAsked] = useState(false);
  const view = stats.data;
  if (view === undefined) {
    return stats.isError ? <ProblemBanner errors={[t('maintenance.revisions.unreadable')]} /> : null;
  }
  const next = view.nextSweep;
  const run = () => {
    setAsked(false);
    report(NONE);
    sweep.mutate(undefined, {
      onSuccess: (done) => {
        const total = String(done.total ?? 0);
        report(done.weblogsFailed !== undefined && done.weblogsFailed > 0 || done.ceilingFailed === true
          ? { ...NONE, errors: [t('maintenance.revisions.sweepFailed', total)] }
          : { ...NONE, messages: [t('maintenance.revisions.swept', total)] });
      },
      onError: (error) => { report({ ...NONE, error }); }
    });
  };
  return (
    <Operation className="maintenance-revisions" title={t('maintenance.revisions.title')}>
      <RevisionFacts view={view} />
      <button type="button" className="btn btn-secondary" disabled={sweep.isPending} onClick={() => { setAsked(true); }}>
        {sweep.isPending ? t('maintenance.revisions.sweeping') : t('maintenance.revisions.sweep')}
      </button>
      {asked ? (
        <ConfirmDialog title={`${t('maintenance.revisions.sweepConfirm')}: ${String(next?.total ?? 0)}`}
                       confirmLabel={t('maintenance.revisions.sweep')} onConfirm={run}
                       onCancel={() => { setAsked(false); }} />
      ) : null}
    </Operation>
  );
}

/** Maintenance.jsp: per-weblog operations, then the site-wide discovery, revisions and analytics panels. */
export function Maintenance() {
  const t = useT();
  const weblogs = useAllWeblogs();
  const action = useSiteAction();
  const searchEnabled = useMeta().data?.features.searchEnabled === true;
  const [handle, setHandle] = useState('');
  const [outcome, setOutcome] = useState<Outcome>(NONE);
  const [asked, setAsked] = useState<SiteAction | null>(null);

  const start = (which: SiteAction) => {
    setAsked(null);
    setOutcome(NONE);
    action.mutate({ handle, action: which }, {
      onSuccess: (done) => {
        const key: Record<SiteAction, string> = {
          'flush-cache': t('maintenance.message.flushed'),
          'rebuild-index': t('maintenance.message.indexed'),
          'regenerate-renditions': t('maintenance.message.renditionsRegenerated',
            'count' in done ? (done.count ?? 0) : 0)
        };
        setOutcome({ ...NONE, messages: [key[which]] });
      },
      onError: (error) => { setOutcome({ ...NONE, error }); }
    });
  };
  const pending = action.isPending ? action.variables.action : undefined;
  const confirmText: Partial<Record<SiteAction, string>> = {
    'rebuild-index': t('maintenance.confirm.index', handle),
    'regenerate-renditions': t('maintenance.confirm.regenerateRenditions', handle)
  };
  const labels: Record<SiteAction, string> = {
    'flush-cache': t('maintenance.button.flush'),
    'rebuild-index': t('maintenance.button.index'),
    'regenerate-renditions': t('maintenance.button.regenerateRenditions')
  };
  const busy: Partial<Record<SiteAction, string>> = {
    'rebuild-index': t('maintenance.index.building'),
    'regenerate-renditions': t('maintenance.regenerateRenditions.building')
  };
  const prompts: Record<SiteAction, string> = {
    'flush-cache': t('maintenance.prompt.flush'),
    'rebuild-index': t('maintenance.prompt.index'),
    'regenerate-renditions': t('maintenance.prompt.regenerateRenditions')
  };
  const op = (which: SiteAction) => (
    <div className="maintenance-op">
      <p>{prompts[which]}</p>
      <button type="button" className="btn btn-secondary" disabled={handle === '' || pending !== undefined}
              onClick={() => { if (confirmText[which] === undefined) { start(which); } else { setAsked(which); } }}>
        {pending === which ? (busy[which] ?? labels[which]) : labels[which]}
      </button>
    </div>
  );

  return (
    <>
      <PageTitle>{t('maintenance.title')}</PageTitle>
      <ProblemBanner messages={outcome.messages} errors={outcome.errors} error={outcome.error ?? weblogs.error} />
      <p className="subtitle">{t('maintenance.subtitle')}</p>
      <form className="form-stacked" onSubmit={(event) => { event.preventDefault(); }}>
        <div className="mb-3">
          <label htmlFor="maintenanceWeblog">{t('maintenance.prompt.weblog')}</label>
          <select name="weblogId" id="maintenanceWeblog" className="form-select" value={handle}
                  onChange={(event) => { setHandle(event.target.value); }}>
            <option value="" disabled>{t('maintenance.select.placeholder')}</option>
            {(weblogs.data?.items ?? []).map((w) => (
              <option key={w.handle} value={w.handle}>{w.name} ({w.handle})</option>
            ))}
          </select>
        </div>
        {op('flush-cache')}
        {searchEnabled ? op('rebuild-index') : null}
        {op('regenerate-renditions')}
      </form>
      <DiscoverySection report={setOutcome} />
      <RevisionsSection report={setOutcome} />
      <AnalyticsSection report={setOutcome} />
      {asked === null ? null : (
        <ConfirmDialog title={confirmText[asked] ?? ''} confirmLabel={labels[asked]} tone="primary"
                       onConfirm={() => { start(asked); }} onCancel={() => { setAsked(null); }} />
      )}
    </>
  );
}
