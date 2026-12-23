import { test } from 'node:test';
import assert from 'node:assert/strict';
import { safeNext, storeSubmission } from '../js/ui.js';
import { memoryStorage } from './helpers.js';

test('safeNextRejectsOffSiteAndOddDestinations', () => {
  for (const bad of ['https://evil', '//evil.com', 'javascript:alert(1)', '../x.html', null]) {
    assert.equal(safeNext(bad), 'dashboard.html', String(bad));
  }
  assert.equal(safeNext('result.html?id=abc'), 'result.html?id=abc');
});

test('storeSubmissionKeepsOnlyTheNewest50', () => {
  const storage = memoryStorage();
  Object.defineProperty(globalThis, 'localStorage', { value: storage, configurable: true });
  for (let i = 1; i <= 51; i++) storeSubmission(i, { code: String(i) });
  assert.equal(storage.getItem('mentorlens.sub.1'), null);
  assert.ok(storage.getItem('mentorlens.sub.2'));
  storeSubmission(2, { code: 'again' }); // stored again: counts as newest
  storeSubmission(52, {});
  assert.ok(storage.getItem('mentorlens.sub.2'));
  assert.equal(storage.getItem('mentorlens.sub.3'), null);
  assert.equal(JSON.parse(storage.getItem('mentorlens.subs')).length, 50);
});
