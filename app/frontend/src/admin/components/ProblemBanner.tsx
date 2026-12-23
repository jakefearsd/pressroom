import { useEffect, useState } from 'react';
import { ApiError } from '../api/problem';
import { useT } from '../i18n/messages';
import { usePinned, useReveal } from '../lib/reveal';

export const SUCCESS_DISMISS_MS = 10_000;

const NONE: readonly string[] = [];

interface Props {
  /**
   * Success lines: the banner dismisses itself after 10 seconds, as messages.jsp's did. A new array is a new message,
   * also when it says the same thing again, so pass the array a state holds, not one built in the JSX.
   */
  messages?: readonly string[];
  /** Error lines: they stay until dismissed. */
  errors?: readonly string[];
  /** A failed API call: its detail and field messages become the error lines. */
  error?: unknown;
  /** When given, the error lines carry a Try again button that calls it (a failed read asks again). */
  onRetry?: (() => void) | undefined;
  /** Not the answer to something done on this screen (a message from the screen before, a background read): it scrolls nothing. */
  still?: boolean;
}

/** The API's `csrf.invalid` detail speaks to a script ("send it in the X-CSRF-TOKEN header"); a person is told what to do. */
export const CSRF_INVALID = 'csrf.invalid';

/** The wording `lines` needs that only a translation can give. */
interface Words {
  csrf: string;
  /** A failure with nothing to read in it (a proxy's HTML 502): what happened, with its status. */
  noDetail: (status: number) => string;
  /** The browser's own "Failed to fetch": a dropped connection. */
  network: string;
}

function lines(error: unknown, errors: readonly string[], words: Words): string[] {
  if (error instanceof ApiError) {
    if (error.code === CSRF_INVALID) {
      return [...errors, words.csrf];
    }
    // A refusal with no detail and no field message used to show nothing at all: a save that failed in silence.
    return [...errors, ...(error.messages.length === 0 ? [words.noDetail(error.status)] : error.messages)];
  }
  if (error instanceof TypeError && /fetch|network/i.test(error.message)) {
    return [...errors, words.network];
  }
  return error instanceof Error ? [...errors, error.message] : [...errors];
}

function Alert({ id, tone, role, items, dismissAfterMs, onRetry, still }: {
  id: string; tone: 'success' | 'danger'; role: string; items: readonly string[]; dismissAfterMs?: number; onRetry?: (() => void) | undefined; still: boolean;
}) {
  const t = useT();
  const box = useReveal<HTMLDivElement>({ refusal: true, still: still || tone === 'success' });
  usePinned(box, tone === 'success' && !still);
  const [closed, setClosed] = useState(false);
  useEffect(() => {
    if (dismissAfterMs === undefined) {
      return undefined;
    }
    const timer = setTimeout(() => { setClosed(true); }, dismissAfterMs);
    return () => { clearTimeout(timer); };
  }, [dismissAfterMs]);
  if (closed) {
    return null;
  }
  return (
    <div ref={box} id={id} className={`alert alert-${tone} alert-dismissible fade show`} role={role}
         {...(tone === 'success' ? { 'aria-live': 'polite' as const } : {})}>
      <button type="button" className="btn-close" aria-label={t('generic.close')}
              onClick={() => { setClosed(true); }} />
      <ul>
        {items.map((item, index) => <li key={`${String(index)}:${item}`}>{item}</li>)}
      </ul>
      {onRetry === undefined ? null : (
        <button type="button" className="btn btn-sm btn-outline-secondary" onClick={onRetry}>{t('query.retry')}</button>
      )}
    </div>
  );
}

/**
 * Errors and messages as tiles/messages.jsp renders them. React escapes the text, so
 * callers pass plain text. Error lines are keyed by their text: new lines are a new banner. Each new
 * banner is in the window (lib/reveal): an error is scrolled to, a success is pinned to the top for as long as it shows.
 * Except a failed read's, which nobody asked for.
 */
export function ProblemBanner({ messages = NONE, errors = NONE, error, onRetry, still = false }: Props) {
  const t = useT();
  // Counts the message arrays seen, so a save that says "Settings saved." twice shows it twice.
  const [said, setSaid] = useState({ messages, count: 0 });
  if (said.messages !== messages) {
    setSaid({ messages, count: said.count + 1 });
  }
  const errorLines = lines(error, errors, {
    csrf: t('session.csrfStale'), noDetail: (status) => t('session.noDetail', status), network: t('session.noNetwork')
  });
  return (
    <>
      {messages.length > 0 ? (
        <Alert key={said.count} id="messages" tone="success" role="status" items={messages} still={still}
               dismissAfterMs={SUCCESS_DISMISS_MS} />
      ) : null}
      {errorLines.length > 0 ? (
        <Alert key={errorLines.join('\n')} id="errors" tone="danger" role="alert" items={errorLines} onRetry={onRetry}
               still={still || onRetry !== undefined} />
      ) : null}
    </>
  );
}
