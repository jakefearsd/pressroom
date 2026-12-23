import { fireEvent, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { shortcutIntent } from '../../../src/admin/editor/entryForm';
import { adminBoot, API, open, problem, resetState, server, state } from './harness';

beforeAll(() => { server.listen({ onUnhandledFrame: 'error' }); });
beforeEach(() => { resetState(); window.localStorage.clear(); });
afterEach(() => { server.resetHandlers(); });
afterAll(() => { server.close(); });

const title = () => document.getElementById('entry_bean_title') as HTMLTextAreaElement;
const press = (name: string) => userEvent.click(screen.getByRole('button', { name }));
const sent = () => state.requests.filter((r) => r.method === 'PATCH' || r.method === 'POST').map((r) => r.body as Record<string, unknown>);
const ctrlS = async () => { title().focus(); await userEvent.keyboard('{Control>}s{/Control}'); };
const openEntry = async (path = 'e1', boot = undefined as typeof adminBoot | undefined) => {
  open(`/weblogs/alpha/entries/${path}`, boot);
  await screen.findByLabelText('Category');
};
const marked = () => document.querySelector('[data-save-shortcut]');
const asContributor = () => { (state.me as { weblogs: object[] }).weblogs = [{ handle: 'alpha', name: 'Alpha Blog', permission: 'EDIT_DRAFT' }]; };

describe('what a save does to the state a post is in (A1)', () => {
  it('knows for every state what Ctrl+S means', () => {
    expect(['UNSAVED', 'DRAFT', 'PENDING', 'SCHEDULED', 'PUBLISHED'].map((s) => shortcutIntent(s, true)))
      .toEqual(['draft', 'draft', 'keep', 'publish', 'publish']);
    expect(['UNSAVED', 'DRAFT', 'PENDING'].map((s) => shortcutIntent(s, false))).toEqual(['draft', 'draft', 'publish']);
  });

  describe('a scheduled post', () => {
    beforeEach(() => { state.entry = { ...state.entry, status: 'SCHEDULED', pubTime: '2099-01-02T07:00:00Z' }; });

    it('stays scheduled on Ctrl+S and on the main button, which reads Update', async () => {
      await openEntry();
      expect(marked()).toBe(screen.getByRole('button', { name: 'Update' }));
      await ctrlS();
      await screen.findByText(/Entry scheduled for 2099-01-02/);
      await press('Update');
      await waitFor(() => { expect(sent()).toHaveLength(2); });
      expect(sent().map((b) => b['status'])).toEqual(['SCHEDULED', 'SCHEDULED']);
    });

    it('leaves the schedule only by Unschedule, and says so', async () => {
      await openEntry();
      expect(screen.queryByRole('button', { name: 'Save draft' })).toBeNull();
      await press('Unschedule');
      expect(await screen.findByText('Taken off the schedule. This post is a draft again.')).toBeInTheDocument();
      expect(sent()[0]?.['status']).toBe('DRAFT');
    });

    it('is not published at once because its time was emptied', async () => {
      await openEntry();
      fireEvent.change(screen.getByLabelText('Publish time'), { target: { value: '' } });
      await ctrlS();
      expect(await screen.findByText(/A scheduled post needs a publish time/)).toHaveClass('invalid-feedback');
      expect(screen.getByLabelText('Publish time')).toHaveFocus();
      expect(sent()).toEqual([]);
    });
  });

  describe('a post waiting for review', () => {
    beforeEach(() => { state.entry = { ...state.entry, status: 'PENDING' }; });

    it('stays in the queue when its contributor presses Ctrl+S', async () => {
      asContributor();
      server.use(http.patch(`${API}/weblogs/:handle/entries/:id`, async ({ request }) => {
        const body = await request.json() as Record<string, unknown>;
        state.requests.push({ method: 'PATCH', path: '', body, search: '' });
        return HttpResponse.json({ ...state.entry, ...body, status: 'PENDING' });
      }));
      await openEntry();
      expect(marked()).toBe(screen.getByRole('button', { name: 'Submit for review' }));
      await ctrlS();
      expect(await screen.findByText('Changes saved')).toBeInTheDocument();
      expect(sent()[0]?.['status']).toBe('PUBLISHED');
      expect(document.querySelector('.status-pill')).toHaveTextContent('Pending');
    });

    it('stays in the queue when an editor corrects it with Ctrl+S', async () => {
      await openEntry();
      expect(marked()).toBeNull();
      await ctrlS();
      expect(await screen.findByText('Changes saved')).toBeInTheDocument();
      expect(sent()[0]).not.toHaveProperty('status');
      expect(document.querySelector('.status-pill')).toHaveTextContent('Pending');
    });
  });
});

describe('the date beside the status', () => {
  it('says it is when the entry was updated, so a scheduled one does not seem to go out then', async () => {
    Object.assign(state.entry, { status: 'SCHEDULED', pubTime: '2027-01-01T09:00:00Z', updateTime: '2026-12-22T21:40:00Z' });
    await openEntry();
    expect(document.querySelector('.editor-when')).toHaveTextContent(/^Updated 2026-12-22/);
  });
});

describe('unpublishing (A18)', () => {
  it('says that readers can no longer see the post', async () => {
    state.entry['status'] = 'PUBLISHED';
    await openEntry();
    await press('Unpublish');
    expect(await screen.findByText('Unpublished. Readers can no longer see this post; it is a draft again.')).toBeInTheDocument();
  });
});

describe('the two pins (A23)', () => {
  it('say where each one pins', async () => {
    (state.me as { globalAdmin: boolean }).globalAdmin = true;
    await openEntry('e1', adminBoot);
    expect(screen.getByRole('checkbox', { name: 'Pin to the top of this blog' })).toBeInTheDocument();
    expect(screen.getByRole('checkbox', { name: 'Pin to the top of the site-wide list' })).toBeInTheDocument();
  });
});

describe('a new entry with something missing (A4)', () => {
  it('says each problem once, beside the control, in the form\'s words, and asks nothing of the server', async () => {
    await openEntry('new');
    await press('Save draft');
    expect(await screen.findByText('Title is a required field')).toHaveAttribute('id', 'entry_bean_title-error');
    expect(screen.getByText('Content is a required field')).toHaveClass('invalid-feedback');
    expect(title()).toHaveFocus();
    expect(title()).toHaveAttribute('aria-describedby', 'entry_bean_title-error');
    expect(document.getElementById('errors')).toBeNull();
    expect(sent()).toEqual([]);
  });

  it('puts the cursor in the editor when only the text is missing', async () => {
    await openEntry('new');
    await userEvent.type(title(), 'A title');
    await press('Publish');
    await screen.findByText('Content is a required field');
    await waitFor(() => { expect(document.activeElement).toHaveClass('cm-content'); });
    expect(screen.queryByText('Title is a required field')).toBeNull();
  });

  it('shows a refused field of the SEO drawer there, the hidden event rows included, and no banner', async () => {
    server.use(http.patch(`${API}/weblogs/:handle/entries/:id`, () => problem(400, 'request.invalidFields', 'eventEnd is before eventStart.', [
      { field: 'eventEnd', message: 'eventEnd is before eventStart.' }])));
    await openEntry();
    await press('Save draft');
    expect(await screen.findByText('eventEnd is before eventStart.')).toBeVisible();
    expect(screen.getByLabelText('Event ends')).toHaveFocus();
    expect(document.getElementById('errors')).toBeNull();
  });
});
