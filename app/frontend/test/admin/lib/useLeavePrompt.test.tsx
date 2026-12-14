import { fireEvent, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Link, Outlet, useNavigate, type RouteObject } from 'react-router';
import { useState } from 'react';
import { useLeavePrompt } from '../../../src/admin/lib/useLeavePrompt';
import { Where } from '../screens/harness';
import { renderRoutes } from '../support';

function Keyed() {
  const [generation, setGeneration] = useState(0);
  return (
    <>
      <button type="button" onClick={() => { setGeneration((g) => g + 1); }}>Remount</button>
      <Edit key={generation} />
    </>
  );
}

function Edit() {
  const [value, setValue] = useState('');
  const { dialog, allowNext } = useLeavePrompt(value !== '');
  const navigate = useNavigate();
  return (
    <>
      <input aria-label="Name" value={value} onChange={(e) => { setValue(e.target.value); }} />
      <button type="button" onClick={() => { allowNext(); navigate('/saved'); }}>Save and go</button>
      <button type="button" onClick={() => { setValue(''); }}>Reset</button>
      <button type="button" onClick={() => { allowNext(); }}>Arm</button>
      <Link to="/edit">Here</Link>
      <Link to="/other">Other</Link>
      {dialog}
    </>
  );
}

const routes: RouteObject[] = [{
  element: <><Where /><Outlet /></>,
  children: [
    { path: '/edit', element: <Edit /> },
    { path: '/keyed', element: <Keyed /> },
    { path: '/other', element: <p>other page</p> },
    { path: '/saved', element: <p>saved page</p> }
  ]
}];

describe('useLeavePrompt', () => {
  it('lets a clean screen navigate without a dialog', async () => {
    renderRoutes(routes, '/edit');
    await userEvent.setup().click(screen.getByRole('link', { name: 'Other' }));
    expect(screen.getByText('other page')).toBeInTheDocument();
    expect(screen.queryByRole('dialog')).toBeNull();
  });

  it('holds a dirty screen behind Stay / Leave', async () => {
    const user = userEvent.setup();
    renderRoutes(routes, '/edit');
    await user.type(screen.getByLabelText('Name'), 'x');
    await user.click(screen.getByRole('link', { name: 'Other' }));
    expect(screen.getByRole('dialog', { name: 'Leave without saving?' })).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Stay' }));
    expect(screen.queryByRole('dialog')).toBeNull();
    expect(screen.getByLabelText('Name')).toHaveValue('x');
    expect(screen.getByTestId('where')).toHaveTextContent('/edit');
    await user.click(screen.getByRole('link', { name: 'Other' }));
    await user.click(screen.getByRole('button', { name: 'Leave' }));
    expect(screen.getByText('other page')).toBeInTheDocument();
  });

  it('never blocks a navigation the screen starts after saving', async () => {
    const user = userEvent.setup();
    renderRoutes(routes, '/edit');
    await user.type(screen.getByLabelText('Name'), 'x');
    await user.click(screen.getByRole('button', { name: 'Save and go' }));
    expect(screen.getByText('saved page')).toBeInTheDocument();
  });

  it('stops blocking once the edit is undone', async () => {
    const user = userEvent.setup();
    renderRoutes(routes, '/edit');
    await user.type(screen.getByLabelText('Name'), 'x');
    await user.click(screen.getByRole('button', { name: 'Reset' }));
    await user.click(screen.getByRole('link', { name: 'Other' }));
    expect(screen.getByText('other page')).toBeInTheDocument();
  });

  it('does not leave allowNext armed after a navigation that moved nowhere', async () => {
    const user = userEvent.setup();
    renderRoutes(routes, '/edit');
    await user.type(screen.getByLabelText('Name'), 'x');
    await user.click(screen.getByRole('button', { name: 'Arm' }));
    await user.click(screen.getByRole('link', { name: 'Here' }));
    await user.click(screen.getByRole('link', { name: 'Other' }));
    expect(screen.getByRole('dialog', { name: 'Leave without saving?' })).toBeInTheDocument();
  });

  it('proceeds a held navigation when the edit goes away meanwhile', async () => {
    const user = userEvent.setup();
    renderRoutes(routes, '/edit');
    await user.type(screen.getByLabelText('Name'), 'x');
    await user.click(screen.getByRole('link', { name: 'Other' }));
    expect(screen.getByRole('dialog', { name: 'Leave without saving?' })).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Reset' }));
    expect(await screen.findByText('other page')).toBeInTheDocument();
    expect(screen.queryByRole('dialog')).toBeNull();
  });

  it('does not proceed a held navigation just because a remounted form starts clean', async () => {
    const user = userEvent.setup();
    renderRoutes(routes, '/keyed');
    await user.type(screen.getByLabelText('Name'), 'x');
    await user.click(screen.getByRole('link', { name: 'Other' }));
    expect(screen.getByRole('dialog', { name: 'Leave without saving?' })).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Remount' }));
    await new Promise((resolve) => { setTimeout(resolve, 50); });
    expect(screen.queryByText('other page')).toBeNull();
  });

  it('asks the browser before the tab closes, only while dirty', async () => {
    renderRoutes(routes, '/edit');
    const clean = new Event('beforeunload', { cancelable: true });
    window.dispatchEvent(clean);
    expect(clean.defaultPrevented).toBe(false);
    fireEvent.change(screen.getByLabelText('Name'), { target: { value: 'x' } });
    const dirty = new Event('beforeunload', { cancelable: true });
    window.dispatchEvent(dirty);
    expect(dirty.defaultPrevented).toBe(true);
  });
});
