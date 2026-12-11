import { copyText } from '../../../src/admin/lib/clipboard';

const setClipboard = (value: unknown) => { Object.defineProperty(navigator, 'clipboard', { value, configurable: true }); };
afterEach(() => { setClipboard(undefined); vi.restoreAllMocks(); });

describe('copyText', () => {
  it('uses the async clipboard when there is one', async () => {
    const writeText = vi.fn(() => Promise.resolve());
    setClipboard({ writeText });
    expect(await copyText('secret')).toBe(true);
    expect(writeText).toHaveBeenCalledWith('secret');
  });

  it('falls back to the copy command where there is no async clipboard (plain http on a LAN host), leaving no textarea behind', async () => {
    setClipboard(undefined);
    let copied = '';
    document.execCommand = vi.fn(() => { copied = (document.querySelector('textarea') as HTMLTextAreaElement).value; return true; });
    expect(await copyText('once only')).toBe(true);
    expect(copied).toBe('once only');
    expect(document.querySelector('textarea')).toBeNull();
  });

  it('falls back when the clipboard refuses, and says false when nothing can copy', async () => {
    setClipboard({ writeText: () => Promise.reject(new Error('NotAllowedError')) });
    document.execCommand = vi.fn(() => true);
    expect(await copyText('a')).toBe(true);
    document.execCommand = vi.fn(() => false);
    expect(await copyText('a')).toBe(false);
    document.execCommand = vi.fn(() => { throw new Error('no'); });
    expect(await copyText('a')).toBe(false);
  });
});
