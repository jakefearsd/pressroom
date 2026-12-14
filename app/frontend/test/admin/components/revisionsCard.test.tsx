import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it, vi } from 'vitest';
import { RevisionsCard } from '../../../src/admin/components/revisions/RevisionsCard';
import { renderInApp } from '../support';

const rows = [{ id: 'r1', creator: 'ann', kept: false }, { id: 'r2', creator: 'bob', kept: true, note: 'before the rewrite' }];

function show(overrides: Partial<Parameters<typeof RevisionsCard>[0]> = {}) {
  const props = { kind: 'page' as const, title: 'Revisions', tip: 'tip', revisions: rows, renderDiff: (id: string) => <p>diff of {id}</p>,
    onRestore: vi.fn(), onKeep: vi.fn(), ...overrides };
  renderInApp(<RevisionsCard {...props} />);
  return props;
}

describe('shared RevisionsCard', () => {
  it('renders nothing without revisions, and ids by kind', () => {
    const { container } = renderInApp(<RevisionsCard kind="entry" title="t" tip="p" revisions={[]} renderDiff={() => null} onRestore={vi.fn()} onKeep={vi.fn()} />);
    expect(container).toBeEmptyDOMElement();
    show({ kind: 'entry' });
    expect(document.getElementById('entryRevisionsCard')).not.toBeNull();
    expect(document.getElementById('entryRevisionsTable')).not.toBeNull();
    expect(screen.getByText('before the rewrite')).toBeInTheDocument();
  });

  it('asks to keep an unkept revision and to release a kept one', async () => {
    const props = show();
    await userEvent.click(screen.getByRole('button', { name: 'Keep' }));
    expect(props.onKeep).toHaveBeenCalledWith('r1', true);
    await userEvent.click(screen.getByRole('button', { name: 'Release' }));
    expect(props.onKeep).toHaveBeenCalledWith('r2', false);
    await userEvent.click(screen.getAllByRole('button', { name: 'Restore' })[1] as HTMLElement);
    expect(props.onRestore).toHaveBeenCalledWith('r2');
  });

  it('disables restore and keep while busy', () => {
    show({ busy: true });
    expect(screen.getAllByRole('button', { name: 'Restore' })[0]).toBeDisabled();
    expect(screen.getByRole('button', { name: 'Keep' })).toBeDisabled();
  });

  it('opens the diff modal on compare and closes it on Escape', async () => {
    show();
    await userEvent.click(screen.getAllByRole('button', { name: 'Compare' })[1] as HTMLElement);
    expect(document.getElementById('revisionDiffBody')).toHaveTextContent('diff of r2');
    await userEvent.keyboard('{Escape}');
    expect(document.getElementById('revision-diff-modal')).toBeNull();
  });
});
