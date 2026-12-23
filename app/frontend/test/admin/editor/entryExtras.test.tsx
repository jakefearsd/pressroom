import { readFileSync, readdirSync } from 'node:fs';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { diffLines } from '../../../src/admin/editor/RevisionsCard';
import { SEO_DESCRIPTION_MAX, SEO_DESCRIPTION_MIN, SEO_TITLE_MAX } from '../../../src/admin/editor/EntryRail';
import { SHORTCODE_CARDS } from '../../../src/admin/editor/shortcodeCards';
import { API, cm, lastRequest, open, problem, resetState, server, state, typeInEditor } from './harness';

beforeAll(() => { server.listen({ onUnhandledFrame: 'error' }); });
afterEach(() => { server.resetHandlers(); });
afterAll(() => { server.close(); });
beforeEach(() => { resetState(); window.localStorage.clear(); });

const click = (name: string | RegExp) => userEvent.click(screen.getByRole('button', { name }));
const ready = () => screen.findByDisplayValue('Rome trip');

describe('revisions', () => {
  beforeEach(() => {
    state.revisions = [
      { id: 'r1', created: '2026-03-01T08:00:00Z', creator: 'maiia', note: 'Shorten the intro', kept: false },
      { id: 'r2', created: '2026-02-28T08:00:00Z', creator: 'jake', kept: true }
    ];
  });

  it('lists every revision with who, when and why, and marks a kept one', async () => {
    open('/weblogs/alpha/entries/e1');
    await ready();
    const table = await screen.findByRole('table');
    expect(document.getElementById('entryRevisionsCard')).toHaveClass('editor-rail-extra');
    const rows = within(table).getAllByRole('row');
    expect(rows).toHaveLength(3);
    expect(rows[0]).toHaveTextContent('2026-03-01 09:00');
    expect(rows[0]).toHaveTextContent('maiia');
    expect(rows[1]).toHaveClass('revision-note-row');
    expect(rows[1]).toHaveTextContent('Shorten the intro');
    expect(rows[2]).toHaveTextContent('Kept');
    expect(within(rows[2] as HTMLElement).getByRole('button', { name: 'Release' })).toBeInTheDocument();
    expect(within(rows[0] as HTMLElement).getByRole('button', { name: 'Keep' })).toBeInTheDocument();
  });

  it('has no card for an entry with no revisions', async () => {
    state.revisions = [];
    open('/weblogs/alpha/entries/e1');
    await ready();
    await waitFor(() => { expect(document.getElementById('entryRevisionsCard')).toBeNull(); });
  });

  it('compares a revision against the entry as stored, in a modal', async () => {
    open('/weblogs/alpha/entries/e1');
    await ready();
    await userEvent.click((await screen.findAllByRole('button', { name: 'Compare' }))[0] as HTMLElement);
    // The Insert menu's "Content" group label is in the document too; the one wanted is the rail's.
    const body = (await screen.findAllByText('Content')).find((el) => el.classList.contains('rail-group-label'));
    expect(body).toBeDefined();
    const pre = [...document.querySelectorAll('#revisionDiffBody pre')].at(-1) as HTMLElement;
    expect(pre.querySelector('.diff-removed')).toHaveTextContent('- old');
    expect(pre.querySelector('.diff-added')).toHaveTextContent('+ Hello **Rome**');
    expect(pre.querySelector('.diff-same')).toHaveTextContent('@@ -1 +1 @@');
    // The title differs too (the revision's was "Old title"), so it is a section of its own.
    expect(screen.getByText('Title')).toBeInTheDocument();
    expect(document.querySelector('#revisionDiffBody pre')).toHaveTextContent('- Old title');
    expect(document.querySelector('#revisionDiffBody pre')).toHaveTextContent('+ Rome trip');
    await userEvent.click(screen.getByRole('button', { name: 'Close' }));
    expect(document.getElementById('revision-diff-modal')).toBeNull();
  });

  it('says a revision matches the entry when nothing differs', async () => {
    server.use(http.get(`${API}/weblogs/:handle/entries/:id/revisions/:rid`, () =>
      HttpResponse.json({ id: 'r1', title: 'Rome trip', summary: '', text: 'same', diff: '' })));
    open('/weblogs/alpha/entries/e1');
    await ready();
    await userEvent.click((await screen.findAllByRole('button', { name: 'Compare' }))[0] as HTMLElement);
    expect(await screen.findByText('This revision matches the entry as it is now.')).toHaveClass('revision-diff-same');
  });

  it('says so in the modal when the comparison cannot be made', async () => {
    server.use(http.get(`${API}/weblogs/:handle/entries/:id/revisions/:rid`, () => problem(500, 'server.error', 'no')));
    open('/weblogs/alpha/entries/e1');
    await ready();
    await userEvent.click((await screen.findAllByRole('button', { name: 'Compare' }))[0] as HTMLElement);
    expect(await screen.findByText('Preview could not be rendered.')).toBeInTheDocument();
  });

  it('restores a revision into the form and says the replaced version is itself a revision', async () => {
    open('/weblogs/alpha/entries/e1');
    await ready();
    await userEvent.click((await screen.findAllByRole('button', { name: 'Restore' }))[0] as HTMLElement);
    expect(await screen.findByText(/Restored\. The version you replaced is now itself a revision/)).toBeInTheDocument();
    expect(lastRequest('POST')?.path).toBe('/weblogs/alpha/entries/e1/revisions/r1/restore');
    expect(lastRequest('POST')?.body).toEqual({ expectedContentHash: 'h1' });
    expect(screen.getByRole('textbox', { name: 'Title' })).toHaveValue('Old title');
    expect(cm().state.doc.toString()).toBe('old');
  });

  it('asks before a restore replaces unsaved edits, and touches nothing until the author agrees', async () => {
    open('/weblogs/alpha/entries/e1');
    await ready();
    await typeInEditor(' unsaved');
    await userEvent.click((await screen.findAllByRole('button', { name: 'Restore' }))[0] as HTMLElement);
    const dialog = await screen.findByRole('dialog');
    expect(dialog).toHaveTextContent('Your unsaved changes in the editor will be replaced by this revision.');
    expect(state.requests.filter((r) => r.method === 'POST')).toEqual([]);
    expect(cm().state.doc.toString()).toBe('Hello **Rome** unsaved');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Cancel' }));
    expect(screen.queryByRole('dialog')).toBeNull();
    expect(state.requests.filter((r) => r.method === 'POST')).toEqual([]);
    await userEvent.click((await screen.findAllByRole('button', { name: 'Restore' }))[0] as HTMLElement);
    await userEvent.click(within(await screen.findByRole('dialog')).getByRole('button', { name: 'Restore' }));
    expect(await screen.findByText(/Restored\. The version you replaced is now itself a revision/)).toBeInTheDocument();
    expect(cm().state.doc.toString()).toBe('old');
  });

  it('a restore refused as stale never offers Save mine anyway, so a published entry is never sent as a draft', async () => {
    state.entry['status'] = 'PUBLISHED';
    server.use(http.post(`${API}/weblogs/:handle/entries/:id/revisions/:rid/restore`, () =>
      HttpResponse.json({ status: 409, code: 'entry.changed', detail: 'The entry changed.', currentContentHash: 'h9' },
        { status: 409, headers: { 'Content-Type': 'application/problem+json' } })));
    open('/weblogs/alpha/entries/e1');
    await ready();
    await userEvent.click((await screen.findAllByRole('button', { name: 'Restore' }))[0] as HTMLElement);
    expect(await screen.findByRole('alert')).toHaveTextContent('The entry changed.');
    expect(screen.queryByRole('button', { name: 'Save mine anyway' })).toBeNull();
    expect(state.requests.filter((r) => r.method === 'PATCH')).toEqual([]);
  });

  it('keeps and releases a revision', async () => {
    open('/weblogs/alpha/entries/e1');
    await ready();
    await userEvent.click((await screen.findAllByRole('button', { name: 'Keep' }))[0] as HTMLElement);
    expect(await screen.findByText('Revision kept. No retention limit will remove it.')).toBeInTheDocument();
    expect(lastRequest('POST')?.path).toBe('/weblogs/alpha/entries/e1/revisions/r1/keep');
    await userEvent.click(screen.getByRole('button', { name: 'Release' }));
    expect(await screen.findByText('Revision released. The ordinary limits apply to it again.')).toBeInTheDocument();
    expect(lastRequest('POST')?.path).toBe('/weblogs/alpha/entries/e1/revisions/r2/unkeep');
  });

  it('shows a refused restore and a refused keep in place', async () => {
    server.use(
      http.post(`${API}/weblogs/:handle/entries/:id/revisions/:rid/restore`, () => problem(409, 'entry.changed', 'The entry changed.')),
      http.post(`${API}/weblogs/:handle/entries/:id/revisions/:rid/keep`, () => problem(409, 'revision.keepLimit', 'One item can have at most 10 kept revisions. Release one first.'))
    );
    open('/weblogs/alpha/entries/e1');
    await ready();
    await userEvent.click((await screen.findAllByRole('button', { name: 'Restore' }))[0] as HTMLElement);
    expect(await screen.findByRole('alert')).toHaveTextContent('The entry changed.');
    await userEvent.click(screen.getAllByRole('button', { name: 'Keep' })[0] as HTMLElement);
    await waitFor(() => { expect(screen.getByRole('alert')).toHaveTextContent('at most 10 kept revisions'); });
  });
});

describe('send as newsletter', () => {
  beforeEach(() => { state.entry['status'] = 'PUBLISHED'; });

  it('asks first, then sends once and shows the campaign message and the sent date', async () => {
    open('/weblogs/alpha/entries/e1');
    await ready();
    expect(document.getElementById('newsletterCard')).toHaveClass('editor-rail-extra');
    await click('Send as newsletter');
    const dialog = screen.getByRole('dialog');
    expect(dialog).toHaveTextContent('Send this entry to the list?');
    expect(dialog).toHaveTextContent('This emails every subscriber.');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Cancel' }));
    expect(state.requests).toHaveLength(0);
    await click('Send as newsletter');
    await userEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Send as newsletter' }));
    expect(await screen.findByText('Campaign created and sending.')).toBeInTheDocument();
    expect(lastRequest('POST')?.path).toBe('/weblogs/alpha/entries/e1/send-newsletter');
    expect(screen.queryByRole('dialog')).toBeNull();
    expect(document.getElementById('newsletterSentAt')).toHaveTextContent('Sent as newsletter 2026-03-01 11:00.');
    expect(screen.queryByRole('button', { name: 'Send as newsletter' })).toBeNull();
  });

  it('shows an entry already sent without a button', async () => {
    state.entry['newsletterSentAt'] = '2026-02-01T10:00:00Z';
    open('/weblogs/alpha/entries/e1');
    await ready();
    expect(document.getElementById('newsletterSentAt')).toHaveTextContent('Sent as newsletter 2026-02-01 11:00.');
    expect(screen.queryByRole('button', { name: 'Send as newsletter' })).toBeNull();
  });

  it('points to the weblog settings when no list is set', async () => {
    (state.weblog as { newsletterListUuid?: string }).newsletterListUuid = '';
    open('/weblogs/alpha/entries/e1');
    await ready();
    expect(document.getElementById('newsletterNoList')).toHaveTextContent('Set a newsletter list UUID in Weblog Settings first.');
    expect(screen.getByRole('link', { name: 'Open weblog settings' }))
      .toHaveAttribute('href', '/weblogs/alpha/settings');
  });

  it('is not offered for an unpublished entry', async () => {
    state.entry['status'] = 'DRAFT';
    open('/weblogs/alpha/entries/e1');
    await ready();
    expect(document.getElementById('newsletterCard')).toBeNull();
  });

  it('shows a refused send in place and closes the confirmation', async () => {
    server.use(http.post(`${API}/weblogs/:handle/entries/:id/send-newsletter`, () =>
      problem(409, 'newsletter.sendFailed', 'Sending failed: list gone. Nothing was stamped; you can retry.')));
    open('/weblogs/alpha/entries/e1');
    await ready();
    await click('Send as newsletter');
    await userEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Send as newsletter' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('Sending failed: list gone.');
    expect(screen.queryByRole('dialog')).toBeNull();
    expect(screen.getByRole('button', { name: 'Send as newsletter' })).toBeInTheDocument();
  });
});

describe('new posts emailed automatically', () => {
  const card = () => document.getElementById('newsletterCard');
  beforeEach(() => {
    state.entry['status'] = 'PUBLISHED';
    (state.weblog as { newsletterAuto?: boolean }).newsletterAuto = true;
  });

  it('says before publishing that subscribers will be emailed, with nothing to press', async () => {
    Object.assign(state.entry, { status: 'DRAFT', pubTime: undefined });
    open('/weblogs/alpha/entries/e1');
    await ready();
    expect(card()).toHaveTextContent('Subscribers are emailed about an hour after this post is published.');
    expect(within(card() as HTMLElement).queryAllByRole('button')).toHaveLength(0);
  });

  it('says it for a new post too', async () => {
    open('/weblogs/alpha/entries/new');
    await screen.findByLabelText('Title');
    expect(card()).toHaveTextContent('about an hour after this post is published');
  });

  it('says nothing before publishing a post that was emailed already', async () => {
    Object.assign(state.entry, { status: 'DRAFT', newsletterSentAt: '2026-02-01T10:00:00Z' });
    open('/weblogs/alpha/entries/e1');
    await ready();
    expect(card()).toBeNull();
  });

  it('shows when a published post goes out, and keeps it from being emailed on request', async () => {
    state.entry['newsletterAuto'] = { state: 'WAITING', at: '2026-03-01T10:00:00Z' };
    open('/weblogs/alpha/entries/e1');
    await ready();
    expect(card()).toHaveTextContent('Subscribers are emailed 2026-03-01 11:00.');
    expect(screen.queryByRole('button', { name: 'Send as newsletter' })).toBeNull();
    await click("Don't email this post");
    expect(await screen.findByText('This post is not emailed automatically.')).toBeInTheDocument();
    expect(lastRequest('POST')?.path).toBe('/weblogs/alpha/entries/e1/cancel-newsletter');
    expect(screen.queryByRole('button', { name: "Don't email this post" })).toBeNull();
    expect(screen.getByRole('button', { name: 'Send as newsletter' })).toBeInTheDocument();
  });

  it('sends a waiting post now, after the same confirmation', async () => {
    state.entry['newsletterAuto'] = { state: 'WAITING', at: '2026-03-01T10:00:00Z' };
    open('/weblogs/alpha/entries/e1');
    await ready();
    await click('Send now');
    await userEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Send as newsletter' }));
    expect(await screen.findByText('Campaign created and sending.')).toBeInTheDocument();
    expect(lastRequest('POST')?.path).toBe('/weblogs/alpha/entries/e1/send-newsletter');
  });

  it('says a failed try is repeated, and when', async () => {
    state.entry['newsletterAuto'] = { state: 'RETRYING', at: '2026-03-01T10:05:00Z' };
    open('/weblogs/alpha/entries/e1');
    await ready();
    expect(card()).toHaveTextContent('The email could not be sent. It is tried again 2026-03-01 11:05.');
    expect(screen.getByRole('button', { name: "Don't email this post" })).toBeInTheDocument();
  });

  it.each([
    ['FAILED', 'it is not tried again'],
    ['LIMITED', 'as many posts as it may in a day'],
    ['CANCELLED', 'not emailed automatically']
  ])('says why nothing goes out and leaves sending to a person: %s', async (mailing, words) => {
    state.entry['newsletterAuto'] = { state: mailing };
    open('/weblogs/alpha/entries/e1');
    await ready();
    expect(card()).toHaveTextContent(words);
    expect(screen.getByRole('button', { name: 'Send as newsletter' })).toBeInTheDocument();
  });

  it('still says a draft kept from being emailed stays so', async () => {
    Object.assign(state.entry, { status: 'DRAFT', newsletterAuto: { state: 'CANCELLED' } });
    open('/weblogs/alpha/entries/e1');
    await ready();
    expect(card()).toHaveTextContent('This post is not emailed automatically.');
    expect(within(card() as HTMLElement).queryAllByRole('button')).toHaveLength(0);
  });

  it('does not promise an email for a date the server would not count as new', async () => {
    Object.assign(state.entry, { status: 'DRAFT', pubTime: '2026-03-01T08:30:00Z' });
    open('/weblogs/alpha/entries/e1');
    await ready();
    expect(card()).toHaveTextContent('not emailed about this post, because of its date');
  });

  it('keeps the text it read, so a save after cancelling still finds out that someone changed it', async () => {
    state.entry['newsletterAuto'] = { state: 'WAITING', at: '2026-03-01T10:00:00Z' };
    server.use(http.post(`${API}/weblogs/:handle/entries/:id/cancel-newsletter`, () =>
      HttpResponse.json({ ...state.entry, text: 'Theirs', contentHash: 'theirs', newsletterAuto: { state: 'CANCELLED' } })));
    open('/weblogs/alpha/entries/e1');
    await ready();
    await click("Don't email this post");
    await screen.findByText('This post is not emailed automatically.');
    expect(screen.getByRole('button', { name: 'Send as newsletter' })).toHaveFocus();
    await userEvent.type(screen.getByDisplayValue('Rome trip'), '!');
    await click('Update');
    await waitFor(() => { expect(lastRequest('PATCH')?.body).toMatchObject({ expectedContentHash: 'h1' }); });
  });

  it('lets a contributor see how it stands, without buttons that would be refused', async () => {
    (state.me as { weblogs: object[] }).weblogs = [{ handle: 'alpha', name: 'Alpha Blog', permission: 'EDIT_DRAFT' }];
    state.entry['newsletterAuto'] = { state: 'WAITING', at: '2026-03-01T10:00:00Z' };
    open('/weblogs/alpha/entries/e1');
    await ready();
    expect(card()).toHaveTextContent('Subscribers are emailed 2026-03-01 11:00.');
    expect(within(card() as HTMLElement).queryAllByRole('button')).toHaveLength(0);
  });

  it('says it was sent when the email went while the editor was open', async () => {
    state.entry['newsletterAuto'] = { state: 'WAITING', at: '2026-03-01T10:00:00Z' };
    server.use(http.post(`${API}/weblogs/:handle/entries/:id/cancel-newsletter`, () => {
      delete state.entry['newsletterAuto'];
      state.entry['newsletterSentAt'] = '2026-03-01T10:00:00Z';
      return problem(409, 'newsletter.notWaiting', 'No automatic email is waiting for this entry.');
    }));
    open('/weblogs/alpha/entries/e1');
    await ready();
    await click("Don't email this post");
    expect(await screen.findByRole('alert')).toHaveTextContent('No automatic email is waiting');
    expect(document.getElementById('newsletterSentAt')).toHaveTextContent('Sent as newsletter 2026-03-01 11:00.');
  });

  it('shows a refused cancel', async () => {
    state.entry['newsletterAuto'] = { state: 'WAITING', at: '2026-03-01T10:00:00Z' };
    server.use(http.post(`${API}/weblogs/:handle/entries/:id/cancel-newsletter`, () =>
      problem(409, 'newsletter.notWaiting', 'No automatic email is waiting for this entry.')));
    open('/weblogs/alpha/entries/e1');
    await ready();
    await click("Don't email this post");
    expect(await screen.findByRole('alert')).toHaveTextContent('No automatic email is waiting');
  });
});

describe('delete (move to the Trash)', () => {
  it('asks, names the entry, moves it to the trash and goes to the entries list with the removed flash', async () => {
    const { router } = open('/weblogs/alpha/entries/e1');
    await ready();
    await click(/Delete entry/);
    const dialog = screen.getByRole('dialog');
    expect(dialog).toHaveTextContent('Rome trip');
    expect(dialog).toHaveTextContent('This entry goes to the Trash.');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Cancel' }));
    expect(state.requests).toHaveLength(0);
    await click(/Delete entry/);
    await userEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: /Move to Trash/i }));
    await waitFor(() => { expect(router.state.location.pathname).toBe('/weblogs/alpha/entries'); });
    // The one flash channel: router state {message}, shown above the list by the frame.
    expect(router.state.location.state).toEqual({ message: 'Entry "Rome trip" moved to Trash. It can be restored from there.' });
    expect(lastRequest('DELETE')?.path).toBe('/weblogs/alpha/entries/e1');
  });

  it('refreshes the menu counts after moving an entry to the trash', async () => {
    open('/weblogs/alpha/entries/e1');
    await ready();
    await waitFor(() => { expect(state.menuReads).toBe(1); });
    await click(/Delete entry/);
    await userEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: /Move to Trash/i }));
    await waitFor(() => { expect(state.menuReads).toBeGreaterThanOrEqual(2); });
  });

  it('shows a refused delete in place and keeps the editor', async () => {
    server.use(http.delete(`${API}/weblogs/:handle/entries/:id`, () => problem(409, 'entry.alreadyTrashed', 'Already in the trash.')));
    const { router } = open('/weblogs/alpha/entries/e1');
    await ready();
    await click(/Delete entry/);
    await userEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: /Move to Trash/i }));
    expect(await screen.findByRole('alert')).toHaveTextContent('Already in the trash.');
    expect(router.state.location.pathname).toBe('/weblogs/alpha/entries/e1');
  });
});

describe('trashed entries', () => {
  it('are sent to the Trash, not edited', async () => {
    state.entry['status'] = 'TRASHED';
    const { router } = open('/weblogs/alpha/entries/e1');
    await waitFor(() => { expect(router.state.location.pathname).toBe('/weblogs/alpha/trash'); });
    expect(screen.queryByRole('textbox', { name: 'Title' })).toBeNull();
  });
});

describe('new entry from media (?mediaId=)', () => {
  it('seeds the text with an [image] shortcode per image and a [file] shortcode for another file, skipping what is not found', async () => {
    open('/weblogs/alpha/entries/new?mediaId=img1&mediaId=gone&mediaId=doc1');
    await screen.findByLabelText('Category');
    expect(cm().state.doc.toString()).toBe('[image id="img1"]\n\n[file id="doc1"]');
  });

  it('seeds a [video] and an [audio] shortcode for those files and leaves a captions file out', async () => {
    const files: Record<string, { name: string; contentType: string }> = {
      v1: { name: 'clip.mp4', contentType: 'video/mp4' }, a1: { name: 'song.mp3', contentType: 'audio/mpeg' },
      c1: { name: 'de.vtt', contentType: 'text/vtt' }
    };
    server.use(http.get(`${API}/weblogs/:handle/media/:id`, ({ params }) => HttpResponse.json({
      id: params['id'], length: 1, url: 'https://x/m', ...files[String(params['id'])] })));
    open('/weblogs/alpha/entries/new?mediaId=v1&mediaId=c1&mediaId=a1');
    await screen.findByLabelText('Category');
    expect(cm().state.doc.toString()).toBe('[video id="v1"]\n\n[audio id="a1"]');
  });

  it('shows another failure of the lookup rather than an empty editor', async () => {
    server.use(http.get(`${API}/weblogs/:handle/media/:id`, () => HttpResponse.error()));
    open('/weblogs/alpha/entries/new?mediaId=img1');
    await waitFor(() => { expect(document.getElementById('errors')).not.toBeNull(); }, { timeout: 4000 });
    expect(screen.queryByLabelText('Category')).toBeNull();
  });
});

describe('units', () => {
  it('diffLines drops the file header and blank lines but keeps hunks', () => {
    expect(diffLines('--- a\n+++ b\n@@ -1 +1 @@\n-x\n+y\n context\n')).toEqual(['@@ -1 +1 @@', '-x', '+y', ' context']);
  });

  it('lists the shortcodes the registry registers, with the labels and snippets its handlers declare', () => {
    const dir = '../src/main/java/com/wikantik/pressroom/business/shortcodes';
    const declared = new Map<string, { label: string; chooser: boolean }>();
    for (const file of readdirSync(dir).filter((f) => f.endsWith('Shortcode.java'))) {
      const source = readFileSync(`${dir}/${file}`, 'utf8');
      const m = /ShortcodeCard\s*\.\s*(snippet|mediaChooser)\(\s*"(\w+)"\s*,\s*"([\w.]+)"/.exec(source);
      if (m !== null) {
        declared.set(m[2] ?? '', { label: m[3] ?? '', chooser: m[1] === 'mediaChooser' });
      }
    }
    expect([...declared.keys()].sort()).toEqual(SHORTCODE_CARDS.map((c) => c.name).sort());
    for (const card of SHORTCODE_CARDS) {
      expect(declared.get(card.name)).toEqual({ label: card.labelKey, chooser: card.usesMediaChooser });
    }
  });

  it('mirrors SeoLimits', () => {
    const java = readFileSync('../src/main/java/com/wikantik/pressroom/business/seo/SeoLimits.java', 'utf8');
    const constant = (name: string) => Number(new RegExp(`${name}\\s*=\\s*(\\d+)`).exec(java)?.[1]);
    expect([SEO_TITLE_MAX, SEO_DESCRIPTION_MAX, SEO_DESCRIPTION_MIN])
      .toEqual([constant('TITLE_MAX'), constant('DESCRIPTION_MAX'), constant('DESCRIPTION_MIN')]);
  });
});
