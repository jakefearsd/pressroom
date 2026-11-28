import { moveItem } from '../../../src/admin/lib/reorder';

describe('moveItem', () => {
  const list = ['a', 'b', 'c', 'd'];

  it('moves one item to a new place and leaves the input alone', () => {
    expect(moveItem(list, 3, 0)).toEqual(['d', 'a', 'b', 'c']);
    expect(moveItem(list, 0, 1)).toEqual(['b', 'a', 'c', 'd']);
    expect(list).toEqual(['a', 'b', 'c', 'd']);
  });

  it('returns a copy when the move goes nowhere or off either end', () => {
    for (const [from, to] of [[1, 1], [0, -1], [3, 4], [-1, 0], [4, 0]] as const) {
      const same = moveItem(list, from, to);
      expect(same).toEqual(list);
      expect(same).not.toBe(list);
    }
  });
});
