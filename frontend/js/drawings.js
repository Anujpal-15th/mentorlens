// Draws trace values: arrays with index pointers, strings, dicts, matrices, linked lists and trees.
// `kindOf` is pure; the draw functions need a DOM. Anything unrecognised falls back to JSON.
import { formatValue } from './format.js';
import { motionOK } from './motion.js';

const MAX_CELLS = 60;
const MAX_NODES = 63;
const isPrim = (v) => v === null || ['number', 'string', 'boolean'].includes(typeof v);
const isObj = (v) => v !== null && typeof v === 'object' && !Array.isArray(v);
const nodeVal = (o) => ('val' in o ? o.val : o.value);
const looksTree = (o) => isObj(o) && ('val' in o || 'value' in o) && ('left' in o || 'right' in o);
const looksLinked = (o) => isObj(o) && ('val' in o || 'value' in o) && 'next' in o;

export function kindOf(v) {
  if (typeof v === 'string') return v.length > 0 && v.length <= MAX_CELLS ? 'string' : 'scalar';
  if (Array.isArray(v)) {
    if (v.length === 0) return 'array';
    if (v.length <= MAX_CELLS && v.every(isPrim)) return 'array';
    if (v.length <= 20 && v.every((r) => Array.isArray(r) && r.length <= 20 && r.every(isPrim))) return 'matrix';
    if (v.length <= MAX_CELLS && v.every((n) => isObj(n) && ('val' in n || 'value' in n))) return 'nodes';
    return 'json';
  }
  if (isObj(v)) {
    if (looksTree(v)) return 'tree';
    if (looksLinked(v)) return 'linked';
    const entries = Object.values(v);
    return entries.length <= 40 && entries.every(isPrim) ? 'dict' : 'json';
  }
  return 'scalar';
}

// Integer variables that are valid indexes of `arr` become pointers under it.
export function pointersFor(arr, variables, ownName) {
  if (!Array.isArray(arr) && typeof arr !== 'string') return [];
  const out = [];
  for (const [name, v] of Object.entries(variables || {})) {
    if (name !== ownName && Number.isInteger(v) && v >= 0 && v < arr.length) out.push({ name, index: v });
  }
  return out;
}

const h = (tag, cls, text) => {
  const n = document.createElement(tag);
  if (cls) n.className = cls;
  if (text !== undefined) n.textContent = text;
  return n;
};
const short = (v) => (typeof v === 'string' ? JSON.stringify(v) : formatValue(v));

// `data-k` names a value's position, so drawInto can tell which ones changed since the last step.
const keyed = (node, key) => { node.dataset.k = key; return node; };

// Each index is a column (value, index, pointers), so pointers stay under their cell when rows wrap.
function drawCells(items, pointers, { chars = false, diffNames = new Set() } = {}) {
  const wrap = h('div', chars ? 'arr chars' : 'arr');
  items.forEach((item, i) => {
    const text = chars ? item : short(item);
    const slot = h('div', 'slot');
    const here = pointers.filter((p) => p.index === i);
    const cell = keyed(h('div', `cell${text.length > 4 ? ' wide' : ''}${here.length ? ' is-pointed' : ''}`, text), i);
    slot.append(cell, h('span', 'idx', String(i)));
    for (const p of here) {
      const ptr = h('span', `ptr${diffNames.has(p.name) ? ' is-diff' : ''}`, p.name);
      ptr.dataset.name = p.name;
      slot.append(ptr);
    }
    wrap.append(slot);
  });
  if (!items.length) wrap.append(h('div', 'cell wide is-empty', 'empty'));
  return wrap;
}

function drawDict(obj) {
  const t = h('table', 'dict');
  const body = h('tbody');
  for (const [k, v] of Object.entries(obj)) {
    const tr = h('tr');
    tr.append(h('td', '', JSON.stringify(k)), keyed(h('td', '', short(v)), k));
    body.append(tr);
  }
  if (!Object.keys(obj).length) { const tr = h('tr'); tr.append(h('td', 'is-empty', 'empty')); body.append(tr); }
  t.append(body);
  return t;
}

function drawMatrix(rows) {
  const t = h('table', 'matrix');
  const body = h('tbody');
  rows.forEach((r, i) => {
    const tr = h('tr');
    r.forEach((v, j) => tr.append(keyed(h('td', '', short(v)), `${i},${j}`)));
    if (!r.length) tr.append(h('td', 'is-empty', 'empty'));
    body.append(tr);
  });
  t.append(body);
  return t;
}

// The arrow is grouped with its node so a wrapped chain never leaves an arrow behind.
function drawChain(values, truncated) {
  const c = h('div', 'chain');
  const link = (i, node) => {
    const g = h('span', 'link');
    if (i) g.append(h('span', 'arrow', '→'));
    g.append(node);
    c.append(g);
  };
  values.forEach((v, i) => link(i, keyed(h('div', 'node', short(v)), i)));
  link(values.length, h('span', 'null', truncated ? '…' : 'None'));
  return c;
}

function linkedValues(head) {
  const out = [];
  let n = head;
  while (looksLinked(n) && out.length < MAX_NODES) { out.push(nodeVal(n)); n = n.next; }
  if (isObj(n) && ('val' in n || 'value' in n) && out.length < MAX_NODES) out.push(nodeVal(n));
  return { values: out, truncated: out.length >= MAX_NODES };
}

function drawTree(node, budget = { left: MAX_NODES }, depth = 0, path = 'r') {
  if (!isObj(node) || budget.left <= 0 || depth > 7) return h('div', 'tree-empty');
  budget.left -= 1;
  const t = h('div', 'tree');
  t.append(keyed(h('div', 'node', short(nodeVal(node))), path));
  if (isObj(node.left) || isObj(node.right)) {
    const row = h('div', 'tree-kids');
    row.append(drawTree(node.left, budget, depth + 1, `${path}l`), drawTree(node.right, budget, depth + 1, `${path}r`));
    t.append(row);
  }
  return t;
}

// Returns an element for `value`, or null when a scalar is better shown in the variables table.
export function draw(value, { variables = {}, name = '', diffNames = new Set() } = {}) {
  try {
    switch (kindOf(value)) {
      case 'array': return drawCells(value, pointersFor(value, variables, name), { diffNames });
      case 'string': return drawCells([...value], pointersFor(value, variables, name), { chars: true, diffNames });
      case 'dict': return drawDict(value);
      case 'matrix': return drawMatrix(value);
      case 'nodes': return drawChain(value.map(nodeVal), false);
      case 'linked': { const { values, truncated } = linkedValues(value); return drawChain(values, truncated); }
      case 'tree': return drawTree(value);
      case 'json': return h('pre', 'json', formatValue(value));
      default: return null;
    }
  } catch {
    return h('pre', 'json', formatValue(value));
  }
}

// Where each pointer is now, relative to its drawing (FLIP "first" and "last").
function pointerSpots(root) {
  const base = root.getBoundingClientRect();
  return new Map([...root.querySelectorAll('.ptr')].map((p) => {
    const r = p.getBoundingClientRect();
    return [p.dataset.name, { node: p, x: r.left + r.width / 2 - base.left, y: r.top - base.top, shown: r.width > 0 }];
  }));
}

const SLIDE = { duration: 220, easing: 'cubic-bezier(.2,.8,.2,1)' }; // --dur-2, --ease-out

// Rebuilds `container` to show `value`, marking changed values and sliding pointers from where they were.
export function drawInto(container, value, opts) {
  const next = draw(value, opts);
  const prev = container.firstElementChild;
  if (!next) { container.replaceChildren(); return false; }
  next.dataset.kind = kindOf(value);
  const comparable = prev && prev.dataset.kind === next.dataset.kind;
  if (comparable) {
    const before = new Map([...prev.querySelectorAll('[data-k]')].map((n) => [n.dataset.k, n.textContent]));
    for (const n of next.querySelectorAll('[data-k]')) {
      if (before.get(n.dataset.k) !== n.textContent) n.classList.add('is-changed');
    }
  }
  const from = comparable && motionOK() ? pointerSpots(prev) : null; // measured before the swap
  container.replaceChildren(next);
  if (from) {
    for (const [name, to] of pointerSpots(next)) {
      const was = from.get(name);
      if (!was) to.node.animate([{ opacity: 0 }, { opacity: 1 }], SLIDE);
      else if (was.shown && to.shown && (was.x !== to.x || was.y !== to.y)) {
        to.node.animate([{ transform: `translate(${was.x - to.x}px, ${was.y - to.y}px)` }, { transform: 'none' }], SLIDE);
      }
    }
  }
  return true;
}
