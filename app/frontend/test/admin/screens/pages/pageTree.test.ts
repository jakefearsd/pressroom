import {
  buildTree, moveSibling, preorderRenumber, validParents, MENU_CHILDREN_HINT_ABOVE, childCount
} from '../../../../src/admin/screens/pages/pageTree';
import type { PageView } from '../../../../src/admin/api/pages';

const p = (id: string, navOrder: number, over: Partial<PageView> = {}): PageView =>
  ({ id, slug: id, title: id.toUpperCase(), status: 'PUBLISHED', navOrder, ...over }) as PageView;

describe('buildTree', () => {
  it('lists children right after their parent, in navOrder, and top-level pages in navOrder', () => {
    const rows = buildTree([p('b', 3), p('a', 0), p('a2', 2, { parent: 'a' }), p('a1', 1, { parent: 'a' }), p('c', 4)]);
    expect(rows.map((r) => [r.page.id, r.depth])).toEqual([['a', 0], ['a1', 1], ['a2', 1], ['b', 0], ['c', 0]]);
  });

  it('puts a child of a trashed parent at the top level with the Parent in trash mark', () => {
    const rows = buildTree([p('a', 0), p('kid', 1, { parent: 'gone' })]);
    expect(rows.map((r) => [r.page.id, r.depth, r.mark])).toEqual([['a', 0, undefined], ['kid', 0, 'parentTrashed']]);
  });

  it('keeps a child of a draft parent under it, marked Parent is not published', () => {
    const rows = buildTree([p('a', 0, { status: 'DRAFT' }), p('kid', 1, { parent: 'a' }), p('b', 2)]);
    expect(rows.map((r) => [r.page.id, r.depth, r.mark])).toEqual(
      [['a', 0, undefined], ['kid', 1, 'parentDraft'], ['b', 0, undefined]]);
  });

  it('is empty for no pages', () => {
    expect(buildTree([])).toEqual([]);
  });
});

describe('preorderRenumber', () => {
  it('numbers the rows 0.. in pre-order and returns only the pages whose number changes', () => {
    const rows = buildTree([p('a', 0), p('a1', 1, { parent: 'a' }), p('b', 2)]);
    expect(preorderRenumber(rows)).toEqual([]);
    const moved = moveSibling(rows, 'b', 'a');
    expect(moved?.map((r) => r.page.id)).toEqual(['b', 'a', 'a1']);
    expect(preorderRenumber(moved ?? [])).toEqual([{ id: 'b', navOrder: 0 }, { id: 'a', navOrder: 1 }, { id: 'a1', navOrder: 2 }]);
  });

  it('renumbers a gap-ridden blog into one sequence', () => {
    expect(preorderRenumber(buildTree([p('a', 5), p('b', 9)]))).toEqual([{ id: 'a', navOrder: 0 }, { id: 'b', navOrder: 1 }]);
  });
});

describe('moveSibling', () => {
  const rows = buildTree([p('a', 0), p('a1', 1, { parent: 'a' }), p('a2', 2, { parent: 'a' }), p('b', 3), p('b1', 4, { parent: 'b' })]);

  it('moves a child among its siblings only', () => {
    expect(moveSibling(rows, 'a2', 'a1')?.map((r) => r.page.id)).toEqual(['a', 'a2', 'a1', 'b', 'b1']);
  });

  it('moves a top-level page with its children as one block', () => {
    expect(moveSibling(rows, 'a', 'b')?.map((r) => r.page.id)).toEqual(['b', 'b1', 'a', 'a1', 'a2']);
  });

  it('refuses another group, itself and unknown ids', () => {
    expect(moveSibling(rows, 'a1', 'b1')).toBeNull();
    expect(moveSibling(rows, 'a1', 'b')).toBeNull();
    expect(moveSibling(rows, 'a', 'a')).toBeNull();
    expect(moveSibling(rows, 'zz', 'a')).toBeNull();
    expect(moveSibling(rows, 'a', 'zz')).toBeNull();
  });

  it('treats a child of a trashed parent as a top-level sibling', () => {
    const r = buildTree([p('a', 0), p('kid', 1, { parent: 'gone' })]);
    expect(moveSibling(r, 'kid', 'a')?.map((x) => x.page.id)).toEqual(['kid', 'a']);
  });
});

describe('validParents', () => {
  const pages = [p('a', 0), p('b', 1, { status: 'DRAFT' }), p('a1', 2, { parent: 'a' }), p('kid', 3, { parent: 'gone' })];

  it('offers top-level pages other than the page itself', () => {
    expect(validParents(pages, pages[3]).map((x) => x.id)).toEqual(['a', 'b']);
    expect(validParents(pages, pages[1]).map((x) => x.id)).toEqual(['a']);
    expect(validParents(pages, undefined).map((x) => x.id)).toEqual(['a', 'b']);
  });

  it('offers nothing to a page that has children', () => {
    expect(validParents(pages, pages[0])).toEqual([]);
  });
});

describe('childCount', () => {
  it('counts a page\'s live children', () => {
    expect(childCount([p('a', 0), p('a1', 1, { parent: 'a' }), p('a2', 2, { parent: 'a' })], 'a')).toBe(2);
    expect(childCount([p('a', 0)], 'a')).toBe(0);
    expect(MENU_CHILDREN_HINT_ABOVE).toBe(10);
  });
});
