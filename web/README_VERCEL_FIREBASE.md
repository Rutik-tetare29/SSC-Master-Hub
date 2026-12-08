# Deploying SSC Master Preparation Hub to Vercel with Firebase Auth & Firestore

The `/web` directory contains the complete, deploy-ready website preserving 100% of the original SSC Master Preparation Hub UI and features, with Google Authentication and Cloud Firestore persistence integrated.

## 1. Enable Google Sign-In in Firebase Console
1. Open [Firebase Console](https://console.firebase.google.com/) and select your project (e.g., `gen-lang-client-0296739925` to share the same cloud database with the Android app, or your own Firebase project).
2. Go to **Authentication -> Sign-in method**, enable **Google**, choose a support email, and save.
3. Go to **Project Settings -> Your apps -> Add app -> Web (`</>`)**, register a Web app, and copy the Firebase config values.

## 2. Add Authorized Domains for Vercel
1. In Firebase Console, open **Authentication -> Settings -> Authorized domains**.
2. Click **Add domain** and add:
   - Your Vercel production domain (e.g., `your-app.vercel.app`)
   - Any custom domain (e.g., `ssc.yourdomain.com`)
   - `localhost` (already enabled by default for local testing)

## 3. Deploy to Vercel
1. Import this repository into Vercel and set the **Root Directory** to `web`.
2. Vercel automatically detects `vercel.json` and runs `npm run build` (`node scripts/generate-config.mjs`).
3. In **Vercel Project Settings -> Environment Variables**, add:
   - `FIREBASE_API_KEY`
   - `FIREBASE_AUTH_DOMAIN`
   - `FIREBASE_PROJECT_ID`
   - `FIREBASE_STORAGE_BUCKET`
   - `FIREBASE_MESSAGING_SENDER_ID`
   - `FIREBASE_APP_ID`
   - `FIREBASE_DATABASE_ID` (optional — leave blank for `(default)`, or set to `ai-studio-android-sscmaste-042a5bff-a92a-46b4-b059-dd1ac6cea34a` to sync directly with the Android app's provisioned Firestore database)
4. Trigger a deployment. `scripts/generate-config.mjs` generates `firebase-config.js` at build time without committing secrets or Admin SDK keys.

## 4. Firestore Security Rules
The verified security rules are in `firestore.rules`. If you use a separate Firebase project, deploy them with:
```bash
firebase deploy --only firestore:rules
```
