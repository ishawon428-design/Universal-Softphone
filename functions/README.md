# Universal Softphone — Firebase Cloud Functions

These Cloud Functions provide server-side privileged endpoints for the Universal Softphone Automated Premium Control Room (`bootstrapAdminClaim`, `generateCreditCodes`, `redeemActivationCode`, `revokeCreditCode`, and `manageUserSubscription`).

> Note: The Android app already works end-to-end against your provisioned Cloud Firestore database (`ai-studio-android-universa-4053cc9a-ec45-44d1-bc48-fd71a13e89e6`) using atomic Firestore transactions and zero-trust Security Rules (`firestore.rules`). Deploying these Cloud Functions adds Firebase Custom Claims (`admin: true`) and server-side callable APIs if your Firebase project is on the Blaze plan.

## Deploy Commands

```bash
cd functions
npm install
cd ..
firebase login
firebase use gen-lang-client-0297877174
firebase deploy --only firestore:rules,functions
```
