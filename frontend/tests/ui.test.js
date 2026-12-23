import { test } from 'node:test';
import { readFileSync, readdirSync } from 'node:fs';
import assert from 'node:assert/strict';
import { safeNext } from '../js/ui.js';

test('safeNextRejectsOffSiteAndOddDestinations', () => {
  for (const bad of ['https://evil', '//evil.com', 'javascript:alert(1)', '../x.html', null]) {
    assert.equal(safeNext(bad), 'dashboard.html', String(bad));
  }
  assert.equal(safeNext('result.html?id=abc'), 'result.html?id=abc');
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

test('everyPageHasAPolicyThatBlocksInlineScripts', () => {
  const root = new URL('../', import.meta.url);
  for (const page of readdirSync(root).filter((f) => f.endsWith('.html'))) {
    const html = readFileSync(new URL(page, root), 'utf8');
    const policy = html.match(/Content-Security-Policy" content="([^"]+)"/)?.[1] || '';
    assert.match(policy, /script-src 'self'/, page);
    assert.doesNotMatch(policy.match(/script-src[^;]*/)[0], /unsafe/, page);
    assert.doesNotMatch(html, /<script(?![^>]*src=)|\son\w+=/, page);
  }
});
