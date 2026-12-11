import { createBrowserRouter, type RouteObject } from 'react-router';
import { Frame, type FrameHandle } from './frame/Frame';
import { AdminHome, WeblogHome } from './screens/Placeholders';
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
import { PageEditor } from './screens/pages/PageEditor';
import { PagesList } from './screens/pages/PagesList';
import { PagesTrash } from './screens/pages/PagesTrash';
import { CreateWeblog } from './screens/CreateWeblog';
import { RemoveWeblog } from './screens/RemoveWeblog';
import { ThemeEdit } from './screens/ThemeEdit';
import { WeblogSettings } from './screens/WeblogSettings';
import { Inbox } from './screens/people/Inbox';
import { Members } from './screens/people/Members';
import { Stylesheet } from './screens/people/Stylesheet';
import { TemplateEdit } from './screens/people/TemplateEdit';
import { Templates } from './screens/people/Templates';
import { RequireRouteLevel } from './lib/permission';
import { RequireAdmin } from './routes/RequireAdmin';
import { siteAdminRoutes } from './routes/siteRoutes';
import { peopleRoutes } from './screens/people/routes';

const scoped = (scope: FrameHandle['scope'], sidebar?: FrameHandle['sidebar']): { handle: FrameHandle } =>
  ({ handle: { scope, ...(sidebar === undefined ? {} : { sidebar }) } });

/**
 * The routes, all inside the frame. `weblogs/:handle` and `admin` are placeholders so the
 * frame's weblog and site-admin rails are reachable; screens replace them wave by wave, and
 * each migrated screen also gets its `path` in routes/railTable.ts.
 */
export const appRoutes: RouteObject[] = [{
  element: <Frame />,
  children: [
    { index: true, element: <Home />, ...scoped('none', HomeSidebar) },
    { path: 'comments', element: <CommentQueue />, ...scoped('none', HomeSidebar) },
    { path: 'weblogs/:handle', element: <WeblogHome />, ...scoped('weblog') },
    { path: 'weblogs/:handle/traffic', element: <RequireRouteLevel level="admin"><WeblogTraffic /></RequireRouteLevel>, ...scoped('weblog') },
    { path: 'weblogs/:handle/entries', element: <Entries />, ...scoped('weblog') },
    { path: 'weblogs/:handle/trash', element: <Trash />, ...scoped('weblog') },
    { path: 'weblogs/:handle/comments', element: <RequireRouteLevel level="post"><Comments /></RequireRouteLevel>, ...scoped('weblog') },
    { path: 'weblogs/:handle/categories', element: <Categories />, ...scoped('weblog') },
    { path: 'weblogs/:handle/entries/new', element: <EntryEditor />, ...scoped('weblog') },
    { path: 'weblogs/:handle/entries/:id', element: <EntryEditor />, ...scoped('weblog') },
    { path: 'weblogs/:handle/media', element: <MediaLibrary />, ...scoped('weblog') },
    { path: 'weblogs/:handle/media/upload', element: <MediaUpload />, ...scoped('weblog') },
    { path: 'weblogs/:handle/media/:id', element: <MediaEdit />, ...scoped('weblog') },
    { path: 'weblogs/:handle/pages', element: <RequireRouteLevel level="post"><PagesList /></RequireRouteLevel>, ...scoped('weblog') },
    { path: 'weblogs/:handle/pages/new', element: <RequireRouteLevel level="post"><PageEditor /></RequireRouteLevel>, ...scoped('weblog') },
    { path: 'weblogs/:handle/pages/trash', element: <RequireRouteLevel level="post"><PagesTrash /></RequireRouteLevel>, ...scoped('weblog') },
    { path: 'weblogs/:handle/pages/:id', element: <RequireRouteLevel level="post"><PageEditor /></RequireRouteLevel>, ...scoped('weblog') },
    { path: 'weblogs/new', element: <CreateWeblog />, ...scoped('none') },
    { path: 'weblogs/:handle/settings', element: <WeblogSettings />, ...scoped('weblog') },
    { path: 'weblogs/:handle/menu', element: <RequireRouteLevel level="admin"><Menu /></RequireRouteLevel>, ...scoped('weblog') },
    { path: 'weblogs/:handle/theme', element: <ThemeEdit />, ...scoped('weblog') },
    { path: 'weblogs/:handle/remove', element: <RemoveWeblog />, ...scoped('weblog') },
    { path: 'weblogs/:handle/templates', element: <Templates />, ...scoped('weblog') },
    { path: 'weblogs/:handle/templates/:id', element: <TemplateEdit />, ...scoped('weblog') },
    { path: 'weblogs/:handle/stylesheet', element: <Stylesheet />, ...scoped('weblog') },
    { path: 'weblogs/:handle/members', element: <Members />, ...scoped('weblog') },
    { path: 'weblogs/:handle/inbox', element: <Inbox />, ...scoped('weblog') },
    { path: 'admin', element: <RequireAdmin><AdminHome /></RequireAdmin>, ...scoped('admin') },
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
