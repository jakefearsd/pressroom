import { act, fireEvent, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { undo } from '@codemirror/commands';
import {
  DEFAULT_WRITE_MODE, readWriteMode, richAvailable, RICH_MIN_WIDTH, writeWriteMode, WRITE_MODE_KEY_PREFIX
} from '../../../../src/admin/editor/rich/writeModeSetting';
import { cm, offerRich, open, resetState, restoreWindow, server, state, titleField } from '../harness';

beforeAll(() => { server.listen({ onUnhandledFrame: 'error' }); });
afterEach(() => { server.resetHandlers(); restoreWindow(); vi.restoreAllMocks(); });
afterAll(() => { server.close(); });
beforeEach(() => { resetState(); window.localStorage.clear(); });

const CONTEXT = 'http://pressroom.test/pressroom';
const KEY = `${WRITE_MODE_KEY_PREFIX}${CONTEXT}`;
const surface = () => document.getElementById('editorSurface') as HTMLElement;
const mode = () => surface().getAttribute('data-write-mode');
const control = () => document.getElementById('editorWriteMode');
const choose = (name: 'Rich' | 'Source') => userEvent.click(screen.getByRole('radio', { name }));
const ready = () => screen.findByDisplayValue('Rome trip');
const setDoc = (text: string, anchor = text.length) => act(async () => {
  cm().dispatch({ changes: { from: 0, to: cm().state.doc.length, insert: text }, selection: { anchor } });
});

describe('the stored write mode', () => {
  it('reads what was stored under the install key and gives the default for anything else', () => {
    const storage = window.localStorage;
    expect(DEFAULT_WRITE_MODE).toBe('rich');
    expect(readWriteMode(storage, CONTEXT)).toBe(DEFAULT_WRITE_MODE);
    storage.setItem(KEY, 'rich');
    expect(readWriteMode(storage, CONTEXT)).toBe('rich');
    storage.setItem(KEY, 'source');
    expect(readWriteMode(storage, CONTEXT)).toBe('source');
    storage.setItem(KEY, '{"mode":"rich"}');
    expect(readWriteMode(storage, CONTEXT)).toBe(DEFAULT_WRITE_MODE);
    expect(readWriteMode(storage, '/other')).toBe(DEFAULT_WRITE_MODE);
  });

  it('tolerates a storage that throws', () => {
    const throwing = { getItem: () => { throw new Error('denied'); }, setItem: () => { throw new Error('denied'); } } as unknown as Storage;
    expect(readWriteMode(throwing, CONTEXT)).toBe(DEFAULT_WRITE_MODE);
    expect(() => { writeWriteMode(throwing, CONTEXT, 'rich'); }).not.toThrow();
  });

  it('is offered with a fine pointer and at least RICH_MIN_WIDTH, and not without matchMedia', () => {
    const fine = (matches: boolean) => ({ matchMedia: () => ({ matches }), innerWidth: RICH_MIN_WIDTH });
    expect(richAvailable(fine(true))).toBe(true);
    expect(richAvailable({ ...fine(true), innerWidth: RICH_MIN_WIDTH - 1 })).toBe(false);
    expect(richAvailable(fine(false))).toBe(false);
    expect(richAvailable({ innerWidth: 2000 })).toBe(false);
  });
});

describe('the Rich | Source control on the surface', () => {
  it('at 700px or with a coarse pointer the editor is Source and the stored choice is untouched', async () => {
    window.localStorage.setItem(KEY, 'rich');
    const setItem = vi.spyOn(Storage.prototype, 'setItem');
    for (const options of [{ width: 700 }, { pointer: 'coarse' as const }]) {
      offerRich(options);
      const { unmount } = open('/weblogs/alpha/entries/e1');
      await ready();
      expect(control()).toBeNull();
      expect(mode()).toBe('source');
      expect(document.querySelector('.rich-card')).toBeNull();
      fireEvent.keyDown(titleField(), { key: 'e', ctrlKey: true });
      fireEvent.keyDown(cm().contentDOM, { key: 'e', ctrlKey: true });
      expect(mode()).toBe('source');
      expect(window.localStorage.getItem(KEY)).toBe('rich');
      unmount();
    }
    expect(setItem.mock.calls.filter(([key]) => key === KEY)).toEqual([]);
  });

  it('is not offered where matchMedia is missing (jsdom): Source, with no control', async () => {
    open('/weblogs/alpha/entries/e1');
    await ready();
    expect(control()).toBeNull();
    expect(mode()).toBe('source');
  });

  it('reads the stored choice, offers both, and a click stores the new one', async () => {
    window.localStorage.setItem(KEY, 'rich');
    offerRich();
    open('/weblogs/alpha/entries/e1');
    await ready();
    expect(control()).toHaveAttribute('role', 'radiogroup');
    expect(Array.from(control()?.querySelectorAll('button') ?? []).map((b) => b.getAttribute('data-value'))).toEqual(['rich', 'source']);
    expect(mode()).toBe('rich');
    expect(screen.getByRole('radio', { name: 'Rich' })).toHaveAttribute('aria-checked', 'true');
    await choose('Source');
    expect(mode()).toBe('source');
    expect(screen.getByRole('radio', { name: 'Source' })).toHaveAttribute('aria-checked', 'true');
    expect(screen.getByRole('radio', { name: 'Rich' })).toHaveAttribute('aria-checked', 'false');
    expect(window.localStorage.getItem(KEY)).toBe('source');
    await choose('Rich');
    expect(window.localStorage.getItem(KEY)).toBe('rich');
  });

  it('the default is Rich', async () => {
    offerRich();
    open('/weblogs/alpha/entries/e1');
    await ready();
    expect(mode()).toBe('rich');
    expect(screen.getByRole('radio', { name: 'Rich' })).toHaveAttribute('aria-checked', 'true');
  });

  it('an explicit stored Source keeps winning over the Rich default', async () => {
    window.localStorage.setItem(KEY, 'source');
    state.entry['text'] = 'Intro\n\n[contact]\n';
    offerRich();
    open('/weblogs/alpha/entries/e1');
    await ready();
    expect(mode()).toBe('source');
    expect(document.querySelectorAll('.rich-card')).toHaveLength(0);
  });

  it('starts in the default mode when nothing is stored, and does not write the default back', async () => {
    const setItem = vi.spyOn(Storage.prototype, 'setItem');
    offerRich();
    open('/weblogs/alpha/entries/e1');
    await ready();
    expect(mode()).toBe(DEFAULT_WRITE_MODE);
    expect(screen.getByRole('radio', { name: 'Rich' })).toHaveAttribute('aria-checked', 'true');
    expect(setItem.mock.calls.filter(([key]) => key === KEY)).toEqual([]);
  });

  it('gives the default for a corrupt value, and survives a storage that throws on write', async () => {
    window.localStorage.setItem(KEY, 'sideways');
    offerRich();
    open('/weblogs/alpha/entries/e1');
    await ready();
    expect(mode()).toBe(DEFAULT_WRITE_MODE);
    vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => { throw new Error('quota'); });
    await choose('Rich');
    expect(mode()).toBe('rich');
  });

  it('draws block shortcodes as cards in Rich and as text in Source', async () => {
    state.entry['text'] = 'Intro\n\n[contact]\n';
    window.localStorage.setItem(KEY, 'rich');
    offerRich();
    open('/weblogs/alpha/entries/e1');
    await ready();
    expect(document.querySelectorAll('.rich-card')).toHaveLength(1);
    await choose('Source');
    expect(document.querySelectorAll('.rich-card')).toHaveLength(0);
  });

  it('Mod-E toggles inside the editor and with focus in the title', async () => {
    offerRich();
    open('/weblogs/alpha/entries/e1');
    await ready();
    expect(mode()).toBe('rich');
    await userEvent.click(cm().contentDOM);
    await userEvent.keyboard('{Control>}e{/Control}');
    expect(mode()).toBe('source');
    expect(window.localStorage.getItem(KEY)).toBe('source');
    fireEvent.keyDown(titleField(), { key: 'e', ctrlKey: true });
    expect(mode()).toBe('rich');
    fireEvent.keyDown(titleField(), { key: 'E', metaKey: true });
    expect(mode()).toBe('source');
  });

  it('Ctrl+E does nothing inside an open dialog, and on a Mac only Cmd+E toggles (Ctrl+E is line end there) (review minor 9)', async () => {
    offerRich();
    open('/weblogs/alpha/entries/e1');
    await ready();
    expect(mode()).toBe('rich');
    await userEvent.click(screen.getByRole('button', { name: 'Insert' }));
    await userEvent.click(within(document.querySelector('#shortcodeInsertMenu .dropdown-menu') as HTMLElement).getByRole('menuitem', { name: 'Hero banner' }));
    const form = await screen.findByRole('dialog', { name: /Hero banner/ });
    fireEvent.keyDown(within(form).getAllByRole('textbox')[0] as HTMLElement, { key: 'e', ctrlKey: true });
    expect(mode()).toBe('rich');
    await userEvent.click(within(form).getByRole('button', { name: 'Cancel' }));
    const platform = vi.spyOn(navigator, 'platform', 'get').mockReturnValue('MacIntel');
    try {
      fireEvent.keyDown(titleField(), { key: 'e', ctrlKey: true });
      expect(mode()).toBe('rich');
      fireEvent.keyDown(titleField(), { key: 'e', metaKey: true });
      expect(mode()).toBe('source');
    } finally {
      platform.mockRestore();
    }
  });

  it('a toggle changes no text and keeps the caret', async () => {
    offerRich();
    open('/weblogs/alpha/entries/e1');
    await ready();
    await setDoc('One\n\n[contact]\n\nThree', 3);
    await choose('Rich');
    expect(cm().state.doc.toString()).toBe('One\n\n[contact]\n\nThree');
    expect(cm().state.selection.main.head).toBe(3);
    await choose('Source');
    expect(cm().state.doc.toString()).toBe('One\n\n[contact]\n\nThree');
    expect(cm().state.selection.main.head).toBe(3);
  });

  it('undo after a toggle undoes the last edit and leaves the mode', async () => {
    offerRich();
    open('/weblogs/alpha/entries/e1');
    await ready();
    await choose('Rich');
    await act(async () => { cm().dispatch({ changes: { from: cm().state.doc.length, insert: 'abc' }, userEvent: 'input.type' }); });
    expect(cm().state.doc.toString()).toBe('Hello **Rome**abc');
    await choose('Source');
    await act(async () => { undo(cm()); });
    expect(cm().state.doc.toString()).toBe('Hello **Rome**');
    expect(mode()).toBe('source');

    await act(async () => { cm().dispatch({ changes: { from: 0, insert: 'xyz' }, userEvent: 'input.type' }); });
    await choose('Rich');
    await act(async () => { undo(cm()); });
    expect(cm().state.doc.toString()).toBe('Hello **Rome**');
    expect(mode()).toBe('rich');
  });

  it('a resize while editing never flips the mode', async () => {
    window.localStorage.setItem(KEY, 'rich');
    offerRich();
    open('/weblogs/alpha/entries/e1');
    await ready();
    Object.defineProperty(window, 'innerWidth', { configurable: true, writable: true, value: 500 });
    fireEvent(window, new Event('resize'));
    expect(mode()).toBe('rich');
    expect(control()).not.toBeNull();
  });

  it('refuses the toggle while an IME is composing, so the control never shows a mode the editor is not in', async () => {
    offerRich();
    open('/weblogs/alpha/entries/e1');
    await ready();
    const view = cm();
    Object.defineProperty(view, 'composing', { configurable: true, get: () => true });
    await choose('Source');
    expect(mode()).toBe('rich');
    expect(screen.getByRole('radio', { name: 'Rich' })).toHaveAttribute('aria-checked', 'true');
    expect(window.localStorage.getItem(KEY)).toBeNull();
    fireEvent.keyDown(titleField(), { key: 'e', ctrlKey: true });
    expect(mode()).toBe('rich');
    Reflect.deleteProperty(view, 'composing');
    await choose('Source');
    expect(mode()).toBe('source');
  });
});
