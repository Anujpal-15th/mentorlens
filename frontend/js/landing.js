// Landing page: the hero replay and the two-line drawings. Text goes through textContent only.
import { api, el, svg, renderTopBar, highlight } from './ui.js';
import { reducedMotion } from './motion.js';
import { SAMPLE_CODE, SAMPLE_CORRECT_CODE } from './sample.js';

renderTopBar('home');
// Signed-in visitors skip the login links.
if (api.token()) {
  for (const a of document.querySelectorAll('[data-signed-in-href]')) {
    a.href = a.dataset.signedInHref;
    a.textContent = a.dataset.signedInText;
  }
}
const still = reducedMotion();

/* ---------- Two-line drawings: your run (red) beside the correct run (green) ---------- */

const line = (run, d) => svg('path', { class: `run ${run}`, d, pathLength: 1 });
const ring = (x, y) => svg('circle', { class: 'ring', cx: x, cy: y, r: 7 });
const label = (cls, x, y, text) => svg('text', { class: cls, x, y }, text);

// "How it works": paste is one line, run records its steps, compare splits, a fix rejoins.
const HOW = {
  paste: () => [line('yours', 'M4 16H116')],
  run: () => [svg('path', { class: 'ticks', d: 'M16 9v14M40 9v14M64 9v14M88 9v14M112 9v14' }), line('yours', 'M4 16H116')],
  compare: () => [line('yours', 'M4 13H60C76 13 76 5 92 5H116'), line('good', 'M4 19H60C76 19 76 27 92 27H116'), ring(60, 16)],
  fix: () => [line('yours', 'M4 5H30C46 5 46 13 62 13H116'), line('good', 'M4 19H116'), ring(62, 16)],
};
for (const item of document.querySelectorAll('.how [data-line]')) {
  item.prepend(svg('svg', { class: 'lines', viewBox: '0 0 120 32', 'aria-hidden': 'true' }, HOW[item.dataset.line]()));
}

/* ---------- Hero replay ---------- */

// First 8 steps of the recorded runs in sample/two_sum_*.json. `correct` only where it differs.
const VARS = { left: 0, right: 3 };
const FULL = { ...VARS, total: 17 };
const STEPS = [
  { line: 2, vars: {} },
  { line: 3, vars: {} },
  { line: 4, vars: VARS },
  { line: 5, vars: VARS },
  { line: 6, vars: FULL },
  { line: 8, vars: FULL },
  { line: 9, vars: FULL },
  { line: 4, vars: { ...FULL, left: 1 }, correct: { ...FULL, right: 2 } },
];
const STEP_MS = 1100;
const HOLD_MS = 2600;

const demo = document.getElementById('demo');
const panes = [['code-yours', SAMPLE_CODE], ['code-correct', SAMPLE_CORRECT_CODE]].map(([id, code]) => {
  const lines = code.split('\n').map((text, i) => el('li', { 'data-line': i + 1 },
    el('span', { class: 'ln' }, i + 1), el('span', { class: 'src' }, highlight(text))));
  document.getElementById(id).append(...lines);
  return lines;
});
const rows = ['left', 'right', 'total'].map((name) => {
  const cells = [el('td'), el('td')];
  const row = el('tr', {}, el('th', { scope: 'row' }, name), cells);
  document.getElementById('demo-vars').append(row);
  return { name, row, cells };
});

// One segment per step; the last one is followed by the two runs parting.
const markX = (i) => 20 + 40 * i;
const segments = STEPS.map((_, i) => {
  const d = (y) => `M${i ? markX(i - 1) : 4} ${y}H${markX(i)}`;
  return svg('g', {}, line('yours', d(29)), line('good', d(35)));
});
const split = svg('g', { class: 'fork' },
  line('yours', 'M300 29C318 29 318 14 336 14H356'), line('good', 'M300 35C318 35 318 50 336 50H356'),
  ring(markX(STEPS.length - 1), 32),
  label('yours', 356, 9, 'your run'), label('good', 356, 63, 'correct run'), label('at', 288, 18, `step ${STEPS.length}`));
document.getElementById('trace').append(svg('svg', { class: 'lines', viewBox: '0 0 360 66' },
  svg('path', { class: 'ticks', d: STEPS.map((_, i) => `M${markX(i)} 24v16`).join('') }), segments, split));

function show(index) {
  const step = STEPS[index];
  demo.classList.toggle('is-split', Boolean(step.correct));
  segments.forEach((g, i) => g.classList.toggle('on', i <= index));
  split.classList.toggle('on', Boolean(step.correct));
  document.getElementById('demo-step').textContent = `step ${index + 1} / ${STEPS.length}`;
  for (const lines of panes) lines.forEach((li, i) => li.classList.toggle('is-current', i + 1 === step.line));
  for (const { name, row, cells } of rows) {
    const values = [step.vars[name], (step.correct || step.vars)[name]];
    values.forEach((v, i) => { cells[i].textContent = v ?? '—'; });
    row.classList.toggle('is-differs', values[0] !== values[1]);
  }
}

let at = 0;
let timer = 0;
let onScreen = true;
let paused = false;
const pause = document.getElementById('demo-pause');
function tick() {
  show(at);
  const wait = at === STEPS.length - 1 ? HOLD_MS : STEP_MS;
  at = (at + 1) % STEPS.length;
  timer = setTimeout(tick, wait);
}
function sync() {
  clearTimeout(timer);
  pause.hidden = still.matches; // nothing moves, so nothing to pause
  if (still.matches) show(STEPS.length - 1);
  else if (!paused && onScreen && !document.hidden) tick();
}
document.addEventListener('visibilitychange', sync);
still.addEventListener('change', sync);
new IntersectionObserver(([entry]) => {
  if (entry.isIntersecting === onScreen) return;
  onScreen = entry.isIntersecting;
  sync();
}).observe(demo);
sync();

pause.addEventListener('click', () => {
  paused = !paused;
  pause.textContent = paused ? 'Play' : 'Pause';
  pause.setAttribute('aria-label', paused ? 'Play animation' : 'Pause animation');
  sync();
});

for (const button of document.querySelectorAll('.demo-toggle button')) {
  button.addEventListener('click', () => {
    demo.dataset.side = button.dataset.side;
    for (const other of button.parentNode.children) other.setAttribute('aria-pressed', String(other === button));
  });
}
