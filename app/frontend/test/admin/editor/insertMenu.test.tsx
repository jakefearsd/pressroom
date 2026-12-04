import { act, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { InsertMenu } from '../../../src/admin/editor/InsertMenu';
import { editorCommands, type CommandGroup } from '../../../src/admin/editor/rich/commandRegistry';
import { renderInApp } from '../support';

function setup() {
  const onPick = vi.fn();
  renderInApp(<><InsertMenu commands={editorCommands()} onPick={onPick} /><button type="button">Elsewhere</button></>);
  return { onPick };
}
const toggle = () => screen.getByRole('button', { name: 'Insert' });
const items = () => screen.getAllByRole('menuitem');

describe('the Insert menu', () => {
  it('shows both group labels, blocks first', async () => {
    setup();
    await userEvent.click(toggle());
    const labels = screen.getAllByRole('presentation').filter((el) => el.classList.contains('insert-group'));
    expect(labels.map((l) => l.textContent)).toEqual(['Page blocks', 'Content']);
    const names = items().map((i) => i.getAttribute('data-shortcode'));
    expect(names).toEqual(['hero', 'features', 'cards', 'timeline', 'posts', 'subpages', 'section',
      'image', 'gallery', 'video', 'audio', 'file', 'map', 'cta', 'faq', 'contact', 'subscribe']);
    expect(screen.getByRole('menu')).toHaveClass('show');
  });

  it('lists a card the order does not name at the end of its own group, rather than dropping it', async () => {
    const extra = (id: string, group: CommandGroup) =>
      ({ id, group, titleKey: `shortcode.${id}.label`, keywords: [id], run: vi.fn() });
    renderInApp(<InsertMenu commands={[extra('newblock', 'blocks'), ...editorCommands(), extra('newcontent', 'content')]} onPick={vi.fn()} />);
    await userEvent.click(toggle());
    const names = items().map((i) => i.getAttribute('data-shortcode'));
    expect(names).toEqual(['hero', 'features', 'cards', 'timeline', 'posts', 'subpages', 'section', 'newblock',
      'image', 'gallery', 'video', 'audio', 'file', 'map', 'cta', 'faq', 'contact', 'subscribe', 'newcontent']);
  });

  it('Escape closes it and returns focus to the button', async () => {
    setup();
    await userEvent.click(toggle());
    expect(items()[0]).toHaveFocus();
    await userEvent.keyboard('{Escape}');
    expect(screen.getByRole('menu', { hidden: true })).not.toHaveClass('show');
    expect(toggle()).toHaveFocus();
    expect(toggle()).toHaveAttribute('aria-expanded', 'false');
  });

  it('a click outside closes it', async () => {
    setup();
    await userEvent.click(toggle());
    await userEvent.click(document.body);
    expect(screen.getByRole('menu', { hidden: true })).not.toHaveClass('show');
  });

  // Focus moved with no mouse event, so only the blur handler can close it (a click would close it as an outside click).
  it('focus leaving the menu closes it', async () => {
    setup();
    await userEvent.click(toggle());
    expect(items()[0]).toHaveFocus();
    act(() => { screen.getByRole('button', { name: 'Elsewhere' }).focus(); });
    expect(screen.getByRole('button', { name: 'Elsewhere' })).toHaveFocus();
    expect(screen.getByRole('menu', { hidden: true })).not.toHaveClass('show');
  });

  // A click into the preview iframe: its mousedown never reaches this document, and the focus leaves the window
  // (relatedTarget null), so only the window's own blur tells the menu.
  it('closes when the window loses focus, as on a click into the preview frame', async () => {
    setup();
    await userEvent.click(toggle());
    expect(screen.getByRole('menu')).toHaveClass('show');
    act(() => { window.dispatchEvent(new FocusEvent('blur')); });
    expect(screen.getByRole('menu', { hidden: true })).not.toHaveClass('show');
    expect(toggle()).toHaveAttribute('aria-expanded', 'false');
  });

  it('ArrowDown and ArrowUp move between items, wrapping', async () => {
    setup();
    await userEvent.click(toggle());
    const all = items();
    await userEvent.keyboard('{ArrowDown}');
    expect(all[1]).toHaveFocus();
    await userEvent.keyboard('{ArrowUp}{ArrowUp}');
    expect(all[all.length - 1]).toHaveFocus();
    await userEvent.keyboard('{ArrowDown}');
    expect(all[0]).toHaveFocus();
  });

  it('picking an item calls onPick once and closes', async () => {
    const { onPick } = setup();
    await userEvent.click(toggle());
    await userEvent.click(screen.getByRole('menuitem', { name: 'Contact form' }));
    expect(onPick).toHaveBeenCalledTimes(1);
    expect(onPick.mock.calls[0]?.[0]).toMatchObject({ id: 'contact', group: 'content' });
    expect(screen.getByRole('menu', { hidden: true })).not.toHaveClass('show');
  });

  it('ArrowDown on the closed button opens it', async () => {
    setup();
    toggle().focus();
    await userEvent.keyboard('{ArrowDown}');
    expect(screen.getByRole('menu')).toHaveClass('show');
    expect(items()[0]).toHaveFocus();
  });

  it('closes an open menu when it becomes disabled', async () => {
    const { rerender } = renderInApp(<InsertMenu commands={editorCommands()} onPick={vi.fn()} />);
    await userEvent.click(toggle());
    expect(screen.getByRole('menu')).toHaveClass('show');
    rerender(<InsertMenu commands={editorCommands()} onPick={vi.fn()} disabled />);
    expect(screen.getByRole('menu', { hidden: true })).not.toHaveClass('show');
    expect(toggle()).toHaveAttribute('aria-expanded', 'false');
  });
});
