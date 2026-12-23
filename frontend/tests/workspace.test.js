import { test } from 'node:test';
import assert from 'node:assert/strict';
import { missingFields, steps, tabIndenter, withAiTest } from '../js/workspace.js';

test('missingFieldsAreListedInPageOrder', () => {
  const ids = (p) => missingFields(p).map(([id]) => id);
  assert.deepEqual(ids({ code: '  \n', question: '', failingTest: { inputText: '', expectedText: '' } }),
    ['code', 'question', 'input-text', 'expected-text']);
  assert.deepEqual(ids({ code: 'x', question: 'q', failingTest: { inputText: '', expectedText: '1' } }), ['input-text']);
  assert.deepEqual(ids({ code: 'x', question: 'q', failingTest: { inputText: 'a', expectedText: '1' } }), []);
});

test('aiFillsOnlyWhatTheStudentLeftEmpty', () => {
  const found = { question: 'AI q', inputText: 'a = 1', expectedText: '2', fails: true };
  const fill = (question, inputText, expectedText) => {
    const r = withAiTest({ code: 'x', question, failingTest: { inputText, expectedText } }, found);
    return [r.question, r.failingTest.inputText, r.failingTest.expectedText];
  };
  assert.deepEqual(fill('', '', ''), ['AI q', 'a = 1', '2']);
  assert.deepEqual(fill('mine', '', ''), ['mine', 'a = 1', '2']);
  assert.deepEqual(fill('mine', 'a = 9', ''), ['mine', 'a = 9', '2']);
  assert.deepEqual(fill('mine', 'a = 9', '18'), ['mine', 'a = 9', '18']);
  assert.deepEqual(fill('', '', '7'), ['AI q', 'a = 1', '2']); // an output with no input belongs to no test
});

test('tabIndentsUnlessEscapeCameFirst', () => {
  const indents = tabIndenter();
  const press = (key, shiftKey = false) => indents({ key, shiftKey });
  assert.equal(press('Tab'), true);
  assert.equal(press('Tab', true), false); // Shift+Tab always leaves
  press('Escape');
  assert.equal(press('Tab'), false);
  assert.equal(press('Tab'), true); // one Tab only
  press('Escape');
  press('a');
  assert.equal(press('Tab'), true);
});

test('aStepTicksOnlyWhenAllItsFieldsAreFilled', () => {
  const filled = (inputText, expectedText) => steps({ code: 'x', question: '', failingTest: { inputText, expectedText } });
  assert.deepEqual(filled('a', ''), { code: true, question: false, test: false });
  assert.deepEqual(filled('a', '1'), { code: true, question: false, test: true });
});
