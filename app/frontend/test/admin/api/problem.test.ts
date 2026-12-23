import { toApiError, ApiError } from '../../../src/admin/api/problem';

describe('toApiError', () => {
  it('parses code, detail and field errors from problem+json', () => {
    const error = toApiError(422, {
      code: 'request.invalidFields', detail: 'Fix these.',
      errors: [{ field: 'title', message: 'Too long', code: 'x' }, { message: 'General' }, 'junk', null]
    });
    expect(error).toBeInstanceOf(ApiError);
    expect(error.status).toBe(422);
    expect(error.code).toBe('request.invalidFields');
    expect(error.detail).toBe('Fix these.');
    expect(error.fieldErrors).toEqual([{ field: 'title', message: 'Too long', code: 'x' }, { message: 'General' }]);
    expect(error.messages).toEqual(['Fix these.', 'Too long', 'General']);
    expect(error.message).toBe('Fix these.');
  });

  it('says a line once when the detail repeats the one refused field (a single-field refusal puts it in both)', () => {
    const line = 'websiteUrl must be a public, absolute http or https URL.';
    const error = toApiError(400, { code: 'request.invalidFields', detail: line, errors: [{ field: 'websiteUrl', message: line }] });
    expect(error.messages).toEqual([line]);
  });

  it('says each problem once when the detail is every field message in a row', () => {
    const error = toApiError(400, { code: 'request.invalidFields', detail: 'title is required. text is required.',
      errors: [{ field: 'title', message: 'title is required.' }, { field: 'text', message: 'text is required.' }] });
    expect(error.messages).toEqual(['title is required.', 'text is required.']);
  });

  it('survives a body that is not a problem', () => {
    const error = toApiError(502, undefined);
    expect(error.code).toBe('http.502');
    expect(error.fieldErrors).toEqual([]);
    expect(error.messages).toEqual([]);
    expect(error.message).toBe('http.502 (502)');
    expect(toApiError(500, { errors: 'x' }).fieldErrors).toEqual([]);
  });
});

describe('currentContentHash', () => {
  it('is carried from a stale-write 409 body', () => {
    expect(toApiError(409, { code: 'entry.changed', detail: 'x', currentContentHash: 'h9' }).currentContentHash).toBe('h9');
    expect(toApiError(409, { code: 'entry.changed' }).currentContentHash).toBeUndefined();
  });
});

describe('currentVersion', () => {
  it('is the stored version a whole-object save was refused against', () => {
    expect(toApiError(409, { code: 'menu.changed', detail: 'x', currentVersion: 'v9' }).currentVersion).toBe('v9');
    expect(toApiError(409, { code: 'menu.changed' }).currentVersion).toBeUndefined();
  });
});
