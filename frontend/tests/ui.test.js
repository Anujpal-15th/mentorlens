import { test } from 'node:test';
import { readFileSync } from 'node:fs';
import assert from 'node:assert/strict';
import { safeNext, storeSubmission } from '../js/ui.js';
import { memoryStorage } from './helpers.js';

test('safeNextRejectsOffSiteAndOddDestinations', () => {
  for (const bad of ['https://evil', '//evil.com', 'javascript:alert(1)', '../x.html', null]) {
    assert.equal(safeNext(bad), 'dashboard.html', String(bad));
  }
  assert.equal(safeNext('result.html?id=abc'), 'result.html?id=abc');
});

test('storeSubmissionKeepsOnlyTheNewest50', () => {
  const storage = memoryStorage();
  Object.defineProperty(globalThis, 'localStorage', { value: storage, configurable: true });
  for (let i = 1; i <= 51; i++) storeSubmission(i, { code: String(i) });
  assert.equal(storage.getItem('mentorlens.sub.1'), null);
  assert.ok(storage.getItem('mentorlens.sub.2'));
  storeSubmission(2, { code: 'again' }); // stored again: counts as newest
  storeSubmission(52, {});
  assert.ok(storage.getItem('mentorlens.sub.2'));
  assert.equal(storage.getItem('mentorlens.sub.3'), null);
  assert.equal(JSON.parse(storage.getItem('mentorlens.subs')).length, 50);
});

test('codeTextAndInputBorderColoursMeetContrast', () => {
  const css = readFileSync(new URL('../css/app.css', import.meta.url), 'utf8');
  const lum = (hex) => hex.match(/\w\w/g).map((h) => parseInt(h, 16) / 255)
    .map((v) => (v <= 0.04045 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4))
    .reduce((sum, v, i) => sum + v * [0.2126, 0.7152, 0.0722][i], 0);
  const ratio = (a, b) => (Math.max(lum(a), lum(b)) + 0.05) / (Math.min(lum(a), lum(b)) + 0.05);
  const token = (name) => css.match(new RegExp(`--${name}: #(\\w{6})`))[1];
  for (const bg of [token('code-bg'), token('code-bg-2'), 'ffffff', 'eef2f3']) { // panes, array cells and pointed cells
    assert.ok(ratio(token('code-muted'), bg) >= 4.5, `code-muted on ${bg}`);
  }
  assert.ok(ratio(token('tok-com'), token('code-bg')) >= 4.5, 'comments');
  const border = css.match(/\.input, textarea\.input \{[^}]*border: 1px solid #(\w{6})/)[1];
  assert.ok(ratio(border, 'ffffff') >= 3, 'input border');
});

test('pageTransitionsAreOffForReducedMotionAndNoNavLinkIsHidden', () => {
  const css = readFileSync(new URL('../css/app.css', import.meta.url), 'utf8');
  assert.match(css, /prefers-reduced-motion: no-preference\) \{\s*@view-transition \{ navigation: auto; \}/);
  assert.doesNotMatch(css, /\.nav a[^{]*\{[^}]*display: none/);
});
