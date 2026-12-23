import { test } from 'node:test';
import assert from 'node:assert/strict';
import { createReplay, differingVariables, changedVariables, differenceCallout } from '../js/replay.js';
import { trace } from './helpers.js';

// Real recorded runs of tests/samples/two_sum_sorted_wrong_pointer.py and its fixed version.
const wrong = trace('two_sum_wrong');
const correct = trace('two_sum_correct');
const fd = { step: 8, line: 9, variable: 'left', yours: 1, correct: 0 };

test('differentLineCountsMeetAtTheDifference', () => {
  const run = (...rows) => rows.map(([line, variables], i) => ({ step: i + 1, line, event: 'line', variables }));
  const mine = run([1, {}], [2, { a: 1 }], [3, { a: 5 }], [4, { a: 6 }]);
  const right = run([1, {}], [5, { z: 0 }], [2, { a: 1 }], [3, { a: 2 }], [4, { a: 3 }]);
  const r = createReplay(mine, right, { step: 3, line: 2, variable: 'a', yours: 5, correct: 2, correctStep: 4 });
  assert.equal(r.aligned, false);
  assert.equal(r.total, 4);
  assert.equal(r.current().correct.step, 1);
  assert.equal(r.jumpToDifference().correct.variables.a, 2);
  assert.equal(r.last().correct.step, 5);
  assert.equal(createReplay(wrong, correct, fd).aligned, true);
});

test('startsAtStepOne', () => {
  const r = createReplay(wrong, correct, fd);
  assert.equal(r.current().step, 1);
  assert.equal(r.current().yours.step, 1);
  assert.equal(r.current().correct.step, 1);
  assert.ok(r.current().isFirst);
});

test('backStopsAtStart', () => {
  const r = createReplay(wrong, correct, fd);
  r.back();
  assert.equal(r.back().step, 1);
});

test('nextStopsAtEnd', () => {
  const r = createReplay(wrong, correct, fd);
  for (let i = 0; i < 50; i++) r.next();
  assert.equal(r.current().step, 20);
  assert.ok(r.current().isLast);
});

test('shorterRunHoldsLastStep', () => {
  const r = createReplay(wrong, correct, fd);
  const c = r.last();
  assert.equal(c.yours.step, 20);
  assert.equal(c.correct.step, 17);
  assert.equal(c.correctHeld, true);
  assert.equal(c.yoursHeld, false);
});

test('jumpGoesToStep8', () => {
  const r = createReplay(wrong, correct, fd);
  const c = r.jumpToDifference();
  assert.equal(c.step, 8);
  assert.ok(c.atDifference);
  assert.equal(c.yours.variables.left, 1);
  assert.equal(c.correct.variables.left, 0);
  assert.deepEqual([...differingVariables(c.yours, c.correct)].sort(), ['left', 'right']);
  assert.deepEqual([...changedVariables(wrong[6], c.yours)], ['left']);
  assert.equal(differenceCallout(fd), 'At step 8 your left is 1, the correct value is 0. Line 9 caused it.');
});

test('noCorrectRunStillPlaysYours', () => {
  const r = createReplay(wrong, null, null);
  assert.equal(r.total, 20);
  assert.equal(r.next().step, 2);
  assert.equal(r.current().correct, null);
  assert.equal(r.jumpToDifference().step, 2);
  assert.equal(r.differenceIndex, -1);
});

test('emptyRunDoesNotCrash', () => {
  const r = createReplay([], null, null);
  assert.equal(r.total, 0);
  assert.equal(r.next().yours, null);
});

test('comparesRunsTheWayTheBackendDoes', () => {
  const a = { variables: { seen: { x: 1, y: 2 }, mean: 0.1 + 0.2, n: [1, 2], constructor: 1 } };
  const b = { variables: { seen: { y: 2, x: 1 }, mean: 0.3, n: [1, 3] } };
  assert.deepEqual([...differingVariables(a, b)], ['n']);
  // Within one run any change counts, however small.
  assert.ok(changedVariables(b, a).has('mean'));
  assert.ok(changedVariables(b, a).has('constructor'));
});
