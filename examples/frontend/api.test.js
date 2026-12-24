// Run with: node --test examples/frontend/api.test.js
import assert from 'node:assert/strict';
import { beforeEach, test } from 'node:test';
import { api } from './api.js';

let calls;
let sessionEnded;
let refreshing;
let overlapped;

beforeEach(() => {
  calls = [];
  sessionEnded = false;
  refreshing = 0;
  overlapped = false;
  let valid = false;
  let queue = Promise.resolve();
  Object.defineProperty(globalThis, 'navigator', {
    configurable: true,
    value: { locks: { request: (name, run) => (queue = queue.then(run)) } },
  });
  globalThis.fetch = async (url, { method, credentials }) => {
    const path = new URL(url).pathname.replace('/api/v1', '');
    calls.push(`${method} ${path}`);
    assert.equal(credentials, 'include');
    if (path === '/auth/refresh') {
      overlapped ||= refreshing > 0;
      refreshing++;
      await new Promise((resolve) => setTimeout(resolve, 5));
      refreshing--;
      if (!sessionEnded) valid = true;
      return sessionEnded ? problem(401, 'invalid-credentials') : Response.json({});
    }
    if (path === '/auth/login') return problem(401, 'invalid-credentials');
    if (path === '/limited') return problem(429, 'rate-limited', { 'Retry-After': '30' });
    return valid ? Response.json({ path }, { headers: { ETag: '"1"' } }) : problem(401, 'unauthenticated');
  };
});

const problem = (status, type, headers) =>
  Response.json({ type: `urn:problem:${type}`, errors: [{ field: 'a', message: 'b' }] }, { status, headers });

test('refreshes and retries once when the access token expired', async () => {
  assert.deepEqual(await api('GET', '/notes'), { status: 200, data: { path: '/notes' }, etag: '"1"' });
  assert.deepEqual(calls, ['GET /notes', 'POST /auth/refresh', 'GET /notes']);
});

test('never runs two refreshes at the same time', async () => {
  await Promise.all([api('GET', '/notes'), api('GET', '/users/me')]);
  assert.equal(overlapped, false);
});

test('reports an ended session as 401 without retrying', async () => {
  sessionEnded = true;
  await assert.rejects(api('GET', '/notes'), { type: 'unauthenticated' });
  assert.deepEqual(calls, ['GET /notes', 'POST /auth/refresh']);
});

test('a wrong password is not an expired token', async () => {
  await assert.rejects(api('POST', '/auth/login', {}), { type: 'invalid-credentials', message: /Wrong username/ });
  assert.deepEqual(calls, ['POST /auth/login']);
});

test('keeps field errors and says how long to wait', async () => {
  await assert.rejects(api('GET', '/limited'), { errors: [{ field: 'a', message: 'b' }], message: /30 seconds/ });
});
