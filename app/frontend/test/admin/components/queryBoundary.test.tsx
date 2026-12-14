import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useQuery } from '@tanstack/react-query';
import { QueryBoundary } from '../../../src/admin/components/QueryBoundary';
import { ProblemBanner } from '../../../src/admin/components/ProblemBanner';
import { ApiError } from '../../../src/admin/api/problem';
import { renderInApp } from '../support';

/** Spec 2.2: a pending query shows a loading line, a failed one a Retry that asks again, a loaded one its screen. */
function Probe({ fetcher }: { fetcher: () => Promise<string> }) {
  const query = useQuery({ queryKey: ['probe'], queryFn: fetcher, retry: false });
  return <QueryBoundary query={query}>{(data) => <p id="probe-screen">{data}</p>}</QueryBoundary>;
}

describe('QueryBoundary', () => {
  it('shows a quiet loading line while the query is pending, then the screen', async () => {
    let resolve: (value: string) => void = () => undefined;
    renderInApp(<Probe fetcher={() => new Promise<string>((r) => { resolve = r; })} />);
    expect(screen.getByText('Loading...')).toHaveClass('query-loading');
    expect(screen.queryByText('ready')).toBeNull();
    resolve('ready');
    expect(await screen.findByText('ready')).toBeInTheDocument();
    expect(screen.queryByText('Loading...')).toBeNull();
  });

  it('shows the problem with Retry when the query fails, and Retry asks again', async () => {
    const fetcher = vi.fn<() => Promise<string>>()
      .mockRejectedValueOnce(new ApiError(503, 'unavailable', 'Try later.', []))
      .mockResolvedValue('back');
    renderInApp(<Probe fetcher={fetcher} />);
    expect(await screen.findByText('Try later.')).toBeInTheDocument();
    expect(fetcher).toHaveBeenCalledTimes(1);
    await userEvent.click(screen.getByRole('button', { name: 'Try again' }));
    expect(await screen.findByText('back')).toBeInTheDocument();
    expect(fetcher).toHaveBeenCalledTimes(2);
  });
});

describe('ProblemBanner retry', () => {
  it('offers Try again only when given onRetry', async () => {
    const onRetry = vi.fn();
    const { rerender } = renderInApp(<ProblemBanner errors={['Nope']} />);
    expect(screen.queryByRole('button', { name: 'Try again' })).toBeNull();
    rerender(<ProblemBanner errors={['Nope']} onRetry={onRetry} />);
    await userEvent.click(screen.getByRole('button', { name: 'Try again' }));
    await waitFor(() => { expect(onRetry).toHaveBeenCalledTimes(1); });
  });
});
