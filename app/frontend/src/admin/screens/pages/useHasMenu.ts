import { useMenu } from '../../api/menu';
import { isSiteSpace } from './urls';

/**
 * Whether the weblog's saved menu has at least one item, and so decides its navigation. False while
 * the menu loads or if it failed to load (the page-flag control always worked), and for the site space.
 */
export function useHasMenu(handle: string): boolean {
  const menu = useMenu(handle, !isSiteSpace(handle));
  return (menu.data?.items?.length ?? 0) > 0;
}
