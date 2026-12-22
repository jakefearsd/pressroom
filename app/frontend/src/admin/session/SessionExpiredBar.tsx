import { useBoot, useSessionExpired, useSessionLimited } from '../context';
import { useT } from '../i18n/messages';
import { CHROME_LINKS } from '../routes/railTable';

/** The login page, returning here (ReturnPathLoginSuccessHandler's `return` is a path under the context). */
export function signInHref(contextPath: string, here: Pick<Location, 'pathname' | 'search' | 'hash'>): string {
  return `${contextPath}${CHROME_LINKS.login}?return=${encodeURIComponent(here.pathname + here.search + here.hash)}`;
}

/**
 * The session-expired treatment: SessionExpiryBar.jsp's look (`.draft-bar`, a polite offer
 * not an alarm) with a sign-in link back to the current URL. Unsaved editor text is kept
 * by useDraftKeeper and offered back after sign-in.
 *
 * A session that is only limited (the unlock ended; the person is still signed in) gets a link
 * to this page itself instead: the server answers it with the unlock and comes back here. The
 * link leaves the hash out, because one that differs by nothing but its hash loads nothing.
 */
export function SessionExpiredBar() {
  const t = useT();
  const { contextPath } = useBoot();
  const limited = useSessionLimited();
  if (!useSessionExpired()) {
    return null;
  }
  const { pathname, search } = window.location;
  return (
    <div id="sessionExpiryBar" className="draft-bar" role="alert">
      <span className="draft-bar-text">{limited ? t('session.limited') : t('session.expired')}</span>
      <a className="draft-bar-restore" href={limited ? pathname + search : signInHref(contextPath, window.location)}>
        {limited ? t('session.unlock') : t('navigationBar.login')}
      </a>
    </div>
  );
}
