import { act, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { appRoutes } from '../../../src/admin/router';
import { editorBoot, renderRoutes } from '../support';
import { makeServer } from '../screens/pagesSupport';

const { start } = makeServer();
start();

describe('Frame: switching weblog', () => {
  it('starts a screen afresh, so an unsaved menu draft is never carried to (and saved onto) the other weblog', async () => {
    const { router } = renderRoutes(appRoutes, '/weblogs/alpha/menu', { boot: editorBoot });
    const user = userEvent.setup();
    await user.click(await screen.findByRole('button', { name: 'Add an item' }, { timeout: 5000 }));
    expect(document.querySelectorAll('#menu-screen li.menu-row')).toHaveLength(1);

    await act(async () => { await router.navigate('/weblogs/beta/menu'); });
    await screen.findByRole('button', { name: 'Add an item' }, { timeout: 5000 });

    expect(document.querySelectorAll('#menu-screen li.menu-row')).toHaveLength(0);
    expect(document.getElementById('menuSave')).not.toBeVisible();
  });

  it('remounts the screen for the other weblog (the Members screen keeps picks by user name, Entries its filters)', async () => {
    const { router } = renderRoutes(appRoutes, '/weblogs/alpha/menu', { boot: editorBoot });
    await screen.findByRole('heading', { level: 1, name: 'Menu' });
    const first = document.querySelector('#menu-screen');
    await act(async () => { await router.navigate('/weblogs/beta/menu'); });
    await screen.findByRole('heading', { level: 1, name: 'Menu' });
    expect(document.querySelector('#menu-screen')).not.toBe(first);
  });
});
