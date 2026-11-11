import { Problem } from './store.js';
import { validateSharedInput } from './shared-planner.js';

/**
 * HTTP surface of the collaboration engine.
 *
 * Every route starts from the signed-in person, checks membership or permission, and only then
 * touches data. Private notes stay private: sharing is explicit, twice.
 */
export async function handleCollaboration({ req, res, path, method, user, collab, hub, rate, readBody, query, sharedPlanner }) {
  const send = (status, payload) => {
    res.writeHead(status, { 'Content-Type': 'application/json; charset=utf-8', 'Cache-Control': 'no-store' });
    res.end(JSON.stringify(payload));
  };
  const publish = (userIds, type, payload = {}) => {
    if (hub) hub.publish(userIds, { type, at: Date.now(), ...payload });
  };
  const me = user.id;
  // One read of the request body, shared by every collaboration route that needs it.
  const body = ['POST', 'PUT', 'PATCH'].includes(method) ? await readBody() : {};

  // ---- profile and usernames ----
  if (method === 'GET' && path === '/v1/users/me') {
    return send(200, { profile: collab.profile(me) });
  }
  if (method === 'PATCH' && path === '/v1/users/me') {
    rate(`profile:${me}`, 30);
    if (typeof body.displayName === 'string') collab.setDisplayName(me, body.displayName);
    if (typeof body.username === 'string') collab.setUsername(me, body.username);
    return send(200, { profile: collab.profile(me) });
  }
  if (method === 'GET' && path === '/v1/users/search') {
    rate(`search:${me}`, 60);
    return send(200, collab.searchUsers(me, query.get('q') ?? ''));
  }
  const userMatch = path.match(/^\/v1\/users\/([a-zA-Z0-9._-]{2,32})$/);
  if (method === 'GET' && userMatch) {
    const profile = collab.publicProfile(userMatch[1]);
    if (!profile) throw new Problem(404, 'user_not_found', 'Nobody uses that username yet.');
    return send(200, { profile });
  }

  // ---- subagents (friends) ----
  if (method === 'GET' && path === '/v1/subagents') {
    return send(200, collab.subagents(me));
  }
  if (method === 'POST' && path === '/v1/subagents/requests') {
    rate(`friends:${me}`, 30);
    const result = collab.requestFriend(me, body.username);
    const target = collab.userByUsername(String(body.username ?? '').trim().toLowerCase());
    if (target) publish([target], 'friend.requested', { from: me });
    return send(200, result);
  }
  const requestMatch = path.match(/^\/v1\/subagents\/requests\/([a-zA-Z0-9-]{8,40})\/(accept|decline)$/);
  if (method === 'POST' && requestMatch) {
    const accepted = requestMatch[2] === 'accept';
    collab.respondToRequest(me, requestMatch[1], accepted);
    const request = collab.db.prepare('SELECT requester_id FROM friendships WHERE id=?').get(requestMatch[1]);
    if (request) publish([request.requester_id], accepted ? 'friend.accepted' : 'friend.declined', { by: me });
    return send(200, { accepted });
  }
  const subagentMatch = path.match(/^\/v1\/subagents\/([a-zA-Z0-9-]{8,40})$/);
  if (subagentMatch && method === 'DELETE') {
    collab.removeFriend(me, subagentMatch[1]);
    publish([subagentMatch[1]], 'friend.removed', { by: me });
    return send(200, { removed: true });
  }
  const blockMatch = path.match(/^\/v1\/subagents\/([a-zA-Z0-9-]{8,40})\/block$/);
  if (method === 'POST' && blockMatch) {
    collab.blockUser(me, blockMatch[1]);
    return send(200, { blocked: true });
  }

  // ---- workspaces ----
  if (method === 'GET' && path === '/v1/workspaces') {
    return send(200, collab.listWorkspaces(me));
  }
  if (method === 'POST' && path === '/v1/workspaces') {
    rate(`workspaces:${me}`, 20);
    const workspace = collab.createWorkspace(me, body.name, body.description);
    return send(200, workspace);
  }
  const workspaceMatch = path.match(/^\/v1\/workspaces\/([a-zA-Z0-9-]{8,40})(\/.*)?$/);
  if (workspaceMatch) {
    const workspaceId = workspaceMatch[1];
    const rest = workspaceMatch[2] ?? '';
    if (method === 'GET' && !rest) return send(200, collab.workspace(workspaceId, me));
    if (method === 'GET' && rest === '/tasks') return send(200, collab.listTasks(me, workspaceId));
    if (method === 'GET' && rest === '/notes') return send(200, collab.listNotes(me, workspaceId));
    if (method === 'GET' && rest === '/activity') return send(200, collab.activity(me, workspaceId));
    if (method === 'GET' && rest === '/conflicts') return send(200, collab.analyseConflicts(workspaceId, me));
    if (method === 'GET' && rest === '/proposals') return send(200, collab.listProposals(me, workspaceId));
    if (method === 'POST' && rest === '/tasks') {
      rate(`tasks:${me}`, 60);
      const task = collab.createTask(me, workspaceId, body);
      publish(task.assignedTo ? [task.assignedTo, me] : [me], 'task.proposed', { taskId: task.id, title: task.title });
      return send(200, { task });
    }
    if (method === 'POST' && rest === '/notes') {
      rate(`notes:${me}`, 60);
      const note = collab.createNote(me, { workspaceId, title: body.title, body: body.body, visibility: body.visibility ?? 'workspace' });
      publish(collab.activeMembers(workspaceId), 'note.shared', { noteId: note.id, title: note.title });
      return send(200, { note });
    }
    if (method === 'POST' && rest === '/invitations') {
      rate(`invites:${me}`, 30);
      const result = collab.invite(workspaceId, me, body.username, body.role ?? 'member');
      const target = collab.userByUsername(String(body.username ?? '').trim().toLowerCase());
      if (target) publish([target], 'workspace.invited', { workspaceId, name: body.name });
      return send(200, result);
    }
    const memberMatch = rest.match(/^\/members\/([a-zA-Z0-9-]{8,40})$/);
    if (memberMatch) {
      if (method === 'PATCH') {
        const result = collab.updateMember(workspaceId, me, memberMatch[1], body);
        publish([memberMatch[1]], 'workspace.member_changed', { workspaceId });
        return send(200, result);
      }
      if (method === 'DELETE') {
        const result = collab.updateMember(workspaceId, me, memberMatch[1], { status: 'removed' });
        publish([memberMatch[1]], 'workspace.member_removed', { workspaceId });
        return send(200, result);
      }
    }
  }

  const invitationMatch = path.match(/^\/v1\/invitations\/([a-zA-Z0-9-]{8,40})\/(accept|decline)$/);
  if (method === 'POST' && invitationMatch) {
    const accepted = invitationMatch[2] === 'accept';
    const invitation = collab.db.prepare('SELECT workspace_id AS workspaceId FROM workspace_invitations WHERE id=?').get(invitationMatch[1]);
    collab.respondToInvitation(me, invitationMatch[1], accepted);
    if (accepted && invitation) {
      publish([...collab.activeMembers(invitation.workspaceId), me], 'workspace.member_joined', { workspaceId: invitation.workspaceId });
    }
    return send(200, { accepted });
  }
  if (method === 'GET' && path === '/v1/invitations') {
    const rows = collab.db.prepare(`SELECT i.id, i.workspace_id AS workspaceId, w.name AS workspaceName, i.role, i.created_at AS createdAt
      FROM workspace_invitations i JOIN workspaces w ON w.id=i.workspace_id WHERE i.invitee_id=? AND i.status='pending'`).all(me);
    return send(200, { invitations: rows });
  }

  // ---- notes ----
  if (method === 'POST' && path === '/v1/notes') {
    rate(`notes:${me}`, 60);
    const note = collab.createNote(me, {
      workspaceId: body.workspaceId ?? null, title: body.title, body: body.body,
      visibility: body.visibility ?? (body.workspaceId ? 'workspace' : 'private'),
    });
    return send(200, { note });
  }
  const noteMatch = path.match(/^\/v1\/notes\/([a-zA-Z0-9-]{8,40})(\/.*)?$/);
  if (noteMatch) {
    const noteId = noteMatch[1];
    const rest = noteMatch[2] ?? '';
    if (method === 'GET' && !rest) return send(200, { note: collab.note(noteId, me) });
    if (method === 'PUT' && !rest) {
      const note = collab.updateNote(me, noteId, body);
      const recipients = new Set([me]);
      for (const collaborator in note.collaborators) recipients.add(collaborator.id);
      if (note.owner?.id) recipients.add(note.owner.id);
      publish([...recipients], 'note.updated', { noteId });
      return send(200, { note });
    }
    if (method === 'POST' && rest === '/share') {
      rate(`share:${me}`, 60);
      const note = collab.shareNote(me, noteId, body.username, body.permission ?? 'read');
      const target = collab.userByUsername(String(body.username ?? '').trim().toLowerCase());
      if (target) publish([target], 'note.shared', { noteId });
      return send(200, { note });
    }
    const unshareMatch = rest.match(/^\/share\/([a-zA-Z0-9-]{8,40})$/);
    if (method === 'DELETE' && unshareMatch) return send(200, collab.unshareNote(me, noteId, unshareMatch[1]));
  }

  // ---- tasks ----
  if (method === 'GET' && path === '/v1/tasks/mine') {
    return send(200, collab.myTasks(me));
  }
  const taskMatch = path.match(/^\/v1\/tasks\/([a-zA-Z0-9-]{8,40})(\/.*)?$/);
  if (taskMatch) {
    const taskId = taskMatch[1];
    const rest = taskMatch[2] ?? '';
    if (method === 'GET' && !rest) return send(200, { task: collab.task(taskId, me) });
    if (method === 'PATCH' && !rest) {
      rate(`tasks:${me}`, 120);
      const result = collab.updateTask(me, taskId, body);
      const task = result.task;
      const people = new Set([me]);
      if (task.assignedTo) people.add(task.assignedTo);
      if (task.createdBy) people.add(task.createdBy);
      // The event names are the ones the client listens for.
      for (const kind of result.kinds ?? []) publish([...people], kind, { taskId, title: task.title });
      return send(200, { task });
    }
    if (method === 'POST' && rest === '/dependencies') {
      rate(`dependencies:${me}`, 60);
      const result = collab.addDependency(me, taskId, body.dependsOnId);
      publish([me], 'dependency.added', { taskId });
      return send(200, result);
    }
    const dependencyMatch = rest.match(/^\/dependencies\/([a-zA-Z0-9-]{8,40})$/);
    if (method === 'DELETE' && dependencyMatch) {
      const result = collab.removeDependency(me, taskId, dependencyMatch[1]);
      publish([me], 'dependency.removed', { taskId });
      return send(200, result);
    }
  }

  // ---- notifications and activity ----
  if (method === 'GET' && path === '/v1/notifications') {
    return send(200, collab.notifications(me));
  }
  if (method === 'POST' && path === '/v1/notifications/read') {
    return send(200, collab.markNotificationsRead(me, body.ids));
  }
  if (method === 'GET' && path === '/v1/activity') {
    return send(200, collab.activity(me, query.get('workspaceId') ?? null));
  }

  // ---- shared planning and proposals ----
  if (method === 'POST' && path === '/v1/planning/shared') {
    rate(`shared:${me}`, 8);
    const input = validateSharedInput(body);
    collab.requireMember(input.workspaceId, me, 'member');
    const mentions = collab.resolveMentions(`${input.goal}\n${input.context}`, input.workspaceId);
    const members = collab.db.prepare(`SELECT p.user_id AS id, p.username, p.display_name AS displayName
      FROM workspace_members m JOIN profiles p ON p.user_id=m.user_id WHERE m.workspace_id=? AND m.status='active' AND p.username IS NOT NULL`).all(input.workspaceId);
    const roster = members.map((member, index) => ({
      alias: `A${index + 1}`, userId: member.id, username: member.username, displayName: member.displayName || member.username,
    }));
    const draft = await sharedPlanner({ goal: input.goal, context: input.context, roster });
    const proposal = collab.createProposal(me, input.workspaceId, input.requestId, input, draft);
    const view = collab.proposal(me, proposal.id);
    return send(200, {
      proposal: view,
      mentions: { resolved: mentions.resolved.map(entry => ({ username: entry.username })), unknown: mentions.unknown, ambiguous: mentions.ambiguous },
      roster: roster.map(person => ({ alias: person.alias, username: person.username, displayName: person.displayName })),
    });
  }
  const proposalMatch = path.match(/^\/v1\/proposals\/([a-zA-Z0-9-]{8,40})(\/.*)?$/);
  if (proposalMatch) {
    const proposalId = proposalMatch[1];
    const rest = proposalMatch[2] ?? '';
    if (method === 'GET' && !rest) return send(200, { proposal: collab.proposal(me, proposalId) });
    if (method === 'POST' && rest === '/approve') {
      const result = collab.approveProposal(me, proposalId);
      publish(collab.activeMembers(collab.db.prepare('SELECT workspace_id AS id FROM proposals WHERE id=?').get(proposalId).id),
        'proposal.approved', { proposalId });
      return send(200, result);
    }
    if (method === 'POST' && rest === '/reject') return send(200, collab.rejectProposal(me, proposalId));
  }

  // ---- real-time ----
  if (method === 'GET' && path === '/v1/events') {
    if (!hub) throw new Problem(503, 'realtime_unavailable', 'Live updates are not available right now.');
    hub.subscribe(res, me);
    return true;
  }

  return false;
}
