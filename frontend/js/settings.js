// Settings page: your account and your own AI provider key.
import { api, el, renderTopBar, requireAuth, alertBox, icon, spinner, bindReveal } from './ui.js';
import { PROVIDERS, provider, validate, savedKey } from './settings-model.js';

const $ = (id) => document.getElementById(id);
const FIELDS = { model: 'model', apiKey: 'api-key' };
let saved = null; // {provider, model, hint} or null
let busy = false;
let hideKey;

const radios = () => $('ai-form').elements.provider;

function followProvider() {
  const p = provider(radios().value);
  $('model').placeholder = p.placeholder;
  $('model').required = p.modelRequired;
  $('model-help').textContent = p.help;
  clearError('model');
}

function setError(id, text) {
  $(id).setAttribute('aria-invalid', 'true');
  $(`${id}-error`).textContent = text;
}

function clearError(id) {
  $(id).removeAttribute('aria-invalid');
  $(`${id}-error`).textContent = '';
}

function showSaved(ai) {
  saved = ai || null;
  const k = savedKey(saved);
  const pill = (kind, text) => el('span', { class: `pill pill-${kind}` }, el('span', { class: 'dot' }), text);
  const item = (term, value, cls) => value && el('div', {}, el('dt', {}, term), el('dd', { class: cls }, value));
  $('saved-key').replaceChildren(el('div', { class: 'saved-facts fade-in' }, ...(k ? [
    el('dl', {}, item('Provider', k.provider), item('Model', k.model, 'mono'), item('Key ends in', k.last4, 'mono')),
    k.readable ? pill('good', 'Readable') : pill('warn', 'Save the key again'),
  ] : [el('p', {}, 'No key saved. The server’s Google Gemini key is used.')])));
  $('test-btn').hidden = $('remove-btn').hidden = !saved;
}

// The message beside a button: kind is 'busy', 'good' or 'error'; no kind clears it.
function say(id, kind, text) {
  const note = $(id);
  note.className = `action-note ${kind ? `is-${kind}` : ''}`;
  note.replaceChildren(...(kind ? [kind === 'busy' ? spinner() : icon(kind === 'good' ? 'check' : 'alert'), el('span', {}, text)] : []));
}

// Runs one request at a time. aria-disabled (not disabled) keeps keyboard focus on the button.
async function run(note, label, work) {
  if (busy) return;
  busy = true;
  const buttons = ['save-btn', 'test-btn', 'remove-btn'].map($);
  for (const b of buttons) b.setAttribute('aria-disabled', 'true');
  say('save-note');
  say('key-note');
  say(note, 'busy', label);
  try {
    say(note, ...await work());
  } catch (err) {
    say(note, 'error', err.message || 'Something went wrong. Please try again.');
  } finally {
    busy = false;
    for (const b of buttons) b.removeAttribute('aria-disabled');
  }
}

function onSave(e) {
  e.preventDefault();
  if (busy) return;
  const form = { provider: radios().value, model: $('model').value.trim(), apiKey: $('api-key').value.trim() };
  const errors = validate(form, saved);
  Object.values(FIELDS).forEach(clearError);
  say('save-note');
  const invalid = Object.keys(errors);
  for (const k of invalid) setError(FIELDS[k], errors[k]);
  if (invalid.length) return $(FIELDS[invalid[0]]).focus();
  run('save-note', 'Saving…', async () => {
    const ai = await api.saveAiKey(form.provider, form.model, form.apiKey);
    $('api-key').value = '';
    hideKey();
    showSaved(ai);
    $('model').value = ai.model || '';
    return ['good', 'Saved.'];
  });
}

function onTest() {
  run('key-note', 'Testing…', async () => {
    const res = await api.testAiKey();
    return res?.ok
      ? ['good', 'Works. The saved key answered.']
      : ['error', `Test failed: ${res?.message || 'the provider rejected the request.'}`];
  });
}

function onRemove() {
  if (busy || !confirm('Remove your saved API key? Your submissions will use the server’s key again.')) return;
  run('key-note', 'Removing…', async () => {
    await api.deleteAiKey();
    showSaved(null);
    $('api-key').focus(); // the Remove button is now hidden
    return ['good', 'Key removed.'];
  });
}

async function load() {
  const status = $('load-status');
  status.replaceChildren(el('p', { class: 'row', role: 'status' }, spinner(), 'Loading your settings'));
  try {
    const me = await api.me();
    $('account-email').textContent = me.email || api.email() || '';
    if (me.ai && provider(me.ai.provider)) {
      radios().value = me.ai.provider;
      $('model').value = me.ai.model || '';
    }
    followProvider();
    showSaved(me.ai);
    status.replaceChildren();
    $('ai-body').hidden = false;
  } catch (err) {
    status.replaceChildren(el('div', { class: 'stack' },
      alertBox('error', err.message || 'Could not load your settings.'),
      el('div', {}, el('button', { class: 'btn', type: 'button', onclick: load }, 'Retry'))));
  }
}

function init() {
  renderTopBar('settings');
  $('account-email').textContent = api.email() || 'Signed in';
  $('providers').append(...PROVIDERS.map((p, i) => el('label', { class: 'provider' },
    el('input', { type: 'radio', name: 'provider', value: p.id, checked: i === 0, 'aria-labelledby': `p-${p.id}`, 'aria-describedby': `p-${p.id}-about` }),
    el('span', {},
      el('strong', { id: `p-${p.id}` }, p.name),
      el('span', { id: `p-${p.id}-about` }, p.about)))));
  $('providers').addEventListener('change', () => {
    // A model name belongs to one provider, so keep it only when going back to the saved one.
    $('model').value = saved?.provider === radios().value ? saved.model || '' : '';
    followProvider();
    say('save-note');
  });
  for (const id of Object.values(FIELDS)) $(id).addEventListener('input', () => {
    clearError(id);
    if (!busy) say('save-note');
  });
  hideKey = bindReveal($('api-key'), $('key-toggle'), 'API key');
  $('ai-form').addEventListener('submit', onSave);
  $('test-btn').addEventListener('click', onTest);
  $('remove-btn').addEventListener('click', onRemove);
  load();
}

if (requireAuth()) init();
