import { useCallback, useEffect, useRef, useState, type ReactNode } from 'react';
import { useT } from '../i18n/messages';
import { copyText } from './clipboard';

const SHOWN_MS = 1500;

/**
 * Copy to the clipboard with its outcome on screen: `copied(key)` is true for a moment after that copy worked (the
 * button's "copied" look), and `note` is a one-line "could not copy" to render beside the button when neither
 * clipboard route took the text, so a refused copy never reads as success or as nothing.
 */
export function useCopy(): { copy: (text: string, key?: string) => void; copied: (key?: string) => boolean; note: ReactNode } {
  const t = useT();
  const [state, setState] = useState<{ kind: 'copied' | 'failed'; key: string } | null>(null);
  const timer = useRef<ReturnType<typeof setTimeout> | undefined>(undefined);
  useEffect(() => () => { clearTimeout(timer.current); }, []);
  const copy = useCallback((text: string, key = '') => {
    void copyText(text).then((done) => {
      clearTimeout(timer.current);
      setState({ kind: done ? 'copied' : 'failed', key });
      timer.current = setTimeout(() => { setState(null); }, done ? SHOWN_MS : SHOWN_MS * 4);
    });
  }, []);
  return {
    copy,
    copied: (key = '') => state?.kind === 'copied' && state.key === key,
    note: state?.kind === 'failed' ? <span className="copy-failed form-text" role="alert">{t('copy.failed')}</span> : null
  };
}
