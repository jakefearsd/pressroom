import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { JSDOM } from 'jsdom';

/* The engaged script (SA-42): the inline script the showAnalyticsTrackingCode
   macro in weblog.vm puts beside the Umami tracker tag, between
   <script data-engaged> and </script>. It holds no Velocity reference, so its
   source IS what the browser runs. It sends one Umami custom event, `engaged`,
   with { trigger }, on the first trusted pointer, key, touch or wheel input of
   a page view, and never on scroll or a timer: the scripted browsers that run
   the tracker scroll and wait. */

const TEMPLATE = readFileSync(new URL('../../src/main/webapp/WEB-INF/velocity/weblog.vm', import.meta.url), 'utf8');
const START = '<script data-engaged>';
const SCRIPT = TEMPLATE.slice(TEMPLATE.indexOf(START) + START.length,
  TEMPLATE.indexOf('</script>', TEMPLATE.indexOf(START)));

/**
 * A page load: a fresh window with the script run once; `umami` is the
 * tracker's API, or absent. jsdom makes isTrusted unforgeable, so the window's
 * listener calls are recorded (and still made): a trusted input is delivered
 * to the recorded listeners, an untrusted one is dispatched for real.
 */
function load({ umami = true } = {}) {
  const dom = new JSDOM('<!doctype html><html><body><p>post</p></body></html>',
    { url: 'https://site.test/blog1/entry/one', runScripts: 'outside-only' });
  const { window } = dom;
  const sent = [];
  const listeners = [];
  const add = window.addEventListener.bind(window);
  const remove = window.removeEventListener.bind(window);
  const capturing = (options) => options === true || (typeof options === 'object' && options.capture === true);
  window.addEventListener = (type, fn, options) => { listeners.push({ type, fn, options }); add(type, fn, options); };
  window.removeEventListener = (type, fn, options) => {
    const at = listeners.findIndex((l) => l.type === type && l.fn === fn && capturing(l.options) === capturing(options));
    if (at >= 0) {
      listeners.splice(at, 1);
    }
    remove(type, fn, options);
  };
  if (umami) {
    window.umami = { track: (name, data) => { sent.push(JSON.parse(JSON.stringify({ name, data }))); } };
  }
  window.eval(SCRIPT);
  return { window, sent, listeners };
}

/** A person's input (trusted), or a script's (dispatched, so untrusted). */
function fire(page, type, { trusted = true } = {}) {
  if (trusted) {
    page.listeners.filter((l) => l.type === type).forEach((l) => { l.fn({ type, isTrusted: true }); });
  } else {
    page.window.document.body.dispatchEvent(new page.window.Event(type, { bubbles: true, cancelable: true }));
  }
}

test('the template carries the script, with no Velocity in it', () => {
  assert.ok(TEMPLATE.includes(START), 'weblog.vm has the engaged script');
  assert.ok(!SCRIPT.includes('$'), 'no Velocity reference (or a $ Velocity could read as one)');
  assert.ok(!SCRIPT.includes('#'), 'no # (Velocity reads #name as a directive or macro call)');
});

for (const [type, trigger] of [['pointerdown', 'pointer'], ['keydown', 'key'], ['touchstart', 'touch'], ['wheel', 'wheel']]) {
  test(`a trusted ${type} sends engaged with trigger ${trigger}`, () => {
    const page = load();
    fire(page, type);
    assert.deepEqual(page.sent, [{ name: 'engaged', data: { trigger } }]);
  });
}

test('it listens on the window in the capture phase, passively, so a page handler cannot hide an input', () => {
  const { listeners } = load();
  assert.deepEqual(listeners.map((l) => l.type).sort(), ['keydown', 'pointerdown', 'touchstart', 'wheel']);
  for (const l of listeners) {
    assert.deepEqual({ ...l.options }, { capture: true, passive: true }, l.type);
  }
});

test('it sends once per page view, then stops listening', () => {
  const page = load();
  fire(page, 'keydown');
  fire(page, 'pointerdown');
  fire(page, 'wheel');
  fire(page, 'keydown');
  assert.deepEqual(page.sent, [{ name: 'engaged', data: { trigger: 'key' } }]);
  assert.deepEqual(page.listeners, [], 'every listener removed');
});

test('a scripted (untrusted) input sends nothing', () => {
  const page = load();
  for (const type of ['pointerdown', 'keydown', 'touchstart', 'wheel']) {
    fire(page, type, { trusted: false });
  }
  assert.deepEqual(page.sent, []);
  fire(page, 'touchstart');
  assert.deepEqual(page.sent, [{ name: 'engaged', data: { trigger: 'touch' } }], 'the first trusted input still counts');
});

test('scroll, click and mouse movement send nothing, and neither does waiting', async () => {
  const page = load();
  assert.ok(!SCRIPT.includes('scroll'), 'no scroll listener at all');
  for (const type of ['scroll', 'click', 'mousemove']) {
    fire(page, type);
    fire(page, type, { trusted: false });
  }
  await new Promise((resolve) => { setTimeout(resolve, 20); });
  assert.deepEqual(page.sent, []);
});

test('before the deferred tracker has loaded, an input is not spent: the next one sends', () => {
  const page = load({ umami: false });
  fire(page, 'keydown');
  assert.deepEqual(page.sent, []);
  page.window.umami = { track: (name, data) => { page.sent.push(JSON.parse(JSON.stringify({ name, data }))); } };
  fire(page, 'pointerdown');
  assert.deepEqual(page.sent, [{ name: 'engaged', data: { trigger: 'pointer' } }]);
});

test('a tracker that throws does not break the page and is not retried', () => {
  const page = load({ umami: false });
  let calls = 0;
  page.window.umami = { track: () => { calls += 1; throw new Error('blocked'); } };
  assert.doesNotThrow(() => { fire(page, 'keydown'); });
  fire(page, 'keydown');
  assert.equal(calls, 1);
});
