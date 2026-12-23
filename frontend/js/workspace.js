import { api, renderTopBar, requireAuth, alertBox, storeJson, loadJson, storeSubmission, toast, spinner, draftKey } from './ui.js';
import { SAMPLE_QUESTION, SAMPLE_CODE, SAMPLE_INPUT, SAMPLE_EXPECTED } from './sample.js';

const MONACO = 'https://cdn.jsdelivr.net/npm/monaco-editor@0.52.2/min';
const $ = (id) => document.getElementById(id);
let editor = null; // Monaco instance once loaded; the textarea is the fallback
const CODE_MAX = 20000;
const FIELDS = ['question', 'input-text', 'expected-text'];
const EXAMPLE = { code: SAMPLE_CODE, question: SAMPLE_QUESTION, 'input-text': SAMPLE_INPUT, 'expected-text': SAMPLE_EXPECTED };
const values = () => ({ code: code(), ...Object.fromEntries(FIELDS.map((id) => [id, $(id).value])) });
let dirty = false; // edited since the page loaded or the last successful submit
let busy = false;
let saveTimer = null;

function loadMonaco() {
  return new Promise((resolve, reject) => {
    const timer = setTimeout(() => reject(new Error('timeout')), 12000);
    // Workers must be same-origin, so start them from a data: URL that imports the CDN worker.
    window.MonacoEnvironment = {
      getWorkerUrl: () => `data:text/javascript;charset=utf-8,${encodeURIComponent(
        `self.MonacoEnvironment={baseUrl:'${MONACO}/'};importScripts('${MONACO}/vs/base/worker/workerMain.js');`)}`,
    };
    const s = document.createElement('script');
    s.src = `${MONACO}/vs/loader.js`;
    s.onerror = () => { clearTimeout(timer); reject(new Error('loader failed')); };
    s.onload = () => {
      window.require.config({ paths: { vs: `${MONACO}/vs` } });
      window.require(['vs/editor/editor.main'], () => { clearTimeout(timer); resolve(window.monaco); },
        (err) => { clearTimeout(timer); reject(err); });
    };
    document.head.append(s);
  });
}

async function startEditor() {
  const fallback = $('code-fallback');
  try {
    const monaco = await loadMonaco();
    monaco.editor.defineTheme('mentorlens', {
      base: 'vs', inherit: true, rules: [],
      colors: { 'editor.background': '#ffffff', 'editor.lineHighlightBackground': '#f3f6f6', 'editor.lineHighlightBorder': '#f3f6f6', 'editorLineNumber.foreground': '#5a6970' },
    });
    $('editor-host').hidden = false;
    editor = monaco.editor.create($('editor-host'), {
      value: fallback.value, placeholder: fallback.placeholder, language: 'python', theme: 'mentorlens', automaticLayout: true,
      fontFamily: 'Geist Mono, Consolas, monospace', fontSize: 13.5, lineHeight: 22,
      minimap: { enabled: false }, scrollBeyondLastLine: false, tabSize: 4, insertSpaces: true,
      padding: { top: 12 }, renderLineHighlight: 'all', ariaLabel: 'Your solution code',
    });
    editor.onDidChangeModelContent(() => {
      codeField()?.removeAttribute('aria-invalid');
      changed();
    });
    codeField()?.setAttribute('aria-describedby', 'tab-hint submit-message');
    fallback.hidden = true;
    $('editor-status').textContent = 'Monaco editor';
  } catch {
    $('editor-status').textContent = 'Plain editor (Monaco could not load)';
    $('tab-hint').textContent = 'Press Esc, then Tab, to move focus out of the editor.';
    const indents = tabIndenter();
    fallback.addEventListener('keydown', (e) => { // keep Tab for indentation in the plain editor
      if (!indents(e)) return;
      e.preventDefault();
      fallback.setRangeText('    ', fallback.selectionStart, fallback.selectionEnd, 'end');
    });
  }
}

const code = () => (editor ? editor.getValue() : $('code-fallback').value);
// The focusable code control: Monaco's own textarea, or the plain one.
const codeField = () => (editor ? $('editor-host').querySelector('textarea') : $('code-fallback'));

export function missingFields({ code, question, failingTest }) {
  return [
    !code.trim() && ['code', 'your code'],
    !question && ['question', 'the question'],
    !failingTest.inputText && ['input-text', 'the failing test input'],
    !failingTest.expectedText && ['expected-text', 'the expected output'],
  ].filter(Boolean);
}

// Puts the AI's question and test into the fields the student left empty. An expected output without its input
// belongs to no known test, so a new input always brings its own output.
export function withAiTest(payload, found) {
  const { inputText, expectedText } = payload.failingTest;
  return {
    ...payload,
    question: payload.question || found.question,
    failingTest: inputText
      ? { inputText, expectedText: expectedText || found.expectedText }
      : { inputText: found.inputText, expectedText: found.expectedText },
  };
}

// The three things a student gives, each done when none of its fields is missing.
export function steps(payload) {
  const missing = new Set(missingFields(payload).map(([id]) => id));
  return {
    code: !missing.has('code'),
    question: !missing.has('question'),
    test: !missing.has('input-text') && !missing.has('expected-text'),
  };
}

const readPayload = () => ({
  language: 'python',
  question: $('question').value.trim(),
  code: code(),
  failingTest: { inputText: $('input-text').value.trim(), expectedText: $('expected-text').value.trim() },
});

// Keydown filter for the plain editor: true when Tab should indent. Esc, then Tab, leaves the field.
export function tabIndenter() {
  let leave = false;
  return ({ key, shiftKey }) => {
    if (key === 'Shift') return false;
    const indent = key === 'Tab' && !shiftKey && !leave;
    leave = key === 'Escape';
    return indent;
  };
}

/* Draft, counters, progress */

// Counters only appear from 80% of a field's limit.
function count(id, length, max) {
  const node = $(`${id}-count`);
  node.hidden = length < max * 0.8;
  node.textContent = `${length.toLocaleString()} / ${max.toLocaleString()} characters`;
  node.classList.toggle('is-over', length >= max);
}

function updateProgress() {
  for (const [step, done] of Object.entries(steps(readPayload()))) {
    const item = document.querySelector(`[data-step="${step}"]`);
    item.classList.toggle('is-done', done);
    item.querySelector('span').textContent = done ? ': added' : ': needed';
  }
}

function updateCounts() {
  updateProgress();
  count('code', code().length, CODE_MAX);
  for (const id of FIELDS) count(id, $(id).value.length, $(id).maxLength);
}

function saveDraft() {
  clearTimeout(saveTimer);
  if (!api.email()) return; // logged out: never write code back into this browser
  storeJson(draftKey(), values());
}

function changed() {
  dirty = true;
  $('submit-message').replaceChildren(); // an old error no longer describes the form
  updateCounts();
  clearTimeout(saveTimer);
  saveTimer = setTimeout(saveDraft, 400);
}

function fill(next) {
  for (const id of FIELDS) $(id).value = next[id];
  $('code-fallback').value = next.code;
  editor?.setValue(next.code);
  clearInvalid();
  updateCounts();
}

function clearInvalid() {
  for (const node of [codeField(), ...FIELDS.map($)]) node?.removeAttribute('aria-invalid');
}

function loadExample() {
  const current = values();
  const wouldLose = Object.keys(EXAMPLE).some((k) => current[k].trim() && current[k] !== EXAMPLE[k]);
  if (wouldLose && !confirm('Replace your current draft with the Two Sum example?')) return;
  fill(EXAMPLE);
  saveDraft();
  dirty = false;
  toast('good', 'Two Sum example loaded.');
}

function clearForm() {
  if (Object.values(values()).some((v) => v.trim()) && !confirm('Clear your code, question and test?')) return;
  fill({ code: '', question: '', 'input-text': '', 'expected-text': '' });
  saveDraft();
  dirty = false;
  $('submit-message').replaceChildren();
}

function show(kind, text, title) {
  $('submit-message').replaceChildren(alertBox(kind, text, title));
}

// Asks the AI for whatever is missing and shows it. Resolves to whether the code fails the test.
async function fillWithAi(payload) {
  const found = await api.findTest(payload.code, payload.question, payload.failingTest.inputText);
  const next = withAiTest(payload, found);
  $('question').value = next.question;
  $('input-text').value = next.failingTest.inputText;
  $('expected-text').value = next.failingTest.expectedText;
  clearInvalid();
  updateCounts();
  saveDraft();
  return found.fails;
}

const PASSES = 'Your code gave the right answer on every test the AI tried. Add the test it fails, then press Analyse.';

async function onAiFill() {
  if (busy) return;
  const payload = readPayload();
  if (!payload.code.trim()) {
    show('error', 'Paste your code first.');
    return editor ? editor.focus() : $('code-fallback').focus();
  }
  if (!missingFields(payload).length) {
    if (!confirm('Replace this test with a new one from AI? Your question stays.')) return;
    payload.failingTest = { inputText: '', expectedText: '' };
  }
  const btn = $('ai-fill');
  busy = true;
  btn.setAttribute('aria-disabled', 'true');
  btn.replaceChildren(spinner(), 'Finding a test…');
  show('info', 'AI is reading your code and trying tests on it. This can take up to a minute.');
  try {
    const fails = await fillWithAi(payload);
    if (fails) show('good', 'Your code fails this test. Check the question, change anything you like, then press Analyse.');
    else show('info', PASSES);
  } catch (err) {
    show('error', err.message || 'Something went wrong. Please try again.');
  } finally {
    btn.removeAttribute('aria-disabled');
    btn.textContent = 'Fill in with AI';
    resetButton();
  }
}

async function onSubmit(e) {
  e.preventDefault();
  if (busy) return;
  let payload = readPayload();
  $('submit-message').replaceChildren();
  clearInvalid();
  if (!payload.code.trim()) {
    show('error', 'Please add your code.');
    codeField()?.setAttribute('aria-invalid', 'true');
    (editor || $('code-fallback')).focus();
    return;
  }
  if (payload.code.length > CODE_MAX) return show('error', `Your code is over the ${CODE_MAX.toLocaleString()} character limit.`);

  const btn = $('submit-btn');
  busy = true;
  btn.disabled = true;
  saveDraft();
  try {
    if (missingFields(payload).length) {
      btn.replaceChildren(spinner(), 'Finding a test…');
      show('info', 'AI is working out the question and trying tests on your code. This can take up to a minute.');
      const ownTest = steps(payload).test; // the student's own test is used whatever the AI thinks of it
      const fails = await fillWithAi(payload);
      if (!fails && !ownTest) {
        show('info', PASSES);
        return resetButton();
      }
      payload = readPayload();
      $('submit-message').replaceChildren();
    }
    btn.replaceChildren(spinner(), 'Analysing…');
    const reply = await api.submit(payload);
    const id = reply && (typeof reply.id === 'string' || typeof reply.id === 'number') ? String(reply.id) : '';
    if (!id) throw new Error('The server accepted the submission but did not return its id. Please try again.');
    // The result API does not return the code, so keep it in this browser for the replay panes.
    storeSubmission(id, { code: payload.code, question: payload.question, ...payload.failingTest });
    dirty = false;
    location.assign(`result.html?id=${encodeURIComponent(id)}`);
  } catch (err) {
    if (err.status === 429) show('warn', err.message, 'Limit reached.');
    else if (err.status === 400) show('error', err.message, 'Please check your submission.');
    else show('error', err.message || 'Something went wrong. Please try again.');
    resetButton();
  }
}

function resetButton() {
  busy = false;
  $('submit-btn').disabled = false;
  $('submit-btn').textContent = 'Analyse my solution';
}

if (typeof document !== 'undefined' && requireAuth()) { // the guard lets node tests import the helpers
  renderTopBar('workspace');
  const draft = loadJson(draftKey());
  const restored = draft && Object.keys(EXAMPLE).every((k) => typeof draft[k] === 'string');
  if (restored) fill(draft);
  else updateCounts(); // the browser may have refilled fields itself
  if (restored && Object.keys(EXAMPLE).some((k) => draft[k].trim())) toast('info', 'Your draft was restored.');
  $('submit-form').addEventListener('submit', onSubmit);
  $('submit-form').addEventListener('input', (e) => {
    if (e.target.closest('#editor-host')) return;
    e.target.removeAttribute('aria-invalid');
    changed();
  });
  $('load-example').addEventListener('click', loadExample);
  $('ai-fill').addEventListener('click', onAiFill);
  $('clear-form').addEventListener('click', clearForm);
  // Capture phase, so Monaco does not take Ctrl+Enter for "insert line below".
  document.addEventListener('keydown', (e) => {
    if (e.key !== 'Enter' || !(e.ctrlKey || e.metaKey)) return;
    e.preventDefault();
    e.stopPropagation();
    $('submit-form').requestSubmit();
  }, true);
  window.addEventListener('beforeunload', (e) => {
    if (!dirty || !code().trim() || !api.email()) return;
    saveDraft();
    e.preventDefault();
    e.returnValue = '';
  });
  window.addEventListener('pageshow', (e) => { if (e.persisted) resetButton(); });
  startEditor();
}
