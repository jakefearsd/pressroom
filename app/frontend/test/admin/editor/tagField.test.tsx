import { useState } from 'react';
import { fireEvent, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import { TagsField, currentTagFragment } from '../../../src/admin/editor/TagsField';
import { useFieldErrors } from '../../../src/admin/forms/useFieldErrors';
import { renderInApp } from '../support';

const API = 'http://pressroom.test/pressroom/api/v1';
const server = setupServer();
let reads = 0;
beforeAll(() => { server.listen({ onUnhandledFrame: 'error' }); });
afterEach(() => { server.resetHandlers(); });
afterAll(() => { server.close(); });
beforeEach(() => {
  reads = 0;
  server.use(http.get(`${API}/weblogs/alpha/tags`, () => {
    reads += 1;
    return HttpResponse.json([{ name: 'travel', count: 4 }, { name: 'train', count: 2 }, { name: 'food', count: 3 }, { name: 'trek', count: 1 }]);
  }));
});

function Host({ start = '' }: { start?: string }) {
  const [value, setValue] = useState(start);
  const errors = useFieldErrors(null, () => 'entry_bean_tagsAsString');
  return <TagsField handle="alpha" value={value} onChange={setValue} errors={errors} field="tags" />;
}
const box = () => screen.getByRole('combobox', { name: 'Tags' });

describe('currentTagFragment', () => {
  it('is what follows the last separator, lower-cased', () => {
    expect(currentTagFragment('food Tra')).toEqual({ head: 'food ', fragment: 'tra' });
    expect(currentTagFragment('a,b')).toEqual({ head: 'a,', fragment: 'b' });
    expect(currentTagFragment('a ')).toEqual({ head: 'a ', fragment: '' });
  });

  it('reads the text before the caret only', () => {
    expect(currentTagFragment('food tra more', 8)).toEqual({ head: 'food ', fragment: 'tra' });
  });
});

describe('TagsField', () => {
  it('keeps the field id and name the browser tests type into', () => {
    renderInApp(<Host />);
    expect(box()).toHaveAttribute('id', 'entry_bean_tagsAsString');
    expect(box()).toHaveAttribute('name', 'bean.tagsAsString');
  });

  it('suggests existing tags by prefix of the tag being typed, skipping ones already there', async () => {
    const user = userEvent.setup();
    renderInApp(<Host start="train " />);
    await user.click(box());
    await user.type(box(), 'tr');
    const list = await screen.findByRole('listbox');
    expect(list).toHaveAttribute('id', box().getAttribute('aria-controls'));
    expect(screen.getAllByRole('option').map((o) => o.textContent)).toEqual(['travel', 'trek']);
    expect(box()).toHaveAttribute('aria-expanded', 'true');
  });

  it('asks nothing until the writer types', async () => {
    renderInApp(<Host />);
    await new Promise((r) => setTimeout(r, 30));
    expect(reads).toBe(0);
  });

  it('moves with the arrow keys, accepts with Enter, and keeps typing free', async () => {
    const user = userEvent.setup();
    renderInApp(<Host />);
    await user.type(box(), 'tr');
    await screen.findByRole('listbox');
    await user.keyboard('{ArrowDown}{ArrowDown}{ArrowDown}');
    expect(screen.getByRole('option', { name: 'trek' })).toHaveAttribute('aria-selected', 'true');
    expect(box()).toHaveAttribute('aria-activedescendant', screen.getByRole('option', { name: 'trek' }).id);
    await user.keyboard('{ArrowUp}{Enter}');
    expect(box()).toHaveValue('train ');
    expect(screen.queryByRole('listbox')).toBeNull();
    await user.type(box(), 'my own');
    expect(box()).toHaveValue('train my own');
  });

  it('accepts with Tab only when an option is active, else Tab leaves the text alone', async () => {
    const user = userEvent.setup();
    renderInApp(<><Host /><button type="button">next</button></>);
    await user.type(box(), 'fo');
    await screen.findByRole('listbox');
    await user.tab();
    expect(box()).toHaveValue('fo');
    await user.click(box());
    await user.keyboard('{ArrowDown}{Tab}');
    expect(box()).toHaveValue('food ');
  });

  it('closes on Escape and reopens when the writer types on', async () => {
    const user = userEvent.setup();
    renderInApp(<Host />);
    await user.type(box(), 'tr');
    await screen.findByRole('listbox');
    await user.keyboard('{Escape}');
    expect(screen.queryByRole('listbox')).toBeNull();
    await user.type(box(), 'a');
    expect(await screen.findByRole('option', { name: 'travel' })).toBeInTheDocument();
  });

  it('accepts a clicked suggestion, replacing only the fragment', async () => {
    const user = userEvent.setup();
    renderInApp(<Host start="food " />);
    await user.click(box());
    await user.type(box(), 'tra');
    await user.click(await screen.findByRole('option', { name: 'travel' }));
    expect(box()).toHaveValue('food travel ');
  });

  it('offers nothing for a fragment nothing starts with', async () => {
    const user = userEvent.setup();
    renderInApp(<Host />);
    await user.type(box(), 'zz');
    await waitFor(() => { expect(reads).toBe(1); });
    expect(screen.queryByRole('listbox')).toBeNull();
    expect(box()).toHaveAttribute('aria-expanded', 'false');
  });

  it('still takes free text when the suggestions cannot be read', async () => {
    server.use(http.get(`${API}/weblogs/alpha/tags`, () => HttpResponse.json({ status: 500, code: 'x', detail: 'no' }, { status: 500, headers: { 'Content-Type': 'application/problem+json' } })));
    const user = userEvent.setup();
    renderInApp(<Host />);
    await user.type(box(), 'tr');
    expect(box()).toHaveValue('tr');
    expect(screen.queryByRole('listbox')).toBeNull();
  });

  it('ignores Enter while an input method is composing', async () => {
    const user = userEvent.setup();
    renderInApp(<Host />);
    await user.type(box(), 'tr');
    await screen.findByRole('listbox');
    await user.keyboard('{ArrowDown}');
    fireEvent.keyDown(box(), { key: 'Enter', isComposing: true });
    expect(box()).toHaveValue('tr');
    expect(screen.getByRole('listbox')).toBeInTheDocument();
  });

  it('completes the tag at the caret in place, keeps the text after it and puts the caret after the tag', async () => {
    const user = userEvent.setup();
    renderInApp(<Host start="tr food" />);
    // Typing an 'a' at offset 2 leaves "tra food" with the caret after the fragment "tra".
    await user.type(box(), 'a', { initialSelectionStart: 2, initialSelectionEnd: 2 });
    await user.click(await screen.findByRole('option', { name: 'travel' }));
    expect(box()).toHaveValue('travel food');
    expect((box() as HTMLInputElement).selectionStart).toBe('travel'.length);
  });

  it('puts the caret after the inserted tag and its space when the tag was last', async () => {
    const user = userEvent.setup();
    renderInApp(<Host start="food tr" />);
    await user.type(box(), 'a');
    await user.click(await screen.findByRole('option', { name: 'travel' }));
    expect(box()).toHaveValue('food travel ');
    expect((box() as HTMLInputElement).selectionStart).toBe('food travel '.length);
  });

  it('replaces the rest of the word under the caret when a suggestion is accepted mid-word', async () => {
    const user = userEvent.setup();
    renderInApp(<Host start="tvel food" />);
    // Typing "ra" at offset 1 leaves "travel food" with the caret after "tra"; "vel" is the rest of the word.
    await user.type(box(), 'ra', { initialSelectionStart: 1, initialSelectionEnd: 1 });
    await user.click(await screen.findByRole('option', { name: 'train' }));
    expect(box()).toHaveValue('train food');
  });

  it('ignores a key that Safari reports as composing by key code 229', async () => {
    const user = userEvent.setup();
    renderInApp(<Host />);
    await user.type(box(), 'tr');
    await screen.findByRole('listbox');
    await user.keyboard('{ArrowDown}');
    fireEvent.keyDown(box(), { key: 'Enter', keyCode: 229 });
    expect(box()).toHaveValue('tr');
  });

  it('does not offer a suggestion that would push the value past the field length', async () => {
    const user = userEvent.setup();
    renderInApp(<Host start={`${'x'.repeat(249)} t`} />);
    await user.type(box(), 'r');
    const options = await screen.findAllByRole('option');
    expect(options.map((o) => o.textContent)).toEqual(['trek']);
  });
});
