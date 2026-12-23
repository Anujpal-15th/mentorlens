// Landing page: the hero replay and the strands behind it. Text goes through textContent only.
import { api, el, renderTopBar, highlight } from './ui.js';
import { reducedMotion } from './motion.js';
import { strands } from './strands.js';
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
const STEP_MS = 900;
const HOLD_MS = 4200;

const $ = (id) => document.getElementById(id);
const demo = $('demo');
const lines = strands($('strands'), { split: still.matches });
const panes = [['yours', SAMPLE_CODE], ['correct', SAMPLE_CORRECT_CODE]].map(([side, code]) => {
  const rows = code.split('\n').map((text, i) => el('li', { class: i === 8 ? 'is-cause' : null },
    el('span', { class: 'ln' }, i + 1), el('span', { class: 'src' }, highlight(text))));
  $(`code-${side}`).append(...rows);
  return { side, rows };
});

function show(index) {
  const step = STEPS[index];
  const parted = Boolean(step.correct);
  demo.classList.toggle('is-split', parted);
  lines.split(parted);
  $('demo-step').textContent = `Step ${index + 1}`;
  $('demo-label').textContent = parted ? 'First difference' : 'Both runs match';
  for (const { side, rows } of panes) {
    rows.forEach((li, i) => li.classList.toggle('is-at', i + 1 === step.line));
    const vars = (side === 'correct' && step.correct) || step.vars;
    $(`vars-${side}`).replaceChildren(...['left', 'right', 'total'].map((name) => el('span',
      { class: parted && step.vars[name] !== step.correct[name] ? 'differs' : null }, `${name} `, el('strong', {}, vars[name] ?? '–'))));
  }
}

let at = 0;
let timer = 0;
let onScreen = true;
let paused = false;
const pause = $('demo-pause');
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
  pause.textContent = paused ? 'Play animation' : 'Pause animation';
  lines.pause(paused);
  sync();
});

for (const button of document.querySelectorAll('.demo-toggle button')) {
  button.addEventListener('click', () => {
    demo.dataset.side = button.dataset.side;
    for (const other of button.parentNode.children) other.setAttribute('aria-pressed', String(other === button));
  });
}
