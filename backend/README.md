# Universal Softphone (UniPhone) — Subscription & Private Admin Backend

Zero-dependency Node.js (v20+) HTTPS-ready backend service powering:
- Admin-configurable subscription plans & pricing (`৳99`, `৳399`, `৳699`, `৳999`)
- Manual bKash payment order tracking (`PENDING` → `APPROVED` / `REJECTED`)
- Cryptographically random, one-time Activation Code generation & redemption
- Subscription lifecycle management (expiry, extension, revocation, lifetime access)
- Rate-limited, `scrypt`-hashed Administrator authentication with signed ephemeral Bearer tokens
- Sanitized Security & Audit Logs (never logs passwords, tokens, or SIP credentials)

## Security Setup (Required Before Production Deployment)

1. Generate a strong `scrypt` hash for your administrator password locally (never commit the plaintext password):
   ```bash
   cd backend
   node -e "import('./security.mjs').then(m => console.log(m.hashPassword(process.argv[1])))" "YOUR_STRONG_ADMIN_PASSWORD"
   ```
2. Generate a random 32-byte `ADMIN_TOKEN_SECRET`:
   ```bash
   node -e "console.log(require('crypto').randomBytes(32).toString('hex'))"
   ```
3. Configure these protected environment variables in your HTTPS hosting provider (Render, Railway, Fly.io, Google Cloud Run, or Nginx/Caddy + VPS):
   - `ADMIN_PASSWORD_HASH=<scrypt$...>` (or `ADMIN_INITIAL_PASSWORD` as a protected secret)
   - `ADMIN_TOKEN_SECRET=<64-hex-chars>`
   - `DATA_FILE_PATH=/var/data/uniphone-subscriptions.json` (on a persistent volume)
4. Always terminate TLS/HTTPS in front of the service (Render/Railway/Cloud Run provide automatic HTTPS certificates).
5. Enter the deployed `https://...` backend URL inside UniPhone's Subscription / Admin backend settings.

## Running Automated Backend Tests

```bash
cd backend
npm test
```
