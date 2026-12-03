import { describe, expect, it } from 'vitest';
import { fitBox, frameBox } from '../../../src/admin/editor/previewScale';

describe('frameBox', () => {
  it('desktop in a 640px pane scales to 0.5', () => {
    expect(frameBox(1280, 640, 500)).toEqual({ scale: 0.5, left: 0, frameHeight: 1000 });
  });

  it('phone in a 640px pane is 1:1 and centred', () => {
    expect(frameBox(390, 640, 500)).toEqual({ scale: 1, left: 125, frameHeight: 500 });
  });

  it('phone in a 300px pane scales down', () => {
    expect(frameBox(390, 300, 500)).toEqual({ scale: 300 / 390, left: 0, frameHeight: 500 / (300 / 390) });
  });

  it('a zero-width pane gives scale 0 without dividing by zero or NaN', () => {
    const box = frameBox(1280, 0, 500);
    expect(box.scale).toBe(0);
    expect(Number.isFinite(box.left)).toBe(true);
    expect(Number.isFinite(box.frameHeight)).toBe(true);
  });
});

describe('fitBox', () => {
  it('is the pane itself, 1:1, with no margin', () => {
    expect(fitBox(640, 500)).toEqual({ width: 640, scale: 1, left: 0, frameHeight: 500 });
    expect(fitBox(333, 500).width).toBe(333);
  });

  it('a pane not yet measured gives a zero-width frame without NaN or infinity', () => {
    const box = fitBox(0, 0);
    expect(box).toEqual({ width: 0, scale: 1, left: 0, frameHeight: 0 });
    expect(Object.values(box).every(Number.isFinite)).toBe(true);
  });
});
