import { createServer } from 'node:http';
import { createHash } from 'node:crypto';
import { isIP } from 'node:net';
import { OAuth2Client, GoogleAuth } from 'google-auth-library';
import { PLANS, Problem, hash } from './store.js';
import { validateInput, deepSeekPlanner } from './planner.js';
import { audioType, deepgramTranscriber } from './transcriber.js';
import { Collaboration } from './collab.js';
import { Hub } from './hub.js';
import { handleCollaboration } from './collab-routes.js';
import { sharedPlanner } from './shared-planner.js';

function reply(res, status, body) {
  res.writeHead(status, { 'Content-Type': 'application/json; charset=utf-8', 'Cache-Control': 'no-store', 'X-Content-Type-Options': 'nosniff' });
  res.end(JSON.stringify(body));
}
async function json(req) {
  if (!req.headers['content-type']?.startsWith('application/json')) throw new Problem(415, 'json_required', 'Send JSON data.');
  let size = 0; const chunks = [];
  for await (const chunk of req) {
    size += chunk.length;
    if (size > 32_768) throw new Problem(413, 'request_too_large', 'This request is too large.');
    chunks.push(chunk);
  }
  try { return JSON.parse(Buffer.concat(chunks).toString('utf8')); }
  catch { throw new Problem(400, 'invalid_json', 'The request could not be read.'); }
}

export function googleVerifier(clientId) {
  const google = new OAuth2Client(clientId);
  return async (idToken, nonce) => {
    if (!clientId) throw new Problem(503, 'auth_unconfigured', 'Google sign-in is being configured.');
    try {
      const ticket = await google.verifyIdToken({ idToken, audience: clientId });
      const user = ticket.getPayload();
      if (!user?.sub || !user.email || !user.email_verified || user.nonce !== nonce) throw new Error('Invalid identity');
      return { sub: user.sub, email: user.email, name: user.name || 'Your workspace' };
    } catch { throw new Problem(401, 'invalid_identity', 'Google sign-in could not be verified. Please try again.'); }
  };
}

/** Google publisher credentials can run on AWS using a mounted service-account secret. */
export function playVerifier(config) {
  const auth = new GoogleAuth({ scopes: ['https://www.googleapis.com/auth/androidpublisher'] });
  return async token => {
    if (!config.playPackage) throw new Problem(503, 'billing_unconfigured', 'Subscriptions are not available yet.');
    const client = await auth.getClient();
    let data;
    try {
      ({ data } = await client.request({ url: `https://androidpublisher.googleapis.com/androidpublisher/v3/applications/${encodeURIComponent(config.playPackage)}/purchases/subscriptionsv2/tokens/${encodeURIComponent(token)}` }));
    } catch { throw new Problem(502, 'purchase_unverified', 'Your purchase could not be verified yet. Please restore it again shortly.'); }
    const item = data.lineItems?.find(i => [config.starterProduct, config.proProduct].includes(i.productId));
    if (!item) throw new Problem(400, 'unknown_product', 'This purchase is not a Work Like AI plan.');
    const end = Date.parse(item.expiryTime);
    const purchaseStart = Date.parse(data.startTime);
    if (!Number.isFinite(end) || !Number.isFinite(purchaseStart)) throw new Problem(400, 'invalid_purchase', 'This purchase has invalid dates.');
    const monthBefore = new Date(end);
    // Match the most recent monthly interval, including end-of-month renewals.
    const day = monthBefore.getUTCDate();
    monthBefore.setUTCDate(1); monthBefore.setUTCMonth(monthBefore.getUTCMonth() - 1);
    const lastDay = new Date(Date.UTC(monthBefore.getUTCFullYear(), monthBefore.getUTCMonth() + 1, 0)).getUTCDate();
    monthBefore.setUTCDate(Math.min(day, lastDay));
    const active = ['SUBSCRIPTION_STATE_ACTIVE', 'SUBSCRIPTION_STATE_IN_GRACE_PERIOD', 'SUBSCRIPTION_STATE_CANCELED'].includes(data.subscriptionState) && end > Date.now();
    return {
      plan: item.productId === config.proProduct ? 'pro' : 'starter', active,
      start: Math.max(purchaseStart, monthBefore.getTime()), end,
      linkedToken: data.linkedPurchaseToken ?? null,
      accountId: data.externalAccountIdentifiers?.obfuscatedExternalAccountId ?? null,
      acknowledge: async () => {
        if (active && data.acknowledgementState === 'ACKNOWLEDGEMENT_STATE_PENDING') {
          await client.request({ method: 'POST', url: `https://androidpublisher.googleapis.com/androidpublisher/v3/applications/${encodeURIComponent(config.playPackage)}/purchases/subscriptions/${encodeURIComponent(item.productId)}/tokens/${encodeURIComponent(token)}:acknowledge`, data: {} });
        }
      },
    };
  };
}

export function createApp({ store, config, planner, transcribe, sharedPlan, verifyGoogle = googleVerifier(config.googleClientId), verifyPlay = playVerifier(config) }) {
  const rates = new Map();
  const google = new OAuth2Client();
  // The collaboration engine keeps its own tables and its own real-time hub in the same store.
  const collab = new Collaboration(store);
  const hub = new Hub();
  // Keys saved in the app override deployment environment values. Settings are service-wide; this
  // is a single-workspace service, and only signed-in people can reach them.
  const deepgramKey = () => store.setting('deepgram_key') || config.deepgramKey || '';
  const deepSeekKey = () => store.setting('deepseek_key') || config.deepSeekKey || '';
  const deepgramModel = () => store.setting('deepgram_model') || config.deepgramModel || 'nova-3';
  const deepgramLanguage = () => store.setting('deepgram_language') || config.deepgramLanguage || 'en';
  const deepSeekModel = () => store.setting('deepseek_model') || config.deepSeekModel || 'deepseek-flash';
  const hint = value => value ? `••••${value.slice(-4)}` : '';
  function keyValue(value, field) {
    if (typeof value !== 'string') throw new Problem(400, 'invalid_key', `${field} must be text.`);
    const clean = value.trim();
    if (clean.length > 200 || (clean && !/^[\x21-\x7E]+$/.test(clean))) throw new Problem(400, 'invalid_key', `That ${field.toLowerCase()} does not look right.`);
    return clean;
  }
  function modelValue(value) {
    if (typeof value !== 'string' || (value.trim() && !/^[a-zA-Z0-9.-]{1,60}$/.test(value.trim()))) throw new Problem(400, 'invalid_model', 'Enter a model name such as nova-3.');
    return value.trim();
  }
  function languageValue(value) {
    if (typeof value !== 'string' || (value.trim() && !/^[a-z]{2,3}(-[A-Za-z]{2,4})?$/.test(value.trim()))) throw new Problem(400, 'invalid_language', 'Enter a language code such as en.');
    return value.trim();
  }
  function settingsView() {
    return {
      planningEnabled: Boolean(deepSeekKey()), voiceEnabled: Boolean(deepgramKey()),
      deepgramKeySet: Boolean(deepgramKey()), deepseekKeySet: Boolean(deepSeekKey()),
      deepgramKeyHint: hint(deepgramKey()), deepseekKeyHint: hint(deepSeekKey()),
      deepgramModel: deepgramModel(), deepgramLanguage: deepgramLanguage(), deepseekModel: deepSeekModel(),
    };
  }
  function rate(key, limit, interval = 60_000) {
    const now = Date.now();
    if (rates.size > 5000) for (const [id, entry] of rates) if (entry.until < now) rates.delete(id);
    const entry = rates.get(key);
    if (!entry || entry.until < now) rates.set(key, { count: 1, until: now + interval });
    else if (++entry.count > limit) throw new Problem(429, 'too_many_requests', 'Please wait a moment and try again.');
  }
  async function refreshSubscriptions(id, force = false) {
    for (const purchase of store.subscriptionTokens(id)) {
      if (purchase.state === 'replaced' || (!force && Date.now() - purchase.checked_at < 300_000)) continue;
      // Fail closed for paid inference when purchase state cannot be reconciled.
      const verified = await verifyPlay(purchase.token);
      store.setSubscription(id, purchase.token, verified);
      await verified.acknowledge?.();
    }
  }
  return createServer(async (req, res) => {
    let userId;
    try {
      const url = new URL(req.url, 'http://localhost');
      const path = url.pathname;
      const forwarded = config.trustProxy ? req.headers['x-forwarded-for']?.split(',')[0]?.trim() : null;
      const address = forwarded && isIP(forwarded) ? forwarded : req.socket.remoteAddress;
      rate(`ip:${address}`, 120);
      if (req.method === 'GET' && path === '/health') return reply(res, 200, { status: 'ok' });
      if (req.method === 'GET' && path === '/v1/config') return reply(res, 200, {
        googleClientId: config.googleClientId || '', planningEnabled: Boolean(deepSeekKey()),
        voiceEnabled: Boolean(deepgramKey()),
        billingEnabled: Boolean(config.playPackage), plans: PLANS.map(plan => ({ ...plan, productId: plan.id === 'free' ? '' : plan.id === 'starter' ? config.starterProduct : config.proProduct })),
      });
      if (req.method === 'POST' && path === '/v1/auth/challenge') {
        rate(`login:${address}`, 15);
        return reply(res, 200, { nonce: store.challenge() });
      }
      if (req.method === 'POST' && path === '/v1/auth/google') {
        rate(`google:${address}`, 15);
        const body = await json(req);
        if (typeof body.idToken !== 'string' || body.idToken.length > 10000 || typeof body.nonce !== 'string' || body.nonce.length > 128) throw new Problem(400, 'invalid_identity', 'Sign-in data is missing.');
        const identity = await verifyGoogle(body.idToken, body.nonce);
        return reply(res, 200, store.login(identity, body.nonce));
      }
      if (req.method === 'POST' && path === '/v1/billing/notifications') {
        if (!config.notificationAudience || !config.notificationEmail) throw new Problem(503, 'notifications_unconfigured', 'Notifications are not configured.');
        const token = req.headers.authorization?.replace(/^Bearer /, '');
        let claims;
        try { claims = (await google.verifyIdToken({ idToken: token, audience: config.notificationAudience })).getPayload(); }
        catch { throw new Problem(401, 'invalid_notification', 'Notification authentication failed.'); }
        if (!claims?.email_verified || claims.email !== config.notificationEmail) throw new Problem(401, 'invalid_notification', 'Unexpected notification sender.');
        const body = await json(req);
        let notification;
        try { notification = JSON.parse(Buffer.from(body.message?.data || '', 'base64').toString('utf8')); }
        catch { throw new Problem(400, 'invalid_notification', 'Invalid notification payload.'); }
        if (notification.packageName !== config.playPackage) throw new Problem(400, 'wrong_package', 'Unexpected package.');
        const purchaseToken = notification.subscriptionNotification?.purchaseToken;
        const owner = purchaseToken && store.subscriptionOwner(purchaseToken);
        if (owner) {
          const verified = await verifyPlay(purchaseToken);
          store.setSubscription(owner, purchaseToken, verified); await verified.acknowledge?.();
        }
        return reply(res, 200, { received: true });
      }
      const token = req.headers.authorization?.startsWith('Bearer ') ? req.headers.authorization.slice(7) : '';
      const user = store.user(token); userId = user.id;
      // Collaboration routes answer first, so a shared request never falls through to a personal one.
      if (/^\/v1\/(users|subagents|workspaces|invitations|notes|tasks|notifications|activity|proposals|events)(\/|$)/.test(path) || path === '/v1/planning/shared') {
        const handled = await handleCollaboration({
          req, res, path, method: req.method, user, collab, hub, rate,
          readBody: () => json(req), query: url.searchParams,
          sharedPlanner: sharedPlan ?? sharedPlanner({ apiKey: deepSeekKey(), model: deepSeekModel() }),
        });
        if (handled) return;
      }
      if (req.method === 'GET' && path === '/v1/account') {
        await refreshSubscriptions(user.id);
        return reply(res, 200, { user, usage: store.usage(user.id), billingAccountId: hash(user.id) });
      }
      if (req.method === 'GET' && path === '/v1/settings') return reply(res, 200, settingsView());
      if (req.method === 'PUT' && path === '/v1/settings') {
        rate(`settings:${user.id}`, 20);
        const body = await json(req);
        for (const [field, name, validate] of [
          ['deepgramKey', 'deepgram_key', keyValue],
          ['deepseekKey', 'deepseek_key', keyValue],
          ['deepgramModel', 'deepgram_model', modelValue],
          ['deepgramLanguage', 'deepgram_language', languageValue],
          ['deepseekModel', 'deepseek_model', modelValue],
        ]) {
          if (body[field] != null) store.setSetting(name, validate(body[field], field));
        }
        return reply(res, 200, settingsView());
      }
      if (req.method === 'POST' && path === '/v1/auth/logout') { store.logout(token); return reply(res, 200, { signedOut: true }); }
      if (req.method === 'DELETE' && path === '/v1/account') {
        if (req.headers['x-confirm-delete'] !== 'DELETE') throw new Problem(400, 'confirmation_required', 'Confirm account deletion.');
        // A subscription must be managed in Play separately; deleting app identity is not cancellation.
        store.deleteUser(user.id); return reply(res, 200, { deleted: true });
      }
      if (req.method === 'POST' && path === '/v1/billing/verify') {
        const body = await json(req);
        if (typeof body.purchaseToken !== 'string' || body.purchaseToken.length < 10 || body.purchaseToken.length > 5000) throw new Problem(400, 'invalid_purchase', 'Purchase token is missing.');
        const verified = await verifyPlay(body.purchaseToken);
        if (verified.accountId !== hash(user.id)) throw new Problem(409, 'purchase_account_mismatch', 'Sign in to the app account that made this purchase.');
        store.setSubscription(user.id, body.purchaseToken, verified);
        await verified.acknowledge?.();
        return reply(res, 200, { usage: store.usage(user.id) });
      }
      if (req.method === 'POST' && path === '/v1/transcribe') {
        rate(`voice:${user.id}`, 12);
        if (!deepgramKey()) throw new Problem(503, 'voice_unconfigured', 'Voice notes are being set up.');
        const type = audioType(req.headers['content-type']);
        let size = 0; const chunks = [];
        for await (const chunk of req) {
          size += chunk.length;
          if (size > 8_388_608) throw new Problem(413, 'recording_too_large', 'That recording is too long. Try a shorter one.');
          chunks.push(chunk);
        }
        const audio = Buffer.concat(chunks);
        if (audio.length < 128) throw new Problem(400, 'recording_empty', 'That recording was empty. Please try again.');
        const text = await (transcribe ?? ((data, mime) => deepgramTranscriber({
          apiKey: deepgramKey(), model: deepgramModel(), language: deepgramLanguage(),
        })(data, mime)))(audio, type);
        if (!text) throw new Problem(422, 'no_speech', 'I could not hear any words. Please try again.');
        return reply(res, 200, { text });
      }
      if (req.method === 'POST' && path === '/v1/planning') {
        rate(`planning:${user.id}`, 8);
        const body = await json(req);
        const input = validateInput(body);
        if (!deepSeekKey()) throw new Problem(503, 'planner_unconfigured', 'AI planning is being configured. Your manual projects are available.');
        await refreshSubscriptions(user.id);
        const cached = store.reserve(user.id, body.requestId, createHash('sha256').update(JSON.stringify(input)).digest('hex'));
        if (cached) return reply(res, 200, { draft: cached, usage: store.usage(user.id) });
        try {
          const draft = await (planner ?? (value => deepSeekPlanner({ apiKey: deepSeekKey(), model: deepSeekModel() })(value)))(input);
          store.finish(user.id, body.requestId, draft);
          return reply(res, 200, { draft, usage: store.usage(user.id) });
        } catch (error) {
          store.fail(user.id, body.requestId);
          throw error instanceof Problem ? error : new Problem(502, 'planning_failed', 'A complete plan could not be prepared. No credit was used. Please try again.');
        }
      }
      const requestMatch = path.match(/^\/v1\/planning\/([a-zA-Z0-9-]{16,80})$/);
      if (req.method === 'GET' && requestMatch) return reply(res, 200, store.result(user.id, requestMatch[1]));
      throw new Problem(404, 'not_found', 'That action could not be found.');
    } catch (error) {
      if (res.destroyed || res.headersSent) return;
      if (error instanceof Problem) return reply(res, error.status, { error: { code: error.code, message: error.message } });
      // Never log tokens, goals, provider responses or purchase tokens.
      console.error(JSON.stringify({ event: 'request_failed', userId, type: error.name }));
      reply(res, 500, { error: { code: 'server_error', message: 'Something went wrong. Please try again.' } });
    }
  });
}
