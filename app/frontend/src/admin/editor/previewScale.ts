/** scale is min(1, paneWidth / deviceWidth); left centres the scaled frame; height is the unscaled frame height that fills paneHeight. */
export function frameBox(deviceWidth: number, paneWidth: number, paneHeight: number): { scale: number; left: number; frameHeight: number } {
  const scale = Math.max(0, Math.min(1, paneWidth / deviceWidth));
  if (scale === 0) {
    return { scale: 0, left: 0, frameHeight: paneHeight };
  }
  return { scale, left: Math.max(0, (paneWidth - deviceWidth * scale) / 2), frameHeight: paneHeight / scale };
}
