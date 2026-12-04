import { useMemo } from 'react';
import { useQueryClient, type QueryClient } from '@tanstack/react-query';
import { useApi } from '../../context';
import { mediaFileQuery, type MediaView } from '../../api/media';
import { call, type ApiClient } from '../../api/client';
import { ApiError } from '../../api/problem';
import { isImage, thumbnailUrl } from '../../screens/media/shared';

/** What a card shows for a file named by id. */
export interface MediaInfo { name: string; thumbnailUrl: string | null; }

export interface MediaLookup {
  /** undefined: not loaded yet; null: no such file. */
  peek(id: string): MediaInfo | null | undefined;
  load(id: string): Promise<MediaInfo | null>;
}

/** The clock and timer the budget runs on (a test passes its own). */
export interface ReadClock {
  now(): number;
  later(run: () => void, ms: number): void;
}

const SYSTEM_CLOCK: ReadClock = { now: () => Date.now(), later: (run, ms) => { setTimeout(run, ms); } };

/** At most this many reads in any READ_WINDOW_MS: the API's throttle (120 a minute per user) also has to carry Save and autosave. */
export const READ_BUDGET = 40;
export const READ_WINDOW_MS = 60_000;
/** How long a 429 without a usable Retry-After stops every read. */
const COOLDOWN_MS = 60_000;
/** How many 429s one load waits out before it gives up (the card keeps showing the id; a redraw asks again). */
const THROTTLED_TRIES = 3;

/** A media id as the server issues them (HTMLSanitizer's MEDIA_ID): anything else, `.` and `..` included, never reaches a URL. */
const MEDIA_ID = /^[A-Za-z0-9-]{1,64}$/;

/** Only "no such file" is an answer the server will repeat; a throttled (429), signed-out, forbidden or failed read is not (review I-7). */
const isAbsent = (error: unknown): boolean => error instanceof ApiError && (error.status === 404 || error.status === 410);

/** Milliseconds to wait from a Retry-After header: seconds, or an HTTP date; else COOLDOWN_MS. */
function retryAfterMs(header: string | null, now: number): number {
  if (header !== null && header.trim() !== '') {
    const seconds = Number(header);
    if (Number.isFinite(seconds) && seconds >= 0) return seconds * 1000;
    const at = Date.parse(header);
    if (!Number.isNaN(at)) return Math.max(0, at - now);
  }
  return COOLDOWN_MS;
}

function infoOf(file: MediaView, id: string): MediaInfo {
  return { name: file.name ?? id, thumbnailUrl: isImage(file) ? thumbnailUrl(file) : null };
}

/**
 * Reads through the query cache under useMediaFile's key; thumbnailUrl from screens/media/shared for images.
 * `peek` answers null for an id that is not media-id-shaped or that the server said does not exist (404, 410), and
 * `load` then answers null without asking again, so a card naming a deleted file does not send a request per redraw.
 *
 * Every card naming a file asks for it, and the API throttles each user (review I-7), so reads go through a budget:
 * at most READ_BUDGET in any READ_WINDOW_MS, one at a time per id, the rest waiting (a waiting card shows the id, as
 * while loading). A 429 stops every read for its Retry-After (or a minute) and the load that met it tries again then.
 */
export function useMediaLookup(handle: string, clock: ReadClock = SYSTEM_CLOCK): MediaLookup {
  const api = useApi();
  const queries = useQueryClient();
  return useMemo(() => createMediaLookup(api, queries, handle, clock), [api, queries, handle, clock]);
}

/** The lookup and its budget, outside React (its state lives as long as the memo that holds it). */
function createMediaLookup(api: ApiClient, queries: QueryClient, handle: string, clock: ReadClock): MediaLookup {
  const started: number[] = [];
  const waiting: (() => void)[] = [];
  const inFlight = new Map<string, Promise<MediaInfo | null>>();
  let pausedUntil = 0;
  let timerSet = false;

  /** Lets waiting reads go while the window has room and no 429 cooldown holds; sets one timer for when more may. */
  const pump = (): void => {
    const now = clock.now();
    while (started.length > 0 && (started[0] as number) <= now - READ_WINDOW_MS) started.shift();
    while (waiting.length > 0 && now >= pausedUntil && started.length < READ_BUDGET) {
      started.push(now);
      (waiting.shift() as () => void)();
    }
    if (waiting.length > 0 && !timerSet) {
      timerSet = true;
      const wait = now < pausedUntil ? pausedUntil - now : (started[0] as number) + READ_WINDOW_MS - now;
      clock.later(() => { timerSet = false; pump(); }, Math.max(0, wait));
    }
  };
  const slot = () => new Promise<void>((resolve) => { waiting.push(resolve); pump(); });

  const read = async (id: string): Promise<MediaView> => {
    const result = await api.GET('/v1/weblogs/{handle}/media/{id}', { params: { path: { handle, id } } });
    if (result.response.status === 429) {
      pausedUntil = Math.max(pausedUntil, clock.now() + retryAfterMs(result.response.headers.get('Retry-After'), clock.now()));
    }
    return call(Promise.resolve(result));
  };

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

  const fetchOnce = async (id: string): Promise<MediaInfo | null> => {
    for (let tries = 0; tries < THROTTLED_TRIES; tries += 1) {
      await slot();
      const known = peek(id);
      if (known !== undefined) {
        return known;
      }
      try {
        const file = await queries.fetchQuery({ queryKey: mediaFileQuery(api, handle, id).queryKey, queryFn: () => read(id), retry: false });
        return infoOf(file, id);
      } catch (e) {
        // A display path: a card whose file cannot be read keeps showing the id. Only a 429 is waited out here.
        if (!(e instanceof ApiError && e.status === 429)) {
          return null;
        }
      }
    }
    return null;
  };

  return {
    peek,
    load(id: string) {
      const known = peek(id);
      if (known !== undefined) {
        return Promise.resolve(known);
      }
      let pending = inFlight.get(id);
      if (pending === undefined) {
        pending = fetchOnce(id).finally(() => { inFlight.delete(id); });
        inFlight.set(id, pending);
      }
      return pending;
    }
  };
}
