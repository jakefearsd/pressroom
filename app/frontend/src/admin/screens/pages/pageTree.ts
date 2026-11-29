import type { PageView } from '../../api/pages';

/** Above this many children a dropdown is long; the Menu and Pages screens say so. */
export const MENU_CHILDREN_HINT_ABOVE = 10;

export interface TreeRow {
  page: PageView;
  /** 0 for a top-level page (and for a child whose parent is in the trash), 1 for a child. */
  depth: 0 | 1;
  /** Why a row is flagged: its parent is in the trash (so it is listed at the top) or is a draft. */
  mark?: 'parentTrashed' | 'parentDraft';
}

const idOf = (page: PageView): string => page.id ?? '';

/**
 * The live pages (the API serves them in navOrder) as rows in pre-order: each top-level page, then
 * its children. A child whose parent is not live is listed at the top level.
 */
export function buildTree(pages: readonly PageView[]): TreeRow[] {
  const sorted = [...pages].sort((a, b) => (a.navOrder ?? 0) - (b.navOrder ?? 0));
  const live = new Map(sorted.map((page) => [idOf(page), page]));
  const kids = new Map<string, PageView[]>();
  const top: TreeRow[] = [];
  for (const page of sorted) {
    const parent = page.parent === undefined ? undefined : live.get(page.parent);
    if (page.parent === undefined) {
      top.push({ page, depth: 0 });
    } else if (parent === undefined) {
      top.push({ page, depth: 0, mark: 'parentTrashed' });
    } else {
      kids.set(page.parent, [...(kids.get(page.parent) ?? []), page]);
    }
  }
  return top.flatMap((row): TreeRow[] => [row, ...(kids.get(idOf(row.page)) ?? []).map((page): TreeRow => ({
    page, depth: 1, ...(row.page.status === 'PUBLISHED' ? {} : { mark: 'parentDraft' as const })
  }))]);
}

/** The pages whose navOrder differs from their 0-based position in `rows` (pre-order). */
export function preorderRenumber(rows: readonly TreeRow[]): { id: string; navOrder: number }[] {
  return rows.flatMap(({ page }, navOrder) => (page.navOrder === navOrder ? [] : [{ id: idOf(page), navOrder }]));
}

/** The sibling group a row moves within: its live parent, else the top level. */
const groupOf = (row: TreeRow): string => (row.depth === 1 ? row.page.parent ?? '' : '');

/**
 * `rows` with `fromId` moved to where `toId` is, or null when they are not siblings (a drop onto
 * another group is refused). A top-level page takes its children with it.
 */
export function moveSibling(rows: readonly TreeRow[], fromId: string, toId: string): TreeRow[] | null {
  const from = rows.find((r) => idOf(r.page) === fromId);
  const to = rows.find((r) => idOf(r.page) === toId);
  if (from === undefined || to === undefined || from === to || groupOf(from) !== groupOf(to)) {
    return null;
  }
  if (from.depth === 1) {
    const next = [...rows];
    next.splice(next.indexOf(to), 0, ...next.splice(next.indexOf(from), 1));
    return next;
  }
  const blocks: TreeRow[][] = [];
  for (const row of rows) {
    if (row.depth === 0) {
      blocks.push([row]);
    } else {
      blocks[blocks.length - 1]?.push(row);
    }
  }
  const at = (row: TreeRow) => blocks.findIndex((b) => b[0] === row);
  const target = at(to);
  blocks.splice(target, 0, ...blocks.splice(at(from), 1));
  return blocks.flat();
}

/** The pages `self` (undefined for a new page) may be put under: top-level, not itself; none if it has children. */
export function validParents(pages: readonly PageView[], self: PageView | undefined): PageView[] {
  if (self !== undefined && childCount(pages, idOf(self)) > 0) {
    return [];
  }
  return pages.filter((page) => page.parent === undefined && (self === undefined || idOf(page) !== idOf(self)));
}

/** How many of `pages` sit directly under `parentId`. */
export function childCount(pages: readonly PageView[], parentId: string): number {
  return pages.filter((page) => page.parent === parentId).length;
}
