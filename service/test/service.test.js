import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { randomUUID } from 'node:crypto';
import { Store, Problem, hash } from '../src/store.js';
import { validateDraft, deepSeekPlanner } from '../src/planner.js';
import { deepgramTranscriber } from '../src/transcriber.js';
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

test('paid receipts are linked to the app account before acknowledgement', async () => {
  const store = new Store(':memory:'); const session = user(store); let ack = 0; let matching = false;
  const server = createApp({ store, config: { deepSeekKey: 'private-provider-key', playPackage: 'com.worklikeai.app', starterProduct: 'starter', proProduct: 'pro' },
    planner: async () => draft(), verifyPlay: async () => ({
      accountId: matching ? hash(session.user.id) : 'another-account', plan: 'pro', active: true,
      start: Date.now(), end: Date.now() + 86400_000, acknowledge: async () => { ack++; },
    }),
  });
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  const root = `http://127.0.0.1:${server.address().port}`;
  try {
    const configText = await (await fetch(root + '/v1/config')).text();
    assert(!configText.includes('private-provider-key'));
    const receipt = () => fetch(root + '/v1/billing/verify', { method: 'POST', headers: { Authorization: `Bearer ${session.token}`, 'Content-Type': 'application/json' }, body: JSON.stringify({ purchaseToken: 'a-valid-receipt-token' }) });
    assert.equal((await receipt()).status, 409); assert.equal(ack, 0);
    assert.equal(store.usage(session.user.id).plan, 'free');
    matching = true; const verified = await receipt();
    assert.equal(verified.status, 200); assert.equal(ack, 1);
    assert.equal((await verified.json()).usage.limit, 300);
  } finally { await new Promise(resolve => server.close(resolve)); store.close(); }
});

test('Deepgram receives the private key and its transcript is bounded', async () => {
  const transcribe = deepgramTranscriber({ apiKey: 'test-key', model: 'nova-3', language: 'en' }, async (url, options) => {
    assert(url.startsWith('https://api.deepgram.com/v1/listen?'));
    assert(url.includes('model=nova-3'));
    assert.equal(options.headers.Authorization, 'Token test-key');
    assert.equal(options.headers['Content-Type'], 'audio/mp4');
    return new Response(JSON.stringify({ results: { channels: [{ alternatives: [{ transcript: '  Speak this  ' }] }] } }));
  });
  assert.equal(await transcribe(Buffer.from('audio'), 'audio/mp4'), 'Speak this');
});

test('voice uploads need a session, audio content and a configured key', async () => {
  const store = new Store(':memory:'); const session = user(store); let heard = null;
  const server = createApp({ store, config: { deepgramKey: 'test-key' },
    transcribe: async audio => { heard = audio.toString(); return 'A spoken note'; } });
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  const root = `http://127.0.0.1:${server.address().port}`;
  const upload = (type, token) => fetch(root + '/v1/transcribe', {
    method: 'POST', body: Buffer.alloc(200, 1),
    headers: { 'Content-Type': type, ...(token ? { Authorization: `Bearer ${token}` } : {}) },
  });
  try {
    const config = await (await fetch(root + '/v1/config')).json();
    assert.equal(config.voiceEnabled, true);
    assert.equal((await upload('audio/mp4')).status, 401);
    assert.equal((await upload('text/plain', session.token)).status, 415);
    const ok = await upload('audio/mp4', session.token);
    assert.equal(ok.status, 200); assert.equal((await ok.json()).text, 'A spoken note');
    assert(heard);
  } finally { await new Promise(resolve => server.close(resolve)); store.close(); }
});

test('a deployment without a Deepgram key explains that voice notes are not ready', async () => {
  const store = new Store(':memory:'); const session = user(store);
  const server = createApp({ store, config: {}, transcribe: async () => 'unused' });
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  const root = `http://127.0.0.1:${server.address().port}`;
  try {
    assert.equal((await (await fetch(root + '/v1/config')).json()).voiceEnabled, false);
    const response = await fetch(root + '/v1/transcribe', {
      method: 'POST', body: Buffer.alloc(200, 1),
      headers: { Authorization: `Bearer ${session.token}`, 'Content-Type': 'audio/mp4' },
    });
    assert.equal(response.status, 503);
    assert.equal((await response.json()).error.code, 'voice_unconfigured');
  } finally { await new Promise(resolve => server.close(resolve)); store.close(); }
});

test('signed-in people can store provider keys on the service without exposing them', async () => {
  const store = new Store(':memory:'); const session = user(store);
  const server = createApp({ store, config: {}, planner: async () => draft(), transcribe: async () => 'hello' });
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  const root = `http://127.0.0.1:${server.address().port}`;
  const headers = { Authorization: `Bearer ${session.token}`, 'Content-Type': 'application/json' };
  try {
    assert.equal((await fetch(root + '/v1/settings')).status, 401);
    let settings = await (await fetch(root + '/v1/settings', { headers })).json();
    assert.equal(settings.voiceEnabled, false);
    const saved = await fetch(root + '/v1/settings', {
      method: 'PUT', headers,
      body: JSON.stringify({ deepgramKey: 'dg-secret-1234', deepseekKey: 'sk-secret-9999', deepgramModel: 'nova-3' }),
    });
    assert.equal(saved.status, 200);
    settings = await saved.json();
    assert.equal(settings.voiceEnabled, true); assert.equal(settings.deepgramKeyHint, '••••1234');
    assert.equal(settings.deepseekKeySet, true);
    const config = await (await fetch(root + '/v1/config')).text();
    assert.equal(JSON.parse(config).voiceEnabled, true);
    assert(!config.includes('dg-secret-1234') && !config.includes('sk-secret-9999'));
    const cleared = await (await fetch(root + '/v1/settings', {
      method: 'PUT', headers, body: JSON.stringify({ deepgramKey: '' }),
    })).json();
    assert.equal(cleared.voiceEnabled, false); assert.equal(cleared.deepgramKeyHint, '');
  } finally { await new Promise(resolve => server.close(resolve)); store.close(); }
});

test('two simultaneous requests cannot both use the final monthly credit', async () => {
  const store = new Store(':memory:'); const session = user(store);
  for (let i = 0; i < 9; i++) { store.reserve(session.user.id, `used-${i}`, hash(`goal-${i}`)); store.finish(session.user.id, `used-${i}`, draft()); }
  let release; let entered;
  const gate = new Promise(resolve => { release = resolve; });
  const started = new Promise(resolve => { entered = resolve; });
  const server = createApp({ store, config: { deepSeekKey: 'test' }, planner: async () => { entered(); await gate; return draft(); } });
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  const root = `http://127.0.0.1:${server.address().port}`;
  const generate = () => fetch(root + '/v1/planning', { method: 'POST', headers: { Authorization: `Bearer ${session.token}`, 'Content-Type': 'application/json' }, body: JSON.stringify({ requestId: randomUUID(), mode: 'project', goal: 'A final plan' }) });
  try {
    const first = generate(); await started;
    const second = await generate(); assert.equal(second.status, 402);
    release(); assert.equal((await first).status, 200);
    assert.equal(store.usage(session.user.id).used, 10);
  } finally { release(); await new Promise(resolve => server.close(resolve)); store.close(); }
});

test('paid renewals reset usage while a tier upgrade retains the used allowance', () => {
  let now = Date.UTC(2026, 9, 15); const store = new Store(':memory:', () => now);
  try {
    const { user: account } = user(store);
    store.setSubscription(account.id, 'starter-token', { plan: 'starter', active: true, start: now, end: Date.UTC(2026, 10, 15) });
    store.reserve(account.id, 'used', hash('goal')); store.finish(account.id, 'used', draft());
    store.setSubscription(account.id, 'pro-token', { plan: 'pro', active: true, start: now, end: Date.UTC(2026, 10, 15), linkedToken: 'starter-token' });
    assert.equal(store.usage(account.id).remaining, 299);
    now = Date.UTC(2026, 10, 15);
    store.setSubscription(account.id, 'pro-token', { plan: 'pro', active: true, start: now, end: Date.UTC(2026, 11, 15) });
    assert.equal(store.usage(account.id).remaining, 300);
  } finally { store.close(); }
});
