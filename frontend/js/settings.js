// Settings page: your account and your own AI provider key.
import { api, el, renderTopBar, requireAuth, alertBox, toast } from './ui.js';
import { PROVIDERS, provider, validate, savedLine } from './settings-model.js';

const $ = (id) => document.getElementById(id);
const FIELDS = { provider: 'provider', model: 'model', apiKey: 'api-key' };
let saved = null; // {provider, model, hint} or null
let busy = false;

const spinner = () => el('span', { class: 'spinner', 'aria-hidden': 'true' });

function followProvider() {
  const p = provider($('provider').value);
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

function hideKey() {
  $('api-key').type = 'password';
  $('key-toggle').textContent = 'Show';
  $('key-toggle').setAttribute('aria-label', 'Show API key');
}

function showSaved(ai) {
  saved = ai || null;
  $('saved-line').textContent = savedLine(saved) || 'No key saved. The server’s key is used.';
  $('test-btn').hidden = $('remove-btn').hidden = $('test-help').hidden = !saved;
}

// Runs one request at a time. aria-disabled (not disabled) keeps keyboard focus on the button.
async function run(button, label, work) {
  if (busy) return;
  busy = true;
  const buttons = ['save-btn', 'test-btn', 'remove-btn'].map($);
  for (const b of buttons) b.setAttribute('aria-disabled', 'true');
  const text = button.textContent;
  button.replaceChildren(spinner(), label);
  $('form-message').replaceChildren();
  try {
    await work();
  } catch (err) {
    $('form-message').replaceChildren(alertBox('error', err.message || 'Something went wrong. Please try again.'));
  } finally {
    busy = false;
    for (const b of buttons) b.removeAttribute('aria-disabled');
    button.textContent = text;
  }
}

function onSave(e) {
  e.preventDefault();
  if (busy) return;
  const form = { provider: $('provider').value, model: $('model').value.trim(), apiKey: $('api-key').value.trim() };
  const errors = validate(form);
  Object.values(FIELDS).forEach(clearError);
  const invalid = Object.keys(errors);
  for (const k of invalid) setError(FIELDS[k], errors[k]);
  if (invalid.length) return $(FIELDS[invalid[0]]).focus();
  run($('save-btn'), 'Saving', async () => {
    const ai = await api.saveAiKey(form.provider, form.model, form.apiKey);
    $('api-key').value = '';
    hideKey();
    showSaved(ai);
    $('model').value = ai.model || '';
    toast('good', 'API key saved.');
  });
}

function onTest() {
  run($('test-btn'), 'Testing', async () => {
    const res = await api.testAiKey();
    $('form-message').replaceChildren(res?.ok
      ? alertBox('good', 'The saved key answered.', 'Works.')
      : alertBox('error', res?.message || 'The provider rejected the request.', 'Test failed.'));
  });
}

function onRemove() {
  if (busy || !confirm('Remove your saved API key? Your submissions will use the server’s key again.')) return;
  run($('remove-btn'), 'Removing', async () => {
    await api.deleteAiKey();
    showSaved(null);
    $('api-key').focus(); // the Remove button is now hidden
    toast('good', 'API key removed.');
  });
}

async function load() {
  const status = $('load-status');
  status.replaceChildren(el('p', { class: 'row', role: 'status' }, spinner(), 'Loading your settings'));
  try {
    const me = await api.me();
    $('account-email').textContent = me.email || api.email() || '';
    if (me.ai && provider(me.ai.provider)) {
      $('provider').value = me.ai.provider;
      $('model').value = me.ai.model || '';
    }
    followProvider();
    showSaved(me.ai);
    status.replaceChildren();
    $('ai-form').hidden = false;
  } catch (err) {
    status.replaceChildren(el('div', { class: 'stack' },
      alertBox('error', err.message || 'Could not load your settings.'),
      el('div', {}, el('button', { class: 'btn', type: 'button', onclick: load }, 'Retry'))));
  }
}

function init() {
  renderTopBar('settings');
  $('account-email').textContent = api.email() || 'Signed in';
  $('provider').append(...PROVIDERS.map((p) => el('option', { value: p.id }, p.label)));
  $('provider').addEventListener('change', () => {
    // A model name belongs to one provider, so keep it only when going back to the saved one.
    $('model').value = saved?.provider === $('provider').value ? saved.model || '' : '';
    followProvider();
  });
  for (const id of Object.values(FIELDS)) $(id).addEventListener('input', () => clearError(id));
  $('key-toggle').addEventListener('click', () => {
    if ($('api-key').type === 'text') return hideKey();
    $('api-key').type = 'text';
    $('key-toggle').textContent = 'Hide';
    $('key-toggle').setAttribute('aria-label', 'Hide API key');
  });
  $('ai-form').addEventListener('submit', onSave);
  $('test-btn').addEventListener('click', onTest);
  $('remove-btn').addEventListener('click', onRemove);
  load();
}

if (requireAuth()) init();
