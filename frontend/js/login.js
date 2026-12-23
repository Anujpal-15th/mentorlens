import { BASE_KEY, DEFAULT_BASE, readKey, writeKey, createApi } from './api.js';
import { renderTopBar, brandMark, alertBox, safeNext, toast } from './ui.js';

let storage = null;
try { storage = localStorage; } catch { storage = null; }

const $ = (id) => document.getElementById(id);
const params = new URLSearchParams(location.search);
let mode = 'login';

function setMode(next) {
  mode = next;
  const register = mode === 'register';
  $('tab-login').setAttribute('aria-selected', String(!register));
  $('tab-register').setAttribute('aria-selected', String(register));
  $('consent-row').hidden = !register;
  $('password-help').hidden = !register;
  $('password').autocomplete = register ? 'new-password' : 'current-password';
  $('auth-submit').textContent = register ? 'Create account' : 'Log in';
  $('auth-message').replaceChildren();
  ['email', 'password', 'consent'].forEach(clearError);
}

function fieldError(id, text) {
  $(id).setAttribute('aria-invalid', 'true');
  $(`${id}-error`).textContent = text;
  $(id).focus();
}

function clearError(id) {
  $(id).removeAttribute('aria-invalid');
  $(`${id}-error`).textContent = '';
}

function friendly(err) {
  if (err.status === 401) return 'That email or password is not right. Please try again.';
  if (err.status === 429) return err.message || 'Too many attempts. Wait a minute, then try again.';
  return err.message || 'Something went wrong. Please try again.'; // status 0 already explains itself
}

function show(kind, text) {
  $('auth-message').replaceChildren(alertBox(kind, text));
}

async function onSubmit(e) {
  e.preventDefault();
  const email = $('email').value.trim();
  const password = $('password').value;
  $('auth-message').replaceChildren();
  if (!email || !$('email').checkValidity()) return fieldError('email', 'Enter a valid email address.');
  if (!password) return fieldError('password', 'Enter your password.');
  if (mode === 'register') {
    if (password.length < 8) return fieldError('password', 'Use a password of at least 8 characters.');
    if (!$('consent').checked) return fieldError('consent', 'Please agree to the AI provider notice to create an account.');
  }

  const button = $('auth-submit');
  const label = button.textContent;
  button.disabled = true;
  button.replaceChildren(Object.assign(document.createElement('span'), { className: 'spinner' }), mode === 'register' ? 'Creating account' : 'Logging in');
  try {
    const api = createApi();
    if (mode === 'register') await api.register(email, password, true);
    else await api.login(email, password);
    location.assign(safeNext(params.get('next')));
  } catch (err) {
    show('error', friendly(err));
    button.disabled = false;
    button.textContent = label;
  }
}

renderTopBar('login');
$('hero-mark').append(brandMark());
$('tab-login').addEventListener('click', () => setMode('login'));
$('tab-register').addEventListener('click', () => setMode('register'));
$('auth-form').addEventListener('submit', onSubmit);
for (const id of ['email', 'password', 'consent']) $(id).addEventListener('input', () => clearError(id));
$('pw-toggle').addEventListener('click', () => {
  const reveal = $('password').type === 'password';
  $('password').type = reveal ? 'text' : 'password';
  $('pw-toggle').textContent = reveal ? 'Hide' : 'Show';
  $('pw-toggle').setAttribute('aria-label', reveal ? 'Hide password' : 'Show password');
});
if (params.get('expired')) show('warn', 'Your session ended. Please log in again.');
else if (params.get('next')) {
  $('next-info').append(alertBox('info', 'Log in to submit and track your code. The sample result needs no account.'));
  $('next-info').hidden = false;
}
$('settings').hidden = !['localhost', '127.0.0.1'].includes(location.hostname);

$('api-base').value = readKey(storage, BASE_KEY) || '';
$('api-base').placeholder = DEFAULT_BASE;
$('api-save').addEventListener('click', () => {
  const v = $('api-base').value.trim();
  if (v && !/^https?:\/\/[^\s]+$/.test(v)) return show('error', 'The backend URL must start with http:// or https://.');
  writeKey(storage, BASE_KEY, v || null);
  toast('good', `Backend set to ${v || DEFAULT_BASE}.`);
});
