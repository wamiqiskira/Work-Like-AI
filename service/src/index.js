import { Store } from './store.js';
import { deepSeekPlanner } from './planner.js';
import { createApp } from './app.js';

const env = process.env;
const config = {
  googleClientId: env.GOOGLE_CLIENT_ID || '', deepSeekKey: env.DEEPSEEK_API_KEY || '',
  deepgramKey: env.DEEPGRAM_API_KEY || '', deepgramModel: env.DEEPGRAM_MODEL || 'nova-3',
  deepgramLanguage: env.DEEPGRAM_LANGUAGE || 'en',
  playPackage: env.PLAY_PACKAGE_NAME || '', starterProduct: env.PLAY_STARTER_PRODUCT || 'worklikeai_starter',
  proProduct: env.PLAY_PRO_PRODUCT || 'worklikeai_pro',
  notificationAudience: env.PLAY_NOTIFICATION_AUDIENCE || '', notificationEmail: env.PLAY_NOTIFICATION_EMAIL || '',
  trustProxy: env.TRUST_PROXY === 'true',
};
const store = new Store(env.DATABASE_PATH || '.data/worklikeai.sqlite');
const server = createApp({ store, config, planner: deepSeekPlanner({ apiKey: config.deepSeekKey, model: env.DEEPSEEK_MODEL }) });
server.requestTimeout = 100_000;
server.headersTimeout = 15_000;
server.listen(Number(env.PORT || 8081), env.HOST || '127.0.0.1', () => console.log('Work Like AI service ready.'));
for (const signal of ['SIGTERM', 'SIGINT']) process.on(signal, () => server.close(() => { store.close(); process.exit(0); }));
