import { test } from 'node:test';
import assert from 'node:assert/strict';
import { illustration } from '../js/graphics.js';

const node = (tag) => ({
  tag, attrs: {}, children: [],
  setAttribute(k, v) { this.attrs[k] = v; },
  append(c) { this.children.push(c); },
});
globalThis.document = { createElementNS: (_, tag) => node(tag) };
const flat = (n) => [n, ...n.children.flatMap(flat)];

test('everyIllustrationIsHiddenDrawnAndDistinct', () => {
  const seen = new Set();
  for (const name of ['empty', 'waiting', 'error', 'offline', 'locked', 'done']) {
    const art = illustration(name);
    assert.equal(art.attrs['aria-hidden'], 'true', name);
    assert.equal(art.attrs.viewBox, '0 0 200 120', name);
    const classes = flat(art).map((n) => n.attrs.class);
    assert.ok(classes.includes('line line-yours') && classes.includes('line line-correct'), `${name} has both runs`);
    seen.add(JSON.stringify(art.children));
  }
  assert.equal(seen.size, 6);
});
