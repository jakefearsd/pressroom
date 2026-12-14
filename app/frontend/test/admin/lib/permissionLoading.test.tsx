import { screen } from '@testing-library/react';
import { RequireLevel } from '../../../src/admin/lib/permission';
import { renderInApp } from '../support';

describe('RequireLevel while /me loads (spec 2.2)', () => {
  it('shows the loading line, not a blank page', () => {
    renderInApp(<RequireLevel level="post" handle="alpha"><p>the screen</p></RequireLevel>,
      { fetchImpl: (() => new Promise<Response>(() => undefined)) as unknown as typeof fetch });
    expect(screen.getByText('Loading...')).toHaveClass('query-loading');
    expect(screen.queryByText('the screen')).toBeNull();
  });
});
