import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { randomUUID } from 'node:crypto';
import { Store, Problem, hash } from '../src/store.js';
import { validateDraft, deepSeekPlanner } from '../src/planner.js';
import { createApp } from '../src/app.js';

const identity = { sub: 'google-subject', email: 'person@example.test', name: 'A person' };
function user(store, sub = identity.sub) { return store.login({ ...identity, sub }, store.challenge()); }
const draft = () => validateDraft({ title: 'Launch a project', assumptions: ['A solo project'], tasks: [
  { id: 'a', parentId: null, title: 'Prepare the work' },
  { id: 'b', parentId: 'a', title: 'Write the brief' },
] });

test('a Google nonce is short lived and can only establish one session', () => {
  let now = Date.UTC(2026, 9, 26); const store = new Store(':memory:', () => now);
  try {
    const nonce = store.challenge(); store.login(identity, nonce);
    assert.throws(() => store.login(identity, nonce), e => e.code === 'invalid_nonce');
    const expired = store.challenge(); now += 300_001;
    assert.throws(() => store.login(identity, expired), e => e.status === 401);
  } finally { store.close(); }
});

test('changing an email does not change identity; sign-out invalidates the session', () => {
  const store = new Store(':memory:');
  try {
    const first = user(store);
    const second = store.login({ ...identity, email: 'new@example.test' }, store.challenge());
    assert.equal(first.user.id, second.user.id);
    assert.equal(store.user(second.token).email, 'new@example.test');
    store.logout(first.token);
    assert.throws(() => store.user(first.token), e => e.status === 401);
    assert.equal(store.user(second.token).id, first.user.id);
  } finally { store.close(); }
});

test('a held last credit prevents overspending and a failure releases it', () => {
  const store = new Store(':memory:'); const { user: account } = user(store);
  try {
    for (let i = 0; i < 9; i++) { store.reserve(account.id, `id${i}`, hash(`input${i}`)); store.finish(account.id, `id${i}`, draft()); }
    store.reserve(account.id, 'last', hash('last'));
    assert.equal(store.usage(account.id).remaining, 0);
    assert.throws(() => store.reserve(account.id, 'extra', hash('extra')), e => e.status === 402);
    store.fail(account.id, 'last');
    assert.equal(store.usage(account.id).remaining, 1);
    store.reserve(account.id, 'extra', hash('extra'));
  } finally { store.close(); }
});

test('idempotent requests return the same persisted draft and cannot change input', () => {
  const store = new Store(':memory:'); const { user: account } = user(store);
  try {
    const result = draft(); store.reserve(account.id, 'request', hash('goal')); store.finish(account.id, 'request', result);
    assert.deepEqual(store.reserve(account.id, 'request', hash('goal')), result);
    assert.equal(store.usage(account.id).used, 1);
    assert.throws(() => store.reserve(account.id, 'request', hash('other')), e => e.status === 409);
    assert.throws(() => store.result(user(store, 'another').user.id, 'request'), e => e.status === 404);
  } finally { store.close(); }
});

test('monthly boundaries reset quota and abandoned reservations are recovered', () => {
  let now = Date.UTC(2026, 9, 31, 23, 59); const store = new Store(':memory:', () => now);
  try {
    const { user: account } = user(store);
    store.reserve(account.id, 'abandoned', hash('goal')); now += 180_001;
    store.reserve(account.id, 'new', hash('new')); store.finish(account.id, 'new', draft());
    assert.equal(store.usage(account.id).used, 1);
    now = Date.UTC(2026, 11, 1);
    assert.equal(store.usage(account.id).remaining, 10);
  } finally { store.close(); }
});

test('the database persists identity, sessions, usage and drafts over a restart', () => {
  const dir = mkdtempSync(join(tmpdir(), 'worklikeai-')); const file = join(dir, 'test.sqlite');
  let store = new Store(file);
  try {
    const session = user(store); const result = draft();
    store.reserve(session.user.id, 'saved', hash('goal')); store.finish(session.user.id, 'saved', result);
    store.close(); store = new Store(file);
    assert.equal(store.user(session.token).id, session.user.id);
    assert.equal(store.usage(session.user.id).used, 1);
    assert.deepEqual(store.result(session.user.id, 'saved').draft, result);
    store.deleteUser(session.user.id);
    assert.throws(() => store.user(session.token), e => e.status === 401);
  } finally { store.close(); rmSync(dir, { recursive: true, force: true }); }
});

test('Pro grants 300 total credits and upgrades carry current usage', () => {
  const store = new Store(':memory:');
  try {
    const { user: account } = user(store);
    store.reserve(account.id, 'used', hash('goal')); store.finish(account.id, 'used', draft());
    store.setSubscription(account.id, 'paid-token', { plan: 'pro', active: true, start: Date.now(), end: Date.now() + 86400_000 });
    assert.equal(store.usage(account.id).limit, 300);
    assert.equal(store.usage(account.id).remaining, 299);
    assert.throws(() => store.setSubscription(user(store, 'other').user.id, 'paid-token', { plan: 'pro', active: true, start: 0, end: Date.now() + 86400_000 }), e => e.status === 409);
  } finally { store.close(); }
});

test('invalid hierarchies are rejected and valid plans receive application IDs', () => {
  const tasks = [{ id: 'a', parentId: 'b', title: 'A' }, { id: 'b', parentId: 'a', title: 'B' }];
  assert.throws(() => validateDraft({ title: 'Cycle', tasks }));
  assert.throws(() => validateDraft({ title: 'Missing', tasks: [{ id: 'a', parentId: 'x', title: 'A' }] }));
  assert.throws(() => validateDraft({ title: 'Duplicate', tasks: [{ id: 'a', title: 'A' }, { id: 'a', title: 'B' }] }));
  const result = draft(); assert.notEqual(result.tasks[0].id, 'a');
  assert.equal(result.tasks[1].parentId, result.tasks[0].id);
});

test('DeepSeek calls are bounded and incomplete output never becomes a saved plan', async () => {
  const planner = deepSeekPlanner({ apiKey: 'test-key' }, async (url, options) => {
    assert.equal(url, 'https://api.deepseek.com/chat/completions');
    const request = JSON.parse(options.body);
    assert.equal(request.model, 'deepseek-flash'); assert.equal(request.max_tokens, 6500);
    return new Response(JSON.stringify({ choices: [{ finish_reason: 'length', message: { content: '{}' } }] }));
  });
  await assert.rejects(planner({ goal: 'A goal' }), /Incomplete/);
});

test('HTTP auth, repeated generation, rejected identities and failed-provider charging', async () => {
  const store = new Store(':memory:'); let calls = 0;
  const server = createApp({ store, config: { googleClientId: 'configured', deepSeekKey: 'test' },
    verifyGoogle: async token => { if (token !== 'valid') throw new Problem(401, 'invalid_identity', 'Invalid'); return identity; },
    planner: async input => { calls++; if (input.goal === 'fail') throw new Error('provider failure'); return draft(); },
  });
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  const root = `http://127.0.0.1:${server.address().port}`;
  async function request(path, body, token, method = body ? 'POST' : 'GET') {
    const response = await fetch(root + path, { method, headers: { 'Content-Type': 'application/json', ...(token ? { Authorization: `Bearer ${token}` } : {}) }, ...(body ? { body: JSON.stringify(body) } : {}) });
    return { status: response.status, body: await response.json() };
  }
  try {
    assert.equal((await request('/v1/account')).status, 401);
    const nonce = (await request('/v1/auth/challenge', {})).body.nonce;
    assert.equal((await request('/v1/auth/google', { idToken: 'bad', nonce })).status, 401);
    const session = (await request('/v1/auth/google', { idToken: 'valid', nonce })).body;
    assert.equal((await request('/v1/auth/google', { idToken: 'valid', nonce })).status, 401);
    const body = { requestId: randomUUID(), mode: 'project', goal: 'Launch a website' };
    const first = await request('/v1/planning', body, session.token);
    assert.equal(first.status, 200); assert.equal(first.body.usage.used, 1);
    const retry = await request('/v1/planning', body, session.token);
    assert.deepEqual(retry.body.draft, first.body.draft); assert.equal(calls, 1);
    assert.equal((await request('/v1/planning', { ...body, requestId: randomUUID(), goal: 'fail' }, session.token)).status, 502);
    assert.equal((await request('/v1/account', null, session.token)).body.usage.used, 1);
    assert.equal((await request('/v1/auth/logout', {}, session.token)).status, 200);
    assert.equal((await request('/v1/account', null, session.token)).status, 401);
  } finally { await new Promise(resolve => server.close(resolve)); store.close(); }
});
