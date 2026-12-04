import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { APP_DRAFT_PREFIX } from '../../../../src/admin/session/drafts';
import { cm, lastRequest, offerRich, open, resetState, restoreWindow, server, state } from '../harness';

beforeAll(() => { server.listen({ onUnhandledFrame: 'error' }); });
afterEach(() => { server.resetHandlers(); restoreWindow(); });
afterAll(() => { server.close(); });
beforeEach(() => { resetState(); window.localStorage.clear(); });

type Seam = { pressroomGetEntryText: () => string; pressroomSetEntryText: (text: string) => void };
const seam = () => window as unknown as Seam;
const ready = () => screen.findByDisplayValue('Rome trip');
const cards = () => document.querySelectorAll('.rich-card');
const key = `${APP_DRAFT_PREFIX}jake:alpha:e1`;

describe('the page seams in Rich, the default', () => {
  it('pressroomSetEntryText replaces the text and its blocks become cards', async () => {
    offerRich();
    open('/weblogs/alpha/entries/e1');
    await ready();
    expect(document.getElementById('editorSurface')).toHaveAttribute('data-write-mode', 'rich');
    expect(cards()).toHaveLength(0);
    await act(async () => { seam().pressroomSetEntryText('Intro\n\n[contact]\n\n[hero]\nHi\n[/hero]\n'); });
    expect(cards()).toHaveLength(2);
    expect(document.querySelector('.rich-card[data-block="hero"]')).not.toBeNull();
  });

  it('pressroomGetEntryText returns the shortcode text', async () => {
    state.entry['text'] = 'Intro\n\n[cta label="Go" href="/go"]\n\nAfter\n';
    offerRich();
    open('/weblogs/alpha/entries/e1');
    await ready();
    expect(cards()).toHaveLength(1);
    expect(seam().pressroomGetEntryText()).toBe('Intro\n\n[cta label="Go" href="/go"]\n\nAfter\n');
  });

  it('an unsaved draft restored into Rich shows its cards and saves byte for byte', async () => {
    const text = 'Draft intro\n\n[cta label="Go" href="/go"]\n\n[section tone="soft"]\n[contact]\n[/section]\n\nEnd  \n';
    const snapshot = { title: 'Rome, drafted', text, summary: 'S', category: 'Food', tags: 'x', pubTime: '', pinned: false,
      strand: '', pinnedToMain: false, metaTitle: '', searchDescription: '', canonicalUrl: '', noindex: false, commentsClosed: false,
      jsonLdType: 'BLOG_POSTING', geoLatitude: '', geoLongitude: '', eventStart: '', eventEnd: '', eventLocation: '',
      featuredImageId: '', ogImageId: '', locale: 'en_US' };
    window.localStorage.setItem(key, JSON.stringify({ text: JSON.stringify(snapshot), at: Date.now() }));
    offerRich();
    open('/weblogs/alpha/entries/e1');
    await ready();
    await userEvent.click(within(document.getElementById('draftRecoveryBar') as HTMLElement).getByRole('button', { name: 'Restore' }));
    expect(cm().state.doc.toString()).toBe(text);
    expect(cards().length).toBeGreaterThanOrEqual(2);
    await userEvent.click(screen.getByRole('button', { name: 'Save draft' }));
    await waitFor(() => { expect(lastRequest('PATCH')).toBeDefined(); });
    expect((lastRequest('PATCH')?.body as { text: string }).text).toBe(text);
  });
});
