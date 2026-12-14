import { lineDiff } from '../../../src/admin/lib/lineDiff';

describe('lineDiff', () => {
  it('is empty for equal texts', () => {
    expect(lineDiff('a\nb', 'a\nb')).toBe('');
  });
  it('marks removed (theirs) and added (mine) lines with a little context and a hunk header', () => {
    const theirs = ['1', '2', '3', '4', '5', 'old', '7', '8', '9', '10', '11'].join('\n');
    const mine = ['1', '2', '3', '4', '5', 'new', '7', '8', '9', '10', '11'].join('\n');
    expect(lineDiff(theirs, mine).split('\n')).toEqual(['@@', ' 3', ' 4', ' 5', '-old', '+new', ' 7', ' 8', ' 9']);
  });
  it('handles an addition at the end and a removal of everything', () => {
    expect(lineDiff('a', 'a\nb')).toBe('@@\n a\n+b');
    expect(lineDiff('a\nb', '')).toBe('@@\n-a\n-b');
  });
  it('keeps a huge differing middle bounded: all removed then all added, common ends kept', () => {
    const theirs = ['top', ...Array.from({ length: 6000 }, (_, i) => `t${String(i)}`), 'bottom'].join('\n');
    const mine = ['top', ...Array.from({ length: 6000 }, (_, i) => `m${String(i)}`), 'bottom'].join('\n');
    const rows = lineDiff(theirs, mine).split('\n');
    expect(rows.filter((r) => r.startsWith('-'))).toHaveLength(6000);
    expect(rows.filter((r) => r.startsWith('+'))).toHaveLength(6000);
    expect(rows[1]).toBe(' top');
    expect(rows.at(-1)).toBe(' bottom');
  });
});
