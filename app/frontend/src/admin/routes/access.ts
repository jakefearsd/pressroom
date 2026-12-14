import { useMe } from '../api/queries';

/**
 * The one rule a route guard cannot say: the site space is a site admin's alone (it is no one's weblog, and a
 * member of nothing reaches it); every other weblog is guarded by its route (routes/railTable.ts). Undefined until /v1/me loads.
 */
export function useSiteSpaceAllowed(siteSpace: boolean): boolean | undefined {
  const me = useMe();
  if (me.data === undefined) {
    return undefined;
  }
  return !siteSpace || me.data.globalAdmin;
}
