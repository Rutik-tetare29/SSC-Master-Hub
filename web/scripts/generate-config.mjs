import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const outPath = path.resolve(__dirname, '..', 'firebase-config.js');

function readEnv(key) {
  return (
    process.env[key] ||
    process.env[`NEXT_PUBLIC_${key}`] ||
    process.env[`VITE_${key}`] ||
    ''
  ).trim();
}

const config = {
  apiKey: readEnv('FIREBASE_API_KEY'),
  authDomain: readEnv('FIREBASE_AUTH_DOMAIN'),
  projectId: readEnv('FIREBASE_PROJECT_ID'),
  storageBucket: readEnv('FIREBASE_STORAGE_BUCKET'),
  messagingSenderId: readEnv('FIREBASE_MESSAGING_SENDER_ID'),
  appId: readEnv('FIREBASE_APP_ID'),
  databaseId: readEnv('FIREBASE_DATABASE_ID'),
};

const required = ['apiKey', 'authDomain', 'projectId', 'appId'];
const missing = required.filter((k) => !config[k]);

if (missing.length > 0) {
  console.warn(
    `[generate-config] Missing Firebase Web environment variables: ${missing.join(', ')}. ` +
      'Writing empty config so the welcome page shows setup guidance.'
  );
  fs.writeFileSync(outPath, 'window.__FIREBASE_CONFIG__ = null;\n', 'utf8');
  process.exit(0);
}

const cleanConfig = Object.fromEntries(
  Object.entries(config).filter(([, value]) => Boolean(value))
);

const content =
  '// Auto-generated at build time from Vercel environment variables.\n' +
  `window.__FIREBASE_CONFIG__ = ${JSON.stringify(cleanConfig, null, 2)};\n`;

fs.writeFileSync(outPath, content, 'utf8');
console.log('[generate-config] Wrote firebase-config.js for project:', cleanConfig.projectId);
