/** scale is min(1, paneWidth / deviceWidth); left centres the scaled frame; height is the unscaled frame height that fills paneHeight. */
export function frameBox(deviceWidth: number, paneWidth: number, paneHeight: number): { scale: number; left: number; frameHeight: number } {
  const scale = Math.max(0, Math.min(1, paneWidth / deviceWidth));
  if (scale === 0) {
    return { scale: 0, left: 0, frameHeight: paneHeight };
  }
  return { scale, left: Math.max(0, (paneWidth - deviceWidth * scale) / 2), frameHeight: paneHeight / scale };
}

/** Fit: the frame is the pane's own size, drawn 1:1. A pane not yet measured (width 0) gives a zero-width frame, never NaN. */
export function fitBox(paneWidth: number, paneHeight: number): { width: number; scale: number; left: number; frameHeight: number } {
  return { width: Math.max(0, paneWidth), scale: 1, left: 0, frameHeight: Math.max(0, paneHeight) };
}
