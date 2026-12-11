/** A throwaway textarea and the legacy copy command: the route for a page with no async clipboard. */
function viaCopyCommand(text: string): boolean {
  const area = document.createElement('textarea');
  area.value = text;
  area.setAttribute('readonly', '');
  area.style.position = 'fixed';
  area.style.top = '-1000px';
  area.style.opacity = '0';
  document.body.append(area);
  try {
    area.select();
    return document.execCommand('copy');
  } catch {
    return false;
  } finally {
    area.remove();
  }
}

/**
 * Puts text on the clipboard; true when it got there. `navigator.clipboard` exists only in a secure context, so on a
 * plain-http origin (an install on a LAN host) it is undefined and a bare `navigator.clipboard.writeText` throws
 * (the token's once-shown secret could not be copied); a refusal (permission) falls back the same way.
 */
export async function copyText(text: string): Promise<boolean> {
  try {
    await navigator.clipboard.writeText(text);
    return true;
  } catch {
    return viaCopyCommand(text);
  }
}
