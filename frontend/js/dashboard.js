// Progress dashboard: stat tiles, score trend, status breakdown and recent submissions.
import { api, el, svg, icon, alertBox, renderTopBar, requireAuth } from './ui.js';
import { POLL_MS, SAMPLE_SUBMISSIONS, summarize, scoreSeries, relativeTime, hasPending, resultHref } from './dashboard-model.js';

const $ = (id) => document.getElementById(id);
const sample = new URLSearchParams(location.search).get('sample') === '1';
const reducedMotion = () => window.matchMedia('(prefers-reduced-motion: reduce)').matches;

const STATUS = {
  DONE: { label: 'Done', pill: 'pill-good', icon: 'check' },
  FAILED: { label: 'Failed', pill: 'pill-bad', icon: 'x' },
  RUNNING: { label: 'Running', pill: 'pill-accent', icon: 'play' },
  QUEUED: { label: 'Queued', pill: 'pill-warn', icon: 'info' },
};

let shown = null; // JSON of the list on screen, so an unchanged poll does not repaint
let series = [];
let timer = null;

/* ---------------- Loading ---------------- */

async function load() {
  clearTimeout(timer);
  $('message').replaceChildren();
  if (shown === null) renderSkeleton();
  try {
    const list = sample ? SAMPLE_SUBMISSIONS : await api.listSubmissions();
    if (!Array.isArray(list)) throw new Error('The server sent a reply this page does not recognise.');
    const json = JSON.stringify(list);
    if (json !== shown) {
      const first = shown === null;
      shown = json;
      render(list, first);
    }
    if (hasPending(list)) timer = setTimeout(load, POLL_MS);
  } catch (err) {
    // Keep whatever is already on screen; only the skeleton is cleared.
    if (shown === null) $('dash').replaceChildren();
    $('message').replaceChildren(el('div', { class: 'dash-error' },
      alertBox('error', err.message || 'Something went wrong.', 'Could not load your progress.'),
      el('button', { class: 'btn btn-primary', type: 'button', onclick: load }, 'Retry')));
  }
}

function renderSkeleton() {
  const block = (cls) => el('div', { class: `card skeleton ${cls}` });
  $('dash').replaceChildren(
    el('p', { class: 'sr-only', role: 'status' }, 'Loading your progress…'),
    el('div', { class: 'kpis', 'aria-hidden': 'true' }, [0, 1, 2, 3].map(() => block('skeleton-tile'))),
    el('div', { class: 'dash-grid', 'aria-hidden': 'true' }, block('skeleton-chart'), block('skeleton-chart')),
    el('div', { 'aria-hidden': 'true' }, block('skeleton-chart')));
}

/* ---------------- Page ---------------- */

function render(list, first) {
  const root = $('dash');
  root.classList.toggle('enter', first); // entrance motion only once, not on every poll
  if (!list.length) {
    series = [];
    root.replaceChildren(emptyState());
    return;
  }
  const s = summarize(list);
  series = scoreSeries(list);
  const chartHost = el('div', { class: 'chart' });
  root.replaceChildren(
    el('section', { class: 'kpis', 'aria-labelledby': 'kpi-title' },
      el('h2', { class: 'sr-only', id: 'kpi-title' }, 'Summary'),
      tile(0, 'Submissions', s.total, first),
      tile(1, 'Solved', s.solved, first, `of ${s.byStatus.done} analysed`),
      tile(2, 'Average score', s.avgScore, first),
      tile(3, 'Hints used', s.hintsUsed, first)),
    el('div', { class: 'dash-grid' },
      card(4, 'Score trend', chartHost),
      card(5, 'Status', breakdown(s))),
    card(6, 'Recent submissions', recent(list)));
  drawChart(chartHost);
}

function card(i, title, body) {
  return el('section', { class: 'card rise', style: `--i:${i}`, 'aria-labelledby': `h-${i}` },
    el('div', { class: 'card-head' }, el('h2', { id: `h-${i}` }, title)),
    el('div', { class: 'card-body' }, body));
}

function tile(i, label, value, animate, note) {
  const out = el('span', { class: 'kpi-value' }, value === null ? '—' : '0');
  if (value !== null) countUp(out, value, animate);
  return el('div', { class: 'card kpi rise', style: `--i:${i}` }, el('span', { class: 'kpi-label' }, label), out,
    note ? el('span', { class: 'kpi-note' }, note) : null);
}

function countUp(node, to, animate) {
  if (!animate || reducedMotion()) { node.textContent = String(to); return; }
  let start = null;
  const step = (t) => {
    start ??= t;
    const p = Math.min((t - start) / 900, 1);
    node.textContent = String(Math.round(to * (1 - (1 - p) ** 3)));
    if (p < 1) requestAnimationFrame(step);
  };
  requestAnimationFrame(step);
}

/* ---------------- Score chart ---------------- */

const shortDate = (iso) => {
  const d = new Date(iso);
  return Number.isNaN(d.getTime()) ? '' : d.toLocaleDateString(undefined, { day: 'numeric', month: 'short' });
};

// Drawn at the host's real width so axis text stays readable on a phone.
function drawChart(host) {
  if (series.length < 2) {
    host.replaceChildren(el('p', { class: 'chart-empty' }, series.length
      ? `Your first score is ${series[0].score}. Finish one more submission to see the trend.`
      : 'No scores yet. Finish a submission and your trend will appear here.'));
    return;
  }
  const W = Math.max(host.clientWidth || 600, 240), H = 220;
  const left = 36, right = 10, top = 10, bottom = 30;
  const x = (i) => left + (i * (W - left - right)) / (series.length - 1);
  const y = (score) => top + ((100 - score) * (H - top - bottom)) / 100;
  const line = series.map((p, i) => `${i ? 'L' : 'M'}${x(i).toFixed(1)} ${y(p.score).toFixed(1)}`).join(' ');
  const text = (tx, ty, anchor, value) => {
    const t = svg('text', { x: tx, y: ty, 'text-anchor': anchor });
    t.textContent = value;
    return t;
  };
  const scores = series.map((p) => p.score);
  const summary = `Score trend over ${series.length} submissions, oldest to newest: from ${scores[0]} to ${scores.at(-1)}, lowest ${Math.min(...scores)}, highest ${Math.max(...scores)}.`;

  host.replaceChildren(svg('svg', { viewBox: `0 0 ${W} ${H}`, role: 'img', 'aria-label': summary },
    [0, 50, 100].map((v) => [
      svg('line', { class: 'grid', x1: left, x2: W - right, y1: y(v), y2: y(v) }),
      text(left - 8, y(v) + 4, 'end', String(v)),
    ]).flat(),
    text(left, H - 8, 'start', shortDate(series[0].createdAt)),
    text((left + W - right) / 2, H - 8, 'middle', 'Score by submission'),
    text(W - right, H - 8, 'end', shortDate(series.at(-1).createdAt)),
    svg('path', { class: 'area', d: `${line} L${x(series.length - 1)} ${y(0)} L${x(0)} ${y(0)} Z` }),
    svg('path', { class: 'line', d: line, pathLength: 1 }),
    series.map((p, i) => {
      const title = svg('title');
      title.textContent = `${p.score} · ${shortDate(p.createdAt)} · ${p.question}`;
      return svg('circle', { class: 'point', cx: x(i), cy: y(p.score), r: 4.5 }, title);
    })));
}

/* ---------------- Status breakdown ---------------- */

function breakdown(s) {
  const parts = [
    ['done', 'Done', s.byStatus.done],
    ['failed', 'Failed', s.byStatus.failed],
    ['pending', 'Queued or running', s.byStatus.pending],
  ];
  return el('div', { class: 'stack' },
    el('div', { class: 'stackbar', 'aria-hidden': 'true' },
      parts.filter(([, , n]) => n).map(([key, , n]) => el('span', { class: `seg seg-${key}`, style: `flex-grow:${n}` }))),
    el('ul', { class: 'legend' }, parts.map(([key, label, n]) => el('li', {},
      el('span', { class: `swatch seg-${key}`, 'aria-hidden': 'true' }), el('span', {}, label), el('strong', {}, n)))));
}

/* ---------------- Recent list ---------------- */

function recent(list) {
  return el('ul', { class: 'recent' }, list.map((item) => {
    const st = STATUS[item.status] || { label: item.status || 'Unknown', pill: '', icon: 'info' };
    const hasScore = Number.isFinite(item.score);
    const score = hasScore ? Math.round(item.score) : null;
    const tone = !hasScore ? '' : score >= 80 ? 'pill-good' : score >= 50 ? 'pill-warn' : 'pill-bad';
    const href = resultHref(item, sample);
    const question = item.question || 'Untitled submission';
    return el('li', {},
      el('div', { class: 'recent-main' },
        el('span', { class: 'recent-q', title: question }, question),
        el('time', { datetime: item.createdAt }, relativeTime(item.createdAt))),
      el('span', { class: `pill ${st.pill}` }, icon(st.icon), st.label),
      el('span', { class: `pill score-badge ${tone}` }, hasScore ? `Score ${score}` : 'No score'),
      href ? el('a', { class: 'btn btn-sm', href, 'aria-label': `Open: ${question}` }, 'Open')
        : el('span', { class: 'pill' }, 'Example'));
  }));
}

/* ---------------- Empty state ---------------- */

function emptyState() {
  const art = svg('svg', { class: 'empty-art', viewBox: '0 0 200 120', 'aria-hidden': 'true' },
    svg('rect', { x: 20, y: 14, width: 160, height: 92, rx: 12, fill: 'var(--accent-soft)' }),
    svg('path', { d: 'M40 88 70 66 96 74 126 44 160 30', fill: 'none', stroke: 'var(--accent)', 'stroke-width': 3, 'stroke-linecap': 'round', 'stroke-linejoin': 'round', 'stroke-dasharray': '6 7' }),
    svg('circle', { cx: 160, cy: 30, r: 7, fill: 'var(--accent)' }),
    svg('path', { d: 'M38 32h44M38 44h28', stroke: 'var(--border-strong)', 'stroke-width': 5, 'stroke-linecap': 'round' }));
  return el('section', { class: 'card empty rise' },
    art,
    el('h2', {}, 'No submissions yet'),
    el('p', {}, 'Your scores, hints and history will show up here after your first run.'),
    el('div', { class: 'row' },
      el('a', { class: 'btn btn-primary', href: 'workspace.html' }, 'Make your first submission'),
      el('a', { class: 'btn', href: 'result.html?sample=1' }, 'See the sample result')));
}

/* ---------------- Start ---------------- */

let resizing;
window.addEventListener('resize', () => {
  clearTimeout(resizing);
  resizing = setTimeout(() => {
    const host = document.querySelector('.chart');
    if (!host) return;
    $('dash').classList.remove('enter');
    drawChart(host);
  }, 150);
});

renderTopBar('dashboard');
if (sample) {
  $('banner').replaceChildren(el('div', { class: 'banner', role: 'note' }, icon('flask'),
    el('div', {}, el('strong', {}, api.token()
      ? el('a', { href: 'dashboard.html' }, 'Example data — go to your dashboard')
      : 'Example data — sign in to see your own progress'))));
  $('banner').hidden = false;
  load();
} else if (requireAuth()) load();
