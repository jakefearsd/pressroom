/** Leaves the app for another page of this site, one its router does not have. */
export function leaveFor(url: string): void {
  window.location.assign(url);
}
