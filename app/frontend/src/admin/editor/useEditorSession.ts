import { useEffect } from 'react';
import { useDraftKeeper, type DraftKeeper } from '../session/useDraftKeeper';
import { useLatest } from './useLatest';
import { useLeavePrompt, type LeavePrompt } from '../lib/useLeavePrompt';

/** What an editor keeps beside its own form: the local draft of the unsaved text and the guard against leaving it. */
export interface EditorSession {
  keeper: DraftKeeper;
  leave: LeavePrompt;
}

/**
 * The draft keeper and the leave prompt both editors run the same way: the form's JSON `snapshot` is what the keeper
 * stores, `dirty` is what the prompt guards, and (when `savedTick` is given) every tick means the text on screen is
 * what the server has, so nothing is left to recover. A local draft is a recovery aid, not a reason to stop telling
 * the author about unsaved edits.
 */
export function useEditorSession(draftKey: string, snapshot: string, dirty: boolean, savedTick = 0): EditorSession {
  const keeper = useDraftKeeper(draftKey, snapshot);
  const keeperRef = useLatest(keeper);
  useEffect(() => {
    if (savedTick > 0) {
      keeperRef.current.clear();
    }
  }, [savedTick, keeperRef]);
  const leave = useLeavePrompt(dirty);
  return { keeper, leave };
}
