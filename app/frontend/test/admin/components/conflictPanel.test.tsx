import { act, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { ConflictPanel, conflictHash, conflictVersion } from '../../../src/admin/components/ConflictPanel';
import { ApiError } from '../../../src/admin/api/problem';
import { renderInApp } from '../support';

const props = () => ({ onLoadTheirs: vi.fn(), onOverwrite: vi.fn() });

describe('ConflictPanel', () => {
  it('says it was changed elsewhere and offers Load theirs and Save mine anyway, each calling its handler', async () => {
    const p = props();
    renderInApp(<ConflictPanel {...p} />);
    expect(screen.getByRole('alert')).toHaveTextContent('This was changed elsewhere since you opened it.');
    expect(screen.queryByRole('button', { name: 'Compare' })).toBeNull();
    await userEvent.click(screen.getByRole('button', { name: 'Load theirs' }));
    expect(p.onLoadTheirs).toHaveBeenCalledTimes(1);
    await userEvent.click(screen.getByRole('button', { name: 'Save mine anyway' }));
    expect(p.onOverwrite).toHaveBeenCalledTimes(1);
  });

  it('compares the server text against mine as a diff, and hides it again', async () => {
    const user = userEvent.setup();
    renderInApp(<ConflictPanel {...props()} compare={() => Promise.resolve({ theirs: 'one\ntheirs\nthree', mine: 'one\nmine\nthree' })} />);
    await user.click(screen.getByRole('button', { name: 'Compare' }));
    expect(await screen.findByText('-theirs', { selector: '.diff-removed' })).toBeInTheDocument();
    expect(screen.getByText('+mine', { selector: '.diff-added' })).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Hide comparison' }));
    expect(screen.queryByText('-theirs', { selector: '.diff-removed' })).toBeNull();
  });

  it('does not reopen the comparison when it was hidden while still loading', async () => {
    const user = userEvent.setup();
    let resolve: (t: { theirs: string; mine: string }) => void = () => undefined;
    const compare = () => new Promise<{ theirs: string; mine: string }>((r) => { resolve = r; });
    renderInApp(<ConflictPanel {...props()} compare={compare} />);
    await user.click(screen.getByRole('button', { name: 'Compare' }));
    await user.click(screen.getByRole('button', { name: 'Hide comparison' }));
    await act(async () => { resolve({ theirs: 'a', mine: 'b' }); await Promise.resolve(); });
    expect(screen.queryByText('-a', { selector: '.diff-removed' })).toBeNull();
    expect(screen.getByRole('button', { name: 'Compare' })).toBeInTheDocument();
  });

  it('says so when the server text cannot be read', async () => {
    renderInApp(<ConflictPanel {...props()} compare={() => Promise.reject(new Error('down'))} />);
    await userEvent.click(screen.getByRole('button', { name: 'Compare' }));
    expect(await screen.findByText('Could not load their version to compare.')).toBeInTheDocument();
  });

  it('disables the actions while busy', () => {
    renderInApp(<ConflictPanel {...props()} busy />);
    expect(screen.getByRole('button', { name: 'Load theirs' })).toBeDisabled();
    expect(screen.getByRole('button', { name: 'Save mine anyway' })).toBeDisabled();
  });
});

describe('conflictHash', () => {
  it('returns the current hash only for the named conflict code', () => {
    const entry = new ApiError(409, 'entry.changed', 'changed', [], 'h9');
    expect(conflictHash(entry, 'entry.changed')).toBe('h9');
    expect(conflictHash(entry, 'page.changed')).toBeUndefined();
    expect(conflictHash(new ApiError(409, 'entry.changed', 'changed', []), 'entry.changed')).toBeUndefined();
    expect(conflictHash(new Error('x'), 'entry.changed')).toBeUndefined();
    expect(conflictHash(null, 'entry.changed')).toBeUndefined();
  });
});

describe('conflictVersion', () => {
  it('returns the current version only for the named whole-object conflict code', () => {
    const menu = new ApiError(409, 'menu.changed', 'changed', [], undefined, 'v9');
    expect(conflictVersion(menu, 'menu.changed')).toBe('v9');
    expect(conflictVersion(menu, 'weblog.changed')).toBeUndefined();
    expect(conflictVersion(new ApiError(409, 'menu.changed', 'changed', []), 'menu.changed')).toBeUndefined();
    expect(conflictVersion(new Error('x'), 'menu.changed')).toBeUndefined();
    expect(conflictVersion(null, 'menu.changed')).toBeUndefined();
  });
});
