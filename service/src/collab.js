import { randomUUID } from 'node:crypto';
import { Problem } from './store.js';

/**
 * The collaboration engine.
 *
 * People, not agents: every member is a signed-in human who accepts their own work. The engine
 * keeps identity, friendships, workspaces, shared notes, assignments, dependencies, notifications
 * and an immutable activity log. It knows nothing about any LLM provider — the planner proposes,
 * humans approve.
 */

export const ROLES = Object.freeze(['owner', 'admin', 'member', 'viewer']);
const ROLE_RANK = Object.freeze({ owner: 4, admin: 3, member: 2, viewer: 1 });
export const ASSIGNMENT_STATUSES = Object.freeze([
  'unassigned', 'proposed', 'pending', 'accepted', 'rejected', 'in_progress', 'completed', 'cancelled',
]);
/** Usernames nobody may take: they would let a person look like the system or the service. */
export const RESERVED_USERNAMES = Object.freeze([
  'admin', 'administrator', 'api', 'app', 'bot', 'bots', 'help', 'me', 'myself', 'null',
  'official', 'root', 'security', 'service', 'staff', 'support', 'system', 'team', 'unknown',
  'undefined', 'worklikeai', 'worklike_ai', 'you', 'everyone', 'anyone', 'nobody',
]);
/** Clay characters: the little shapes a person is drawn as in the app. */
export const CHARACTERS = Object.freeze(['ember', 'moss', 'tide', 'plum', 'clay', 'sand', 'mint', 'sky', 'lilac', 'ember2']);
export const COLOR_COUNT = 10;
const USERNAME_PATTERN = /^[a-z][a-z0-9._-]{2,23}$/;
const MENTION_PATTERN = /(^|[^\w@])@([a-zA-Z0-9._-]{2,24})/g;
const USERNAME_CHANGE_COOLDOWN = 30 * 86400_000;

const schema = `
  CREATE TABLE IF NOT EXISTS profiles(
    user_id TEXT PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    username TEXT UNIQUE COLLATE NOCASE, display_name TEXT NOT NULL DEFAULT '',
    character TEXT NOT NULL DEFAULT 'ember', color INTEGER NOT NULL DEFAULT 0,
    username_changed_at INTEGER, created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL);
  CREATE TABLE IF NOT EXISTS username_history(
    username TEXT PRIMARY KEY COLLATE NOCASE, user_id TEXT NOT NULL, released_at INTEGER NOT NULL);
  CREATE TABLE IF NOT EXISTS friendships(
    id TEXT PRIMARY KEY, requester_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    addressee_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    status TEXT NOT NULL CHECK(status IN ('pending','accepted','rejected')),
    created_at INTEGER NOT NULL, responded_at INTEGER);
  CREATE UNIQUE INDEX IF NOT EXISTS friendship_pair ON friendships(requester_id, addressee_id);
  CREATE TABLE IF NOT EXISTS blocks(
    blocker_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    blocked_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    created_at INTEGER NOT NULL, PRIMARY KEY(blocker_id, blocked_id));
  CREATE TABLE IF NOT EXISTS workspaces(
    id TEXT PRIMARY KEY, name TEXT NOT NULL, owner_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    description TEXT NOT NULL DEFAULT '', created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL);
  CREATE TABLE IF NOT EXISTS workspace_members(
    workspace_id TEXT NOT NULL REFERENCES workspaces(id) ON DELETE CASCADE,
    user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    role TEXT NOT NULL CHECK(role IN ('owner','admin','member','viewer')),
    status TEXT NOT NULL CHECK(status IN ('active','invited','removed')),
    joined_at INTEGER, PRIMARY KEY(workspace_id, user_id));
  CREATE TABLE IF NOT EXISTS workspace_invitations(
    id TEXT PRIMARY KEY, workspace_id TEXT NOT NULL REFERENCES workspaces(id) ON DELETE CASCADE,
    inviter_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    invitee_id TEXT REFERENCES users(id) ON DELETE CASCADE,
    invitee_username TEXT NOT NULL, role TEXT NOT NULL CHECK(role IN ('admin','member','viewer')),
    status TEXT NOT NULL CHECK(status IN ('pending','accepted','declined','revoked')),
    created_at INTEGER NOT NULL, responded_at INTEGER);
  CREATE TABLE IF NOT EXISTS collab_notes(
    id TEXT PRIMARY KEY, workspace_id TEXT REFERENCES workspaces(id) ON DELETE CASCADE,
    owner_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    title TEXT NOT NULL DEFAULT '', body TEXT NOT NULL DEFAULT '',
    visibility TEXT NOT NULL CHECK(visibility IN ('private','shared','workspace')),
    created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL);
  CREATE TABLE IF NOT EXISTS note_shares(
    note_id TEXT NOT NULL REFERENCES collab_notes(id) ON DELETE CASCADE,
    user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    permission TEXT NOT NULL CHECK(permission IN ('read','edit')),
    created_at INTEGER NOT NULL, PRIMARY KEY(note_id, user_id));
  CREATE TABLE IF NOT EXISTS collab_tasks(
    id TEXT PRIMARY KEY, workspace_id TEXT NOT NULL REFERENCES workspaces(id) ON DELETE CASCADE,
    title TEXT NOT NULL, description TEXT NOT NULL DEFAULT '',
    created_by TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    assigned_by TEXT REFERENCES users(id), assigned_to TEXT REFERENCES users(id),
    assignment_status TEXT NOT NULL CHECK(assignment_status IN
      ('unassigned','proposed','pending','accepted','rejected','in_progress','completed','cancelled')),
    deadline INTEGER, accepted_at INTEGER, rejected_at INTEGER, completed_at INTEGER,
    milestone INTEGER NOT NULL DEFAULT 0, source TEXT NOT NULL DEFAULT 'manual' CHECK(source IN ('manual','ai')),
    proposal_id TEXT, created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL);
  CREATE INDEX IF NOT EXISTS task_workspace ON collab_tasks(workspace_id);
  CREATE INDEX IF NOT EXISTS task_assignee ON collab_tasks(assigned_to);
  CREATE TABLE IF NOT EXISTS task_dependencies(
    id TEXT PRIMARY KEY, task_id TEXT NOT NULL REFERENCES collab_tasks(id) ON DELETE CASCADE,
    depends_on_id TEXT NOT NULL REFERENCES collab_tasks(id) ON DELETE CASCADE,
    created_at INTEGER NOT NULL, UNIQUE(task_id, depends_on_id));
  CREATE TABLE IF NOT EXISTS task_events(
    id TEXT PRIMARY KEY, task_id TEXT NOT NULL REFERENCES collab_tasks(id) ON DELETE CASCADE,
    actor_id TEXT, kind TEXT NOT NULL, detail TEXT NOT NULL DEFAULT '{}', created_at INTEGER NOT NULL);
  CREATE TABLE IF NOT EXISTS notifications(
    id TEXT PRIMARY KEY, user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    kind TEXT NOT NULL, title TEXT NOT NULL, body TEXT NOT NULL DEFAULT '',
    workspace_id TEXT, task_id TEXT, actor_id TEXT, read_at INTEGER, created_at INTEGER NOT NULL);
  CREATE INDEX IF NOT EXISTS notification_user ON notifications(user_id, created_at);
  CREATE TABLE IF NOT EXISTS activity(
    id TEXT PRIMARY KEY, workspace_id TEXT, actor_id TEXT, kind TEXT NOT NULL,
    subject TEXT NOT NULL, detail TEXT NOT NULL DEFAULT '{}', created_at INTEGER NOT NULL);
  CREATE INDEX IF NOT EXISTS activity_workspace ON activity(workspace_id, created_at);
  CREATE TABLE IF NOT EXISTS proposals(
    id TEXT PRIMARY KEY, workspace_id TEXT NOT NULL REFERENCES workspaces(id) ON DELETE CASCADE,
    requester_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    request_id TEXT NOT NULL, input TEXT NOT NULL, draft TEXT NOT NULL,
    status TEXT NOT NULL CHECK(status IN ('pending','approved','rejected')),
    created_at INTEGER NOT NULL, decided_at INTEGER);
`;

export class Collaboration {
  constructor(store) {
    this.store = store;
    this.db = store.db;
    this.db.exec(schema);
  }

  now() { return this.store.now(); }

  transaction(action) { return this.store.transaction(action); }

  // ---- identity and usernames ----

  /** Every user gets a profile the moment they sign in; the username is theirs to choose. */
  profile(userId) {
    const row = this.db.prepare(`SELECT p.user_id AS id, p.username, p.display_name AS displayName,
      p.character, p.color, p.username_changed_at AS usernameChangedAt, u.name AS fallbackName
      FROM profiles p JOIN users u ON u.id=p.user_id WHERE p.user_id=?`).get(userId);
    if (row) {
      return { id: row.id, username: row.username, displayName: row.displayName || row.fallbackName,
        character: row.character, color: row.color, hasUsername: Boolean(row.username),
        usernameChangedAt: row.usernameChangedAt };
    }
    const user = this.db.prepare('SELECT name FROM users WHERE id=?').get(userId);
    const created = this.db.prepare('INSERT INTO profiles(user_id,display_name,character,color,created_at,updated_at) VALUES(?,?,?,?,?,?)')
      .run(userId, user?.name ?? '', CHARACTERS[0], this.colorFor(userId), this.now(), this.now());
    return { id: userId, username: null, displayName: user?.name ?? '', character: CHARACTERS[0],
      color: this.colorFor(userId), hasUsername: false, usernameChangedAt: null, created: created.changes > 0 };
  }

  colorFor(userId) {
    let total = 0;
    for (const character of userId) total = (total + character.charCodeAt(0)) % 100003;
    return total % COLOR_COUNT;
  }

  /** Username rules: 3-24 characters, letters first, no reserved names, case-insensitively unique. */
  setUsername(userId, username) {
    const clean = typeof username === 'string' ? username.trim().toLowerCase() : '';
    if (!USERNAME_PATTERN.test(clean)) throw new Problem(400, 'invalid_username', 'Usernames use 3 to 24 lowercase letters, numbers, dots, dashes or underscores, and start with a letter.');
    if (RESERVED_USERNAMES.includes(clean)) throw new Problem(400, 'reserved_username', 'That username is reserved.');
    const profile = this.profile(userId);
    if (profile.usernameChangedAt && this.now() - profile.usernameChangedAt < USERNAME_CHANGE_COOLDOWN) {
      throw new Problem(429, 'username_cooldown', 'You can change your username once a month.');
    }
    const taken = this.db.prepare('SELECT user_id FROM profiles WHERE username=? COLLATE NOCASE').get(clean);
    if (taken && taken.user_id !== userId) throw new Problem(409, 'username_taken', 'That username is already taken.');
    const held = this.db.prepare('SELECT user_id FROM username_history WHERE username=? COLLATE NOCASE').get(clean);
    if (held && held.user_id !== userId) throw new Problem(409, 'username_taken', 'That username was used before and is still held.');
    this.transaction(() => {
      if (profile.username) {
        this.db.prepare('INSERT INTO username_history(username,user_id,released_at) VALUES(?,?,?) ON CONFLICT(username) DO UPDATE SET released_at=excluded.released_at')
          .run(profile.username, userId, this.now() + USERNAME_CHANGE_COOLDOWN);
      }
      this.db.prepare('UPDATE profiles SET username=?, username_changed_at=?, updated_at=? WHERE user_id=?')
        .run(clean, this.now(), this.now(), userId);
    });
    return this.profile(userId);
  }

  setDisplayName(userId, displayName) {
    const clean = typeof displayName === 'string' ? displayName.trim().slice(0, 60) : '';
    if (!clean) throw new Problem(400, 'invalid_display_name', 'Enter a name other people will recognise.');
    this.profile(userId);
    this.db.prepare('UPDATE profiles SET display_name=?, updated_at=? WHERE user_id=?').run(clean, this.now(), userId);
    return this.profile(userId);
  }

  /** Public profile for a username. Internal ids never leave the service through this path. */
  publicProfile(username) {
    const row = this.db.prepare(`SELECT p.username, p.display_name AS displayName, p.character, p.color, u.name AS fallbackName
      FROM profiles p JOIN users u ON u.id=p.user_id WHERE p.username=? COLLATE NOCASE`).get(username);
    if (!row) return null;
    return { username: row.username, displayName: row.displayName || row.fallbackName, character: row.character, color: row.color };
  }

  userByUsername(username) {
    const row = this.db.prepare('SELECT user_id FROM profiles WHERE username=? COLLATE NOCASE').get(username);
    return row?.user_id ?? null;
  }

  /** Search people by username or display name. Blocked people never appear. */
  searchUsers(userId, query) {
    const clean = typeof query === 'string' ? query.trim().toLowerCase() : '';
    if (clean.length < 2) return { results: [] };
    const blocked = this.db.prepare('SELECT blocked_id FROM blocks WHERE blocker_id=?').all(userId).map(row => row.blocked_id);
    const rows = this.db.prepare(`SELECT p.user_id AS id, p.username, p.display_name AS displayName, p.character, p.color, u.name AS fallbackName
      FROM profiles p JOIN users u ON u.id=p.user_id
      WHERE p.username IS NOT NULL AND (lower(p.username) LIKE ? OR lower(p.display_name) LIKE ? OR lower(u.name) LIKE ?)
      ORDER BY p.username LIMIT 25`).all(`%${clean}%`, `%${clean}%`, `%${clean}%`);
    const visible = rows.filter(row => !blocked.includes(row.id) && row.id !== userId);
    return { results: visible.map(row => ({
      username: row.username, displayName: row.displayName || row.fallbackName, character: row.character, color: row.color,
      isFriend: this.areFriends(userId, row.id), requestSent: this.requestPending(userId, row.id),
    })) };
  }

  // ---- friends (the people you add as subagents) ----

  areFriends(a, b) {
    return Boolean(this.db.prepare(`SELECT id FROM friendships WHERE status='accepted'
      AND ((requester_id=? AND addressee_id=?) OR (requester_id=? AND addressee_id=?))`).get(a, b, b, a));
  }

  requestPending(requester, addressee) {
    return Boolean(this.db.prepare(`SELECT id FROM friendships WHERE status='pending' AND requester_id=? AND addressee_id=?`)
      .get(requester, addressee));
  }

  isBlocked(a, b) {
    return Boolean(this.db.prepare('SELECT 1 FROM blocks WHERE (blocker_id=? AND blocked_id=?) OR (blocker_id=? AND blocked_id=?)').get(a, b, b, a));
  }

  requestFriend(userId, username) {
    const target = this.userByUsername(String(username ?? '').trim().toLowerCase());
    if (!target) throw new Problem(404, 'user_not_found', 'Nobody uses that username yet.');
    if (target === userId) throw new Problem(400, 'self_request', 'You are already in your own crew.');
    if (this.isBlocked(userId, target)) throw new Problem(403, 'blocked', 'That person cannot be contacted.');
    if (this.areFriends(userId, target)) throw new Problem(409, 'already_friends', 'You are already working together.');
    if (this.requestPending(userId, target)) throw new Problem(409, 'request_pending', 'That request is already waiting.');
    const incoming = this.db.prepare(`SELECT id FROM friendships WHERE status='pending' AND requester_id=? AND addressee_id=?`).get(target, userId);
    if (incoming) {
      this.db.prepare("UPDATE friendships SET status='accepted', responded_at=? WHERE id=?").run(this.now(), incoming.id);
      return { accepted: true, requestId: incoming.id };
    }
    const id = randomUUID();
    this.transaction(() => {
      this.db.prepare('INSERT INTO friendships(id,requester_id,addressee_id,status,created_at) VALUES(?,?,?,?,?)')
        .run(id, userId, target, 'pending', this.now());
      this.notify(target, 'friend_request', 'New subagent request', `${this.profile(userId).displayName} asked to work with you.`, { actorId: userId });
      this.recordActivity(null, userId, 'friend.requested', `friend:${target}`, { username: this.profile(userId).username });
    });
    return { accepted: false, requestId: id };
  }

  respondToRequest(userId, requestId, accept) {
    const request = this.db.prepare("SELECT * FROM friendships WHERE id=? AND addressee_id=? AND status='pending'").get(requestId, userId);
    if (!request) throw new Problem(404, 'request_not_found', 'That request is no longer waiting.');
    this.transaction(() => {
      this.db.prepare("UPDATE friendships SET status=?, responded_at=? WHERE id=?")
        .run(accept ? 'accepted' : 'rejected', this.now(), requestId);
      if (accept) {
        this.notify(request.requester_id, 'friend_accepted', 'Request accepted', `${this.profile(userId).displayName} is ready to work with you.`, { actorId: userId });
        this.recordActivity(null, userId, 'friend.accepted', `friend:${request.requester_id}`, {});
      }
    });
    return { accepted: Boolean(accept) };
  }

  removeFriend(userId, otherId) {
    const row = this.db.prepare(`SELECT id FROM friendships WHERE status='accepted'
      AND ((requester_id=? AND addressee_id=?) OR (requester_id=? AND addressee_id=?))`).get(userId, otherId, otherId, userId);
    if (!row) throw new Problem(404, 'not_friends', 'You are not working together.');
    this.db.prepare('DELETE FROM friendships WHERE id=?').run(row.id);
    return { removed: true };
  }

  blockUser(userId, otherId) {
    this.transaction(() => {
      this.db.prepare('INSERT INTO blocks(blocker_id,blocked_id,created_at) VALUES(?,?,?) ON CONFLICT(blocker_id,blocked_id) DO NOTHING')
        .run(userId, otherId, this.now());
      this.db.prepare(`DELETE FROM friendships WHERE (requester_id=? AND addressee_id=?) OR (requester_id=? AND addressee_id=?)`)
        .run(userId, otherId, otherId, userId);
      this.db.prepare('DELETE FROM workspace_invitations WHERE (invitee_id=? AND inviter_id=?) OR (invitee_id=? AND inviter_id=?)')
        .run(otherId, userId, userId, otherId);
    });
    return { blocked: true };
  }

  /** The subagent list: accepted friends, incoming requests and requests still waiting. */
  subagents(userId) {
    const friends = this.db.prepare(`SELECT p.user_id AS id, p.username, p.display_name AS displayName, p.character, p.color, u.name AS fallbackName
      FROM friendships f JOIN profiles p ON p.user_id=CASE WHEN f.requester_id=? THEN f.addressee_id ELSE f.requester_id END
      JOIN users u ON u.id=p.user_id
      WHERE (f.requester_id=? OR f.addressee_id=?) AND f.status='accepted' ORDER BY p.display_name`).all(userId, userId, userId);
    const requests = this.db.prepare(`SELECT f.id, p.user_id AS id, p.username, p.display_name AS displayName, p.character, p.color, u.name AS fallbackName
      FROM friendships f JOIN profiles p ON p.user_id=f.requester_id JOIN users u ON u.id=p.user_id
      WHERE f.addressee_id=? AND f.status='pending' ORDER BY f.created_at DESC`).all(userId);
    const outbox = this.db.prepare(`SELECT f.id, p.user_id AS id, p.username, p.display_name AS displayName, p.character, p.color
      FROM friendships f JOIN profiles p ON p.user_id=f.addressee_id
      WHERE f.requester_id=? AND f.status='pending' ORDER BY f.created_at DESC`).all(userId);
    const shape = row => ({ id: row.id, username: row.username, displayName: row.displayName || row.fallbackName || row.username,
      character: row.character, color: row.color });
    return { friends: friends.map(shape), requests: requests.map(shape), outbox: outbox.map(shape) };
  }

  // ---- workspaces ----

  createWorkspace(userId, name, description = '') {
    const clean = typeof name === 'string' ? name.trim() : '';
    if (!clean || clean.length > 80) throw new Problem(400, 'invalid_workspace_name', 'Give the workspace a name of up to 80 characters.');
    const id = randomUUID();
    this.transaction(() => {
      this.db.prepare('INSERT INTO workspaces(id,name,owner_id,description,created_at,updated_at) VALUES(?,?,?,?,?,?)')
        .run(id, clean, userId, String(description ?? '').slice(0, 500), this.now(), this.now());
      this.db.prepare("INSERT INTO workspace_members(workspace_id,user_id,role,status,joined_at) VALUES(?,?,?,'active',?)")
        .run(id, userId, 'owner', this.now());
      this.recordActivity(id, userId, 'workspace.created', `workspace:${id}`, { name: clean });
    });
    return this.workspace(id, userId);
  }

  listWorkspaces(userId) {
    const rows = this.db.prepare(`SELECT w.id, w.name, w.description, w.owner_id AS ownerId, w.created_at AS createdAt,
      m.role, m.status, m.joined_at AS joinedAt,
      (SELECT count(*) FROM workspace_members x WHERE x.workspace_id=w.id AND x.status='active') AS members,
      (SELECT count(*) FROM collab_tasks t WHERE t.workspace_id=w.id AND t.assignment_status NOT IN ('completed','cancelled')) AS openTasks
      FROM workspaces w JOIN workspace_members m ON m.workspace_id=w.id
      WHERE m.user_id=? AND m.status='active' ORDER BY w.created_at DESC`).all(userId);
    return { workspaces: rows.map(row => ({ ...row, isOwner: row.ownerId === userId })) };
  }

  membership(workspaceId, userId) {
    return this.db.prepare('SELECT * FROM workspace_members WHERE workspace_id=? AND user_id=?').get(workspaceId, userId);
  }

  /** Membership is the gate: a workspace member never sees another member's private notes. */
  requireMember(workspaceId, userId, minimum = 'viewer') {
    const membership = this.membership(workspaceId, userId);
    if (!membership || membership.status !== 'active') throw new Problem(403, 'workspace_forbidden', 'You are not a member of this workspace.');
    if (ROLE_RANK[membership.role] < ROLE_RANK[minimum]) throw new Problem(403, 'workspace_forbidden', 'Your role in this workspace does not allow that.');
    return membership;
  }

  workspace(workspaceId, userId) {
    const workspace = this.db.prepare('SELECT id, name, owner_id AS ownerId, description, created_at AS createdAt, updated_at AS updatedAt FROM workspaces WHERE id=?')
      .get(workspaceId);
    if (!workspace) throw new Problem(404, 'workspace_not_found', 'That workspace could not be found.');
    const membership = this.membership(workspaceId, userId);
    if (!membership || membership.status !== 'active') throw new Problem(403, 'workspace_forbidden', 'You are not a member of this workspace.');
    const members = this.db.prepare(`SELECT m.user_id AS id, m.role, m.status, m.joined_at AS joinedAt, p.username, p.display_name AS displayName, p.character, p.color
      FROM workspace_members m JOIN profiles p ON p.user_id=m.user_id WHERE m.workspace_id=? AND m.status='active' ORDER BY m.role, p.display_name`).all(workspaceId);
    const invitations = this.db.prepare(`SELECT i.id, i.invitee_username AS username, i.role, i.status, i.created_at AS createdAt
      FROM workspace_invitations i WHERE i.workspace_id=? AND i.status='pending'`).all(workspaceId);
    const invitationsForMe = this.db.prepare(`SELECT i.id, w.name AS workspaceName, i.workspace_id AS workspaceId, i.role, i.created_at AS createdAt
      FROM workspace_invitations i JOIN workspaces w ON w.id=i.workspace_id WHERE i.invitee_id=? AND i.status='pending'`).all(userId);
    return { workspace, role: membership.role, members, invitations, invitationsForMe };
  }

  invite(workspaceId, userId, username, role = 'member') {
    this.requireMember(workspaceId, userId, 'admin');
    if (!ROLES.includes(role) || role === 'owner') throw new Problem(400, 'invalid_role', 'Choose admin, member or viewer.');
    const target = this.userByUsername(String(username ?? '').trim().toLowerCase());
    if (!target) throw new Problem(404, 'user_not_found', 'Nobody uses that username yet.');
    if (this.isBlocked(userId, target)) throw new Problem(403, 'blocked', 'That person cannot be contacted.');
    const existing = this.membership(workspaceId, target);
    if (existing && existing.status === 'active') throw new Problem(409, 'already_member', 'They are already in this workspace.');
    const id = randomUUID();
    this.transaction(() => {
      this.db.prepare('INSERT INTO workspace_invitations(id,workspace_id,inviter_id,invitee_id,invitee_username,role,status,created_at) VALUES(?,?,?,?,?,?,?,?)')
        .run(id, workspaceId, userId, target, String(username).trim().toLowerCase(), role, 'pending', this.now());
      this.notify(target, 'workspace_invitation', 'Workspace invitation', `${this.profile(userId).displayName} invited you to a workspace.`, { workspaceId, actorId: userId });
      this.recordActivity(workspaceId, userId, 'workspace.invited', `invitation:${id}`, { username, role });
    });
    return { invitationId: id };
  }

  respondToInvitation(userId, invitationId, accept) {
    const invitation = this.db.prepare("SELECT * FROM workspace_invitations WHERE id=? AND invitee_id=? AND status='pending'").get(invitationId, userId);
    if (!invitation) throw new Problem(404, 'invitation_not_found', 'That invitation is no longer waiting.');
    this.transaction(() => {
      this.db.prepare('UPDATE workspace_invitations SET status=?, responded_at=? WHERE id=?')
        .run(accept ? 'accepted' : 'declined', this.now(), invitationId);
      if (accept) {
        this.db.prepare("INSERT INTO workspace_members(workspace_id,user_id,role,status,joined_at) VALUES(?,?,?,'active',?) ON CONFLICT(workspace_id,user_id) DO UPDATE SET status='active', role=excluded.role, joined_at=excluded.joined_at")
          .run(invitation.workspace_id, userId, invitation.role, this.now());
        this.notify(invitation.inviter_id, 'workspace_joined', 'Invitation accepted', `${this.profile(userId).displayName} joined the workspace.`, { workspaceId: invitation.workspace_id, actorId: userId });
        this.recordActivity(invitation.workspace_id, userId, 'workspace.member_joined', `user:${userId}`, { role: invitation.role });
      }
    });
    return { accepted: Boolean(accept) };
  }

  updateMember(workspaceId, actorId, memberId, change) {
    this.requireMember(workspaceId, actorId, 'admin');
    const membership = this.membership(workspaceId, memberId);
    if (!membership) throw new Problem(404, 'member_not_found', 'That person is not in this workspace.');
    if (membership.role === 'owner') throw new Problem(403, 'owner_protected', 'The workspace owner cannot be changed here.');
    this.transaction(() => {
      if (change.role) {
        if (!ROLES.includes(change.role) || change.role === 'owner') throw new Problem(400, 'invalid_role', 'Choose admin, member or viewer.');
        this.db.prepare('UPDATE workspace_members SET role=? WHERE workspace_id=? AND user_id=?').run(change.role, workspaceId, memberId);
        this.recordActivity(workspaceId, actorId, 'workspace.role_changed', `user:${memberId}`, { role: change.role });
      }
      if (change.status === 'removed') {
        this.db.prepare("UPDATE workspace_members SET status='removed' WHERE workspace_id=? AND user_id=?").run(workspaceId, memberId);
        this.notify(memberId, 'workspace_removed', 'Removed from a workspace', 'You no longer have access to that workspace.', { workspaceId });
        this.recordActivity(workspaceId, actorId, 'workspace.member_removed', `user:${memberId}`, {});
      }
    });
    return { updated: true };
  }

  // ---- shared notes ----

  createNote(userId, { workspaceId = null, title = '', body = '', visibility = 'private' }) {
    const cleanTitle = typeof title === 'string' ? title.trim().slice(0, 160) : '';
    const cleanBody = typeof body === 'string' ? body.trim().slice(0, 20000) : '';
    if (!cleanTitle && !cleanBody) throw new Problem(400, 'empty_note', 'Write something before sharing the note.');
    if (visibility === 'workspace' && !workspaceId) throw new Problem(400, 'workspace_required', 'A workspace note needs a workspace.');
    if (workspaceId) this.requireMember(workspaceId, userId, 'member');
    const id = randomUUID();
    this.transaction(() => {
      this.db.prepare('INSERT INTO collab_notes(id,workspace_id,owner_id,title,body,visibility,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?)')
        .run(id, workspaceId ?? null, userId, cleanTitle, cleanBody, visibility, this.now(), this.now());
      this.recordActivity(workspaceId, userId, 'note.created', `note:${id}`, { title: cleanTitle, visibility });
    });
    return this.note(id, userId);
  }

  /** A note is readable by its owner, by explicit collaborators, and by workspace members when shared there. */
  notePermission(note, userId) {
    const owner = note.owner_id ?? note.ownerId;
    if (owner === userId) return 'edit';
    if (note.visibility === 'workspace' && (note.workspace_id ?? note.workspaceId)) {
      const membership = this.membership(note.workspace_id ?? note.workspaceId, userId);
      if (membership?.status === 'active') return membership.role === 'viewer' ? 'read' : 'edit';
    }
    const share = this.db.prepare('SELECT permission FROM note_shares WHERE note_id=? AND user_id=?').get(note.id, userId);
    return share?.permission ?? null;
  }

  note(noteId, userId) {
    const row = this.db.prepare(`SELECT id, workspace_id AS workspaceId, owner_id AS ownerId, title, body,
      visibility, created_at AS createdAt, updated_at AS updatedAt FROM collab_notes WHERE id=?`).get(noteId);
    if (!row) throw new Problem(404, 'note_not_found', 'That note could not be found.');
    const permission = this.notePermission(row, userId);
    if (!permission) throw new Problem(403, 'note_forbidden', 'You do not have access to that note.');
    const collaborators = this.db.prepare(`SELECT n.user_id AS id, n.permission, p.username, p.display_name AS displayName, p.character, p.color
      FROM note_shares n JOIN profiles p ON p.user_id=n.user_id WHERE n.note_id=?`).all(noteId);
    const owner = this.publicProfileOf(row.ownerId);
    return { ...row, permission, collaborators, owner };
  }

  publicProfileOf(userId) {
    const row = this.db.prepare('SELECT username, display_name AS displayName, character, color FROM profiles WHERE user_id=?').get(userId);
    return row ? { username: row.username, displayName: row.displayName, character: row.character, color: row.color } : null;
  }

  updateNote(userId, noteId, { title, body }) {
    const note = this.db.prepare('SELECT * FROM collab_notes WHERE id=?').get(noteId);
    if (!note) throw new Problem(404, 'note_not_found', 'That note could not be found.');
    if (this.notePermission(note, userId) !== 'edit') throw new Problem(403, 'note_forbidden', 'You cannot edit that note.');
    this.transaction(() => {
      this.db.prepare('UPDATE collab_notes SET title=?, body=?, updated_at=? WHERE id=?')
        .run(typeof title === 'string' ? title.trim().slice(0, 160) : note.title,
          typeof body === 'string' ? body.trim().slice(0, 20000) : note.body, this.now(), noteId);
      this.recordActivity(note.workspace_id, userId, 'note.updated', `note:${noteId}`, { title: note.title });
    });
    return this.note(noteId, userId);
  }

  shareNote(userId, noteId, username, permission = 'read') {
    const note = this.db.prepare('SELECT * FROM collab_notes WHERE id=?').get(noteId);
    if (!note) throw new Problem(404, 'note_not_found', 'That note could not be found.');
    if (this.notePermission(note, userId) !== 'edit') throw new Problem(403, 'note_forbidden', 'You cannot share that note.');
    if (!['read', 'edit'].includes(permission)) throw new Problem(400, 'invalid_permission', 'Choose read or edit.');
    const target = this.userByUsername(String(username ?? '').trim().toLowerCase());
    if (!target) throw new Problem(404, 'user_not_found', 'Nobody uses that username yet.');
    this.transaction(() => {
      this.db.prepare('INSERT INTO note_shares(note_id,user_id,permission,created_at) VALUES(?,?,?,?) ON CONFLICT(note_id,user_id) DO UPDATE SET permission=excluded.permission')
        .run(noteId, target, permission, this.now());
      this.notify(target, 'note_shared', 'A note was shared with you', this.profile(userId).displayName + ' shared a note.', { taskId: null, actorId: userId });
      this.recordActivity(note.workspace_id, userId, 'note.shared', `note:${noteId}`, { username, permission });
    });
    return this.note(noteId, userId);
  }

  unshareNote(userId, noteId, otherId) {
    const note = this.db.prepare('SELECT * FROM collab_notes WHERE id=?').get(noteId);
    if (!note) throw new Problem(404, 'note_not_found', 'That note could not be found.');
    if (this.notePermission(note, userId) !== 'edit') throw new Problem(403, 'note_forbidden', 'You cannot change that note.');
    this.db.prepare('DELETE FROM note_shares WHERE note_id=? AND user_id=?').run(noteId, otherId);
    return { shared: false };
  }

  listNotes(userId, workspaceId) {
    if (workspaceId) this.requireMember(workspaceId, userId, 'viewer');
    const rows = this.db.prepare(`SELECT id, workspace_id AS workspaceId, owner_id AS ownerId, title, body, visibility, updated_at AS updatedAt
      FROM collab_notes WHERE owner_id=? ${workspaceId ? 'OR (workspace_id=? AND visibility=\'workspace\')' : ''}
      ORDER BY updated_at DESC LIMIT 100`).all(...(workspaceId ? [userId, workspaceId] : [userId]));
    const visible = rows.map(row => ({ ...row, permission: this.notePermission(row, userId) })).filter(row => row.permission);
    const shared = this.db.prepare(`SELECT n.id, n.workspace_id AS workspaceId, n.owner_id AS ownerId, n.title, n.body, n.visibility, n.updated_at AS updatedAt
      FROM collab_notes n JOIN note_shares s ON s.note_id=n.id WHERE s.user_id=? ORDER BY n.updated_at DESC LIMIT 100`).all(userId)
      .filter(row => !visible.some(item => item.id === row.id))
      .map(row => ({ ...row, permission: this.notePermission(row, userId) }));
    return { notes: [...visible, ...shared] };
  }

  // ---- tasks, assignment and dependencies ----

  task(taskId, userId) {
    const row = this.db.prepare(`SELECT t.*, t.workspace_id AS workspaceId, t.created_by AS createdBy,
      t.assigned_by AS assignedBy, t.assigned_to AS assignedTo, t.assignment_status AS assignmentStatus,
      t.deadline, t.milestone, t.source, t.created_at AS createdAt, t.updated_at AS updatedAt
      FROM collab_tasks t WHERE t.id=?`).get(taskId);
    if (!row) throw new Problem(404, 'task_not_found', 'That task could not be found.');
    const membership = this.membership(row.workspace_id, userId);
    if (!membership || membership.status !== 'active') throw new Problem(403, 'task_forbidden', 'You are not a member of this workspace.');
    const dependencies = this.db.prepare(`SELECT d.id, d.depends_on_id AS dependsOnId, t.title AS dependsOnTitle,
      t.assignment_status AS dependsOnStatus FROM task_dependencies d JOIN collab_tasks t ON t.id=d.depends_on_id WHERE d.task_id=?`).all(taskId);
    const events = this.db.prepare('SELECT id, actor_id AS actorId, kind, detail, created_at AS createdAt FROM task_events WHERE task_id=? ORDER BY created_at').all(taskId);
    return { ...row, dependencies, events, blocked: this.blockedBy(taskId) };
  }

  blockedBy(taskId) {
    return this.db.prepare(`SELECT t.id, t.title, t.assigned_to AS assignedTo, t.assignment_status AS assignmentStatus
      FROM task_dependencies d JOIN collab_tasks t ON t.id=d.depends_on_id
      WHERE d.task_id=? AND t.assignment_status NOT IN ('completed','cancelled')`).all(taskId);
  }

  listTasks(userId, workspaceId) {
    this.requireMember(workspaceId, userId, 'viewer');
    const rows = this.db.prepare(`SELECT t.id, t.workspace_id AS workspaceId, t.title, t.description, t.created_by AS createdBy,
      t.assigned_by AS assignedBy, t.assigned_to AS assignedTo, t.assignment_status AS assignmentStatus,
      t.deadline, t.accepted_at AS acceptedAt, t.rejected_at AS rejectedAt, t.completed_at AS completedAt,
      t.milestone, t.source, t.created_at AS createdAt FROM collab_tasks t WHERE t.workspace_id=? ORDER BY t.milestone, t.created_at`).all(workspaceId);
    const people = new Map(this.db.prepare(`SELECT p.user_id AS id, p.username, p.display_name AS displayName, p.character, p.color
      FROM workspace_members m JOIN profiles p ON p.user_id=m.user_id WHERE m.workspace_id=? AND m.status='active'`).all(workspaceId).map(row => [row.id, row]));
    const tasks = rows.map(row => {
      const blocked = this.blockedBy(row.id);
      return {
        ...row,
        assignee: row.assignedTo ? people.get(row.assignedTo) ?? null : null,
        creator: people.get(row.createdBy) ?? null,
        blockedBy: blocked,
        isBlocked: blocked.length > 0,
      };
    });
    return { tasks, members: [...people.values()], progress: this.progress(workspaceId) };
  }

  progress(workspaceId) {
    const rows = this.db.prepare(`SELECT milestone, assignment_status AS status, count(*) AS n FROM collab_tasks
      WHERE workspace_id=? GROUP BY milestone, assignment_status`).all(workspaceId);
    const milestones = new Map();
    let total = 0; let done = 0;
    for (const row of rows) {
      const milestone = milestones.get(row.milestone) ?? { milestone: row.milestone, total: 0, completed: 0 };
      milestone.total += row.n;
      if (row.status === 'completed') milestone.completed += row.n;
      milestones.set(row.milestone, milestone);
      total += row.n;
      if (row.status === 'completed') done += row.n;
    }
    return { total, completed: done, milestones: [...milestones.values()].sort((a, b) => a.milestone - b.milestone) };
  }

  createTask(userId, workspaceId, input) {
    this.requireMember(workspaceId, userId, 'member');
    const title = typeof input.title === 'string' ? input.title.trim().slice(0, 200) : '';
    if (!title) throw new Problem(400, 'invalid_task', 'Give the task a title.');
    const assignedTo = input.assignedTo ? this.resolveMemberId(workspaceId, input.assignedTo) : null;
    if (assignedTo && this.isBlocked(userId, assignedTo)) throw new Problem(403, 'blocked', 'That person cannot be assigned work.');
    const id = randomUUID();
    const status = assignedTo ? 'pending' : 'unassigned';
    this.transaction(() => {
      this.db.prepare(`INSERT INTO collab_tasks(id,workspace_id,title,description,created_by,assigned_by,assigned_to,assignment_status,
        deadline,milestone,source,proposal_id,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?)`)
        .run(id, workspaceId, title, String(input.description ?? '').slice(0, 4000), userId,
          assignedTo ? userId : null, assignedTo, status,
          Number.isFinite(input.deadline) ? input.deadline : null,
          Number.isFinite(input.milestone) ? Math.max(0, Math.trunc(input.milestone)) : 0,
          input.source === 'ai' ? 'ai' : 'manual', input.proposalId ?? null, this.now(), this.now());
      this.db.prepare('INSERT INTO task_events(id,task_id,actor_id,kind,detail,created_at) VALUES(?,?,?,?,?,?)')
        .run(randomUUID(), id, userId, 'task.created', JSON.stringify({ assignedTo }), this.now());
      if (assignedTo) {
        this.notify(assignedTo, 'task_assigned', 'A task was assigned to you', `${title} is waiting for you to accept it.`, { workspaceId, taskId: id, actorId: userId });
        this.recordActivity(workspaceId, userId, 'task.proposed', `task:${id}`, { title, assignedTo });
      } else {
        this.recordActivity(workspaceId, userId, 'task.created', `task:${id}`, { title });
      }
    });
    return this.task(id, userId);
  }

  resolveMemberId(workspaceId, identifier) {
    const asId = this.db.prepare('SELECT user_id FROM workspace_members WHERE workspace_id=? AND user_id=? AND status=\'active\'').get(workspaceId, identifier);
    if (asId) return asId.user_id;
    const asUsername = this.db.prepare(`SELECT m.user_id FROM workspace_members m JOIN profiles p ON p.user_id=m.user_id
      WHERE m.workspace_id=? AND p.username=? COLLATE NOCASE AND m.status='active'`).get(workspaceId, String(identifier ?? '').trim().toLowerCase());
    if (asUsername) return asUsername.user_id;
    throw new Problem(400, 'not_a_member', 'That person is not in this workspace.');
  }

  /** The assignment lifecycle. Every change is recorded, so a reassignment leaves a trail. */
  updateTask(userId, taskId, change) {
    const task = this.db.prepare('SELECT * FROM collab_tasks WHERE id=?').get(taskId);
    if (!task) throw new Problem(404, 'task_not_found', 'That task could not be found.');
    const membership = this.membership(task.workspace_id, userId);
    if (!membership || membership.status !== 'active') throw new Problem(403, 'task_forbidden', 'You are not a member of this workspace.');
    const isOwner = membership.role === 'owner' || membership.role === 'admin';
    const isAssignee = task.assigned_to === userId;
    const action = change.action;
    const events = [];
    const kinds = [];
    this.transaction(() => {
      const set = (fields, values) => {
        this.db.prepare(`UPDATE collab_tasks SET ${fields}, updated_at=? WHERE id=?`).run(...values, this.now(), taskId);
      };
      const record = (kind, detail) => {
        this.db.prepare('INSERT INTO task_events(id,task_id,actor_id,kind,detail,created_at) VALUES(?,?,?,?,?,?)')
          .run(randomUUID(), taskId, userId, kind, JSON.stringify(detail), this.now());
        this.recordActivity(task.workspace_id, userId, kind, `task:${taskId}`, detail);
        events.push({ type: kind, taskId });
        kinds.push(kind);
      };
      if (action === 'accept') {
        if (!isAssignee) throw new Problem(403, 'not_assignee', 'Only the assigned person can accept this task.');
        set('assignment_status=?, accepted_at=?', ['accepted', this.now()]);
        record('task.accepted', {});
        this.notify(task.created_by, 'task_accepted', 'A task was accepted', `${this.profile(userId).displayName} accepted "${task.title}".`, { workspaceId: task.workspace_id, taskId, actorId: userId });
      } else if (action === 'reject') {
        if (!isAssignee) throw new Problem(403, 'not_assignee', 'Only the assigned person can decline this task.');
        set('assignment_status=?, rejected_at=?', ['rejected', this.now()]);
        record('task.rejected', { reason: String(change.reason ?? '').slice(0, 500) });
        this.notify(task.created_by, 'task_rejected', 'A task was declined', `${this.profile(userId).displayName} declined "${task.title}".`, { workspaceId: task.workspace_id, taskId, actorId: userId });
      } else if (action === 'start') {
        if (!isAssignee && !isOwner) throw new Problem(403, 'task_forbidden', 'Only the assigned person can start this task.');
        set('assignment_status=?', ['in_progress']);
        record('task.started', {});
      } else if (action === 'complete') {
        if (!isAssignee && !isOwner) throw new Problem(403, 'task_forbidden', 'Only the assigned person can complete this task.');
        set('assignment_status=?, completed_at=?', ['completed', this.now()]);
        record('task.completed', {});
        this.notify(task.created_by, 'task_completed', 'A task was completed', `"${task.title}" is done.`, { workspaceId: task.workspace_id, taskId, actorId: userId });
        this.notifyDependents(taskId);
      } else if (action === 'cancel') {
        if (!isOwner) throw new Problem(403, 'task_forbidden', 'Only a workspace owner or admin can cancel a task.');
        set('assignment_status=?', ['cancelled']);
        record('task.cancelled', {});
      } else if (action === 'reassign') {
        if (!isOwner) throw new Problem(403, 'task_forbidden', 'Only a workspace owner or admin can reassign work.');
        const target = this.resolveMemberId(task.workspace_id, change.assignedTo);
        if (this.isBlocked(userId, target)) throw new Problem(403, 'blocked', 'That person cannot be assigned work.');
        set('assigned_to=?, assigned_by=?, assignment_status=?, accepted_at=NULL, rejected_at=NULL', [target, userId, 'pending']);
        record('task.reassigned', { from: task.assigned_to, to: target });
        this.notify(target, 'task_assigned', 'A task was assigned to you', `${task.title} is waiting for you to accept it.`, { workspaceId: task.workspace_id, taskId, actorId: userId });
      } else if (action === 'update') {
        if (!isAssignee && !isOwner) throw new Problem(403, 'task_forbidden', 'You cannot change that task.');
        const title = typeof change.title === 'string' && change.title.trim() ? change.title.trim().slice(0, 200) : task.title;
        const description = typeof change.description === 'string' ? change.description.slice(0, 4000) : task.description;
        const deadline = Number.isFinite(change.deadline) ? change.deadline : task.deadline;
        const milestone = Number.isFinite(change.milestone) ? Math.max(0, Math.trunc(change.milestone)) : task.milestone;
        set('title=?, description=?, deadline=?, milestone=?', [title, description, deadline, milestone]);
        if (deadline !== task.deadline) record('deadline.changed', { from: task.deadline, to: deadline });
        else record('task.updated', { title });
        if (deadline !== task.deadline) {
          for (const member of this.activeMembers(task.workspace_id)) {
            this.notify(member, 'deadline.changed', 'A deadline moved', `"${title}" now has a different date.`, { workspaceId: task.workspace_id, taskId, actorId: userId });
          }
        }
      } else {
        throw new Problem(400, 'invalid_action', 'That action is not available.');
      }
    });
    return { task: this.task(taskId, userId), events, kinds };
  }

  activeMembers(workspaceId) {
    return this.db.prepare("SELECT user_id FROM workspace_members WHERE workspace_id=? AND status='active'").all(workspaceId).map(row => row.user_id);
  }

  /** When a dependency is finished, the people waiting on it are told. */
  notifyDependents(taskId) {
    const dependents = this.db.prepare(`SELECT d.task_id AS id, t.assigned_to AS assignedTo, t.title, t.workspace_id AS workspaceId
      FROM task_dependencies d JOIN collab_tasks t ON t.id=d.task_id WHERE d.depends_on_id=?`).all(taskId);
    for (const dependent of dependents) {
      if (dependent.assignedTo) {
        this.notify(dependent.assignedTo, 'dependency.completed', 'Something you wait for is done', `"${dependent.title}" is no longer blocked.`, { workspaceId: dependent.workspaceId, taskId: dependent.id });
      }
    }
    return dependents.length;
  }

  addDependency(userId, taskId, dependsOnId) {
    const task = this.db.prepare('SELECT * FROM collab_tasks WHERE id=?').get(taskId);
    const dependency = this.db.prepare('SELECT * FROM collab_tasks WHERE id=?').get(dependsOnId);
    if (!task || !dependency) throw new Problem(404, 'task_not_found', 'That task could not be found.');
    if (task.workspace_id !== dependency.workspace_id) throw new Problem(400, 'different_workspace', 'Dependencies stay inside one workspace.');
    if (taskId === dependsOnId) throw new Problem(400, 'self_dependency', 'A task cannot wait for itself.');
    this.requireMember(task.workspace_id, userId, 'member');
    if (this.db.prepare('SELECT id FROM task_dependencies WHERE task_id=? AND depends_on_id=?').get(taskId, dependsOnId)) {
      return { dependencyId: null, already: true };
    }
    if (this.reaches(dependsOnId, taskId)) throw new Problem(409, 'circular_dependency', 'That would make the tasks wait for each other.');
    const id = randomUUID();
    this.transaction(() => {
      this.db.prepare('INSERT INTO task_dependencies(id,task_id,depends_on_id,created_at) VALUES(?,?,?,?)').run(id, taskId, dependsOnId, this.now());
      this.db.prepare('INSERT INTO task_events(id,task_id,actor_id,kind,detail,created_at) VALUES(?,?,?,?,?,?)')
        .run(randomUUID(), taskId, userId, 'dependency.added', JSON.stringify({ dependsOnId }), this.now());
      this.recordActivity(task.workspace_id, userId, 'dependency.added', `task:${taskId}`, { dependsOnId });
    });
    return { dependencyId: id };
  }

  /** True when `from` already waits, directly or not, for `target`. */
  reaches(from, target, seen = new Set()) {
    if (from === target) return true;
    if (seen.has(from)) return false;
    seen.add(from);
    const next = this.db.prepare('SELECT depends_on_id FROM task_dependencies WHERE task_id=?').all(from);
    return next.some(row => this.reaches(row.depends_on_id, target, seen));
  }

  removeDependency(userId, taskId, dependencyId) {
    const task = this.db.prepare('SELECT * FROM collab_tasks WHERE id=?').get(taskId);
    if (!task) throw new Problem(404, 'task_not_found', 'That task could not be found.');
    this.requireMember(task.workspace_id, userId, 'member');
    this.db.prepare('DELETE FROM task_dependencies WHERE id=? AND task_id=?').run(dependencyId, taskId);
    return { removed: true };
  }

  /** The personal view: what is mine to do, what is waiting on me, what is blocked. */
  myTasks(userId) {
    const rows = this.db.prepare(`SELECT t.id, t.workspace_id AS workspaceId, t.title, t.description, t.created_by AS createdBy,
      t.assigned_by AS assignedBy, t.assigned_to AS assignedTo, t.assignment_status AS assignmentStatus,
      t.deadline, t.milestone, t.source, t.created_at AS createdAt FROM collab_tasks t
      JOIN workspace_members m ON m.workspace_id=t.workspace_id AND m.user_id=?
      WHERE m.status='active' AND (t.assigned_to=? OR (t.assigned_to IS NULL AND t.assignment_status='unassigned' AND m.role IN ('owner','admin')))
      ORDER BY t.assignment_status='accepted' DESC, t.deadline IS NULL, t.deadline`).all(userId, userId);
    const tasks = rows.map(row => ({ ...row, blockedBy: this.blockedBy(row.id), isBlocked: this.blockedBy(row.id).length > 0 }));
    const workspaces = new Map();
    for (const row of tasks) {
      if (!workspaces.has(row.workspaceId)) {
        const workspace = this.db.prepare('SELECT id, name FROM workspaces WHERE id=?').get(row.workspaceId);
        workspaces.set(row.workspaceId, { id: workspace?.id, name: workspace?.name });
      }
    }
    return {
      tasks,
      workspaces: [...workspaces.values()],
      pending: tasks.filter(task => task.assignmentStatus === 'pending'),
      accepted: tasks.filter(task => ['accepted', 'in_progress'].includes(task.assignmentStatus)),
      blocked: tasks.filter(task => task.isBlocked),
    };
  }

  // ---- notifications and activity ----

  notify(userId, kind, title, body, extra = {}) {
    const id = randomUUID();
    this.db.prepare(`INSERT INTO notifications(id,user_id,kind,title,body,workspace_id,task_id,actor_id,read_at,created_at)
      VALUES(?,?,?,?,?,?,?,?,NULL,?)`)
      .run(id, userId, kind, title, body, extra.workspaceId ?? null, extra.taskId ?? null, extra.actorId ?? null, this.now());
    return id;
  }

  notifications(userId, limit = 50) {
    const rows = this.db.prepare(`SELECT id, kind, title, body, workspace_id AS workspaceId, task_id AS taskId, actor_id AS actorId,
      read_at AS readAt, created_at AS createdAt FROM notifications WHERE user_id=? ORDER BY created_at DESC LIMIT ?`).all(userId, limit);
    return { notifications: rows, unread: rows.filter(row => !row.readAt).length };
  }

  markNotificationsRead(userId, ids) {
    if (Array.isArray(ids) && ids.length) {
      const statement = this.db.prepare('UPDATE notifications SET read_at=? WHERE user_id=? AND id=? AND read_at IS NULL');
      for (const id of ids.slice(0, 200)) statement.run(this.now(), userId, id);
    } else {
      this.db.prepare('UPDATE notifications SET read_at=? WHERE user_id=? AND read_at IS NULL').run(this.now(), userId);
    }
    return { read: true };
  }

  /** Activity is an append-only record of who did what. It never carries private note content. */
  recordActivity(workspaceId, actorId, kind, subject, detail = {}) {
    this.db.prepare('INSERT INTO activity(id,workspace_id,actor_id,kind,subject,detail,created_at) VALUES(?,?,?,?,?,?,?)')
      .run(randomUUID(), workspaceId ?? null, actorId ?? null, kind, subject, JSON.stringify(detail ?? {}), this.now());
  }

  activity(userId, workspaceId, limit = 100) {
    if (workspaceId) this.requireMember(workspaceId, userId, 'viewer');
    const rows = workspaceId
      ? this.db.prepare(`SELECT id, workspace_id AS workspaceId, actor_id AS actorId, kind, subject, detail, created_at AS createdAt
        FROM activity WHERE workspace_id=? ORDER BY created_at DESC LIMIT ?`).all(workspaceId, limit)
      : this.db.prepare(`SELECT a.id, a.workspace_id AS workspaceId, a.actor_id AS actorId, a.kind, a.subject, a.detail, a.created_at AS createdAt
        FROM activity a JOIN workspace_members m ON m.workspace_id=a.workspace_id AND m.user_id=?
        WHERE m.status='active' ORDER BY a.created_at DESC LIMIT ?`).all(userId, limit);
    return { activity: rows.map(row => ({ ...row, detail: safeJson(row.detail) })) };
  }

  // ---- mentions ----

  /**
   * Resolve @mentions into internal user ids. The service does this, never the model: an
   * unknown or ambiguous name comes back for the person to clarify.
   */
  resolveMentions(text, workspaceId = null) {
    const mentions = new Set();
    for (const match of String(text ?? '').matchAll(MENTION_PATTERN)) mentions.add(match[2].toLowerCase());
    const resolved = [];
    const unknown = [];
    const ambiguous = [];
    for (const mention of mentions) {
      const exact = this.userByUsername(mention);
      if (exact) {
        resolved.push({ username: mention, userId: exact, profile: this.publicProfileOf(exact) });
        continue;
      }
      const candidates = this.db.prepare('SELECT user_id AS id, username FROM profiles WHERE username LIKE ? COLLATE NOCASE LIMIT 10')
        .all(`${mention}%`);
      if (candidates.length === 1) {
        resolved.push({ username: candidates[0].username, userId: candidates[0].id, profile: this.publicProfileOf(candidates[0].id) });
      } else if (candidates.length > 1) {
        ambiguous.push({ mention, candidates: candidates.map(row => ({ username: row.username })) });
      } else {
        unknown.push(mention);
      }
    }
    if (workspaceId) {
      const members = new Set(this.activeMembers(workspaceId));
      for (const entry of resolved) if (!members.has(entry.userId)) entry.outsideWorkspace = true;
    }
    return { resolved, unknown, ambiguous };
  }

  // ---- conflict analysis ----

  /**
   * Look at the plan the way a careful project lead would: who is overloaded, what waits on
   * whom, which deadlines cannot both be true. Findings are suggestions, never changes.
   */
  analyseConflicts(workspaceId, userId) {
    this.requireMember(workspaceId, userId, 'viewer');
    const rows = this.db.prepare(`SELECT id, title, assigned_to AS assignedTo, assignment_status AS assignmentStatus,
      deadline, milestone, workspace_id AS workspaceId FROM collab_tasks WHERE workspace_id=?`).all(workspaceId);
    const people = new Map(this.db.prepare(`SELECT p.user_id AS id, p.username, p.display_name AS displayName, p.character, p.color
      FROM workspace_members m JOIN profiles p ON p.user_id=m.user_id WHERE m.workspace_id=? AND m.status='active'`).all(workspaceId).map(row => [row.id, row]));
    const byId = new Map(rows.map(row => [row.id, row]));
    const findings = [];
    const open = rows.filter(row => !['completed', 'cancelled'].includes(row.assignmentStatus));

    for (const task of open) {
      const blocked = this.blockedBy(task.id);
      if (blocked.length) {
        const responsible = blocked.map(row => row.assignedTo).find(Boolean);
        findings.push({
          kind: 'blocked_by_other', severity: 'high', taskId: task.id, title: task.title,
          detail: `Waits for ${blocked.map(row => row.title).join(', ')}.`,
          responsible: responsible ? people.get(responsible) ?? null : null,
          suggestion: { kind: 'reorder', taskId: task.id },
        });
      }
      if (!task.assignedTo) {
        findings.push({
          kind: 'unassigned', severity: 'medium', taskId: task.id, title: task.title,
          detail: 'Nobody owns this task yet.',
          suggestion: { kind: 'assign', taskId: task.id },
        });
      }
      if (task.assignedTo && task.deadline) {
        const clash = open.find(other => other.id !== task.id && other.assignedTo === task.assignedTo
          && other.deadline && task.deadline && Math.abs(other.deadline - task.deadline) < 3600_000);
        if (clash) {
          findings.push({
            kind: 'conflicting_deadline', severity: 'medium', taskId: task.id, title: task.title,
            detail: `Shares a deadline with "${clash.title}".`,
            responsible: people.get(task.assignedTo) ?? null,
            suggestion: { kind: 'move_deadline', taskId: task.id },
          });
        }
      }
    }
    const workload = new Map();
    for (const task of open) {
      if (!task.assignedTo) continue;
      const count = (workload.get(task.assignedTo) ?? 0) + 1;
      workload.set(task.assignedTo, count);
    }
    for (const [person, count] of workload) {
      if (count > 5) {
        findings.push({
          kind: 'excessive_workload', severity: 'medium', personId: person, title: people.get(person)?.displayName ?? 'Someone',
          detail: `${count} open tasks are waiting on one person.`,
          responsible: people.get(person) ?? null,
          suggestion: { kind: 'redistribute', personId: person },
        });
      }
    }
    const milestones = this.progress(workspaceId).milestones;
    for (let index = 1; index < milestones.length; index += 1) {
      const earlier = milestones[index - 1];
      const later = milestones[index];
      if (earlier.total && earlier.completed < earlier.total && later.completed > 0) {
        findings.push({
          kind: 'unrealistic_schedule', severity: 'low', title: `Milestone ${later.milestone + 1}`,
          detail: 'Work in a later milestone is done while an earlier one is still open.',
          suggestion: { kind: 'reschedule', milestone: later.milestone },
        });
      }
    }
    return { findings, tasks: rows.length, openTasks: open.length, members: [...people.values()] };
  }

  // ---- AI proposals ----

  createProposal(userId, workspaceId, requestId, input, draft) {
    this.requireMember(workspaceId, userId, 'member');
    const id = randomUUID();
    this.db.prepare('INSERT INTO proposals(id,workspace_id,requester_id,request_id,input,draft,status,created_at) VALUES(?,?,?,?,?,?,?,?)')
      .run(id, workspaceId, userId, requestId, JSON.stringify(input), JSON.stringify(draft), 'pending', this.now());
    return { id, status: 'pending' };
  }

  proposal(userId, proposalId) {
    const row = this.db.prepare('SELECT id, workspace_id AS workspaceId, requester_id AS requesterId, request_id AS requestId, input, draft, status, created_at AS createdAt, decided_at AS decidedAt FROM proposals WHERE id=?')
      .get(proposalId);
    if (!row) throw new Problem(404, 'proposal_not_found', 'That proposal could not be found.');
    this.requireMember(row.workspaceId, userId, 'viewer');
    return { ...row, input: safeJson(row.input), draft: safeJson(row.draft) };
  }

  listProposals(userId, workspaceId) {
    this.requireMember(workspaceId, userId, 'viewer');
    const rows = this.db.prepare('SELECT id, requester_id AS requesterId, status, created_at AS createdAt FROM proposals WHERE workspace_id=? ORDER BY created_at DESC LIMIT 50')
      .all(workspaceId);
    return { proposals: rows };
  }

  /**
   * Approving a proposal creates the tasks. Assignments stay pending until the person accepts
   * them: the model proposes, the project owner approves, the assignee decides.
   */
  approveProposal(userId, proposalId) {
    const row = this.db.prepare('SELECT * FROM proposals WHERE id=?').get(proposalId);
    if (!row) throw new Problem(404, 'proposal_not_found', 'That proposal could not be found.');
    this.requireMember(row.workspace_id, userId, 'admin');
    if (row.status !== 'pending') throw new Problem(409, 'proposal_decided', 'That proposal was already decided.');
    const draft = safeJson(row.draft);
    const created = [];
    const byDraftId = new Map();
    this.transaction(() => {
      for (const item of draft.tasks ?? []) {
        const assignedTo = item.assignedTo ?? null;
        const id = randomUUID();
        this.db.prepare(`INSERT INTO collab_tasks(id,workspace_id,title,description,created_by,assigned_by,assigned_to,assignment_status,
          deadline,milestone,source,proposal_id,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?)`)
          .run(id, row.workspace_id, String(item.title).slice(0, 200), String(item.description ?? '').slice(0, 4000),
            userId, assignedTo ? userId : null, assignedTo, assignedTo ? 'pending' : 'unassigned',
            Number.isFinite(item.deadline) ? item.deadline : null, Number.isFinite(item.milestone) ? item.milestone : 0,
            'ai', proposalId, this.now(), this.now());
        this.db.prepare('INSERT INTO task_events(id,task_id,actor_id,kind,detail,created_at) VALUES(?,?,?,?,?,?)')
          .run(randomUUID(), id, userId, 'task.proposed', JSON.stringify({ assignedTo }), this.now());
        if (assignedTo) {
          this.notify(assignedTo, 'task_assigned', 'A task was assigned to you', `${item.title} is waiting for you to accept it.`, { workspaceId: row.workspace_id, taskId: id, actorId: userId });
        }
        this.recordActivity(row.workspace_id, userId, 'proposal.approved', `task:${id}`, { title: item.title, assignedTo });
        byDraftId.set(item.id, id);
        created.push(id);
      }
      // The dependencies the plan described become real links between the new tasks.
      for (const item of draft.tasks ?? []) {
        const taskId = byDraftId.get(item.id);
        for (const dependsOn of item.dependsOn ?? []) {
          const target = byDraftId.get(dependsOn);
          if (!taskId || !target) continue;
          this.db.prepare('INSERT INTO task_dependencies(id,task_id,depends_on_id,created_at) VALUES(?,?,?,?)')
            .run(randomUUID(), taskId, target, this.now());
        }
      }
      this.db.prepare("UPDATE proposals SET status='approved', decided_at=? WHERE id=?").run(this.now(), proposalId);
    });
    return { approved: true, taskIds: created };
  }

  rejectProposal(userId, proposalId) {
    const row = this.db.prepare('SELECT * FROM proposals WHERE id=?').get(proposalId);
    if (!row) throw new Problem(404, 'proposal_not_found', 'That proposal could not be found.');
    this.requireMember(row.workspace_id, userId, 'admin');
    if (row.status !== 'pending') throw new Problem(409, 'proposal_decided', 'That proposal was already decided.');
    this.db.prepare("UPDATE proposals SET status='rejected', decided_at=? WHERE id=?").run(this.now(), proposalId);
    this.recordActivity(row.workspace_id, userId, 'proposal.rejected', `proposal:${proposalId}`, {});
    return { rejected: true };
  }
}

export function safeJson(value) {
  if (value == null) return null;
  if (typeof value === 'object') return value;
  try { return JSON.parse(value); } catch { return null; }
}
