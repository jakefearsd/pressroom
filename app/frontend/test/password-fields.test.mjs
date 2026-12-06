import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import vm from 'node:vm';
import { JSDOM } from 'jsdom';

/* theme/scripts/pressroom-password.js is a plain browser script. Its DOM
   behaviour is proven by PasswordFieldsIT in a real browser; this covers the
   one pure decision, run the way theme-scripts.test.mjs runs pressroom.js:
   as a classic script in a context with a minimal document. */

const SOURCE = readFileSync(new URL('../../src/main/webapp/theme/scripts/pressroom-password.js', import.meta.url), 'utf8');

function load() {
  const document = {
    currentScript: null,
    readyState: 'complete',
    addEventListener() {},
    querySelectorAll() { return []; }
  };
  const context = { document, addEventListener() {} };
  context.window = context;
  vm.createContext(context);
  vm.runInContext(SOURCE, context);
  return context;
}

test('nothing is said until the confirm field has something in it', () => {
  const { passwordMatchState } = load();
  assert.equal(passwordMatchState('', ''), 'empty');
  assert.equal(passwordMatchState('abc', ''), 'empty');
});

test('identical passwords match', () => {
  assert.equal(load().passwordMatchState('abc', 'abc'), 'match');
});

test('different passwords do not match', () => {
  const { passwordMatchState } = load();
  assert.equal(passwordMatchState('abc', 'abd'), 'mismatch');
  assert.equal(passwordMatchState('', 'x'), 'mismatch');
});

test('the comparison is exact: a trailing space is a different password', () => {
  assert.equal(load().passwordMatchState('abc ', 'abc'), 'mismatch');
});

/* The show/hide button as the sign-in and reset pages get it: the script run
   by a real DOM (jsdom) from a script tag carrying the labels, as
   tiles/passwordFields.jsp writes it. */

function page() {
  const dom = new JSDOM(`<!DOCTYPE html><form><div class="input-group">
      <input type="password" id="pw" data-reveal></div></form>`, { runScripts: 'dangerously' });
  const { document } = dom.window;
  const script = document.createElement('script');
  script.setAttribute('data-show-label', 'Show password');
  script.setAttribute('data-hide-label', 'Hide password');
  script.textContent = SOURCE;
  document.body.appendChild(script);
  return dom.window;
}

test('the button is an eye icon, its name and tooltip saying what a press does', () => {
  const { document } = page();
  const input = document.getElementById('pw');
  const button = input.nextElementSibling;
  assert.equal(button.tagName, 'BUTTON');
  assert.equal(button.textContent, '', 'no visible text: the label is what took the space');
  assert.equal(button.getAttribute('aria-label'), 'Show password');
  assert.equal(button.getAttribute('title'), 'Show password');
  assert.equal(button.hasAttribute('aria-pressed'), false, 'the name changes, so no aria-pressed as well');
  // The same Bootstrap Icons glyphs the React admin's PasswordField draws.
  const icon = () => {
    assert.equal(button.children.length, 1, 'one icon, replaced rather than added to');
    assert.equal(button.firstElementChild.getAttribute('aria-hidden'), 'true');
    return button.firstElementChild.className;
  };
  assert.equal(icon(), 'bi bi-eye');

  button.click();
  assert.equal(input.type, 'text');
  assert.equal(button.getAttribute('aria-label'), 'Hide password');
  assert.equal(button.getAttribute('title'), 'Hide password');
  assert.equal(button.hasAttribute('aria-pressed'), false);
  assert.equal(icon(), 'bi bi-eye-slash');

  button.click();
  assert.equal(input.type, 'password');
  assert.equal(icon(), 'bi bi-eye');
});
