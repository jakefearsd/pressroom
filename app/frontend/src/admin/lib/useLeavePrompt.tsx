import { useCallback, useEffect, useRef, type ReactNode } from 'react';
import { useBlocker } from 'react-router';
import { ConfirmDialog } from '../components/ConfirmDialog';
import { useT } from '../i18n/messages';

export interface LeavePrompt {
  /** The dialog to render while a navigation is held; null otherwise. */
  dialog: ReactNode;
  /**
   * Lets the very next navigation through: call it right before a navigation the screen starts
   * itself after a successful save, whose `dirty` has not re-rendered false yet.
   */
  allowNext: () => void;
}

/**
 * Guards an edit screen against losing unsaved work: while `dirty`, an in-app navigation is held
 * behind a Stay / Leave dialog and closing the tab shows the browser's own warning. Render
 * `dialog` somewhere in the screen. A clean screen is never blocked.
 */
export function useLeavePrompt(dirty: boolean): LeavePrompt {
  const t = useT();
  const bypass = useRef(false);
  useEffect(() => { bypass.current = false; }, [dirty]);

  const blocker = useBlocker(({ currentLocation, nextLocation }) => {
    // allowNext covers at most one blocker check, whether or not it moves anywhere.
    const allowed = bypass.current;
    bypass.current = false;
    const moves = currentLocation.pathname !== nextLocation.pathname || currentLocation.search !== nextLocation.search;
    if (!dirty || !moves) {
      return false;
    }
    return !allowed;
  });

  // The edit went away (saved elsewhere, undone) while a navigation was held: let it through. Only this
  // instance's own dirty-to-clean transition counts: a form remounted clean (keyed on a reloaded page) has
  // lost nothing, and the dialog stays for the author to answer.
  const wasDirty = useRef(dirty);
  useEffect(() => {
    const cleaned = wasDirty.current && !dirty;
    wasDirty.current = dirty;
    if (cleaned && blocker.state === 'blocked') {
      blocker.proceed();
    }
  }, [dirty, blocker]);

  useEffect(() => {
    if (!dirty) {
      return undefined;
    }
    const warn = (event: BeforeUnloadEvent) => {
      event.preventDefault();
      event.returnValue = t('leave.body');
    };
    window.addEventListener('beforeunload', warn);
    return () => { window.removeEventListener('beforeunload', warn); };
  }, [dirty, t]);

  const allowNext = useCallback(() => { bypass.current = true; }, []);
  const dialog = blocker.state === 'blocked'
    ? (
      <ConfirmDialog title={t('leave.title')} confirmLabel={t('leave.leave')} cancelLabel={t('leave.stay')}
                     onConfirm={() => { blocker.proceed(); }} onCancel={() => { blocker.reset(); }}>
        {t('leave.body')}
      </ConfirmDialog>
    )
    : null;
  return { dialog, allowNext };
}
