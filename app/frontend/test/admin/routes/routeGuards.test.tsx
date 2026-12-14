import { isValidElement, type ReactNode } from 'react';
import type { RouteObject } from 'react-router';
import { RequireRouteLevel } from '../../../src/admin/lib/permission';
import { appRoutes } from '../../../src/admin/router';
import { OFF_RAIL_ROUTES, RAIL_ENTRIES, type WeblogLevel } from '../../../src/admin/routes/railTable';
import { RANK } from '../../../src/admin/routes/visibility';

/** Every route the frame holds, flattened to its full path. */
function flatten(routes: readonly RouteObject[], prefix = ''): { path: string; element: ReactNode }[] {
  return routes.flatMap((route) => {
    const path = route.path === undefined ? prefix : `${prefix}${prefix === '' ? '' : '/'}${route.path}`;
    const own = route.path !== undefined && route.element !== undefined ? [{ path, element: route.element as ReactNode }] : [];
    return [...own, ...flatten(route.children ?? [], path)];
  });
}

const railLevel = (path: string): WeblogLevel | undefined => {
  const off = OFF_RAIL_ROUTES.find((r) => r.path === `/${path}`);
  if (off !== undefined) {
    return off.level;
  }
  const entry = RAIL_ENTRIES.find((e) => e.path === `/${path}`);
  return entry !== undefined && 'weblog' in entry.requires ? entry.requires.weblog : undefined;
};

/** What a weblog route needs: its rail entry, or (a sub-screen) its parent's, with the spec's named exceptions. */
function required(path: string): WeblogLevel | undefined {
  const exceptions: Record<string, WeblogLevel> = {
    'weblogs/:handle': 'edit_draft', 'weblogs/:handle/entries/:id': 'edit_draft', 'weblogs/:handle/remove': 'admin',
    // Deliberate: a Limited member browses the library read-only (MediaLibrary, "a contributor sees the files, none of the controls").
    'weblogs/:handle/media': 'edit_draft',
    // A contributor (edit_draft) uses these: Entries has its own "submit for review" branch, the editor sends them there after a
    // trash, MediaLibrary opens a file, and the API lets a contributor write media. Trash stays post (restore needs publish rights).
    'weblogs/:handle/entries': 'edit_draft', 'weblogs/:handle/media/upload': 'edit_draft', 'weblogs/:handle/media/:id': 'edit_draft'
  };
  const direct = exceptions[path] ?? railLevel(path);
  if (direct !== undefined) {
    return direct;
  }
  const parent = path.split('/').slice(0, 3).join('/');
  return railLevel(parent);
}

const weblogRoutes = flatten(appRoutes).filter((r) => r.path.startsWith('weblogs/:handle'));

describe('route guards come from the rail table (spec 2.4)', () => {
  it('walks every weblog route (and finds the ones this test knows)', () => {
    expect(weblogRoutes.length).toBeGreaterThanOrEqual(24);
  });

  it.each(weblogRoutes.map((r) => [r.path, r] as const))('%s has a level and is guarded at it', (path, route) => {
    const level = required(path);
    expect(level, `no rail entry names a level for ${path}`).toBeDefined();
    const element = route.element;
    expect(isValidElement(element) && element.type === RequireRouteLevel, `${path} is not wrapped in RequireRouteLevel`).toBe(true);
    const guard = (element as { props: { level: WeblogLevel } }).props.level;
    expect(RANK[guard], `${path} is guarded at ${guard}, below ${String(level)}`).toBeGreaterThanOrEqual(RANK[level as WeblogLevel]);
  });
});
