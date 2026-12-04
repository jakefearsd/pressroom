import { useMemo } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { useApi } from '../../context';
import { mediaFileQuery, type MediaView } from '../../api/media';
import { ApiError } from '../../api/problem';
import { isImage, thumbnailUrl } from '../../screens/media/shared';

/** What a card shows for a file named by id. */
export interface MediaInfo { name: string; thumbnailUrl: string | null; }

export interface MediaLookup {
  /** undefined: not loaded yet; null: no such file. */
  peek(id: string): MediaInfo | null | undefined;
  load(id: string): Promise<MediaInfo | null>;
}

/** A media id as the server issues them (HTMLSanitizer's MEDIA_ID): anything else, `.` and `..` included, never reaches a URL. */
const MEDIA_ID = /^[A-Za-z0-9-]{1,64}$/;

/** A refusal the server will repeat (no such file, a malformed id): the file is taken as absent, not retried. */
const isAbsent = (error: unknown): boolean => error instanceof ApiError && error.status < 500;

function infoOf(file: MediaView, id: string): MediaInfo {
  return { name: file.name ?? id, thumbnailUrl: isImage(file) ? thumbnailUrl(file) : null };
}

/**
 * Reads through the query cache under useMediaFile's key; thumbnailUrl from screens/media/shared for images.
 * `peek` answers null for an id that is not media-id-shaped or whose read the server refused (4xx), and `load`
 * then answers null without asking again, so a card naming a deleted file does not send a request per redraw.
 */
export function useMediaLookup(handle: string): MediaLookup {
  const api = useApi();
  const queries = useQueryClient();
  return useMemo(() => {
    const peek = (id: string): MediaInfo | null | undefined => {
      if (!MEDIA_ID.test(id)) {
        return null;
      }
      const state = queries.getQueryState<MediaView>(mediaFileQuery(api, handle, id).queryKey);
      if (state?.data !== undefined) {
        return infoOf(state.data, id);
      }
      return state?.status === 'error' && isAbsent(state.error) ? null : undefined;
    };
    return {
      peek,
      async load(id: string) {
        if (peek(id) === null) {
          return null;
        }
        try {
          return infoOf(await queries.ensureQueryData(mediaFileQuery(api, handle, id)), id);
        } catch {
          // A display path: a card whose file cannot be read keeps showing the id.
          return null;
        }
      }
    };
  }, [api, queries, handle]);
}
