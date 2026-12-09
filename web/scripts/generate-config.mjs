import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const outPath = path.resolve(__dirname, '..', 'firebase-config.js');
const DEFAULT_PROJECT_ID = 'gen-lang-client-0296739925';
const DEFAULT_DATABASE_ID = 'ai-studio-android-sscmaste-042a5bff-a92a-46b4-b059-dd1ac6cea34a';

function readEnv(key) {
  const raw = (
    process.env[key] ||
    process.env[`NEXT_PUBLIC_${key}`] ||
    process.env[`VITE_${key}`] ||
    ''
  ).trim();
  // Strip accidental surrounding single/double quotes pasted into Vercel UI
  if ((raw.startsWith('"') && raw.endsWith('"')) || (raw.startsWith("'") && raw.endsWith("'"))) {
    return raw.slice(1, -1).trim();
  }
  return raw;
}

const projectId = readEnv('FIREBASE_PROJECT_ID');
let databaseId = readEnv('FIREBASE_DATABASE_ID');
if (!databaseId && projectId === DEFAULT_PROJECT_ID) {
  databaseId = DEFAULT_DATABASE_ID;
}

const config = {
  apiKey: readEnv('FIREBASE_API_KEY'),
  authDomain: readEnv('FIREBASE_AUTH_DOMAIN'),
  projectId,
  storageBucket: readEnv('FIREBASE_STORAGE_BUCKET'),
  messagingSenderId: readEnv('FIREBASE_MESSAGING_SENDER_ID'),
  appId: readEnv('FIREBASE_APP_ID'),
  databaseId,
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
console.log(
  '[generate-config] Wrote firebase-config.js for project:',
  cleanConfig.projectId,
  'databaseId:',
  cleanConfig.databaseId || '(default)'
);
