import { useSearchParams } from 'react-router';

/**
 * The paging of a list kept in the URL: the current offset and the link to another one. The other
 * parameters stay in the link; an offset of 0 leaves the parameter out. A list that pages by page
 * number (the inbox's `?page=`) names its `param` and `size`; `offset` and `hrefFor` still speak items.
 */
export function usePagedParams(base: string, { param = 'offset', size = 1 }: { param?: string; size?: number } = {}) {
  const [params] = useSearchParams();
  const offset = Math.max(0, Math.trunc(Number(params.get(param) ?? 0) || 0)) * size;
  const hrefFor = (to: number): string => {
    const next = new URLSearchParams(params);
    if (to <= 0) {
      next.delete(param);
    } else {
      next.set(param, String(Math.floor(to / size)));
    }
    const query = next.toString();
    return query === '' ? base : `${base}?${query}`;
  };
  return { offset, hrefFor };
}
