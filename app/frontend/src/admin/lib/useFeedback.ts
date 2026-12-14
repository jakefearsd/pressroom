import { useCallback, useState } from 'react';

export interface Feedback {
  messages: string[];
  errors: string[];
  /** The failed call kept by `run` (or set by hand); null when there is none. */
  problem: unknown;
  setMessages: (messages: string[]) => void;
  setErrors: (errors: string[]) => void;
  setProblem: (problem: unknown) => void;
  /** The three props a ProblemBanner takes: `<ProblemBanner {...feedback.banner} />`. */
  banner: { messages: string[]; errors: string[]; error: unknown };
  reset: () => void;
  /** Clears the old feedback, then runs `fn`: a failure becomes `problem` and the call resolves undefined. */
  run: <R>(fn: () => Promise<R>) => Promise<R | undefined>;
}

/**
 * The success lines, per-item error lines and failed call a list screen shows in its
 * ProblemBanner. One call at a time is `useBusy`'s job and stays there.
 */
export function useFeedback(): Feedback {
  const [messages, setMessages] = useState<string[]>([]);
  const [errors, setErrors] = useState<string[]>([]);
  const [problem, setProblem] = useState<unknown>(null);
  const reset = useCallback(() => { setMessages([]); setErrors([]); setProblem(null); }, []);
  const run = useCallback(async <R,>(fn: () => Promise<R>): Promise<R | undefined> => {
    reset();
    try {
      return await fn();
    } catch (failure) {
      setProblem(failure);
      return undefined;
    }
  }, [reset]);
  return { messages, errors, problem, setMessages, setErrors, setProblem, banner: { messages, errors, error: problem }, reset, run };
}
