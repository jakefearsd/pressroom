import { act, fireEvent, screen } from '@testing-library/react';
import { useState } from 'react';
import { TimeZoneContext } from '../../../src/admin/components/DateTime';
import { APP_DRAFT_PREFIX } from '../../../src/admin/session/drafts';
import { DraftBar } from '../../../src/admin/session/DraftBar';
import { useDraftKeeper } from '../../../src/admin/session/useDraftKeeper';
import { renderInApp } from '../support';

const KEY = `${APP_DRAFT_PREFIX}jake:entry-9`;

function Editor() {
  const [text, setText] = useState('server text');
  const keeper = useDraftKeeper('entry-9', text);
  return (
    <>
      <DraftBar keeper={keeper} onRestore={setText} />
      <p data-testid="text">{text}</p>
    </>
  );
}

beforeEach(() => { window.localStorage.clear(); });
afterEach(() => { vi.useRealTimers(); });

describe('DraftBar', () => {
  it('offers nothing when there is no draft', () => {
    renderInApp(<Editor />);
    expect(screen.queryByRole('status')).not.toBeInTheDocument();
  });

  it('offers the unsaved text with its time, and restore puts it back', () => {
    // The clock is fixed too: a draft older than 30 days is no longer offered.
    vi.useFakeTimers({ toFake: ['Date'], now: Date.parse('2026-11-25T12:00:00Z') });
    window.localStorage.setItem(KEY, JSON.stringify({ text: 'lost work', at: Date.parse('2026-11-25T10:15:00Z') }));
    renderInApp(<TimeZoneContext.Provider value="UTC"><Editor /></TimeZoneContext.Provider>);
    expect(screen.getByRole('status')).toHaveTextContent('Unsaved changes from 2026-11-25 10:15.');
    fireEvent.click(screen.getByRole('button', { name: 'Restore' }));
    expect(screen.getByTestId('text')).toHaveTextContent('lost work');
    expect(screen.queryByRole('status')).not.toBeInTheDocument();
  });

  it('discard throws it away', () => {
    window.localStorage.setItem(KEY, JSON.stringify({ text: 'lost work', at: Date.now() }));
    renderInApp(<Editor />);
    fireEvent.click(screen.getByRole('button', { name: 'Discard' }));
    expect(screen.getByTestId('text')).toHaveTextContent('server text');
    expect(window.localStorage.getItem(KEY)).toBeNull();
  });
});

function TypingEditor() {
  const [text, setText] = useState('server text');
  const keeper = useDraftKeeper('entry-9', text);
  return (
    <>
      <DraftBar keeper={keeper} onRestore={setText} />
      <input aria-label="body" value={text} onChange={(event) => { setText(event.target.value); }} />
    </>
  );
}

describe('DraftBar when the browser cannot keep the text (spec 2.6)', () => {
  afterEach(() => { vi.restoreAllMocks(); vi.useRealTimers(); });

  it('says so in place once a write fails', async () => {
    const full = { length: 0, key: () => null, getItem: () => null, removeItem: () => undefined,
      setItem: () => { throw new DOMException('full', 'QuotaExceededError'); } };
    vi.spyOn(window, 'localStorage', 'get').mockReturnValue(full as unknown as Storage);
    vi.useFakeTimers();
    renderInApp(<TypingEditor />);
    fireEvent.change(screen.getByLabelText('body'), { target: { value: 'typed' } });
    await act(async () => { await vi.advanceTimersByTimeAsync(2500); });
    expect(screen.getByRole('alert')).toHaveTextContent('This browser cannot keep your unsaved text. Save before you leave.');
  });

  it('says nothing while writes work', async () => {
    vi.useFakeTimers();
    renderInApp(<TypingEditor />);
    fireEvent.change(screen.getByLabelText('body'), { target: { value: 'typed' } });
    await act(async () => { await vi.advanceTimersByTimeAsync(2500); });
    expect(screen.queryByRole('alert')).toBeNull();
    expect(window.localStorage.getItem(KEY)).toContain('typed');
  });
});
