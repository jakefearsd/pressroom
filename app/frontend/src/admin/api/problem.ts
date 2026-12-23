/** One field's problem, from problem+json `errors`. */
export interface FieldError {
  field?: string;
  message: string;
  code?: string;
}

/** A failed /api/v1 call: the problem+json (RFC 9457) body as a typed error. */
export class ApiError extends Error {
  readonly status: number;
  readonly code: string;
  readonly detail: string;
  readonly fieldErrors: readonly FieldError[];
  /** On an entry-changed or page-changed 409: the hash of the text now stored (the next write's expectedContentHash). */
  readonly currentContentHash: string | undefined;
  /** On a weblog.changed, menu.changed, template.changed or stylesheet.changed 409: the version now stored (the next write's expectedVersion). */
  readonly currentVersion: string | undefined;

  constructor(status: number, code: string, detail: string, fieldErrors: readonly FieldError[], currentContentHash?: string,
    currentVersion?: string) {
    super(detail === '' ? `${code} (${String(status)})` : detail);
    this.name = 'ApiError';
    this.status = status;
    this.code = code;
    this.detail = detail;
    this.fieldErrors = fieldErrors;
    this.currentContentHash = currentContentHash;
    this.currentVersion = currentVersion;
  }

  /** Whether the detail says nothing the field messages do not: the API builds it by joining them with a space. */
  get detailRepeatsFields(): boolean {
    return this.fieldErrors.length > 0 && this.detail === this.fieldErrors.map((e) => e.message).join(' ');
  }

  /** Every message a person should read: the detail, then each field's message, none twice. */
  get messages(): string[] {
    const fields = this.fieldErrors.map((e) => e.message).filter((m) => m !== '');
    return [...new Set([...(this.detail === '' || this.detailRepeatsFields ? [] : [this.detail]), ...fields])];
  }
}

function text(value: unknown): string {
  return typeof value === 'string' ? value : '';
}

function fieldErrors(value: unknown): FieldError[] {
  if (!Array.isArray(value)) {
    return [];
  }
  return value.flatMap((item: unknown) => {
    if (typeof item !== 'object' || item === null) {
      return [];
    }
    const record = item as Record<string, unknown>;
    const field = text(record['field']);
    const code = text(record['code']);
    return [{
      message: text(record['message']),
      ...(field === '' ? {} : { field }),
      ...(code === '' ? {} : { code })
    }];
  });
}

/** Builds an ApiError from a response status and its (possibly absent or non-problem) JSON body. */
export function toApiError(status: number, body: unknown): ApiError {
  const record = typeof body === 'object' && body !== null ? (body as Record<string, unknown>) : {};
  return new ApiError(status, text(record['code']) || `http.${String(status)}`, text(record['detail']),
    fieldErrors(record['errors']), text(record['currentContentHash']) || undefined, text(record['currentVersion']) || undefined);
}
