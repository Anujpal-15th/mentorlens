// Progress dashboard: stat tiles, score trend, activity calendar, status breakdown and recent submissions.
import { api, el, svg, icon, alertBox, renderTopBar, requireAuth } from './ui.js';
import { illustration } from './graphics.js';
import { scoreTone } from './format.js';
import {
  POLL_MS, API_LIMIT, SAMPLE_SUBMISSIONS, summarize, scoreSeries, activityCalendar, relativeTime, hasPending, resultHref,
} from './dashboard-model.js';

const $ = (id) => document.getElementById(id);
const sample = new URLSearchParams(location.search).get('sample') === '1';

const STATUS = {
  DONE: { label: 'Done', pill: 'pill-good', icon: 'check' },
  FAILED: { label: 'Not finished', pill: '', icon: 'info' }, // the analysis stopped, whatever the code does
  RUNNING: { label: 'Running', pill: 'pill-accent', icon: 'play' },
  QUEUED: { label: 'Queued', pill: 'pill-warn', icon: 'info' },
};

// A finished run says whether the student's test passed.
const statusOf = (item) => (item.status === 'DONE' && typeof item.passed === 'boolean'
  ? item.passed ? { label: 'Solved', pill: 'pill-good', icon: 'check' } : { label: 'Needs work', pill: 'pill-bad', icon: 'x' }
  : STATUS[item.status] || { label: item.status || 'Unknown', pill: '', icon: 'info' });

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
  root.classList.toggle('enter', first); // the line draws in once, not on every poll
  if (!list.length) {
    series = [];
    root.replaceChildren(emptyState());
    return;
  }
  const s = summarize(list);
  series = scoreSeries(list);
  const chartHost = el('div', { class: 'chart' });
  const capped = list.length >= API_LIMIT;
  root.replaceChildren(
    el('section', { class: 'kpis', 'aria-labelledby': 'kpi-title' },
      el('h2', { class: 'sr-only', id: 'kpi-title' }, capped ? `Summary of your latest ${API_LIMIT} submissions` : 'Summary'),
      solvedTile(s),
      tile('Submissions', s.total, capped ? `latest ${API_LIMIT} only` : null),
      tile('Average score', s.avgScore),
      tile('Hints used', s.hintsUsed)),
    el('div', { class: 'dash-grid' },
      el('div', { class: 'dash-col' },
        card('trend', 'Score trend', chartHost),
        card('status', 'Status', breakdown(s))),
      card('activity', 'Activity', calendar(activityCalendar(list)))),
    card('recent', 'Recent submissions', recent(list)));
  drawChart(chartHost);
}

function card(id, title, body) {
  return el('section', { class: 'card', 'aria-labelledby': `h-${id}` },
    el('div', { class: 'card-head' }, el('h2', { id: `h-${id}` }, title)),
    el('div', { class: 'card-body' }, body));
}

function tile(label, value, note) {
  return el('div', { class: 'card kpi' },
    el('span', { class: 'kpi-label' }, label),
    el('span', { class: 'kpi-value' }, value === null ? '—' : value),
    note ? el('span', { class: 'kpi-note' }, note) : null);
}

// The headline number: runs that passed the student's test, out of those analysed.
function solvedTile(s) {
  const done = s.byStatus.done;
  return el('div', { class: 'card kpi kpi-main' },
    el('span', { class: 'kpi-label' }, 'Solved'),
    el('span', {},
      el('span', { class: 'kpi-value' }, s.solved),
      el('span', { class: 'kpi-of' }, ` of ${done} analysed`)),
    el('span', { class: 'meter', 'aria-hidden': 'true' },
      el('span', { style: `transform:scaleX(${done ? s.solved / done : 0})` })));
}

/* ---------------- Activity calendar ---------------- */

// The squares are a picture; the sentence under them carries the same facts as text.
function calendar(a) {
  return el('div', { class: 'stack' },
    el('div', { class: 'cal-wrap', 'aria-hidden': 'true' },
      el('div', { class: 'cal' }, a.weeks.flat().map((day) => (day
        ? el('span', { class: `day level-${day.level}`, title: day.label })
        : el('span')))),
      el('div', { class: 'cal-axis' }, el('span', {}, a.start), el('span', {}, 'This week'))),
    el('p', {}, a.summary),
    a.note ? el('p', { class: 'cal-note' }, a.note) : null);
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
  const left = 36, right = 12, top = 24, bottom = 30;
  const x = (i) => left + (i * (W - left - right)) / (series.length - 1);
  const y = (score) => top + ((100 - score) * (H - top - bottom)) / 100;
  const line = series.map((p, i) => `${i ? 'L' : 'M'}${x(i).toFixed(1)} ${y(p.score).toFixed(1)}`).join(' ');
  const text = (tx, ty, anchor, value, cls = '') => {
    const t = svg('text', { x: tx, y: ty, 'text-anchor': anchor, class: cls, 'aria-hidden': 'true' });
    t.textContent = value;
    return t;
  };
  const scores = series.map((p) => p.score);
  const summary = `Score trend over ${series.length} submissions, oldest to newest: from ${scores[0]} to ${scores.at(-1)}, lowest ${Math.min(...scores)}, highest ${Math.max(...scores)}.`;
  const describe = (p) => `Score ${p.score} · ${shortDate(p.createdAt)} · ${p.question || 'Untitled submission'}`;
  // Shows the hovered or focused point; the latest one otherwise. Screen readers get each point's label.
  const readout = el('p', { class: 'chart-readout', 'aria-hidden': 'true' }, describe(series.at(-1)));
  const show = (p) => () => { readout.textContent = describe(p); };

  host.replaceChildren(svg('svg', { viewBox: `0 0 ${W} ${H}`, role: 'group', 'aria-label': summary },
    [0, 50, 100].map((v) => [
      svg('line', { class: 'grid', x1: left, x2: W - right, y1: y(v), y2: y(v) }),
      text(left - 8, y(v) + 4, 'end', String(v)),
    ]).flat(),
    text(left, H - 8, 'start', shortDate(series[0].createdAt)),
    text(W - right, H - 8, 'end', shortDate(series.at(-1).createdAt)),
    svg('path', { class: 'area', d: `${line} L${x(series.length - 1)} ${y(0)} L${x(0)} ${y(0)} Z` }),
    svg('path', { class: 'line', d: line, pathLength: 1 }),
    text(W - right + 4, y(scores.at(-1)) - 11, 'end', String(scores.at(-1)), 'last-value'),
    series.map((p, i) => {
      const point = svg('g', { class: 'point', tabindex: 0, role: 'img', 'aria-label': describe(p) },
        svg('circle', { class: 'hit', cx: x(i), cy: y(p.score), r: 12 }),
        svg('circle', { class: 'dot', cx: x(i), cy: y(p.score), r: 4.5 }));
      point.addEventListener('pointerenter', show(p));
      point.addEventListener('focus', show(p));
      return point;
    })), readout);
}

/* ---------------- Status breakdown ---------------- */

function breakdown(s) {
  const parts = [
    ['done', 'Solved', s.solved],
    ['work', 'Needs work', s.byStatus.done - s.solved],
    ['failed', 'Not finished', s.byStatus.failed],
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
    const st = statusOf(item);
    const hasScore = Number.isFinite(item.score);
    const score = hasScore ? Math.round(item.score) : null;
    const tone = hasScore ? `pill-${scoreTone(score)}` : '';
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
  return el('section', { class: 'card empty' },
    illustration('empty'),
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
      : 'Example data — log in to see your own progress'))));
  $('banner').hidden = false;
  load();
} else if (requireAuth()) load();
