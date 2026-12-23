import { test } from 'node:test';
import assert from 'node:assert/strict';
import { PROVIDERS, validate, savedKey } from '../js/settings-model.js';
import { createApi, TOKEN_KEY } from '../js/api.js';
import { memoryStorage, fakeFetch } from './helpers.js';

const base = 'http://localhost:8080';
const key = 'sk-test-0123456789';

test('providersAndTheirModelRules', () => {
  assert.deepEqual(PROVIDERS.map((p) => [p.id, p.modelRequired, p.defaultModel]), [
    ['GEMINI', false, 'gemini-flash-latest'], ['OPENAI', true, ''],
    ['ANTHROPIC', false, 'claude-opus-5-6'], ['OPENROUTER', true, ''],
  ]);
  for (const p of PROVIDERS) assert.ok(p.name && p.about, p.id); // shown on the provider cards
});

test('validateMatchesTheServerRules', () => {
  const bad = (form) => Object.keys(validate({ provider: 'GEMINI', model: '', apiKey: key, ...form }));
  assert.deepEqual(bad({}), []);
  assert.deepEqual(bad({ provider: 'ANTHROPIC' }), []);
  assert.deepEqual(bad({ provider: 'OPENAI' }), ['model']);
  assert.deepEqual(bad({ provider: 'OPENROUTER', model: '  ' }), ['model']);
  assert.deepEqual(bad({ provider: 'OPENROUTER', model: 'meta-llama/x-1.5:free' }), []);
  assert.deepEqual(bad({ provider: 'OTHER' }), ['provider']);
  assert.deepEqual(bad({ model: 'two words' }), ['model']);
  assert.deepEqual(bad({ model: 'm'.repeat(101) }), ['model']);
  assert.deepEqual(bad({ apiKey: '' }), ['apiKey']);
  assert.deepEqual(bad({ apiKey: 'short' }), ['apiKey']);
  assert.deepEqual(bad({ apiKey: 'x'.repeat(301) }), ['apiKey']);
  assert.deepEqual(bad({ apiKey: 'abcde fghij' }), ['apiKey']);
  assert.deepEqual(bad({ apiKey: ` ${key}\n` }), []); // pasted with stray whitespace at the ends
});

test('savedKeyFillsTheStatusRow', () => {
  assert.deepEqual(savedKey({ provider: 'ANTHROPIC', model: 'claude-opus-5-6', hint: 'a1b2' }),
    { provider: 'Anthropic Claude', model: 'claude-opus-5-6', last4: 'a1b2', readable: true });
  assert.equal(savedKey(null), null);
  assert.equal(savedKey({ provider: 'GEMINI', readable: false }).readable, false);
  assert.equal(savedKey({ provider: 'GEMINI' }).model, 'gemini-flash-latest');
});

test('aiKeyCallsUseTheContractRoutes', async () => {
  const fetch = fakeFetch([
    { status: 200, body: { email: 'a@b.com', ai: null } },
    { status: 200, body: { provider: 'OPENAI', model: 'm', hint: '6789' } },
    { status: 200, body: { provider: 'GEMINI', model: 'gemini-flash-latest', hint: '6789' } },
    { status: 204 },
    { status: 200, body: { ok: false, message: '401: bad key' } },
    { status: 429, body: { error: 'Too many tests' } },
  ]);
  const api = createApi({ fetch, storage: memoryStorage({ [TOKEN_KEY]: 't' }), baseUrl: base });
  assert.equal((await api.me()).ai, null);
  await api.saveAiKey('OPENAI', 'm', key);
  await api.saveAiKey('GEMINI', '', key);
  assert.equal(await api.deleteAiKey(), null);
  assert.deepEqual(await api.testAiKey(), { ok: false, message: '401: bad key' });
  await assert.rejects(api.testAiKey(), (e) => e.status === 429 && e.message === 'Too many tests');
  assert.deepEqual(fetch.calls.slice(0, 5).map((c) => `${c.method} ${c.url.slice(base.length)}`), [
    'GET /api/me', 'PUT /api/me/ai-key', 'PUT /api/me/ai-key', 'DELETE /api/me/ai-key', 'POST /api/me/ai-key/test',
  ]);
  assert.deepEqual(JSON.parse(fetch.calls[1].body), { provider: 'OPENAI', model: 'm', apiKey: key });
  assert.deepEqual(JSON.parse(fetch.calls[2].body), { provider: 'GEMINI', apiKey: key });
  assert.equal(fetch.calls[0].headers.Authorization, 'Bearer t');
});

test('modelCanChangeWithoutTypingTheKeyAgain', () => {
  const form = { provider: 'OPENAI', model: 'some-model', apiKey: '' };
  assert.deepEqual(validate(form, { provider: 'OPENAI', readable: true }), {});
  assert.ok(validate(form, { provider: 'OPENAI', readable: false }).apiKey);
  assert.ok(validate(form, { provider: 'GEMINI', readable: true }).apiKey);
  assert.ok(validate(form).apiKey);
});
