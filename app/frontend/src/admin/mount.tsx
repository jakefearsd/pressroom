import { createRoot } from 'react-dom/client';
import { App } from './App';
import { readBootstrap } from './bootstrap';
import { browserStorage, markStaffDevice } from './lib/staffDevice';

/**
 * Reads the shell's bootstrap block and renders the app into #pressroom-root.
 * Only a signed-in admin or editor reaches the shell, so this is also where
 * the browser is marked as staff for Umami (SA-42, lib/staffDevice).
 */
export function mount(doc: Document): void {
  const boot = readBootstrap(doc);
  markStaffDevice(browserStorage(doc.defaultView ?? window));
  const container = doc.getElementById('pressroom-root');
  if (container === null) {
    throw new Error('Missing #pressroom-root');
  }
  createRoot(container).render(<App boot={boot} />);
}
