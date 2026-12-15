import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { ConfirmDialog } from '../../../src/admin/components/ConfirmDialog';
import { FormDialog } from '../../../src/admin/components/FormDialog';
import { renderInApp } from '../support';

describe('modal dialogs: focus', () => {
  it('does not pull focus back when the host re-renders with a new onCancel (most hosts pass an inline arrow)', async () => {
    const user = userEvent.setup();
    const confirm = (cancel: () => void) => (
      <ConfirmDialog title="Delete?" confirmLabel="Delete" onConfirm={vi.fn()} onCancel={cancel} />
    );
    const { rerender } = renderInApp(confirm(() => undefined));
    expect(screen.getByRole('button', { name: 'Cancel' })).toHaveFocus();
    await user.tab();
    expect(screen.getByRole('button', { name: 'Delete' })).toHaveFocus();
    rerender(confirm(() => undefined));
    expect(screen.getByRole('button', { name: 'Delete' })).toHaveFocus();
  });

  it('keeps focus in the field being typed in when the host re-renders (FormDialog)', async () => {
    const user = userEvent.setup();
    const dialog = (cancel: () => void) => (
      <FormDialog title="Add" saveLabel="Save" onSave={vi.fn()} onCancel={cancel}>
        <input aria-label="First" />
        <input aria-label="Second" />
      </FormDialog>
    );
    const { rerender } = renderInApp(dialog(() => undefined));
    await user.tab();
    expect(screen.getByLabelText('Second')).toHaveFocus();
    rerender(dialog(() => undefined));
    expect(screen.getByLabelText('Second')).toHaveFocus();
  });

  it('calls the latest onCancel on Escape', async () => {
    const user = userEvent.setup();
    const first = vi.fn();
    const second = vi.fn();
    const confirm = (cancel: () => void) => <ConfirmDialog title="Delete?" confirmLabel="Delete" onConfirm={vi.fn()} onCancel={cancel} />;
    const { rerender } = renderInApp(confirm(first));
    rerender(confirm(second));
    await user.keyboard('{Escape}');
    expect(first).not.toHaveBeenCalled();
    expect(second).toHaveBeenCalledTimes(1);
  });

  it('cancels only the innermost dialog on Escape', async () => {
    const user = userEvent.setup();
    const outer = vi.fn();
    const inner = vi.fn();
    renderInApp(
      <>
        <ConfirmDialog title="Outer?" confirmLabel="Outer" onConfirm={vi.fn()} onCancel={outer} />
        <ConfirmDialog title="Inner?" confirmLabel="Inner" onConfirm={vi.fn()} onCancel={inner} />
      </>
    );
    await user.keyboard('{Escape}');
    expect(inner).toHaveBeenCalledTimes(1);
    expect(outer).not.toHaveBeenCalled();
  });

  it('keeps Tab inside the dialog: from the last button to the first, and back with Shift+Tab', async () => {
    const user = userEvent.setup();
    renderInApp(
      <>
        <button type="button">Behind</button>
        <ConfirmDialog title="Delete?" confirmLabel="Delete" onConfirm={vi.fn()} onCancel={vi.fn()} />
      </>
    );
    expect(screen.getByRole('button', { name: 'Cancel' })).toHaveFocus();
    await user.tab();
    expect(screen.getByRole('button', { name: 'Delete' })).toHaveFocus();
    await user.tab();
    expect(screen.getByRole('button', { name: 'Cancel' })).toHaveFocus();
    await user.tab({ shift: true });
    expect(screen.getByRole('button', { name: 'Delete' })).toHaveFocus();
  });
});
