/**
 * The rail's single source: every tool group and entry, copied one-for-one from
 * editor-menu.xml and admin-menu.xml (a test parses the XML and compares). Every entry
 * names the React route it opens.
 */
export type WeblogLevel = 'edit_draft' | 'post' | 'admin';
export type Requirement = { global: 'admin' } | { weblog: WeblogLevel };
export type Menu = 'weblog' | 'admin';
export type Feature = 'customThemes' | 'groupBlogging';

export interface RailGroup {
  /** Message key of the caps-label. */
  key: string;
  menu: Menu;
  requires: Requirement;
}

export interface RailEntry {
  /** The action name the menu XML and the legacy admin redirects know the screen by. */
  id: string;
  messageKey: string;
  /** Key of the RailGroup it sits under. */
  group: string;
  requires: Requirement;
  /** The meta feature switch an enabledProperty gated the item on. */
  feature?: Feature;
  /** React route pattern, under the app basename. */
  path: string;
  /** The weblog switcher keeps this screen when it changes weblog; any other entry sends it to the home page. */
  switchable?: boolean;
}

const weblog = (level: WeblogLevel): Requirement => ({ weblog: level });
const admin: Requirement = { global: 'admin' };

export const RAIL_GROUPS: readonly RailGroup[] = [
  { key: 'tabbedmenu.write', menu: 'weblog', requires: weblog('edit_draft') },
  { key: 'tabbedmenu.appearance', menu: 'weblog', requires: weblog('admin') },
  { key: 'tabbedmenu.site', menu: 'weblog', requires: weblog('admin') },
  { key: 'tabbedmenu.admin', menu: 'admin', requires: admin }
];

export const RAIL_ENTRIES: readonly RailEntry[] = [
  { id: 'entryAdd', messageKey: 'tabbedmenu.weblog.newEntry', group: 'tabbedmenu.write', requires: weblog('edit_draft'), path: '/weblogs/:handle/entries/new' },
  { id: 'entries', messageKey: 'tabbedmenu.weblog.archives', group: 'tabbedmenu.write', requires: weblog('post'), switchable: true, path: '/weblogs/:handle/entries' },
  { id: 'pages', messageKey: 'tabbedmenu.pages', group: 'tabbedmenu.write', requires: weblog('post'), switchable: true, path: '/weblogs/:handle/pages' },
  { id: 'mediaFileView', messageKey: 'tabbedmenu.weblog.mediaFiles', group: 'tabbedmenu.write', requires: weblog('post'), switchable: true, path: '/weblogs/:handle/media' },
  { id: 'comments', messageKey: 'tabbedmenu.comments', group: 'tabbedmenu.write', requires: weblog('post'), switchable: true, path: '/weblogs/:handle/comments' },
  { id: 'submissions', messageKey: 'tabbedmenu.submissions', group: 'tabbedmenu.write', requires: weblog('post'), switchable: true, path: '/weblogs/:handle/inbox' },
  { id: 'categories', messageKey: 'tabbedmenu.weblog.categories', group: 'tabbedmenu.write', requires: weblog('post'), switchable: true, path: '/weblogs/:handle/categories' },
  { id: 'audit', messageKey: 'tabbedmenu.weblog.audit', group: 'tabbedmenu.write', requires: weblog('post'), switchable: true, path: '/weblogs/:handle/audit' },

  { id: 'themeEdit', messageKey: 'tabbedmenu.website.themes', group: 'tabbedmenu.appearance', requires: weblog('admin'), switchable: true, path: '/weblogs/:handle/theme' },
  { id: 'stylesheetEdit', messageKey: 'tabbedmenu.design.stylesheet', group: 'tabbedmenu.appearance', requires: weblog('admin'), feature: 'customThemes', path: '/weblogs/:handle/stylesheet' },
  { id: 'templates', messageKey: 'tabbedmenu.website.pages', group: 'tabbedmenu.appearance', requires: weblog('admin'), feature: 'customThemes', path: '/weblogs/:handle/templates' },
  { id: 'weblogMenu', messageKey: 'tabbedmenu.website.menu', group: 'tabbedmenu.appearance', requires: weblog('admin'), switchable: true, path: '/weblogs/:handle/menu' },

  { id: 'weblogConfig', messageKey: 'tabbedmenu.website.settings', group: 'tabbedmenu.site', requires: weblog('admin'), switchable: true, path: '/weblogs/:handle/settings' },
  { id: 'members', messageKey: 'tabbedmenu.website.members', group: 'tabbedmenu.site', requires: weblog('admin'), feature: 'groupBlogging', switchable: true, path: '/weblogs/:handle/members' },
  { id: 'redirects', messageKey: 'tabbedmenu.website.redirects', group: 'tabbedmenu.site', requires: weblog('admin'), switchable: true, path: '/weblogs/:handle/redirects' },
  { id: 'traffic', messageKey: 'tabbedmenu.weblog.traffic', group: 'tabbedmenu.site', requires: weblog('admin'), switchable: true, path: '/weblogs/:handle/traffic' },

  { id: 'globalConfig', messageKey: 'tabbedmenu.admin.config', group: 'tabbedmenu.admin', requires: admin, path: '/admin/config' },
  { id: 'userAdmin', messageKey: 'tabbedmenu.admin.userAdmin', group: 'tabbedmenu.admin', requires: admin, path: '/admin/users' },
  { id: 'businesses', messageKey: 'tabbedmenu.admin.businesses', group: 'tabbedmenu.admin', requires: admin, path: '/admin/businesses' },
  { id: 'apiTokens', messageKey: 'tabbedmenu.admin.apiTokens', group: 'tabbedmenu.admin', requires: admin, path: '/admin/tokens' },
  { id: 'siteTraffic', messageKey: 'tabbedmenu.admin.siteTraffic', group: 'tabbedmenu.admin', requires: admin, path: '/admin/traffic' },
  { id: 'maintenance', messageKey: 'tabbedmenu.admin.maintenance', group: 'tabbedmenu.admin', requires: admin, path: '/admin/maintenance' }
];

/**
 * A screen reached from another screen, not from the rail (the entry trash, linked from Entries). It keeps what its
 * rail row had: the level the route needs, whether the weblog switcher keeps it, and the rail entry that stays
 * highlighted while it is open.
 */
export interface OffRailRoute {
  id: string;
  path: string;
  level: WeblogLevel;
  switchable: boolean;
  /** Id of the rail entry the rail marks while this screen is open. */
  parent: string;
}

export const OFF_RAIL_ROUTES: readonly OffRailRoute[] = [
  { id: 'trash', path: '/weblogs/:handle/trash', level: 'post', switchable: true, parent: 'entries' }
];

/** Server-rendered pages the chrome links to with a full page load: sign-in and sign-out are not React screens. */
export const CHROME_LINKS = {
  logout: '/pressroom-ui/logout.rol',
  login: '/pressroom-ui/login.rol'
} as const;

/** Where a link goes: a React route, navigated client-side under the app basename. */
export interface LinkTarget {
  to: string;
}

export function entryTarget(entry: { path: string }, handle: string | undefined): LinkTarget {
  return { to: entry.path.replace(':handle', encodeURIComponent(handle ?? '')) };
}

/** The target of the rail entry with this id (a screen that links to another screen by its rail identity). */
export function railTarget(id: string, handle: string | undefined): LinkTarget {
  const entry = RAIL_ENTRIES.find((e) => e.id === id);
  if (entry === undefined) {
    throw new Error(`No rail entry "${id}"`);
  }
  return entryTarget(entry, handle);
}

/**
 * Weblog routes no rail entry names (the editors, the bare weblog page, the removal screen), and one that is
 * deliberately open below its rail level: the media library is readable by a Limited member, who sees the files
 * and none of the controls (MediaLibrary; the API's reads allow it), though the rail offers the entry from POST up. Likewise the
 * entries list, media upload and a media file stay open to a contributor (Entries' "submit for review" branch, the editor's
 * after-trash hop, the library's open-a-file link, a contributor's media writes); the trash (an off-rail route) stays post (restore needs publish rights).
 */
const ROUTE_LEVEL_EXCEPTIONS: Readonly<Record<string, WeblogLevel>> = {
  'weblogs/:handle/media': 'edit_draft',
  'weblogs/:handle/media/upload': 'edit_draft',
  'weblogs/:handle/media/:id': 'edit_draft',
  'weblogs/:handle/entries': 'edit_draft',
  'weblogs/:handle': 'edit_draft',
  'weblogs/:handle/entries/:id': 'edit_draft',
  'weblogs/:handle/remove': 'admin'
};

/**
 * The level a `weblogs/:handle/...` route needs, from the table above: its own rail entry, else the entry of the
 * screen it belongs to (`media/upload` follows `media`, `templates/:id` follows `templates`), else a named exception.
 * The router wraps every such route in `RequireRouteLevel` at this level; no screen guards itself.
 */
export function weblogRouteLevel(path: string): WeblogLevel {
  const levelOf = (p: string): WeblogLevel | undefined => {
    const off = OFF_RAIL_ROUTES.find((r) => r.path === `/${p}`);
    if (off !== undefined) {
      return off.level;
    }
    const entry = RAIL_ENTRIES.find((e) => e.path === `/${p}`);
    return entry !== undefined && 'weblog' in entry.requires ? entry.requires.weblog : undefined;
  };
  const level = ROUTE_LEVEL_EXCEPTIONS[path] ?? levelOf(path) ?? levelOf(path.split('/').slice(0, 3).join('/'));
  if (level === undefined) {
    throw new Error(`No level for route ${path}: name it in the rail table`);
  }
  return level;
}
