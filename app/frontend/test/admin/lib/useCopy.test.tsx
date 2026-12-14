import { act, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useCopy } from '../../../src/admin/lib/useCopy';
import { renderInApp } from '../support';

const setClipboard = (value: unknown) => { Object.defineProperty(navigator, 'clipboard', { value, configurable: true }); };
afterEach(() => { setClipboard(undefined); vi.restoreAllMocks(); });

function Probe() {
  const { copy, copied, note } = useCopy();
  return (
    <>
      <button type="button" onClick={() => { copy('text', 'a'); }}>copy a</button>
      <span data-testid="state">{copied('a') ? 'copied' : 'idle'}</span>
      {note}
    </>
  );
}

describe('useCopy (spec 2.6)', () => {
  it('marks the copy done when the text reached the clipboard', async () => {
    setClipboard({ writeText: vi.fn(() => Promise.resolve()) });
    renderInApp(<Probe />);
    await userEvent.click(screen.getByText('copy a'));
    await waitFor(() => { expect(screen.getByTestId('state')).toHaveTextContent('copied'); });
    expect(screen.queryByRole('alert')).toBeNull();
  });

  it('says in place that the copy failed, when neither clipboard route works', async () => {
    setClipboard({ writeText: vi.fn(() => Promise.reject(new Error('denied'))) });
    document.execCommand = vi.fn(() => false);
    renderInApp(<Probe />);
    await userEvent.click(screen.getByText('copy a'));
    expect(await screen.findByRole('alert')).toHaveTextContent('Could not copy. Select the text and copy it yourself.');
    expect(screen.getByTestId('state')).toHaveTextContent('idle');
    act(() => undefined);
  });
});
