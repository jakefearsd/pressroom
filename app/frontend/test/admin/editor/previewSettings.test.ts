import { describe, expect, it } from 'vitest';
import { DEVICE_WIDTH, readPreviewSettings, writePreviewSettings } from '../../../src/admin/editor/previewSettings';

const CTX = 'http://pressroom.test/pressroom';
const NEW_KEY = `pressroom.editor.preview.v2:${CTX}`;
const OLD_KEY = `pressroom.editor.mode.v1:${CTX}`;

function memory(initial: Record<string, string> = {}): Storage {
  const data = new Map(Object.entries(initial));
  return {
    get length() { return data.size; },
    clear: () => { data.clear(); },
    getItem: (k: string) => data.get(k) ?? null,
    key: (i: number) => [...data.keys()][i] ?? null,
    removeItem: (k: string) => { data.delete(k); },
    setItem: (k: string, v: string) => { data.set(k, v); }
  };
}

describe('previewSettings', () => {
  it('defaults are off and fit', () => {
    expect(readPreviewSettings(memory(), CTX)).toEqual({ place: 'off', width: 'fit' });
  });

  it('the device widths are exactly 390 and 1280', () => {
    expect(DEVICE_WIDTH).toEqual({ phone: 390, desktop: 1280 });
  });

  it('the old mode migrates', () => {
    for (const [old, place] of [['write', 'off'], ['split', 'side'], ['preview', 'full']] as const) {
      expect(readPreviewSettings(memory({ [OLD_KEY]: old }), CTX)).toEqual({ place, width: 'fit' });
    }
  });

  it('the new key wins over the old', () => {
    const s = memory({ [OLD_KEY]: 'preview', [NEW_KEY]: JSON.stringify({ place: 'side', width: 'phone' }) });
    expect(readPreviewSettings(s, CTX)).toEqual({ place: 'side', width: 'phone' });
  });

  it('a written setting reads back', () => {
    const s = memory();
    writePreviewSettings(s, CTX, { place: 'full', width: 'phone' });
    expect(s.getItem(NEW_KEY)).toBe('{"place":"full","width":"phone"}');
    expect(readPreviewSettings(s, CTX)).toEqual({ place: 'full', width: 'phone' });
  });

  it('every width reads back as itself, fit included', () => {
    for (const width of ['fit', 'phone', 'desktop'] as const) {
      const s = memory();
      writePreviewSettings(s, CTX, { place: 'side', width });
      expect(readPreviewSettings(s, CTX)).toEqual({ place: 'side', width });
    }
    expect(readPreviewSettings(memory({ [NEW_KEY]: '{"place":"side","width":"fit"}' }), CTX).width).toBe('fit');
  });

  it('a corrupt or unknown value falls back to the defaults', () => {
    const off = { place: 'off', width: 'fit' };
    expect(readPreviewSettings(memory({ [NEW_KEY]: '{not json' }), CTX)).toEqual(off);
    expect(readPreviewSettings(memory({ [NEW_KEY]: 'null' }), CTX)).toEqual(off);
    expect(readPreviewSettings(memory({ [NEW_KEY]: JSON.stringify({ place: 'wide', width: 'tablet' }) }), CTX)).toEqual(off);
    expect(readPreviewSettings(memory({ [NEW_KEY]: JSON.stringify({ place: 'side', width: 'tablet' }) }), CTX))
      .toEqual({ place: 'side', width: 'fit' });
    expect(readPreviewSettings(memory({ [OLD_KEY]: 'sideways' }), CTX)).toEqual(off);
  });

  it('a storage that throws on read or write is tolerated', () => {
    const broken = {
      getItem: () => { throw new Error('denied'); },
      setItem: () => { throw new Error('denied'); }
    } as unknown as Storage;
    expect(readPreviewSettings(broken, CTX)).toEqual({ place: 'off', width: 'fit' });
    expect(() => { writePreviewSettings(broken, CTX, { place: 'side', width: 'desktop' }); }).not.toThrow();
  });
});
