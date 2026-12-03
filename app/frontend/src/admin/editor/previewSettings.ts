/** Where the preview sits, and how wide a device it pretends to be. Kept per install in localStorage. */
export type PreviewPlace = 'off' | 'side' | 'full';
/** Fit lays the page out at the pane's own width, 1:1; Phone and Desktop are fixed device widths, scaled down to the pane. */
export type PreviewWidth = 'fit' | 'phone' | 'desktop';

export interface PreviewSettings {
  place: PreviewPlace;
  width: PreviewWidth;
}

/** The CSS pixel widths the preview lays the page out at; Fit has none, it takes the pane's. */
export const DEVICE_WIDTH: Record<Exclude<PreviewWidth, 'fit'>, number> = { phone: 390, desktop: 1280 };

const DEFAULTS: PreviewSettings = { place: 'off', width: 'fit' };
const OLD_MODE_TO_PLACE: Record<string, PreviewPlace> = { write: 'off', split: 'side', preview: 'full' };

const newKey = (contextPath: string) => `pressroom.editor.preview.v2:${contextPath}`;
const oldKey = (contextPath: string) => `pressroom.editor.mode.v1:${contextPath}`;

const isPlace = (v: unknown): v is PreviewPlace => v === 'off' || v === 'side' || v === 'full';
const isWidth = (v: unknown): v is PreviewWidth => v === 'fit' || v === 'phone' || v === 'desktop';

/** The stored settings; the pre-v2 write/split/preview mode migrates to off/side/full. Anything unreadable gives the defaults. */
export function readPreviewSettings(storage: Storage, contextPath: string): PreviewSettings {
  try {
    const stored = storage.getItem(newKey(contextPath));
    if (stored !== null) {
      const parsed: unknown = JSON.parse(stored);
      if (typeof parsed === 'object' && parsed !== null) {
        const { place, width } = parsed as Record<string, unknown>;
        return { place: isPlace(place) ? place : DEFAULTS.place, width: isWidth(width) ? width : DEFAULTS.width };
      }
      return DEFAULTS;
    }
    const old = storage.getItem(oldKey(contextPath));
    return { place: (old === null ? undefined : OLD_MODE_TO_PLACE[old]) ?? DEFAULTS.place, width: DEFAULTS.width };
  } catch {
    return DEFAULTS;
  }
}

export function writePreviewSettings(storage: Storage, contextPath: string, settings: PreviewSettings): void {
  try {
    storage.setItem(newKey(contextPath), JSON.stringify(settings));
  } catch {
    /* storage unavailable: the choice simply does not persist */
  }
}
