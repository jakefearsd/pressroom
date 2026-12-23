import { Outlet, matchPath, useLocation, useMatches } from 'react-router';
import { useMe, useMeta, useMyWeblogs, useWeblog } from '../api/queries';
import { ApiError } from '../api/problem';
import { TimeZoneContext } from '../components/DateTime';
import { ProblemBanner } from '../components/ProblemBanner';
import { useBoot } from '../context';
import { plainText, useT } from '../i18n/messages';
import { OFF_RAIL_ROUTES, RAIL_ENTRIES, entryTarget, type Requirement, type WeblogLevel } from '../routes/railTable';
import { RANK, visibleGroups, weblogLevel } from '../routes/visibility';
import { useFlash } from '../session/flash';
import { SessionExpiredBar } from '../session/SessionExpiredBar';
import { Banner, type SwitcherOption } from './Banner';
import { Footer } from './Footer';
import { Rail, type RailWeblog } from './Rail';
import { ScrollMemory } from './ScrollMemory';
import { NotFound } from '../screens/NotFound';
import { Fragment, useMemo, useState, type ComponentType } from 'react';

/** The weblog level a rail entry or off-rail route needs; an entry for admins only needs none here. */
function levelNeeded(target: { level: WeblogLevel } | { requires: Requirement }): WeblogLevel {
  if ('level' in target) {
    return target.level;
  }
  return 'weblog' in target.requires ? target.requires.weblog : 'edit_draft';
}

/** Route `handle` data: which rail menu a screen shows (the JSP's desiredMenu); none for the main menu. */
export interface FrameHandle {
  scope: 'none' | 'weblog' | 'admin';
  /** The page's sidebar (`aside#adminSidebar`, under the rail), as the tiles layouts' tile_sidebar was. */
  sidebar?: ComponentType;
}

function isFrameHandle(value: unknown): value is FrameHandle {
  return typeof value === 'object' && value !== null && 'scope' in value;
}

/**
 * The app frame the tiles layouts were: banner, rail (`#adminRail`), the page card, footer.
 * What the rail shows is computed from /v1/me and /v1/meta with the menu XML's own rules
 * (routes/visibility.ts); the weblog comes from the URL (`/weblogs/:handle/...`).
 */
export function Frame() {
  const t = useT();
  const boot = useBoot();
  const location = useLocation();
  const matches = useMatches();
  const flash = useFlash();
  const last = matches[matches.length - 1];
  const flashLines = useMemo(() => (flash === undefined ? [] : [flash]), [flash]);
  const handle = last?.params['handle'];
  // On a phone the rail is a drawer, open for the screen it was opened on: choosing where to go closes it.
  const [railOpenAt, setRailOpenAt] = useState<string | null>(null);
  const railOpen = railOpenAt === location.pathname;

  const me = useMe();
  const meta = useMeta();
  // The API never serves the site space, so the frame knows it from the shell and asks for nothing.
  const siteSpace = handle !== undefined && handle === boot.site.siteSpaceHandle;
  const weblogQuery = useWeblog(siteSpace ? undefined : handle);
  const weblogView = weblogQuery.data;
  // No such weblog (or none this person may see): one not-found page for the whole address, whatever screen it named.
  const missing = weblogView === undefined && weblogQuery.error instanceof ApiError && weblogQuery.error.status === 404;
  const scope = isFrameHandle(last?.handle) && !missing ? last.handle.scope : 'none';

  const Sidebar = isFrameHandle(last?.handle) && !missing ? last.handle.sidebar : undefined;

  // The count badges come from the same /v1/me/weblogs read the home uses (one cache entry, shared).
  const mine = useMyWeblogs();
  const row = mine.data?.weblogs.find((w) => w.handle === handle);
  const counts = row === undefined ? undefined : { comments: row.pendingComments, submissions: row.newInquiries };

  const membership = me.data?.weblogs.find((w) => w.handle === handle);
  const offRail = OFF_RAIL_ROUTES.find((r) => matchPath({ path: r.path, end: false }, location.pathname));
  const active = offRail !== undefined
    ? RAIL_ENTRIES.find((e) => e.id === offRail.parent)
    : RAIL_ENTRIES.find((e) => e.path !== undefined && matchPath({ path: e.path, end: false }, location.pathname));
  const groups = me.data !== undefined && meta.data !== undefined && scope !== 'none'
    ? visibleGroups(scope, {
      globalAdmin: me.data.globalAdmin,
      membership: membership?.permission,
      features: { customThemes: meta.data.features.customThemes, groupBlogging: meta.data.features.groupBlogging },
      siteSpace
    })
    : [];

  let weblog: RailWeblog | undefined;
  if (siteSpace && handle !== undefined) {
    weblog = { handle, name: plainText(t('mainMenu.site.title')), visible: false, url: undefined };
  } else if (handle !== undefined && !missing) {
    const domain = weblogView?.customDomain;
    weblog = {
      handle,
      name: weblogView?.name ?? membership?.name ?? handle,
      visible: weblogView?.active ?? false,
      url: weblogView?.absoluteUrl ?? (domain !== undefined && domain !== '' ? `https://${domain}/` : undefined)
    };
  }

  // The switcher keeps the screen the reader is on when it is a rail screen; else it lands on entries.
  const switchTarget = offRail?.switchable === true ? offRail
    : active?.switchable === true ? active : RAIL_ENTRIES.find((e) => e.id === 'entries');
  const memberships = me.data?.weblogs ?? [];
  const entriesEntry = RAIL_ENTRIES.find((e) => e.id === 'entries');
  const switcher: SwitcherOption[] = memberships.length < 2 || switchTarget === undefined || me.data === undefined ? [] : memberships.map((w) => {
    // A role that cannot open the screen on the other weblog is sent to entries there, not to a page that is not found.
    const held = weblogLevel({ globalAdmin: me.data.globalAdmin, membership: w.permission });
    const target = held >= RANK[levelNeeded(switchTarget)] ? switchTarget : entriesEntry ?? switchTarget;
    return { handle: w.handle, name: w.name === '' ? w.handle : w.name, target: entryTarget(target, w.handle) };
  });

  const failure = [me.error, meta.error, missing ? null : weblogQuery.error].find((e) => e !== null && !(e instanceof ApiError && e.status === 401));

  return (
    <TimeZoneContext.Provider value={weblogView?.timeZone}>
      <ScrollMemory />
      <Banner siteName={boot.site.name} switcher={switcher} currentHandle={handle} currentName={weblog?.name} />
      <div className="container-fluid">
        <div className="row">
          <div className="col-md-3 pressroom-column-left">
            <button type="button" className="btn btn-secondary btn-sm d-md-none rail-toggle"
                    aria-expanded={railOpen} aria-controls="adminRailColumn"
                    onClick={() => { setRailOpenAt(railOpen ? null : location.pathname); }}>
              <span className="bi bi-list" aria-hidden="true" /> {t('adminRail.toggle')}
            </button>
            <div className={`collapse d-md-block${railOpen ? ' show' : ''}`} id="adminRailColumn">
              <Rail weblog={weblog} groups={groups} active={active} {...(counts === undefined ? {} : { counts })} />
              {Sidebar === undefined ? null : <aside className="sidebar" id="adminSidebar"><Sidebar /></aside>}
            </div>
          </div>
          <main className="col-md-9 pressroom-column-right">
            <SessionExpiredBar />
            <div className="card">
              <div className={`card-body${scope === 'none' ? '' : ' pressroom-content-body'}`}>
                <ProblemBanner messages={flashLines} still />
                {/* Keyed by weblog: the weblog switcher keeps the screen, and a screen's own state (an unsaved
                    menu, a picked member change) must never reach the weblog it was not made for. */}
                <Fragment key={handle ?? ''}>{missing ? <NotFound /> : <Outlet />}</Fragment>
                <ProblemBanner error={failure} still />
              </div>
            </div>
          </main>
        </div>
      </div>
      <Footer colophon={{ ...boot.colophon, version: boot.version }} />
    </TimeZoneContext.Provider>
  );
}
