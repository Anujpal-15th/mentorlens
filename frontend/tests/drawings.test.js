import { test } from 'node:test';
import assert from 'node:assert/strict';
import { drawInto, kindOf, pointersFor } from '../js/drawings.js';

test('kindOfRecognisesDataShapes', () => {
  assert.equal(kindOf([2, 7, 11, 15]), 'array');
  assert.equal(kindOf('abc'), 'string');
  assert.equal(kindOf({ a: 1, b: 2 }), 'dict');
  assert.equal(kindOf([[1, 2], [3, 4]]), 'matrix');
  assert.equal(kindOf({ val: 1, next: { val: 2, next: null } }), 'linked');
  assert.equal(kindOf({ val: 1, left: { val: 2, left: null, right: null }, right: null }), 'tree');
  assert.equal(kindOf([{ val: 1 }, { val: 2 }]), 'nodes');
  assert.equal(kindOf(9), 'scalar');
  assert.equal(kindOf({ a: { deep: [1] } }), 'json');
});

test('integerIndexesBecomePointers', () => {
  const vars = { numbers: [2, 7, 11, 15], target: 9, left: 1, right: 3, total: 17, flag: true };
  assert.deepEqual(pointersFor(vars.numbers, vars, 'numbers'), [{ name: 'left', index: 1 }, { name: 'right', index: 3 }]);
});

// Just enough DOM for draw and drawInto.
function fakeNode(tag) {
  const node = {
    tag, className: '', dataset: {}, children: [], own: '', animations: [],
    classList: { add: (c) => { node.className += ` ${c}`; } },
    get textContent() { return node.own + node.children.map((c) => c.textContent).join(''); },
    set textContent(v) { node.own = String(v); },
    get firstElementChild() { return node.children[0] || null; },
    append: (...c) => node.children.push(...c),
    replaceChildren: (...c) => { node.children = c; },
    querySelectorAll: (sel) => all(node).filter((n) => (sel === '.ptr' ? has(n, 'ptr') : n.dataset.k !== undefined)),
    // A pointer's x is its column, so a moved pointer has a different rect.
    getBoundingClientRect: () => ({ left: node.column * 46 || 0, top: 0, width: 40 }),
    animate: (frames) => node.animations.push(frames),
  };
  return node;
}
const all = (n) => n.children.flatMap((c) => [c, ...all(c)]);
const has = (n, cls) => n.className.split(' ').includes(cls);
const place = (root) => root.children.forEach((slot, i) => slot.children.forEach((c) => { c.column = i; }));

test('drawIntoMarksChangedCellsAndSlidesPointers', () => {
  globalThis.document = { createElement: fakeNode };
  globalThis.matchMedia = () => ({ matches: false });
  const box = fakeNode('div');
  const replace = box.replaceChildren;
  box.replaceChildren = (...c) => { c.forEach(place); replace(...c); };

  drawInto(box, [5, 1, 9], { variables: { i: 0 } });
  drawInto(box, [1, 5, 9], { variables: { i: 2, j: 1 } });
  const cells = all(box).filter((n) => has(n, 'cell'));
  assert.deepEqual(cells.map((c) => has(c, 'is-changed')), [true, true, false]);
  const ptr = (name) => all(box).find((n) => n.dataset.name === name);
  assert.equal(ptr('i').animations[0][0].transform, 'translate(-92px, 0px)');
  assert.deepEqual(ptr('j').animations[0], [{ opacity: 0 }, { opacity: 1 }]);

  assert.equal(drawInto(box, [], {}), true);
  assert.equal(box.textContent, 'empty');
  assert.equal(drawInto(box, 7, {}), false);
  assert.equal(box.children.length, 0);
});
