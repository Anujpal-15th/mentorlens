// Landing page: the hero replay, scroll reveals and count-ups. Text goes through textContent only.
import { api, el, icon, renderTopBar } from './ui.js';
import { SAMPLE_CODE, SAMPLE_CORRECT_CODE } from './sample.js';

renderTopBar('home');
// Signed-in visitors skip the login links.
if (api.token()) {
  for (const a of document.querySelectorAll('[data-signed-in-href]')) {
    a.href = a.dataset.signedInHref;
    a.textContent = a.dataset.signedInText;
  }
}
for (const host of document.querySelectorAll('[data-icon]')) host.append(icon(host.dataset.icon));
const still = window.matchMedia('(prefers-reduced-motion: reduce)');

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

const TOKEN = /\b(class|def|while|if|else|return|self)\b|\b(\d+)\b|\b([A-Za-z_]\w*)(?=\()/g;
function highlight(text) {
  const out = [];
  let last = 0;
  for (const m of text.matchAll(TOKEN)) {
    out.push(text.slice(last, m.index), el('span', { class: m[1] ? 'tok-kw' : m[2] ? 'tok-num' : 'tok-fn' }, m[0]));
    last = m.index + m[0].length;
  }
  out.push(text.slice(last));
  return out;
}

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

function show(index) {
  const step = STEPS[index];
  const split = Boolean(step.correct);
  demo.classList.toggle('is-split', split);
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

/* ---------- Scroll reveal and count-up ---------- */

function countUp(node) {
  const end = Number(node.dataset.count);
  const prefix = node.dataset.prefix || '';
  const start = performance.now();
  const frame = (now) => {
    const t = Math.min(Math.max(now - start, 0) / 900, 1);
    node.textContent = prefix + Math.round(end * (1 - (1 - t) ** 3));
    if (t < 1) requestAnimationFrame(frame);
  };
  requestAnimationFrame(frame);
}

if (!still.matches) {
  const reveal = new IntersectionObserver((entries) => {
    for (const { isIntersecting, target } of entries) {
      if (!isIntersecting) continue;
      reveal.unobserve(target);
      target.classList.remove('pending');
      target.querySelectorAll('[data-count]').forEach(countUp);
    }
  }, { threshold: 0.1 });
  for (const node of document.querySelectorAll('[data-reveal]')) {
    node.classList.add('pending');
    reveal.observe(node);
  }
}
