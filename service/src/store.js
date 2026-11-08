import { DatabaseSync } from 'node:sqlite';
import { randomUUID, randomBytes, createHash } from 'node:crypto';
import { mkdirSync } from 'node:fs';
import { dirname } from 'node:path';

export const PLANS = Object.freeze([
  { id: 'free', name: 'Free', limit: 10, usdMonthly: 0 },
  { id: 'starter', name: 'Starter', limit: 35, usdMonthly: 1 },
  { id: 'pro', name: 'Pro', limit: 300, usdMonthly: 5 },
]);
export const hash = value => createHash('sha256').update(value).digest('hex');
export class Problem extends Error {
  constructor(status, code, message) { super(message); this.status = status; this.code = code; }
}

/** Single-instance SQLite store. WAL/transactions keep credit reservations safe across workers. */
export class Store {
  constructor(path, now = () => Date.now()) {
    if (path !== ':memory:') mkdirSync(dirname(path), { recursive: true });
    this.db = new DatabaseSync(path);
    this.now = now;
    this.db.exec(`PRAGMA foreign_keys=ON; PRAGMA journal_mode=WAL; PRAGMA busy_timeout=5000;
      CREATE TABLE IF NOT EXISTS schema_version(version INTEGER PRIMARY KEY);
      INSERT OR IGNORE INTO schema_version VALUES(1);
      CREATE TABLE IF NOT EXISTS users(
        id TEXT PRIMARY KEY, google_sub TEXT NOT NULL UNIQUE, email TEXT NOT NULL,
        name TEXT NOT NULL, created_at INTEGER NOT NULL);
      CREATE TABLE IF NOT EXISTS challenges(nonce_hash TEXT PRIMARY KEY, expires_at INTEGER NOT NULL);
      CREATE TABLE IF NOT EXISTS sessions(
        token_hash TEXT PRIMARY KEY, user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
        expires_at INTEGER NOT NULL);
      CREATE TABLE IF NOT EXISTS requests(
        user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE, request_id TEXT NOT NULL,
        input_hash TEXT NOT NULL, state TEXT NOT NULL CHECK(state IN ('pending','success','failed')),
        result TEXT, created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL,
        PRIMARY KEY(user_id, request_id));
      CREATE INDEX IF NOT EXISTS request_usage ON requests(user_id, created_at, state);
      CREATE TABLE IF NOT EXISTS subscriptions(
        token_hash TEXT PRIMARY KEY, token TEXT NOT NULL, user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
        plan TEXT NOT NULL, period_start INTEGER NOT NULL, period_end INTEGER NOT NULL,
        state TEXT NOT NULL, checked_at INTEGER NOT NULL);
      CREATE TABLE IF NOT EXISTS settings(name TEXT PRIMARY KEY, value TEXT NOT NULL);
    `);
  }
  transaction(action) {
    this.db.exec('BEGIN IMMEDIATE');
    try { const value = action(); this.db.exec('COMMIT'); return value; }
    catch (error) { this.db.exec('ROLLBACK'); throw error; }
  }
  challenge() {
    const nonce = randomBytes(32).toString('base64url');
    this.db.prepare('DELETE FROM challenges WHERE expires_at < ?').run(this.now());
    this.db.prepare('INSERT INTO challenges VALUES(?,?)').run(hash(nonce), this.now() + 300_000);
    return nonce;
  }
  login(identity, nonce) {
    return this.transaction(() => {
      const challenge = this.db.prepare('DELETE FROM challenges WHERE nonce_hash=? AND expires_at>? RETURNING nonce_hash')
        .get(hash(nonce), this.now());
      if (!challenge) throw new Problem(401, 'invalid_nonce', 'Sign-in expired. Please try again.');
      this.db.prepare(`INSERT INTO users VALUES(?,?,?,?,?) ON CONFLICT(google_sub)
        DO UPDATE SET email=excluded.email,name=excluded.name`)
        .run(randomUUID(), identity.sub, identity.email, identity.name || 'Your workspace', this.now());
      const user = this.db.prepare('SELECT id,email,name FROM users WHERE google_sub=?').get(identity.sub);
      const token = randomBytes(32).toString('base64url');
      const expiresAt = this.now() + 30 * 86400_000;
      this.db.prepare('DELETE FROM sessions WHERE expires_at<=?').run(this.now());
      this.db.prepare('INSERT INTO sessions VALUES(?,?,?)').run(hash(token), user.id, expiresAt);
      return { token, expiresAt, user };
    });
  }
  user(token) {
    const user = token && this.db.prepare(`SELECT users.id,users.email,users.name FROM sessions
      JOIN users ON users.id=sessions.user_id WHERE token_hash=? AND expires_at>?`).get(hash(token), this.now());
    if (!user) throw new Problem(401, 'sign_in_required', 'Please sign in with Google to continue.');
    return user;
  }
  logout(token) { this.db.prepare('DELETE FROM sessions WHERE token_hash=?').run(hash(token)); }
  deleteUser(id) { this.db.prepare('DELETE FROM users WHERE id=?').run(id); }
  activeSubscription(id) {
    return this.db.prepare(`SELECT * FROM subscriptions WHERE user_id=? AND state='active' AND period_end>?
      ORDER BY CASE plan WHEN 'pro' THEN 2 ELSE 1 END DESC,period_end DESC LIMIT 1`).get(id, this.now());
  }
  subscriptionTokens(id) { return this.db.prepare('SELECT * FROM subscriptions WHERE user_id=?').all(id); }
  subscriptionOwner(token) { return this.db.prepare('SELECT user_id FROM subscriptions WHERE token_hash=?').get(hash(token))?.user_id; }
  setting(name) { return this.db.prepare('SELECT value FROM settings WHERE name=?').get(name)?.value ?? ''; }
  setSetting(name, value) {
    if (value) this.db.prepare('INSERT INTO settings VALUES(?,?) ON CONFLICT(name) DO UPDATE SET value=excluded.value').run(name, value);
    else this.db.prepare('DELETE FROM settings WHERE name=?').run(name);
  }
  setSubscription(id, token, verified) {
    return this.transaction(() => {
      const owner = this.subscriptionOwner(token);
      if (owner && owner !== id) throw new Problem(409, 'purchase_already_linked', 'This purchase belongs to a different app account.');
      if (verified.linkedToken) {
        const linkedOwner = this.subscriptionOwner(verified.linkedToken);
        if (linkedOwner && linkedOwner !== id) throw new Problem(409, 'purchase_already_linked', 'The previous subscription belongs to another account.');
      }
      const previous = this.activeSubscription(id);
      const old = this.db.prepare('SELECT * FROM subscriptions WHERE token_hash=?').get(hash(token));
      let start = verified.start;
      // Upgrades share usage with the existing paid/free window; a later renewal gets a new window.
      if (previous && (previous.token_hash !== hash(token) || previous.period_end === verified.end)) start = previous.period_start;
      else if (old && verified.end > old.period_end) start = Math.max(old.period_end, verified.start);
      else if (!old && !previous) start = this.window(id).start;
      this.db.prepare(`INSERT INTO subscriptions VALUES(?,?,?,?,?,?,?,?) ON CONFLICT(token_hash)
        DO UPDATE SET plan=excluded.plan,period_start=excluded.period_start,period_end=excluded.period_end,
        state=excluded.state,checked_at=excluded.checked_at`)
        .run(hash(token), token, id, verified.plan, start, verified.end, verified.active ? 'active' : 'expired', this.now());
      if (verified.linkedToken) this.db.prepare("UPDATE subscriptions SET state='replaced' WHERE token_hash=?").run(hash(verified.linkedToken));
    });
  }
  window(id) {
    const subscription = this.activeSubscription(id);
    if (subscription) return { plan: subscription.plan, start: subscription.period_start, end: subscription.period_end };
    const date = new Date(this.now());
    return { plan: 'free', start: Date.UTC(date.getUTCFullYear(), date.getUTCMonth(), 1), end: Date.UTC(date.getUTCFullYear(), date.getUTCMonth() + 1, 1) };
  }
  usage(id) {
    const window = this.window(id);
    const plan = PLANS.find(p => p.id === window.plan) || PLANS[0];
    const used = this.db.prepare(`SELECT count(*) AS n FROM requests
      WHERE user_id=? AND created_at>=? AND created_at<? AND state IN ('pending','success')`)
      .get(id, window.start, window.end).n;
    return { plan: plan.id, limit: plan.limit, used, remaining: Math.max(0, plan.limit - used), resetsAt: window.end };
  }
  reserve(id, requestId, inputHash) {
    return this.transaction(() => {
      this.db.prepare("UPDATE requests SET state='failed' WHERE state='pending' AND updated_at<?").run(this.now() - 180_000);
      const existing = this.db.prepare('SELECT * FROM requests WHERE user_id=? AND request_id=?').get(id, requestId);
      if (existing && existing.input_hash !== inputHash) throw new Problem(409, 'request_conflict', 'Use a new request identifier for a different goal.');
      if (existing?.state === 'success') return JSON.parse(existing.result);
      if (existing?.state === 'pending') throw new Problem(409, 'request_pending', 'Your plan is still being prepared. Please try again shortly.');
      if (this.usage(id).remaining < 1) throw new Problem(402, 'quota_exceeded', 'You have used this month’s AI credits. Choose a plan to continue.');
      this.db.prepare(`INSERT INTO requests VALUES(?,?,?,'pending',NULL,?,?) ON CONFLICT(user_id,request_id)
        DO UPDATE SET state='pending',result=NULL,created_at=excluded.created_at,updated_at=excluded.updated_at`)
        .run(id, requestId, inputHash, this.now(), this.now());
      return null;
    });
  }
  finish(id, requestId, result) {
    const changed = this.db.prepare("UPDATE requests SET state='success',result=?,updated_at=? WHERE user_id=? AND request_id=? AND state='pending'")
      .run(JSON.stringify(result), this.now(), id, requestId).changes;
    if (changed !== 1) throw new Problem(409, 'request_expired', 'Please request the plan again.');
  }
  fail(id, requestId) { this.db.prepare("UPDATE requests SET state='failed',updated_at=? WHERE user_id=? AND request_id=? AND state='pending'").run(this.now(), id, requestId); }
  result(id, requestId) {
    const row = this.db.prepare('SELECT state,result FROM requests WHERE user_id=? AND request_id=?').get(id, requestId);
    if (!row) throw new Problem(404, 'not_found', 'That request could not be found.');
    return { state: row.state, draft: row.result ? JSON.parse(row.result) : null };
  }
  close() { this.db.close(); }
}
