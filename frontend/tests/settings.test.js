import { test } from 'node:test';
import assert from 'node:assert/strict';
import { PROVIDERS, validate, savedKey } from '../js/settings-model.js';
import { createApi, TOKEN_KEY } from '../js/api.js';
import { memoryStorage, fakeFetch } from './helpers.js';

const base = 'http://localhost:8080';
const key = 'sk-test-0123456789';

test('everyProviderHasANameAndADescription', () => {
  assert.deepEqual(PROVIDERS.map((p) => p.id), ['GEMINI', 'OPENAI', 'ANTHROPIC', 'OPENROUTER']);
  for (const p of PROVIDERS) assert.ok(p.name && p.about, p.id);
});

test('validateMatchesTheServerRules', () => {
  const bad = (form) => Object.keys(validate({ provider: 'GEMINI', apiKey: key, ...form }));
  for (const p of PROVIDERS) assert.deepEqual(bad({ provider: p.id }), []); // no model to fill in
  assert.deepEqual(bad({ provider: 'OTHER' }), ['provider']);
  for (const apiKey of ['', 'short', 'x'.repeat(301), 'abcde fghij']) assert.deepEqual(bad({ apiKey }), ['apiKey']);
  assert.deepEqual(bad({ apiKey: ` ${key}\n` }), []); // pasted with stray whitespace at the ends
});

test('savedKeyFillsTheStatusRow', () => {
  assert.deepEqual(savedKey({ provider: 'ANTHROPIC', model: 'claude-opus-5-6', hint: 'a1b2' }),
    { provider: 'Anthropic Claude', model: 'claude-opus-5-6', last4: 'a1b2', readable: true });
  assert.equal(savedKey(null), null);
  assert.equal(savedKey({ provider: 'GEMINI', readable: false }).readable, false);
  assert.equal(savedKey({ provider: 'GEMINI', model: null }).model, 'chosen on first use');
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
  await api.saveAiKey('OPENAI', key);
  await api.saveAiKey('GEMINI', key);
  assert.equal(await api.deleteAiKey(), null);
  assert.deepEqual(await api.testAiKey(), { ok: false, message: '401: bad key' });
  await assert.rejects(api.testAiKey(), (e) => e.status === 429 && e.message === 'Too many tests');
  assert.deepEqual(fetch.calls.slice(0, 5).map((c) => `${c.method} ${c.url.slice(base.length)}`), [
    'GET /api/me', 'PUT /api/me/ai-key', 'PUT /api/me/ai-key', 'DELETE /api/me/ai-key', 'POST /api/me/ai-key/test',
  ]);
  assert.deepEqual(JSON.parse(fetch.calls[1].body), { provider: 'OPENAI', apiKey: key });
  assert.deepEqual(JSON.parse(fetch.calls[2].body), { provider: 'GEMINI', apiKey: key });
  assert.equal(fetch.calls[0].headers.Authorization, 'Bearer t');
});
