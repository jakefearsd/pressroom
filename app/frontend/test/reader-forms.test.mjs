import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { JSDOM, VirtualConsole } from 'jsdom';

/* The contact, subscribe and comment forms are built by the inline script of
   the showAudienceAssets macro in weblog.vm, so the script is taken out of the
   template here and run in a page, with a stub for fetch. */

const TEMPLATE = readFileSync(new URL('../../src/main/webapp/WEB-INF/velocity/weblog.vm', import.meta.url), 'utf8');

function macroScript() {
  const macro = TEMPLATE.slice(TEMPLATE.indexOf('#macro(showAudienceAssets)'));
  const script = macro.slice(macro.indexOf('<script>') + '<script>'.length, macro.indexOf('</script>'));
  return script.split('\n')
    // the template's own lines: directives and line comments
    .filter((line) => !/^\s*#/.test(line))
    // a word from the bundle becomes its key
    .map((line) => line.replace(/"\$utils\.escapeJson\(.*\$text\.get\("([^"]+)"\).*"/, '"$1"'))
    .join('\n');
}

const settle = () => new Promise((resolve) => setTimeout(resolve, 0));

const json = (status, body) => ({
  ok: status >= 200 && status < 300,
  status,
  redirected: false,
  headers: { get: () => 'application/json' },
  json: async () => body
});

/* A page holding one slot; answer(url, options) decides each request. */
async function page(body, answer) {
  const requests = [];
  const navigations = [];
  const virtualConsole = new VirtualConsole();
  virtualConsole.on('jsdomError', (error) => navigations.push(error.message));
  const dom = new JSDOM('<!doctype html><html><head></head><body>' + body + '</body></html>', {
    url: 'http://blog.test/coast/entry/tides', runScripts: 'outside-only', virtualConsole
  });
  const { window } = dom;
  window.fetch = async (url, options = {}) => {
    requests.push({ url, method: options.method || 'GET', body: options.body });
    return answer(url, options);
  };
  window.confirm = () => true;
  window.eval(macroScript());
  // the document is still loading here: its own DOMContentLoaded starts the script
  await new Promise((resolve) => window.addEventListener('load', resolve));
  await settle();
  return { window, document: window.document, requests, navigations, $: (s) => window.document.querySelector(s) };
}

const type = (window, field, value) => {
  field.value = value;
  field.dispatchEvent(new window.Event('input', { bubbles: true }));
};

const CONTACT = '<div class="contact-form-slot" data-weblog="coast" data-endpoint="/pressroom-ui/rendering/contact.rol"></div>';
const SUBSCRIBE = '<div class="subscribe-form-slot" data-list-uuid="u1" data-endpoint="/newsletter/subscribe"></div>';

function fill({ window, $ }, name = 'Maren') {
  type(window, $('[name=name]'), name);
  type(window, $('[name=email]'), 'maren@example.com');
  type(window, $('[name=message]'), 'Is the cottage free in May?');
}

for (const [form, slot, fields] of [['contact', CONTACT, fill], ['subscribe', SUBSCRIBE,
  ({ window, $ }) => type(window, $('[name=email]'), 'maren@example.com')]]) {
  test(`the ${form} form is sent once however often the button is pressed, then empties itself`, async () => {
    let release;
    const p = await page(slot, () => new Promise((resolve) => { release = () => resolve(json(204)); }));
    fields(p);
    const button = p.$('button');
    button.focus();
    button.click();
    button.click();
    button.click();
    assert.equal(p.requests.length, 1, 'one request while it is being sent');

    release();
    await settle();
    assert.equal(p.$('[name=email]').value, '', 'the form is empty after success');
    assert.equal(p.document.activeElement, button, 'and the reader is still where they were');

    fields(p);
    button.click();
    assert.equal(p.requests.length, 2, 'a second message can be sent');
  });

  test(`a refused ${form} form keeps what was written and can be sent again`, async () => {
    let answer = () => json(503);
    const p = await page(slot, () => answer());
    fields(p);
    p.$('button').click();
    await settle();
    assert.equal(p.$('.audience-message').textContent, 'audience.failed');
    assert.equal(p.$('[name=email]').value, 'maren@example.com');
    answer = () => { throw new Error('offline'); };
    p.$('button').click();
    await settle();
    p.$('button').click();
    assert.equal(p.requests.length, 3);
  });
}

test('a contact field of only spaces is refused at the field', async () => {
  const p = await page(CONTACT, () => json(204));
  fill(p, '   ');
  p.$('button').click();
  assert.equal(p.requests.length, 0, 'nothing is sent');
  assert.equal(p.$('[name=name]').validationMessage, 'macro.weblog.fieldBlank');
  assert.equal(p.$('[name=message]').validationMessage, '', 'the other field is not blamed');

  type(p.window, p.$('[name=name]'), 'Maren');
  p.$('button').click();
  assert.equal(p.requests.length, 1, 'writing in the field lifts the refusal');
});

const COMMENTS = '<section class="comments" id="comments"><h2>2</h2>'
  + '<article class="comment" id="comment-c1"><header></header></article>'
  + '<article class="comment" id="comment-c2"><header></header></article>'
  + '<div class="comments-slot" data-entry="e1" data-permalink="/coast/entry/tides"'
  + ' data-session="/pressroom-ui/rendering/comments/session.rol" data-post="/pressroom-ui/rendering/comments.rol"'
  + ' data-delete="/pressroom-ui/rendering/comments/" data-msg-blank="Write something."'
  + ' data-msg-pending="Held." data-msg-error="Failed." data-msg-rate="Slow down." data-msg-closed="Closed."'
  + ' data-msg-delete-failed="Not deleted."></div></section>';

const SESSION = { signedIn: true, canPost: true, displayName: 'Rae', csrf: { header: 'X', token: 't' },
  pending: [], ownPublished: ['c1'] };

const commentsPage = (answer) => page(COMMENTS, (url, options) =>
  (url.includes('session.rol') ? json(200, SESSION) : answer(url, options)));

test('a comment of only spaces is refused at the field', async () => {
  const p = await commentsPage(() => json(201, { id: 'n', status: 'PENDING' }));
  type(p.window, p.$('textarea'), '  \n ');
  p.$('.comment-submit').click();
  assert.equal(p.requests.length, 1, 'only the session was read');
  assert.equal(p.$('textarea').validationMessage, 'Write something.');
  type(p.window, p.$('textarea'), 'Lovely');
  p.$('.comment-submit').click();
  assert.equal(p.requests.length, 2);
});

test('a held post and every kind of failed one leave the focus in the comment box', async () => {
  for (const [name, answer, words] of [
    ['held', () => json(201, { id: 'n', status: 'PENDING' }), 'Held.'],
    ['failed', () => json(500), 'Failed.'],
    ['closed', () => json(404), 'Closed.'],
    ['throttled', () => json(429), 'Slow down.'],
    ['offline', () => { throw new Error('offline'); }, 'Failed.']]) {
    const p = await commentsPage(answer);
    type(p.window, p.$('textarea'), 'Lovely');
    p.$('.comment-submit').focus();
    p.$('.comment-submit').click();
    // what a browser does to a focused control that is disabled, and jsdom does not
    if (p.$('.comment-submit').disabled) p.document.activeElement.blur();
    await settle();
    assert.equal(p.$('.comment-message').textContent, words, name);
    assert.equal(p.document.activeElement, p.$('textarea'), name + ': the focus');
    assert.equal(p.$('.comment-submit').disabled, false, name + ': can post again');
  }
});

test('a deleted comment redraws the page at the comments, and an unsent one survives it', async () => {
  const p = await commentsPage(() => json(204));
  type(p.window, p.$('textarea'), 'Half a thought');
  p.$('.comment-delete').click();
  await settle();
  assert.equal(p.navigations.length, 1, 'the page is loaded again, so the count is the server\'s');
  assert.match(p.navigations[0], /navigation/);
  const kept = { ...p.window.sessionStorage };
  assert.deepEqual(Object.values(kept), ['Half a thought']);
});

test('the kept comment comes back once', async () => {
  const p = await commentsPage(() => json(204));
  const key = 'pressroom.comment.v1::e1';
  p.window.sessionStorage.setItem(key, 'Half a thought');
  p.window.document.body.innerHTML = COMMENTS;
  p.window.document.dispatchEvent(new p.window.Event('DOMContentLoaded'));
  await settle();
  assert.equal(p.$('textarea').value, 'Half a thought');
  assert.equal(p.window.sessionStorage.length, 0);
});

test('a kept comment never waits for the next person: a page with no box drops it too', async () => {
  const p = await commentsPage(() => json(204));
  p.window.sessionStorage.setItem('pressroom.comment.v1::e1', 'Half a thought');
  p.window.fetch = () => Promise.resolve(json(200, { signedIn: false }));
  p.window.document.body.innerHTML = COMMENTS;
  p.window.document.dispatchEvent(new p.window.Event('DOMContentLoaded'));
  await settle();
  assert.equal(p.$('.comment-form'), null);
  assert.equal(p.window.sessionStorage.length, 0);
});

test('a delete that failed gives the focus back to its button', async () => {
  const p = await commentsPage(() => json(500));
  p.$('.comment-delete').focus();
  p.$('.comment-delete').click();
  if (p.$('.comment-delete').disabled) p.document.activeElement.blur();
  await settle();
  assert.equal(p.$('.comment-message').textContent, 'Not deleted.');
  assert.equal(p.document.activeElement, p.$('.comment-delete'));
});
