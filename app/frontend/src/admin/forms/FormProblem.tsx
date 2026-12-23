import { ApiError, type FieldError } from '../api/problem';
import { ProblemBanner } from '../components/ProblemBanner';

/**
 * The banner for a failed form call: the problem's detail, plus the message of any field error this form does not
 * show beside its control (`controls` says which it does, with a FieldFeedback). Nothing when all of them are.
 */
export function FormProblem({ error, controls }: { error: unknown; controls: (field: string) => boolean }) {
  if (!(error instanceof ApiError) || error.fieldErrors.length === 0) {
    return <ProblemBanner error={error} />;
  }
  const beside = (e: FieldError) => e.field !== undefined && controls(e.field) && e.message !== '';
  const elsewhere = new ApiError(error.status, error.code, error.detailRepeatsFields ? '' : error.detail, error.fieldErrors.filter((e) => !beside(e)));
  return elsewhere.messages.length === 0 && error.fieldErrors.some(beside) ? null : <ProblemBanner error={elsewhere} />;
}

/**
 * The message under a refused control. `id` is the control's own: the message is then `<id>-error`, which
 * `useFieldErrors` keeps in the window with the control it focuses.
 */
export function FieldFeedback({ message, id }: { message: string | undefined; id?: string }) {
  return message === undefined ? null
    : <div className="invalid-feedback d-block" {...(id === undefined ? {} : { id: `${id}-error` })}>{message}</div>;
}
