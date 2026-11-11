import { Store } from './src/store.js';
import { Collaboration } from './src/collab.js';
const store = new Store(':memory:');
const collab = new Collaboration(store);
const a = store.login({ sub: 'a', email: 'a@x.test', name: 'Alex' }, store.challenge());
const b = store.login({ sub: 'b', email: 'b@x.test', name: 'Robin' }, store.challenge());
collab.setUsername(a.user.id, 'alex');
collab.setUsername(b.user.id, 'robin');
const ws = collab.createWorkspace(a.user.id, 'Studio');
console.log('workspace', ws.workspace.id);
const inv = collab.invite(ws.workspace.id, a.user.id, 'robin');
collab.respondToInvitation(b.user.id, inv.invitationId, true);
try {
  const task = collab.createTask(a.user.id, ws.workspace.id, { title: 'Build the API', assignedTo: 'robin' });
  console.log('task', task.id, task.assignmentStatus);
} catch (error) {
  console.log('ERROR', error.stack);
}
