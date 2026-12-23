import { act, screen } from '@testing-library/react';
import { useState } from 'react';
import { ApiError } from '../../../src/admin/api/problem';
import { ConflictPanel } from '../../../src/admin/components/ConflictPanel';
import { ProblemBanner } from '../../../src/admin/components/ProblemBanner';
import { FieldFeedback, FormProblem } from '../../../src/admin/forms/FormProblem';
import { useFieldErrors } from '../../../src/admin/forms/useFieldErrors';
import { renderInApp } from '../support';

/** Where jsdom is told each kind of element sits (it lays nothing out): top and bottom, window-relative. */
let boxes: Record<string, [number, number]>;
let scrolled: { what: string; how: unknown }[];

beforeEach(() => {
  boxes = {};
  scrolled = [];
  const nameOf = (el: Element) => (el.id !== '' ? `#${el.id}` : `.${el.className.split(' ')[0] ?? ''}`);
  vi.spyOn(Element.prototype, 'getBoundingClientRect').mockImplementation(function (this: Element) {
    const [top, bottom] = boxes[nameOf(this)] ?? [0, 0];
    return new DOMRect(0, top, 100, bottom - top);
  });
  Element.prototype.scrollIntoView = function (this: Element, how?: unknown) { scrolled.push({ what: nameOf(this), how }); };
});
afterEach(() => {
  vi.restoreAllMocks();
  delete (Element.prototype as { scrollIntoView?: unknown }).scrollIntoView;
});

const settle = () => act(async () => { await Promise.resolve(); });
const AT_ONCE = { block: 'nearest', behavior: 'instant' };

describe('a message that answers a save', () => {
  it('is pinned to the top of the window when it is above it, and the page stays where the person was working', async () => {
    boxes['#messages'] = [-3314, -3260];
    renderInApp(<ProblemBanner messages={['Settings saved.']} />);
    await settle();
    expect(document.getElementById('messages')).toHaveClass('alert-pinned');
    expect(scrolled).toEqual([]);
  });

  it('is scrolled into the window when it is an error, without animation', async () => {
    boxes['#errors'] = [-3314, -3260];
    renderInApp(<ProblemBanner errors={['Not saved.']} />);
    await settle();
    expect(document.getElementById('errors')).not.toHaveClass('alert-pinned');
    expect(scrolled).toEqual([{ what: '#errors', how: AT_ONCE }]);
  });

  it('moves nothing when it is in the window already', async () => {
    boxes['#messages'] = [40, 90];
    renderInApp(<ProblemBanner messages={['Settings saved.']} />);
    await settle();
    expect(document.getElementById('messages')).not.toHaveClass('alert-pinned');
    expect(scrolled).toEqual([]);
  });

  it('is shown and pinned again when the same thing is said a second time', async () => {
    vi.useFakeTimers();
    try {
      let say: () => void = () => undefined;
      function Screen() {
        const [messages, setMessages] = useState<string[]>(['Page saved.']);
        say = () => { setMessages(['Page saved.']); };
        return <ProblemBanner messages={messages} />;
      }
      boxes['#messages'] = [-500, -460];
      renderInApp(<Screen />);
      await settle();
      act(() => { vi.advanceTimersByTime(11_000); });
      expect(screen.queryByText('Page saved.')).toBeNull();
      await act(async () => { say(); await Promise.resolve(); });
      expect(screen.getByText('Page saved.')).toBeInTheDocument();
      expect(document.getElementById('messages')).toHaveClass('alert-pinned');
    } finally {
      vi.useRealTimers();
    }
  });

  it('stays where it is when it was handed over from another screen, or says a read failed', async () => {
    boxes['#messages'] = [-500, -460];
    boxes['#errors'] = [-500, -460];
    renderInApp(<><ProblemBanner still messages={['Weblog created.']} /><ProblemBanner errors={['No answer']} onRetry={() => undefined} /></>);
    await settle();
    expect(scrolled).toEqual([]);
  });

  it('is scrolled to when it is a conflict', async () => {
    boxes['#conflict'] = [-500, -300];
    renderInApp(<ConflictPanel onLoadTheirs={() => undefined} onOverwrite={() => undefined} />);
    await settle();
    expect(scrolled).toEqual([{ what: '#conflict', how: AT_ONCE }]);
  });
});

describe('a refusal and the field it names', () => {
  function Form({ error, beside = true }: { error: unknown; beside?: boolean }) {
    const fields = useFieldErrors(error);
    return (
      <>
        <FormProblem error={error} controls={(f) => beside && f === 'email'} />
        <input aria-label="Email" {...fields.props('email')} />
        {beside ? <FieldFeedback id="email" message={fields.message('email')} /> : null}
      </>
    );
  }

  it('leaves the window with the field when the message is beside it, though the banner is out of sight', async () => {
    boxes['#errors'] = [-500, -460];
    boxes['#email-error'] = [300, 320];
    renderInApp(<Form error={new ApiError(400, 'c', 'Not saved.', [{ field: 'email', message: 'Enter an address.' }])} />);
    await settle();
    expect(screen.getByLabelText('Email')).toHaveFocus();
    expect(scrolled).toEqual([]);
  });

  it('pins the banner when it says more than the message beside the field, which keeps the window', async () => {
    boxes['#errors'] = [-500, -460];
    boxes['#email-error'] = [300, 320];
    renderInApp(<Form error={new ApiError(400, 'c', '', [
      { field: 'email', message: 'Enter an address.' }, { field: 'noindex', message: 'Not allowed here.' }])} />);
    await settle();
    expect(document.getElementById('errors')).toHaveClass('alert-pinned');
    expect(document.getElementById('errors')).toHaveTextContent('Not allowed here.');
    expect(scrolled).toEqual([]);
  });

  it('brings the message beside the field into the window when the field alone is in it', async () => {
    boxes['#email-error'] = [window.innerHeight + 5, window.innerHeight + 25];
    renderInApp(<Form error={new ApiError(400, 'c', 'Enter an address.', [{ field: 'email', message: 'Enter an address.' }])} />);
    await settle();
    expect(scrolled).toEqual([{ what: '#email-error', how: AT_ONCE }]);
  });

  it('scrolls to the banner when the field has no message of its own', async () => {
    boxes['#errors'] = [-500, -460];
    renderInApp(<Form beside={false} error={new ApiError(400, 'c', 'Enter an address.', [{ field: 'email', message: 'Enter an address.' }])} />);
    await settle();
    expect(scrolled).toEqual([{ what: '#errors', how: AT_ONCE }]);
  });
});
