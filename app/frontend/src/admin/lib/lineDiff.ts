const CONTEXT = 3;

const linesOf = (text: string): string[] => (text === '' ? [] : text.split('\n'));

const MAX_CELLS = 4_000_000;

type Row = { sign: string; line: string };

/** Longest common subsequence of the differing middle (a flat table), as diff rows. */
function middle(left: string[], right: string[]): Row[] {
  const n = left.length;
  const m = right.length;
  const width = m + 1;
  const lcs = new Int32Array((n + 1) * width);
  const at = (i: number, j: number) => lcs[i * width + j] ?? 0;
  for (let i = n - 1; i >= 0; i--) {
    for (let j = m - 1; j >= 0; j--) {
      lcs[i * width + j] = left[i] === right[j] ? at(i + 1, j + 1) + 1 : Math.max(at(i + 1, j), at(i, j + 1));
    }
  }
  const out: Row[] = [];
  let i = 0;
  let j = 0;
  while (i < n || j < m) {
    if (i < n && j < m && left[i] === right[j]) {
      out.push({ sign: ' ', line: left[i] ?? '' });
      i += 1;
      j += 1;
    } else if (j >= m || (i < n && at(i + 1, j) >= at(i, j + 1))) {
      out.push({ sign: '-', line: left[i] ?? '' });
      i += 1;
    } else {
      out.push({ sign: '+', line: right[j] ?? '' });
      j += 1;
    }
  }
  return out;
}

/**
 * A line diff of `theirs` against `mine` in the shape the shared diff view reads: `-` a line only in
 * theirs, `+` a line only in mine, a space an unchanged line (three of context around each change, `@@`
 * between runs). Empty when the two are the same.
 */
export function lineDiff(theirs: string, mine: string): string {
  const a = linesOf(theirs);
  const b = linesOf(mine);
  let start = 0;
  while (start < a.length && start < b.length && a[start] === b[start]) {
    start += 1;
  }
  let endA = a.length;
  let endB = b.length;
  while (endA > start && endB > start && a[endA - 1] === b[endB - 1]) {
    endA -= 1;
    endB -= 1;
  }
  const n = endA - start;
  const m = endB - start;
  const out: { sign: string; line: string }[] = a.slice(0, start).map((line) => ({ sign: ' ', line }));
  if (n * m > MAX_CELLS) {
    // Too big for the table (5,000 x 5,000 lines is ~100 MB): show the middle as one removal then one addition.
    a.slice(start, endA).forEach((line) => { out.push({ sign: '-', line }); });
    b.slice(start, endB).forEach((line) => { out.push({ sign: '+', line }); });
  } else {
    middle(a.slice(start, endA), b.slice(start, endB)).forEach((row) => { out.push(row); });
  }
  a.slice(endA).forEach((line) => { out.push({ sign: ' ', line }); });
  if (!out.some((o) => o.sign !== ' ')) {
    return '';
  }
  const keep = out.map((o) => o.sign !== ' ');
  const near = out.map((_, index) => keep.slice(Math.max(0, index - CONTEXT), index + CONTEXT + 1).some(Boolean));
  const result: string[] = [];
  near.forEach((shown, index) => {
    if (!shown) {
      return;
    }
    if (index === 0 || !near[index - 1]) {
      result.push('@@');
    }
    const row = out[index];
    result.push(`${row?.sign ?? ' '}${row?.line ?? ''}`);
  });
  return result.join('\n');
}
