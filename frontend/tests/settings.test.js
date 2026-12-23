import { test } from 'node:test';
import assert from 'node:assert/strict';
import { PROVIDERS, validate, savedLine } from '../js/settings-model.js';
import { createApi, TOKEN_KEY } from '../js/api.js';
import { memoryStorage, fakeFetch } from './helpers.js';

const base = 'http://localhost:8080';
const key = 'sk-test-0123456789';

test('providersAndTheirModelRules', () => {
  assert.deepEqual(PROVIDERS.map((p) => [p.id, p.modelRequired, p.defaultModel]), [
    ['GEMINI', false, 'gemini-flash-latest'], ['OPENAI', true, ''],
    ['ANTHROPIC', false, 'claude-opus-5-6'], ['OPENROUTER', true, ''],
  ]);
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

test('savedLineNamesTheProviderModelAndHint', () => {
  assert.equal(savedLine({ provider: 'ANTHROPIC', model: 'claude-opus-5-6', hint: 'a1b2' }),
    'Saved · Anthropic Claude · claude-opus-5-6 · ends in …a1b2');
  assert.equal(savedLine({ provider: 'OPENROUTER', model: 'a/b', hint: 'zz99' }), 'Saved · OpenRouter · a/b · ends in …zz99');
  assert.equal(savedLine(null), null);
  assert.equal(savedLine({ provider: 'GEMINI', readable: false }), 'This key can no longer be read. Save it again.');
  assert.match(savedLine({ provider: 'GEMINI', readable: true }), /^Saved/);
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
