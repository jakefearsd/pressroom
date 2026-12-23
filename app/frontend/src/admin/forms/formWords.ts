import { ApiError } from '../api/problem';
import type { Translate } from '../i18n/messages';

/**
 * A refusal in the form's own words. The API's English names request fields for a script to read ("userName is
 * required."); beside a control a person reads the label on the screen. `labels` maps a request field to its label,
 * for the ones that are missing or blank; `words` maps a problem code to this form's sentence for it. What neither
 * covers keeps the server's message.
 */
export function inFormWords(error: unknown, t: Translate, labels: Readonly<Record<string, string>>,
  words: Readonly<Record<string, string>> = {}): unknown {
  if (!(error instanceof ApiError) || error.fieldErrors.length === 0) {
    return error;
  }
  const fields = error.fieldErrors.map((e) => {
    // A refusal of one field may give its code only once, on the problem.
    const code = e.code ?? (error.fieldErrors.length === 1 ? error.code : '');
    const label = e.field === undefined ? undefined : labels[e.field];
    const missing = code === 'field.required' || code === 'field.blank';
    return { ...e, message: words[code] ?? (missing && label !== undefined ? t('form.required', label) : e.message) };
  });
  return new ApiError(error.status, error.code, error.detailRepeatsFields ? '' : error.detail, fields,
    error.currentContentHash, error.currentVersion);
}

/** The refusal of a form whose required fields (`[request field, label, value]`) are not all filled in; null when they are. */
export function requiredProblem(t: Translate, fields: ReadonlyArray<readonly [field: string, label: string, value: string]>): ApiError | null {
  const missing = fields.filter(([, , value]) => value.trim() === '');
  return missing.length === 0 ? null
    : new ApiError(400, 'field.required', '', missing.map(([field, label]) => ({ field, message: t('form.required', label) })));
}
