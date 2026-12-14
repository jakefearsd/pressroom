import { ConflictPanel, conflictHash, type ConflictTexts } from '../components/ConflictPanel';
import { ProblemBanner } from '../components/ProblemBanner';

/**
 * Where an editor shows what its last action answered: the conflict panel (Load theirs, Compare, Save mine anyway)
 * when a save was refused because the stored copy changed (`code` is the problem code the screen's kind uses), the
 * ordinary problem banner otherwise. `saveRefused` false (a refused restore, say) keeps the banner: only a refused
 * save may be repeated over the top.
 */
export function EditorConflict({ error, code, saveRefused = true, busy, onLoadTheirs, compare, onOverwrite, bannerError = error }: {
  error: unknown;
  code: 'entry.changed' | 'page.changed';
  saveRefused?: boolean;
  busy: boolean;
  onLoadTheirs: () => void;
  compare: () => Promise<ConflictTexts>;
  /** Repeat the save over the stored copy, given the stored text's hash. */
  onOverwrite: (hash: string) => void;
  /** What the banner shows when there is no conflict (the editor's other failures may join the save's). */
  bannerError?: unknown;
}) {
  const hash = conflictHash(error, code);
  return hash === undefined || !saveRefused ? <ProblemBanner error={bannerError} /> : (
    <ConflictPanel busy={busy} onLoadTheirs={onLoadTheirs} compare={compare} onOverwrite={() => { onOverwrite(hash); }} />
  );
}
