import { test } from 'node:test';
import assert from 'node:assert/strict';
import { createApi, ApiError, TOKEN_KEY, BASE_KEY, DEFAULT_BASE } from '../js/api.js';
import { memoryStorage, fakeFetch } from './helpers.js';

const base = 'http://localhost:8080';

test('sendsTokenHeader', async () => {
  const fetch = fakeFetch([{ status: 200, body: { status: 'QUEUED', queuePosition: 1, error: null, result: null } }]);
  const api = createApi({ fetch, storage: memoryStorage({ [TOKEN_KEY]: 'tok-123' }), baseUrl: base });
  await api.getSubmission('abc');
  assert.equal(fetch.calls[0].url, `${base}/api/submissions/abc`);
  assert.equal(fetch.calls[0].headers.Authorization, 'Bearer tok-123');
});

test('surfacesErrorMessage', async () => {
  const fetch = fakeFetch([{ status: 429, body: { error: 'You already have 3 active submissions' } }]);
  const api = createApi({ fetch, storage: memoryStorage({ [TOKEN_KEY]: 't' }), baseUrl: base });
  await assert.rejects(api.submit({ language: 'python', code: 'x' }), (e) => {
    assert.ok(e instanceof ApiError);
    assert.equal(e.status, 429);
    assert.equal(e.message, 'You already have 3 active submissions');
    return true;
  });
});

test('unauthorizedClearsTokenAndRedirects', async () => {
  const storage = memoryStorage({ [TOKEN_KEY]: 'old' });
  let redirected = false;
  const api = createApi({
    fetch: fakeFetch([{ status: 401, body: { error: 'bad token' } }]),
    storage, baseUrl: base, onUnauthorized: () => { redirected = true; },
  });
  await assert.rejects(api.getSubmission('x'));
  assert.equal(storage.getItem(TOKEN_KEY), null);
  assert.ok(redirected);
});

test('loginStoresTokenAndWrongPasswordDoesNotRedirect', async () => {
  const storage = memoryStorage();
  const ok = createApi({ fetch: fakeFetch([{ status: 200, body: { token: 'new' } }]), storage, baseUrl: base });
  await ok.login('a@b.com', 'password1');
  assert.equal(storage.getItem(TOKEN_KEY), 'new');

  let redirected = false;
  const bad = createApi({
    fetch: fakeFetch([{ status: 401, body: { error: 'Invalid email or password' } }]),
    storage: memoryStorage(), baseUrl: base, onUnauthorized: () => { redirected = true; },
  });
  await assert.rejects(bad.login('a@b.com', 'nope'), /Invalid email or password/);
  assert.equal(redirected, false);
});

test('registerSendsConsent', async () => {
  const fetch = fakeFetch([{ status: 200, body: { token: 't' } }]);
  await createApi({ fetch, storage: memoryStorage(), baseUrl: base }).register('a@b.com', 'password1', true);
  assert.equal(fetch.calls[0].url, `${base}/api/auth/register`);
  assert.deepEqual(JSON.parse(fetch.calls[0].body), { email: 'a@b.com', password: 'password1', consent: true });
});

test('networkErrorExplainsBackendIsUnreachable', async () => {
  const api = createApi({ fetch: async () => { throw new TypeError('Failed to fetch'); }, storage: memoryStorage(), baseUrl: base });
  await assert.rejects(api.getSubmission('x'), (e) => e.status === 0 && /localhost:8080/.test(e.message));
});

test('droppedBodyIsANetworkError', async () => {
  const fetch = async () => ({ ok: true, status: 200, text: async () => { throw new TypeError('terminated'); } });
  await assert.rejects(createApi({ fetch, storage: memoryStorage(), baseUrl: base }).getSubmission('x'), (e) => e instanceof ApiError && e.status === 0);
});

test('logoutRemovesEverythingOursExceptTheServerAddress', () => {
  const map = new Map([TOKEN_KEY, BASE_KEY, 'mentorlens.sub.1', 'mentorlens.draft.a@b.com', 'other'].map((k) => [k, 'v']));
  const storage = { get length() { return map.size; }, key: (i) => [...map.keys()][i], getItem: (k) => map.get(k) ?? null, removeItem: (k) => map.delete(k) };
  createApi({ fetch: fakeFetch([]), storage, baseUrl: base }).logout();
  assert.deepEqual([...map.keys()], [BASE_KEY, 'other']);
});

test('storedServerAddressIsUsedOnlyOnLocalhost', () => {
  const at = (location) => {
    globalThis.location = location;
    return createApi({ fetch: fakeFetch([]), storage: memoryStorage({ [BASE_KEY]: 'http://evil.example' }) }).baseUrl;
  };
  try {
    assert.equal(at({ hostname: 'localhost' }), 'http://evil.example');
    assert.equal(at({ hostname: '127.0.0.1' }), 'http://evil.example');
    assert.equal(at({ hostname: 'mentorlens.example' }), DEFAULT_BASE);
    assert.equal(at(undefined), DEFAULT_BASE);
  } finally { delete globalThis.location; }
});

test('loginNeverSendsAStaleToken', async () => {
  const sent = [];
  const storage = new Map([['mentorlens.token', 'old']]);
  const api = createApi({
    storage: { getItem: (k) => storage.get(k) ?? null, setItem: (k, v) => storage.set(k, v), removeItem: (k) => storage.delete(k) },
    fetch: async (url, init) => { sent.push(init.headers); return new Response(JSON.stringify({ token: 'new' }), { status: 200 }); },
  });
  await api.login('a@b.c', 'password1');
  assert.equal(sent[0].Authorization, undefined);
});
