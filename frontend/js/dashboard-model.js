// Dashboard numbers without the DOM. `list` is what GET /api/submissions returns: newest first.

export const POLL_MS = 4000;
export const SERIES_LIMIT = 20;

const PENDING = new Set(['QUEUED', 'RUNNING']);

export const hasPending = (list) => list.some((s) => PENDING.has(s.status));

const scored = (s) => s.status === 'DONE' && Number.isFinite(s.score);
const clamp = (n) => Math.max(0, Math.min(100, Math.round(n)));

export function summarize(list) {
  const byStatus = { done: 0, failed: 0, pending: 0 };
  let hintsUsed = 0;
  let solved = 0; // passed the student's own test; DONE alone only means analysed
  for (const s of list) {
    if (s.status === 'DONE') byStatus.done++;
    else if (s.status === 'FAILED') byStatus.failed++;
    else if (PENDING.has(s.status)) byStatus.pending++;
    hintsUsed += Number(s.hintLevel) || 0;
    if (s.status === 'DONE' && s.passed === true) solved++;
  }
  const scores = list.filter(scored).map((s) => clamp(s.score));
  return {
    total: list.length,
    solved,
    avgScore: scores.length ? Math.round(scores.reduce((a, b) => a + b, 0) / scores.length) : null,
    hintsUsed,
    byStatus,
  };
}

// The latest scored DONE submissions, oldest first.
export function scoreSeries(list, limit = SERIES_LIMIT) {
  return list.filter(scored).slice(0, limit).reverse()
    .map((s) => ({ id: s.id, score: clamp(s.score), createdAt: s.createdAt, question: s.question || '' }));
}

export function relativeTime(iso, now = Date.now()) {
  const then = Date.parse(iso);
  if (Number.isNaN(then)) return '';
  const min = Math.floor((now - then) / 60000);
  if (min < 1) return 'just now'; // also covers a server clock slightly ahead
  if (min < 60) return `${min} min ago`;
  if (min < 1440) return `${Math.floor(min / 60)} h ago`;
  if (min < 43200) return `${Math.floor(min / 1440)} d ago`;
  return new Date(then).toLocaleDateString(undefined, { day: 'numeric', month: 'short', year: 'numeric' });
}

const ago = (hours) => new Date(Date.now() - hours * 3600000).toISOString();
const demo = (n, hours, status, passed, score, hintLevel, question) =>
  ({ id: `demo-${n}`, status, passed, question, createdAt: ago(hours), score, firstDifferenceLine: null, hintLevel });

// Demo rows are made up; only the Two Sum row has a result page behind it (result.html?sample=1).
const SAMPLE_RESULT_ID = 'demo-8';

// Where a row's "Open" goes, or null when there is nothing to open.
export function resultHref(item, sample) {
  if (sample) return item.id === SAMPLE_RESULT_ID ? 'result.html?sample=1' : null;
  return `result.html?id=${encodeURIComponent(item.id)}`;
}

export const SAMPLE_SUBMISSIONS = [
  demo(8, 2, 'DONE', false, 72, 1, 'Two Sum: return the indices of the two numbers that add up to target.'),
  demo(7, 5, 'DONE', true, 85, 1, 'Valid Parentheses: decide whether the brackets in a string are balanced.'),
  demo(6, 27, 'FAILED', null, null, 0, 'Merge Intervals: merge all overlapping intervals.'),
  demo(5, 50, 'DONE', false, 74, 2, 'Best Time to Buy and Sell Stock: find the largest profit from one trade.'),
  demo(4, 76, 'DONE', true, 80, 1, 'Binary Search: return the index of target in a sorted list, or -1.'),
  demo(3, 121, 'DONE', false, 58, 3, 'Longest Substring Without Repeating Characters.'),
  demo(2, 170, 'DONE', false, 63, 2, 'Reverse a Linked List.'),
  demo(1, 240, 'DONE', false, 45, 4, 'Maximum Subarray: find the contiguous subarray with the largest sum.'),
];
