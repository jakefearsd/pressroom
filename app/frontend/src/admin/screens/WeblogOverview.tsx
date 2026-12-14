import { useParams } from 'react-router';
import { useMe, useMeta, useMyWeblogs, useWeblog } from '../api/queries';
import { ProblemBanner } from '../components/ProblemBanner';
import { QueryBoundary, retryOf } from '../components/QueryBoundary';
import { AppLink } from '../frame/AppLink';
import { PageTitle } from '../frame/PageTitle';
import { useBoot } from '../context';
import { plainText, useT } from '../i18n/messages';
import { entryTarget } from '../routes/railTable';
import { visibleGroups } from '../routes/visibility';

/** The screens the member's level allows, grouped as the rail groups them: derived from the rail's own function so they never disagree. */
function Screens({ handle, siteSpace }: { handle: string; siteSpace: boolean }) {
  const t = useT();
  const me = useMe();
  const meta = useMeta();
  return (
    <section aria-labelledby="overviewScreens">
      <h2 className="section-head" id="overviewScreens">{t('overview.screens')}</h2>
      <QueryBoundary query={me}>
        {(who) => (
          <QueryBoundary query={meta}>
            {(site) => (
              <>
                {visibleGroups('weblog', {
                  globalAdmin: who.globalAdmin,
                  membership: who.weblogs.find((w) => w.handle === handle)?.permission,
                  features: { customThemes: site.features.customThemes, groupBlogging: site.features.groupBlogging },
                  siteSpace
                }).map((group) => (
                  <div className="overview-group" key={group.key}>
                    <p className="rail-group-label">{plainText(t(group.key))}</p>
                    <ul className="list-unstyled">
                      {group.entries.map((entry) => (
                        <li key={entry.id}><AppLink target={entryTarget(entry, handle)}>{t(entry.messageKey)}</AppLink></li>
                      ))}
                    </ul>
                  </div>
                ))}
              </>
            )}
          </QueryBoundary>
        )}
      </QueryBoundary>
    </section>
  );
}

/** What waits on a blog: the counts Home shows for it, each a link to the screen that clears it. */
function Waiting({ handle }: { handle: string }) {
  const t = useT();
  const mine = useMyWeblogs();
  const row = mine.data?.weblogs.find((w) => w.handle === handle);
  if (mine.error !== null && mine.data === undefined) {
    return <ProblemBanner error={mine.error} onRetry={retryOf(mine)} />;
  }
  if (row === undefined) {
    return null;
  }
  const enc = encodeURIComponent(handle);
  const limited = row.actions.includes('edit_draft') && !row.actions.includes('post') && !row.actions.includes('admin');
  const items = [
    row.canModerate && row.pendingComments > 0
      ? { key: 'comments', to: `/weblogs/${enc}/comments?status=PENDING`, text: t('mainMenu.pendingComments', row.pendingComments) } : null,
    row.canModerate && row.newInquiries > 0
      ? { key: 'inbox', to: `/weblogs/${enc}/inbox`, text: t('mainMenu.newInquiries', row.newInquiries) } : null,
    !limited && row.drafts > 0
      ? { key: 'drafts', to: `/weblogs/${enc}/entries?status=DRAFT`, text: t('mainMenu.drafts', row.drafts) } : null,
    !limited && row.scheduled > 0
      ? { key: 'scheduled', to: `/weblogs/${enc}/entries?status=SCHEDULED`, text: t('mainMenu.scheduled', row.scheduled) } : null
  ].filter((item) => item !== null);
  return (
    <section aria-labelledby="overviewWaiting">
      <h2 className="section-head" id="overviewWaiting">{t('overview.waiting')}</h2>
      {items.length === 0 ? <p>{t('overview.nothingWaiting')}</p> : (
        <ul className="list-unstyled weblog-counts">
          {items.map((item) => <li key={item.key}><AppLink target={{ to: item.to }}>{item.text}</AppLink></li>)}
        </ul>
      )}
    </section>
  );
}

/**
 * `/weblogs/:handle`: where a blog's own page lands. Its address, what is waiting on it, and the screens the member's
 * level reaches. The site space has no address and nothing waiting: it shows its three screens only.
 */
export function WeblogOverview() {
  const t = useT();
  const handle = useParams()['handle'] ?? '';
  const { site } = useBoot();
  const siteSpace = handle === site.siteSpaceHandle;
  const weblog = useWeblog(siteSpace ? undefined : handle);
  const domain = weblog.data?.customDomain;
  const address = weblog.data?.absoluteUrl ?? (domain !== undefined && domain !== '' ? `https://${domain}/` : undefined);
  return (
    <div id="weblog-overview">
      <PageTitle>{siteSpace ? plainText(t('mainMenu.site.title')) : (weblog.data?.name ?? handle)}</PageTitle>
      {siteSpace ? <p className="subtitle">{t('mainMenu.site.desc')}</p> : (
        <>
          <ProblemBanner error={weblog.error} onRetry={retryOf(weblog)} />
          <section aria-labelledby="overviewAddress">
            <h2 className="section-head" id="overviewAddress">{t('overview.address')}</h2>
            <p>{address === undefined ? t('overview.noAddress') : <a href={address}>{address}</a>}</p>
          </section>
          <Waiting handle={handle} />
        </>
      )}
      <Screens handle={handle} siteSpace={siteSpace} />
    </div>
  );
}
