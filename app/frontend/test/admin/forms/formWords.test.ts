import { ApiError } from '../../../src/admin/api/problem';
import { inFormWords, requiredProblem } from '../../../src/admin/forms/formWords';
import type { Translate } from '../../../src/admin/i18n/messages';

const t = ((key: string, ...args: unknown[]) => [key, ...args].join('|')) as Translate;

describe('inFormWords', () => {
  const labels = { userName: 'Username' };

  it('says a missing field with the form\'s own label, and a known refusal in the form\'s own sentence', () => {
    const said = inFormWords(new ApiError(400, 'request.invalidFields', 'userName is required. emailAddress is not a valid address.', [
      { field: 'userName', message: 'userName is required.', code: 'field.required' },
      { field: 'emailAddress', message: 'emailAddress is not a valid address.', code: 'user.emailInvalid' }
    ]), t, labels, { 'user.emailInvalid': 'Enter an address.' }) as ApiError;
    expect(said.fieldErrors.map((e) => e.message)).toEqual(['form.required|Username', 'Enter an address.']);
    // The detail was only the field messages again: it follows them.
    expect(said.messages).toEqual(['form.required|Username', 'Enter an address.']);
  });

  it('takes the problem\'s code for a one-field refusal whose field carries none', () => {
    const said = inFormWords(new ApiError(409, 'user.nameInUse', 'A user exists.', [{ field: 'userName', message: 'A user exists.' }]),
      t, labels, { 'user.nameInUse': 'Taken.' }) as ApiError;
    expect(said.messages).toEqual(['Taken.']);
  });

  it('keeps what it has no words for, a detail of its own, and anything that names no field', () => {
    const other = new ApiError(400, 'c', 'Not saved.', [{ field: 'zone', message: 'zone is required.', code: 'field.required' }, { message: 'General', code: 'x' }]);
    expect((inFormWords(other, t, labels) as ApiError).messages).toEqual(['Not saved.', 'zone is required.', 'General']);
    const plain = new ApiError(500, 'c', 'Broken.', []);
    expect(inFormWords(plain, t, labels)).toBe(plain);
    const network = new Error('x');
    expect(inFormWords(network, t, labels)).toBe(network);
  });
});

describe('requiredProblem', () => {
  it('names every blank field in order, and is null when none is', () => {
    expect(requiredProblem(t, [['title', 'Title', ' '], ['slug', 'Slug', 'a'], ['text', 'Content', '']])?.fieldErrors)
      .toEqual([{ field: 'title', message: 'form.required|Title' }, { field: 'text', message: 'form.required|Content' }]);
    expect(requiredProblem(t, [['title', 'Title', 'x']])).toBeNull();
  });
});
