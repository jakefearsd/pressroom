/** `list` with the item at `from` moved to `to`; the same list when either end is out of range. */
export function moveItem<T>(list: readonly T[], from: number, to: number): T[] {
  if (to < 0 || to >= list.length || from < 0 || from >= list.length || from === to) {
    return [...list];
  }
  const next = [...list];
  next.splice(to, 0, ...next.splice(from, 1));
  return next;
}
