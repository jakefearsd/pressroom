import type { ReactNode } from 'react';
import { createBrowserRouter, type RouteObject } from 'react-router';
import { Frame, type FrameHandle } from './frame/Frame';
import { AdminOverview } from './screens/AdminOverview';
import { WeblogOverview } from './screens/WeblogOverview';
import { CommentQueue } from './screens/CommentQueue';
import { Home, HomeSidebar } from './screens/Home';
import { SiteTraffic } from './screens/traffic/SiteTraffic';
import { WeblogTraffic } from './screens/traffic/WeblogTraffic';
import { NotFound } from './screens/NotFound';
import { Categories } from './screens/Categories';
import { Comments } from './screens/Comments';
import { Entries } from './screens/Entries';
import { Trash } from './screens/Trash';
import { EntryEditor } from './screens/EntryEditor';
import { MediaEdit } from './screens/media/MediaEdit';
import { MediaLibrary } from './screens/media/MediaLibrary';
import { MediaUpload } from './screens/media/MediaUpload';
import { Menu } from './screens/Menu';
import { Audit } from './screens/Audit';
import { Redirects } from './screens/Redirects';
import { PageEditor } from './screens/pages/PageEditor';
import { PagesList } from './screens/pages/PagesList';
import { PagesTrash } from './screens/pages/PagesTrash';
import { CreateWeblog } from './screens/CreateWeblog';
import { RemoveWeblog } from './screens/RemoveWeblog';
import { ThemeEdit } from './screens/ThemeEdit';
import { WeblogSettings } from './screens/WeblogSettings';
import { Inbox } from './screens/weblog/Inbox';
import { Members } from './screens/weblog/Members';
import { Stylesheet } from './screens/design/Stylesheet';
import { TemplateEdit } from './screens/design/TemplateEdit';
import { Templates } from './screens/design/Templates';
import { RequireRouteLevel } from './lib/permission';
import { weblogRouteLevel } from './routes/railTable';
import { RequireAdmin } from './routes/RequireAdmin';
import { siteAdminRoutes } from './routes/siteRoutes';
import { peopleRoutes } from './screens/people/routes';

const scoped = (scope: FrameHandle['scope'], sidebar?: FrameHandle['sidebar']): { handle: FrameHandle } =>
  ({ handle: { scope, ...(sidebar === undefined ? {} : { sidebar }) } });

/** A `weblogs/:handle/...` route, guarded at the level the rail table gives its path (routes/railTable.ts). */
const weblogRoute = (path: string, element: ReactNode): RouteObject => ({
  path,
  element: <RequireRouteLevel level={weblogRouteLevel(path)}>{element}</RequireRouteLevel>,
  ...scoped('weblog')
});

/**
 * The routes, all inside the frame. The bare `weblogs/:handle` and `admin` paths are the overviews; every other
 * screen's route is named by its `path` in routes/railTable.ts.
 */
export const appRoutes: RouteObject[] = [{
  element: <Frame />,
  children: [
    { index: true, element: <Home />, ...scoped('none', HomeSidebar) },
    { path: 'comments', element: <CommentQueue />, ...scoped('none', HomeSidebar) },
    weblogRoute('weblogs/:handle', <WeblogOverview />),
    weblogRoute('weblogs/:handle/traffic', <WeblogTraffic />),
    weblogRoute('weblogs/:handle/entries', <Entries />),
    weblogRoute('weblogs/:handle/trash', <Trash />),
    weblogRoute('weblogs/:handle/comments', <Comments />),
    weblogRoute('weblogs/:handle/categories', <Categories />),
    weblogRoute('weblogs/:handle/entries/new', <EntryEditor />),
    weblogRoute('weblogs/:handle/entries/:id', <EntryEditor />),
    weblogRoute('weblogs/:handle/media', <MediaLibrary />),
    weblogRoute('weblogs/:handle/media/upload', <MediaUpload />),
    weblogRoute('weblogs/:handle/media/:id', <MediaEdit />),
    weblogRoute('weblogs/:handle/pages', <PagesList />),
    weblogRoute('weblogs/:handle/pages/new', <PageEditor />),
    weblogRoute('weblogs/:handle/pages/trash', <PagesTrash />),
    weblogRoute('weblogs/:handle/pages/:id', <PageEditor />),
    { path: 'weblogs/new', element: <CreateWeblog />, ...scoped('none') },
    weblogRoute('weblogs/:handle/settings', <WeblogSettings />),
    weblogRoute('weblogs/:handle/menu', <Menu />),
    weblogRoute('weblogs/:handle/redirects', <Redirects />),
    weblogRoute('weblogs/:handle/audit', <Audit />),
    weblogRoute('weblogs/:handle/theme', <ThemeEdit />),
    weblogRoute('weblogs/:handle/remove', <RemoveWeblog />),
    weblogRoute('weblogs/:handle/templates', <Templates />),
    weblogRoute('weblogs/:handle/templates/:id', <TemplateEdit />),
    weblogRoute('weblogs/:handle/stylesheet', <Stylesheet />),
    weblogRoute('weblogs/:handle/members', <Members />),
    weblogRoute('weblogs/:handle/inbox', <Inbox />),
    { path: 'admin', element: <RequireAdmin><AdminOverview /></RequireAdmin>, ...scoped('admin') },
    { path: 'admin/traffic', element: <RequireAdmin><SiteTraffic /></RequireAdmin>, ...scoped('admin') },
    ...siteAdminRoutes,
    ...peopleRoutes,
    { path: '*', element: <NotFound />, ...scoped('none') }
  ]
}];

/** Where the app lives: history routing under the context path (spec A1). */
export function appBasename(contextPath: string): string {
  return `${contextPath}/pressroom-ui/app`;
}

export function createAppRouter(contextPath: string) {
  return createBrowserRouter(appRoutes, { basename: appBasename(contextPath) });
}
