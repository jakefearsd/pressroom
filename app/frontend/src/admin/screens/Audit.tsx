import { Link, useSearchParams } from 'react-router';
import { AUDIT_PAGE, useMediaAudit, useSeoAudit, type MediaAudit, type SeoAudit } from '../api/audit';
import { EmptyState } from '../components/EmptyState';
import { Markup, markupArg } from '../components/Markup';
import { Pager } from '../components/Pager';
import { PendingLine, QueryBoundary } from '../components/QueryBoundary';
import { PageTitle } from '../frame/PageTitle';
import { useT } from '../i18n/messages';
import { gapWords } from './auditLabels';
import { useHandle } from './people/shared';

type Tab = 'seo' | 'images';

/** The SEO and image-description work list: what to fix, and where. */
export function Audit() {
  const t = useT();
  const handle = useHandle();
  const [params] = useSearchParams();
  const tab: Tab = params.get('tab') === 'images' ? 'images' : 'seo';
  const base = `/weblogs/${encodeURIComponent(handle)}/audit`;
  const tabs: { id: Tab; label: string; to: string }[] = [
    { id: 'seo', label: t('audit.tab.seo'), to: base },
    { id: 'images', label: t('audit.tab.images'), to: `${base}?tab=images` }
  ];

  return (
    <div id="audit-screen">
      <PageTitle>{t('audit.title')}</PageTitle>
      <p className="subtitle"><Markup text={t('audit.subtitle', markupArg(handle))} /></p>
      <nav className="nav nav-tabs mb-3" aria-label={t('audit.title')}>
        {tabs.map((entry) => (
          <Link key={entry.id} to={entry.to} className={`nav-link${tab === entry.id ? ' active' : ''}`}
                {...(tab === entry.id ? { 'aria-current': 'page' as const } : {})}>
            {entry.label}
          </Link>
        ))}
      </nav>
      {tab === 'seo' ? <SeoTab handle={handle} base={base} /> : <ImagesTab handle={handle} />}
    </div>
  );
}

function SeoTab({ handle, base }: { handle: string; base: string }) {
  const [params] = useSearchParams();
  const offset = Math.max(0, Number(params.get('offset') ?? 0) || 0);
  const query = useSeoAudit(handle, offset);
  return (
    <QueryBoundary query={query}>
      {(audit) => <SeoList handle={handle} base={base} audit={audit} offset={offset} />}
    </QueryBoundary>
  );
}

function SeoList({ handle, base, audit, offset }: { handle: string; base: string; audit: SeoAudit; offset: number }) {
  const t = useT();
  const total = audit.total ?? audit.entries.length;
  const counts = Object.entries(audit.counts ?? {}).filter(([, n]) => n > 0).sort((a, b) => b[1] - a[1]);
  if (audit.entries.length === 0 && offset === 0) {
    return <EmptyState title={t('audit.seo.empty.title')} body={t('audit.seo.empty.body')} />;
  }
  const hrefFor = (to: number) => (to === 0 ? base : `${base}?offset=${String(to)}`);
  return (
    <>
      <p id="audit-seo-summary">{t('audit.seo.summary', total)}</p>
      {counts.length === 0 ? null : (
        <ul className="list-unstyled audit-counts" aria-label={t('audit.seo.counts')}>
          {counts.map(([code, n]) => <li key={code}>{gapWords(t, code)}: {n}</li>)}
        </ul>
      )}
      <div className="table-responsive">
        <table id="audit-seo-table" className="pressroomtable table table-striped" width="100%">
          <thead>
            <tr className="pressroomtable">
              <th scope="col" style={{ width: '35%' }}>{t('audit.seo.entry')}</th>
              <th scope="col">{t('audit.seo.gaps')}</th>
            </tr>
          </thead>
          <tbody>
            {audit.entries.map((entry) => (
              <tr key={entry.entryId} data-entry-id={entry.entryId}>
                <td>
                  <Link to={`/weblogs/${encodeURIComponent(handle)}/entries/${encodeURIComponent(entry.entryId ?? '')}`}
                        title={t('audit.seo.open')}>
                    {entry.title === undefined || entry.title === '' ? t('audit.seo.untitled') : entry.title}
                  </Link>
                </td>
                <td>
                  <ul className="list-unstyled mb-0">
                    {(entry.gaps ?? []).map((code) => <li key={code}>{gapWords(t, code)}</li>)}
                  </ul>
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      <Pager offset={offset} limit={AUDIT_PAGE} hasMore={audit.hasMore} hrefFor={hrefFor} />
    </>
  );
}

function ImagesTab({ handle }: { handle: string }) {
  const query = useMediaAudit(handle);
  return (
    <>
      <PendingLine query={query} />
      <QueryBoundary query={query}>{(audit) => <ImageList handle={handle} audit={audit} />}</QueryBoundary>
    </>
  );
}

function ImageList({ handle, audit }: { handle: string; audit: MediaAudit }) {
  const t = useT();
  const items = audit.items ?? [];
  if (items.length === 0) {
    return <EmptyState title={t('audit.images.empty.title')} body={t('audit.images.empty.body')} />;
  }
  return (
    <>
      <p id="audit-images-summary">{t('audit.images.summary', audit.missingAltText ?? items.length)}</p>
      <div className="table-responsive">
        <table id="audit-images-table" className="pressroomtable table table-striped" width="100%">
          <thead>
            <tr className="pressroomtable">
              <th scope="col" style={{ width: '45%' }}>{t('audit.images.file')}</th>
              <th scope="col">{t('audit.images.folder')}</th>
            </tr>
          </thead>
          <tbody>
            {items.map((item) => (
              <tr key={item.mediaId} data-media-id={item.mediaId}>
                <td>
                  <Link to={`/weblogs/${encodeURIComponent(handle)}/media/${encodeURIComponent(item.mediaId ?? '')}`}
                        title={t('audit.images.edit')}>
                    {item.name}
                  </Link>
                </td>
                <td>{item.directoryName}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </>
  );
}
