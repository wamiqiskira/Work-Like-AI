import { Store } from './src/store.js';
import { Collaboration } from './src/collab.js';
const store = new Store(':memory:');
const collab = new Collaboration(store);
const a = store.login({ sub: 'a', email: 'a@x.test', name: 'Alex' }, store.challenge());
try {
  const note = collab.createNote(a.user.id, { title: 'Private', body: 'Only mine.', visibility: 'private' });
  console.log('note', note.id, note.permission);
} catch (error) { console.log('ERROR', error.stack); }
