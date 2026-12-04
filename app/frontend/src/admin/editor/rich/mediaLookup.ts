import { useMemo } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { useApi } from '../../context';
import { mediaFileQuery, type MediaView } from '../../api/media';
import { isImage, thumbnailUrl } from '../../screens/media/shared';

/** What a card shows for a file named by id. */
export interface MediaInfo { name: string; thumbnailUrl: string | null; }

export interface MediaLookup {
  /** undefined: not loaded yet; null: no such file. */
  peek(id: string): MediaInfo | null | undefined;
  load(id: string): Promise<MediaInfo | null>;
}

function infoOf(file: MediaView, id: string): MediaInfo {
  return { name: file.name ?? id, thumbnailUrl: isImage(file) ? thumbnailUrl(file) : null };
}

/** Reads through the query cache under useMediaFile's key; thumbnailUrl from screens/media/shared for images. */
export function useMediaLookup(handle: string): MediaLookup {
  const api = useApi();
  const queries = useQueryClient();
  return useMemo(() => ({
    peek(id: string) {
      const file = queries.getQueryData<MediaView>(mediaFileQuery(api, handle, id).queryKey);
      return file === undefined ? undefined : infoOf(file, id);
    },
    async load(id: string) {
      try {
        return infoOf(await queries.ensureQueryData(mediaFileQuery(api, handle, id)), id);
      } catch {
        // A display path: a card whose file cannot be read keeps showing the id.
        return null;
      }
    }
  }), [api, queries, handle]);
}
