const CONTEXT = 3;

const linesOf = (text: string): string[] => (text === '' ? [] : text.split('\n'));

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
  // Longest common subsequence of the differing middle, as a flat table.
  const n = endA - start;
  const m = endB - start;
  const width = m + 1;
  const lcs = new Int32Array((n + 1) * width);
  const at = (i: number, j: number) => lcs[i * width + j] ?? 0;
  const left = (i: number) => a[start + i] ?? '';
  const right = (j: number) => b[start + j] ?? '';
  for (let i = n - 1; i >= 0; i--) {
    for (let j = m - 1; j >= 0; j--) {
      lcs[i * width + j] = left(i) === right(j) ? at(i + 1, j + 1) + 1 : Math.max(at(i + 1, j), at(i, j + 1));
    }
  }
  const out: { sign: string; line: string }[] = a.slice(0, start).map((line) => ({ sign: ' ', line }));
  let i = 0;
  let j = 0;
  while (i < n || j < m) {
    if (i < n && j < m && left(i) === right(j)) {
      out.push({ sign: ' ', line: left(i) });
      i += 1;
      j += 1;
    } else if (j >= m || (i < n && at(i + 1, j) >= at(i, j + 1))) {
      out.push({ sign: '-', line: left(i) });
      i += 1;
    } else {
      out.push({ sign: '+', line: right(j) });
      j += 1;
    }
  }
  out.push(...a.slice(endA).map((line) => ({ sign: ' ', line })));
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
