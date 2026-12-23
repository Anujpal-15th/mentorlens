import { test } from 'node:test';
import assert from 'node:assert/strict';
import { createApi, TOKEN_KEY } from '../js/api.js';
import { summarize, scoreSeries, relativeTime, hasPending, resultHref, SAMPLE_SUBMISSIONS } from '../js/dashboard-model.js';
import { memoryStorage, fakeFetch } from './helpers.js';

const item = (id, status, score, hintLevel = 0) => ({ id, status, score, hintLevel, question: 'q', createdAt: '2026-12-20T10:15:00Z' });
const list = [item('e', 'QUEUED', null), { ...item('d', 'DONE', 90, 2), passed: true }, item('c', 'FAILED', null, 1), item('b', 'DONE', null), { ...item('a', 'DONE', 71, 4), passed: false }];

test('summarizeCountsAndAverages', () => {
  assert.deepEqual(summarize(list), { total: 5, solved: 1, avgScore: 81, hintsUsed: 7, byStatus: { done: 3, failed: 1, pending: 1 } });
  assert.deepEqual(summarize([]), { total: 0, solved: 0, avgScore: null, hintsUsed: 0, byStatus: { done: 0, failed: 0, pending: 0 } });
});

test('solvedNeedsPassedTrueAndDone', () => {
  const rows = [true, false, null, undefined].map((passed, i) => ({ ...item(i, 'DONE', 50), passed }));
  assert.equal(summarize(rows).solved, 1);
  assert.equal(summarize([{ ...item('f', 'FAILED', null), passed: true }]).solved, 0);
});

test('onlyTheTwoSumSampleRowOpens', () => {
  const open = SAMPLE_SUBMISSIONS.filter((s) => resultHref(s, true));
  assert.equal(open.length, 1);
  assert.match(open[0].question, /^Two Sum/);
  assert.equal(open[0].passed, false); // matches the sample result page
  assert.equal(resultHref(open[0], true), 'result.html?sample=1');
  assert.equal(resultHref({ id: 'a b' }, false), 'result.html?id=a%20b');
});

test('scoreSeriesIsScoredDoneOldestFirstAndKeepsTheLatest', () => {
  assert.deepEqual(scoreSeries(list).map((p) => p.id), ['a', 'd']);
  assert.deepEqual(scoreSeries(list, 1).map((p) => p.id), ['d']);
  assert.deepEqual(scoreSeries([]), []);
});

test('pendingKeepsPolling', () => {
  assert.equal(hasPending(list), true);
  assert.equal(hasPending([item('r', 'RUNNING', null)]), true);
  assert.equal(hasPending([item('a', 'DONE', 1), item('b', 'FAILED', null)]), false);
});

test('relativeTimeSteps', () => {
  const now = Date.parse('2026-12-20T12:00:00Z');
  const at = (ms) => relativeTime(new Date(now - ms).toISOString(), now);
  assert.equal(at(-5000), 'just now');
  assert.equal(at(59000), 'just now');
  assert.equal(at(5 * 60000), '5 min ago');
  assert.equal(at(3 * 3600000), '3 h ago');
  assert.equal(at(2 * 86400000), '2 d ago');
  assert.match(at(60 * 86400000), /2026/);
  assert.equal(relativeTime('nonsense', now), '');
});

test('sampleDataIsNewestFirstAndFinished', () => {
  const times = SAMPLE_SUBMISSIONS.map((s) => Date.parse(s.createdAt));
  assert.deepEqual(times, [...times].sort((a, b) => b - a));
  assert.equal(SAMPLE_SUBMISSIONS.length, 8);
  assert.equal(hasPending(SAMPLE_SUBMISSIONS), false);
  for (const s of SAMPLE_SUBMISSIONS) assert.equal(typeof s.passed, s.status === 'DONE' ? 'boolean' : 'object');
  const { solved, byStatus } = summarize(SAMPLE_SUBMISSIONS);
  assert.ok(solved > 0 && solved < byStatus.done / 2);
});

test('listSubmissionsGetsWithToken', async () => {
  const fetch = fakeFetch([{ status: 200, body: list }]);
  const api = createApi({ fetch, storage: memoryStorage({ [TOKEN_KEY]: 'tok' }), baseUrl: 'http://localhost:8080' });
  assert.deepEqual(await api.listSubmissions(), list);
  assert.equal(fetch.calls[0].url, 'http://localhost:8080/api/submissions');
  assert.equal(fetch.calls[0].method, 'GET');
  assert.equal(fetch.calls[0].headers.Authorization, 'Bearer tok');
});
