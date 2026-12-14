import { act, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

export type Router = { navigate: (to: string) => Promise<void>; state: { location: { pathname: string } } };
type User = ReturnType<typeof userEvent.setup>;

/** A route no screen handles: the frame answers it with its not-found treatment, no API call. */
const ELSEWHERE = '/leave-prompt-elsewhere';
const go = (router: Router) => act(async () => { await router.navigate(ELSEWHERE); });
const gone = (router: Router) => router.state.location.pathname === ELSEWHERE;

export interface LeaveCase {
  /** Renders the screen and resolves once it is ready, with its router. */
  open: () => Promise<Router>;
  /** Makes an unsaved edit. */
  edit: (user: User) => Promise<void>;
  /** Saves it and resolves once the save is done. A save that itself navigates away is fine: it must not be blocked. */
  save: (user: User, router: Router) => Promise<void>;
  /** Where a save that navigates itself ends up; when given, arrival there is asserted. */
  savedPath?: string;
}

/** The leave-prompt criterion (2.1) for one screen: the four behaviours every edit screen shares. */
export function leavePromptTests(name: string, c: LeaveCase) {
  describe(`${name}: leave prompt`, () => {
    it('lets a clean screen go without a dialog', async () => {
      const router = await c.open();
      await go(router);
      await waitFor(() => { expect(gone(router)).toBe(true); });
      expect(screen.queryByRole('dialog', { name: 'Leave without saving?' })).toBeNull();
    });

    it('asks before leaving with an edit, and Stay keeps the screen and the edit', async () => {
      const router = await c.open();
      const user = userEvent.setup({ delay: null });
      await c.edit(user);
      await go(router);
      expect(await screen.findByRole('dialog', { name: 'Leave without saving?' })).toBeInTheDocument();
      await user.click(screen.getByRole('button', { name: 'Stay' }));
      expect(screen.queryByRole('dialog', { name: 'Leave without saving?' })).toBeNull();
      expect(gone(router)).toBe(false);
      // Still dirty: asked again, and Leave goes.
      await go(router);
      await user.click(await screen.findByRole('button', { name: 'Leave' }));
      await waitFor(() => { expect(gone(router)).toBe(true); });
    });

    it('never asks after a successful save', async () => {
      const router = await c.open();
      const user = userEvent.setup({ delay: null });
      await c.edit(user);
      await c.save(user, router);
      // The router's state moves before React has swapped the screens: let the old one unmount first.
      await act(async () => { await new Promise((done) => { setTimeout(done, 20); }); });
      if (c.savedPath !== undefined) {
        const path = c.savedPath;
        await waitFor(() => { expect(router.state.location.pathname).toBe(path); });
        expect(screen.queryByRole('dialog', { name: 'Leave without saving?' })).toBeNull();
        return;
      }
      if (!gone(router)) {
        await go(router);
      }
      await waitFor(() => { expect(gone(router)).toBe(true); });
      expect(screen.queryByRole('dialog', { name: 'Leave without saving?' })).toBeNull();
    });
  });
}
