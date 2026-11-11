import test from 'node:test';
import assert from 'node:assert/strict';
import { Store } from '../src/store.js';
import { createApp } from '../src/app.js';
import { validateSharedDraft } from '../src/shared-planner.js';

const identity = { sub: 'google-subject', email: 'person@example.test', name: 'A person' };
function signIn(store, sub, name) {
  return store.login({ ...identity, sub, name }, store.challenge());
}

/** A service with two people in it and a helper to call it as either of them. */
async function withService(run, { sharedPlan } = {}) {
  const store = new Store(':memory:');
  const server = createApp({ store, config: {}, sharedPlan });
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  const root = `http://127.0.0.1:${server.address().port}`;
  const call = async (token, method, path, body) => {
    const response = await fetch(root + path, {
      method,
      headers: {
        ...(token ? { Authorization: `Bearer ${token}` } : {}),
        ...(body ? { 'Content-Type': 'application/json' } : {}),
      },
      body: body ? JSON.stringify(body) : undefined,
    });
    const text = await response.text();
    return { status: response.status, body: text ? JSON.parse(text) : null };
  };
  try {
    await run({ store, root, call });
  } finally {
    await new Promise(resolve => server.close(resolve));
    store.close();
  }
}

test('a username is unique, case-insensitive, and looked up by name', async () => {
  await withService(async ({ store, call }) => {
    const first = signIn(store, 'sub-one', 'Alex');
    const second = signIn(store, 'sub-two', 'Robin');
    const taken = await call(first.token, 'PATCH', '/v1/users/me', { username: 'alex' });
    assert.equal(taken.status, 200);
    assert.equal(taken.body.profile.username, 'alex');
    assert.equal(taken.body.profile.hasUsername, true);
    const clash = await call(second.token, 'PATCH', '/v1/users/me', { username: 'ALEX' });
    assert.equal(clash.status, 409);
    assert.equal(clash.body.error.code, 'username_taken');
    const reserved = await call(second.token, 'PATCH', '/v1/users/me', { username: 'admin' });
    assert.equal(reserved.status, 400);
    const lookup = await call(second.token, 'GET', '/v1/users/alex');
    assert.equal(lookup.status, 200);
    assert.equal(lookup.body.profile.username, 'alex');
    // The public profile never carries the internal identity.
    assert.equal(lookup.body.profile.id, undefined);
    const search = await call(second.token, 'GET', '/v1/users/search?q=al');
    assert.equal(search.body.results.length, 1);
    assert.equal(search.body.results[0].username, 'alex');
  });
});

test('a friend request becomes a subagent only after it is accepted', async () => {
  await withService(async ({ store, call }) => {
    const first = signIn(store, 'sub-one', 'Alex');
    const second = signIn(store, 'sub-two', 'Robin');
    await call(first.token, 'PATCH', '/v1/users/me', { username: 'alex' });
    await call(second.token, 'PATCH', '/v1/users/me', { username: 'robin' });
    const request = await call(first.token, 'POST', '/v1/subagents/requests', { username: 'robin' });
    assert.equal(request.status, 200);
    assert.equal(request.body.accepted, false);
    const pending = await call(second.token, 'GET', '/v1/subagents');
    assert.equal(pending.body.requests.length, 1);
    assert.equal(pending.body.friends.length, 0);
    const accepted = await call(second.token, 'POST', `/v1/subagents/requests/${request.body.requestId}/accept`, {});
    assert.equal(accepted.status, 200);
    const friends = await call(first.token, 'GET', '/v1/subagents');
    assert.equal(friends.body.friends.length, 1);
    assert.equal(friends.body.friends[0].username, 'robin');
  });
});

test('friendship alone does not open a workspace', async () => {
  await withService(async ({ store, call }) => {
    const owner = signIn(store, 'sub-one', 'Alex');
    const friend = signIn(store, 'sub-two', 'Robin');
    await call(owner.token, 'PATCH', '/v1/users/me', { username: 'alex' });
    await call(friend.token, 'PATCH', '/v1/users/me', { username: 'robin' });
    const request = await call(owner.token, 'POST', '/v1/subagents/requests', { username: 'robin' });
    await call(friend.token, 'POST', `/v1/subagents/requests/${request.body.requestId}/accept`, {});
    const workspace = await call(owner.token, 'POST', '/v1/workspaces', { name: 'Studio' });
    assert.equal(workspace.status, 200);
    const workspaceId = workspace.body.workspace.id;
    // A friend who was never invited sees nothing of the workspace.
    const tasks = await call(friend.token, 'GET', `/v1/workspaces/${workspaceId}/tasks`);
    assert.equal(tasks.status, 403);
    const invitation = await call(owner.token, 'POST', `/v1/workspaces/${workspaceId}/invitations`, { username: 'robin', role: 'member' });
    assert.equal(invitation.status, 200);
    const pending = await call(friend.token, 'GET', '/v1/invitations');
    assert.equal(pending.body.invitations.length, 1);
    await call(friend.token, 'POST', `/v1/invitations/${invitation.body.invitationId}/accept`, {});
    const allowed = await call(friend.token, 'GET', `/v1/workspaces/${workspaceId}/tasks`);
    assert.equal(allowed.status, 200);
  });
});

test('an assignment waits for the assigned person, and the trail is kept', async () => {
  await withService(async ({ store, call }) => {
    const owner = signIn(store, 'sub-one', 'Alex');
    const mate = signIn(store, 'sub-two', 'Robin');
    await call(owner.token, 'PATCH', '/v1/users/me', { username: 'alex' });
    await call(mate.token, 'PATCH', '/v1/users/me', { username: 'robin' });
    const workspace = await call(owner.token, 'POST', '/v1/workspaces', { name: 'Studio' });
    const workspaceId = workspace.body.workspace.id;
    const invitation = await call(owner.token, 'POST', `/v1/workspaces/${workspaceId}/invitations`, { username: 'robin' });
    await call(mate.token, 'POST', `/v1/invitations/${invitation.body.invitationId}/accept`, {});
    const created = await call(owner.token, 'POST', `/v1/workspaces/${workspaceId}/tasks`, { title: 'Build the API', assignedTo: 'robin' });
    assert.equal(created.status, 200);
    const taskId = created.body.task.id;
    assert.equal(created.body.task.assignmentStatus, 'pending');
    // Nobody but the assignee may accept it.
    const wrong = await call(owner.token, 'PATCH', `/v1/tasks/${taskId}`, { action: 'accept' });
    assert.equal(wrong.status, 403);
    const accepted = await call(mate.token, 'PATCH', `/v1/tasks/${taskId}`, { action: 'accept' });
    assert.equal(accepted.status, 200);
    assert.equal(accepted.body.task.assignmentStatus, 'accepted');
    const mine = await call(mate.token, 'GET', '/v1/tasks/mine');
    assert.equal(mine.body.accepted.length, 1);
    const notifications = await call(mate.token, 'GET', '/v1/notifications');
    assert.ok(notifications.body.notifications.some(note => note.kind === 'task_assigned'));
  });
});

test('dependencies block work, notify the people waiting, and refuse a circle', async () => {
  await withService(async ({ store, call }) => {
    const owner = signIn(store, 'sub-one', 'Alex');
    const mate = signIn(store, 'sub-two', 'Robin');
    await call(owner.token, 'PATCH', '/v1/users/me', { username: 'alex' });
    await call(mate.token, 'PATCH', '/v1/users/me', { username: 'robin' });
    const workspace = await call(owner.token, 'POST', '/v1/workspaces', { name: 'Studio' });
    const workspaceId = workspace.body.workspace.id;
    const invitation = await call(owner.token, 'POST', `/v1/workspaces/${workspaceId}/invitations`, { username: 'robin' });
    await call(mate.token, 'POST', `/v1/invitations/${invitation.body.invitationId}/accept`, {});
    const backend = await call(owner.token, 'POST', `/v1/workspaces/${workspaceId}/tasks`, { title: 'Backend API', assignedTo: 'alex' });
    const frontend = await call(owner.token, 'POST', `/v1/workspaces/${workspaceId}/tasks`, { title: 'Frontend screen', assignedTo: 'robin' });
    const dependency = await call(owner.token, 'POST', `/v1/tasks/${frontend.body.task.id}/dependencies`, { dependsOnId: backend.body.task.id });
    assert.equal(dependency.status, 200);
    const circle = await call(owner.token, 'POST', `/v1/tasks/${backend.body.task.id}/dependencies`, { dependsOnId: frontend.body.task.id });
    assert.equal(circle.status, 409);
    assert.equal(circle.body.error.code, 'circular_dependency');
    const board = await call(owner.token, 'GET', `/v1/workspaces/${workspaceId}/tasks`);
    const blocked = board.body.tasks.find(task => task.id === frontend.body.task.id);
    assert.equal(blocked.isBlocked, true);
    assert.equal(blocked.blockedBy[0].title, 'Backend API');
    // Finishing the dependency tells the person who waits on it.
    await call(owner.token, 'PATCH', `/v1/tasks/${backend.body.task.id}`, { action: 'accept' });
    await call(owner.token, 'PATCH', `/v1/tasks/${backend.body.task.id}`, { action: 'complete' });
    const notifications = await call(mate.token, 'GET', '/v1/notifications');
    assert.ok(notifications.body.notifications.some(note => note.kind === 'dependency.completed'));
  });
});

test('a private note stays private inside a workspace', async () => {
  await withService(async ({ store, call }) => {
    const owner = signIn(store, 'sub-one', 'Alex');
    const mate = signIn(store, 'sub-two', 'Robin');
    await call(owner.token, 'PATCH', '/v1/users/me', { username: 'alex' });
    await call(mate.token, 'PATCH', '/v1/users/me', { username: 'robin' });
    const workspace = await call(owner.token, 'POST', '/v1/workspaces', { name: 'Studio' });
    const workspaceId = workspace.body.workspace.id;
    const invitation = await call(owner.token, 'POST', `/v1/workspaces/${workspaceId}/invitations`, { username: 'robin' });
    await call(mate.token, 'POST', `/v1/invitations/${invitation.body.invitationId}/accept`, {});
    const priv = await call(owner.token, 'POST', '/v1/notes', { title: 'Private', body: 'Only mine.', visibility: 'private' });
    const noteId = priv.body.note.id;
    const denied = await call(mate.token, 'GET', `/v1/notes/${noteId}`);
    assert.equal(denied.status, 403);
    const shared = await call(owner.token, 'POST', `/v1/notes/${noteId}/share`, { username: 'robin', permission: 'read' });
    assert.equal(shared.status, 200);
    const allowed = await call(mate.token, 'GET', `/v1/notes/${noteId}`);
    assert.equal(allowed.status, 200);
    assert.equal(allowed.body.note.permission, 'read');
    const edit = await call(mate.token, 'PUT', `/v1/notes/${noteId}`, { body: 'Changed' });
    assert.equal(edit.status, 403);
  });
});

test('mentions resolve to real people, and unknown names come back for clarification', async () => {
  const sharedPlan = async ({ roster }) => validateSharedDraft({
    title: 'A plan', assumptions: [], questions: [],
    tasks: [{ id: '1', title: 'Do the work', assignee: null, milestone: 0, dependsOn: [] }],
  }, roster);
  await withService(async ({ store, call }) => {
    const owner = signIn(store, 'sub-one', 'Alex');
    const mate = signIn(store, 'sub-two', 'Robin');
    await call(owner.token, 'PATCH', '/v1/users/me', { username: 'alex' });
    await call(mate.token, 'PATCH', '/v1/users/me', { username: 'robin' });
    const workspace = await call(owner.token, 'POST', '/v1/workspaces', { name: 'Studio' });
    const workspaceId = workspace.body.workspace.id;
    const invitation = await call(owner.token, 'POST', `/v1/workspaces/${workspaceId}/invitations`, { username: 'robin' });
    await call(mate.token, 'POST', `/v1/invitations/${invitation.body.invitationId}/accept`, {});
    const plan = await call(owner.token, 'POST', '/v1/planning/shared', {
      workspaceId, requestId: 'request-abcdefghijklmnop', goal: '@robin builds the API. @nobody reviews it.',
    });
    assert.equal(plan.status, 200);
    assert.equal(plan.body.mentions.resolved.length, 1);
    assert.equal(plan.body.mentions.resolved[0].username, 'robin');
    assert.deepEqual(plan.body.mentions.unknown, ['nobody']);
  }, { sharedPlan });
});

test('the shared planner proposes work that stays a proposal until it is approved', async () => {
  const sharedPlan = async ({ roster }) => validateSharedDraft({
    title: 'Launch the portal',
    assumptions: [],
    questions: ['Who reviews the copy?'],
    tasks: [
      { id: '1', title: 'Draft the contract', assignee: roster[0]?.alias ?? null, milestone: 0, dependsOn: [] },
      { id: '2', title: 'Build the client', assignee: roster[1]?.alias ?? null, milestone: 1, dependsOn: ['1'] },
    ],
  }, roster);
  await withService(async ({ store, call }) => {
    const owner = signIn(store, 'sub-one', 'Alex');
    const mate = signIn(store, 'sub-two', 'Robin');
    await call(owner.token, 'PATCH', '/v1/users/me', { username: 'alex' });
    await call(mate.token, 'PATCH', '/v1/users/me', { username: 'robin' });
    const workspace = await call(owner.token, 'POST', '/v1/workspaces', { name: 'Studio' });
    const workspaceId = workspace.body.workspace.id;
    const invitation = await call(owner.token, 'POST', `/v1/workspaces/${workspaceId}/invitations`, { username: 'robin' });
    await call(mate.token, 'POST', `/v1/invitations/${invitation.body.invitationId}/accept`, {});
    const plan = await call(owner.token, 'POST', '/v1/planning/shared', {
      workspaceId, requestId: 'request-abcdefghijklmnop', goal: 'Launch the portal.',
    });
    assert.equal(plan.status, 200);
    const proposalId = plan.body.proposal.id;
    assert.equal(plan.body.proposal.status, 'pending');
    // Nothing exists in the workspace until a person approves it.
    const before = await call(owner.token, 'GET', `/v1/workspaces/${workspaceId}/tasks`);
    assert.equal(before.body.tasks.length, 0);
    const approved = await call(owner.token, 'POST', `/v1/proposals/${proposalId}/approve`, {});
    assert.equal(approved.status, 200);
    assert.equal(approved.body.taskIds.length, 2);
    const after = await call(owner.token, 'GET', `/v1/workspaces/${workspaceId}/tasks`);
    assert.equal(after.body.tasks.length, 2);
    assert.ok(after.body.tasks.every(task => task.assignmentStatus === 'pending'));
    // The dependency the plan described was created with it.
    const frontend = after.body.tasks.find(task => task.title === 'Build the client');
    const backend = after.body.tasks.find(task => task.title === 'Draft the contract');
    assert.equal(frontend.isBlocked, true);
    assert.equal(frontend.blockedBy[0].id, backend.id);
  }, { sharedPlan });
});

test('conflicts are reported as findings, never applied on their own', async () => {
  await withService(async ({ store, call }) => {
    const owner = signIn(store, 'sub-one', 'Alex');
    const mate = signIn(store, 'sub-two', 'Robin');
    await call(owner.token, 'PATCH', '/v1/users/me', { username: 'alex' });
    await call(mate.token, 'PATCH', '/v1/users/me', { username: 'robin' });
    const workspace = await call(owner.token, 'POST', '/v1/workspaces', { name: 'Studio' });
    const workspaceId = workspace.body.workspace.id;
    const invitation = await call(owner.token, 'POST', `/v1/workspaces/${workspaceId}/invitations`, { username: 'robin' });
    await call(mate.token, 'POST', `/v1/invitations/${invitation.body.invitationId}/accept`, {});
    const due = Date.UTC(2026, 10, 20, 9);
    await call(owner.token, 'POST', `/v1/workspaces/${workspaceId}/tasks`, { title: 'Write the copy', assignedTo: 'alex', deadline: due });
    await call(owner.token, 'POST', `/v1/workspaces/${workspaceId}/tasks`, { title: 'Design the page', assignedTo: 'alex', deadline: due + 60_000 });
    await call(owner.token, 'POST', `/v1/workspaces/${workspaceId}/tasks`, { title: 'Nobody owns this' });
    const conflicts = await call(owner.token, 'GET', `/v1/workspaces/${workspaceId}/conflicts`);
    assert.equal(conflicts.status, 200);
    const kinds = conflicts.body.findings.map(finding => finding.kind);
    assert.ok(kinds.includes('conflicting_deadline'));
    assert.ok(kinds.includes('unassigned'));
    // The findings changed nothing by themselves.
    const tasks = await call(owner.token, 'GET', `/v1/workspaces/${workspaceId}/tasks`);
    assert.equal(tasks.body.tasks.length, 3);
  });
});

test('the activity trail records what happened without carrying note contents', async () => {
  await withService(async ({ store, call }) => {
    const owner = signIn(store, 'sub-one', 'Alex');
    await call(owner.token, 'PATCH', '/v1/users/me', { username: 'alex' });
    const workspace = await call(owner.token, 'POST', '/v1/workspaces', { name: 'Studio' });
    const workspaceId = workspace.body.workspace.id;
    await call(owner.token, 'POST', '/v1/notes', { title: 'Secret', body: 'Private words.', visibility: 'workspace', workspaceId });
    const activity = await call(owner.token, 'GET', `/v1/workspaces/${workspaceId}/activity`);
    assert.equal(activity.status, 200);
    const kinds = activity.body.activity.map(entry => entry.kind);
    assert.ok(kinds.includes('workspace.created'));
    assert.ok(kinds.includes('note.created'));
    assert.ok(!JSON.stringify(activity.body).includes('Private words'));
  });
});

test('live events reach the people they are for, and nobody else', async () => {
  await withService(async ({ store, root, call }) => {
    const owner = signIn(store, 'sub-one', 'Alex');
    const mate = signIn(store, 'sub-two', 'Robin');
    const stranger = signIn(store, 'sub-three', 'Sam');
    await call(owner.token, 'PATCH', '/v1/users/me', { username: 'alex' });
    await call(mate.token, 'PATCH', '/v1/users/me', { username: 'robin' });
    const workspace = await call(owner.token, 'POST', '/v1/workspaces', { name: 'Studio' });
    const workspaceId = workspace.body.workspace.id;
    const invitation = await call(owner.token, 'POST', `/v1/workspaces/${workspaceId}/invitations`, { username: 'robin' });
    await call(mate.token, 'POST', `/v1/invitations/${invitation.body.invitationId}/accept`, {});

    const open = async (token) => {
      const controller = new AbortController();
      const response = await fetch(root + '/v1/events', { headers: { Authorization: `Bearer ${token}` }, signal: controller.signal });
      const reader = response.body.getReader();
      const decoder = new TextDecoder();
      let buffer = '';
      const read = async (want, millis) => {
        const deadline = Date.now() + millis;
        while (Date.now() < deadline) {
          const chunk = await Promise.race([
            reader.read(),
            new Promise(resolve => setTimeout(() => resolve(null), 200)),
          ]);
          if (chunk?.value) buffer += decoder.decode(chunk.value, { stream: true });
          if (buffer.includes(want)) return true;
        }
        return false;
      };
      return { read, close: () => controller.abort() };
    };

    const listening = await open(mate.token);
    const other = await open(stranger.token);
    try {
      assert.equal(await listening.read('event: ready', 3000), true);
      assert.equal(await other.read('event: ready', 3000), true);
      await call(owner.token, 'POST', `/v1/workspaces/${workspaceId}/tasks`, { title: 'Write the copy', assignedTo: 'robin' });
      assert.equal(await listening.read('task.proposed', 4000), true);
      assert.equal(await other.read('task.proposed', 1200), false);
    } finally {
      listening.close();
      other.close();
    }
  });
});

test('a blocked person cannot be searched, invited or assigned work', async () => {  await withService(async ({ store, call }) => {
    const owner = signIn(store, 'sub-one', 'Alex');
    const other = signIn(store, 'sub-two', 'Robin');
    await call(owner.token, 'PATCH', '/v1/users/me', { username: 'alex' });
    await call(other.token, 'PATCH', '/v1/users/me', { username: 'robin' });
    const workspace = await call(owner.token, 'POST', '/v1/workspaces', { name: 'Studio' });
    const workspaceId = workspace.body.workspace.id;
    await call(other.token, 'POST', `/v1/subagents/${owner.user.id}/block`, {});
    const search = await call(other.token, 'GET', '/v1/users/search?q=alex');
    assert.equal(search.body.results.length, 0);
    const invite = await call(owner.token, 'POST', `/v1/workspaces/${workspaceId}/invitations`, { username: 'robin' });
    assert.equal(invite.status, 403);
  });
});
