import crypto from 'node:crypto';

const SCRYPT_KEYLEN = 64;
const SCRYPT_OPTIONS = { N: 16384, r: 8, p: 1 };

export function hashPassword(password) {
  if (typeof password !== 'string' || password.length < 6) {
    throw new Error('Password must be at least 6 characters.');
  }
  const salt = crypto.randomBytes(16).toString('hex');
  const derived = crypto.scryptSync(password, salt, SCRYPT_KEYLEN, SCRYPT_OPTIONS).toString('hex');
  return `scrypt$${salt}$${derived}`;
}

export function verifyPassword(password, storedHash) {
  if (typeof password !== 'string' || typeof storedHash !== 'string') return false;
  const parts = storedHash.split('$');
  if (parts.length !== 3 || parts[0] !== 'scrypt') return false;
  const [, salt, expectedHex] = parts;
  if (!salt || !expectedHex) return false;
  try {
    const derived = crypto.scryptSync(password, salt, SCRYPT_KEYLEN, SCRYPT_OPTIONS);
    const expected = Buffer.from(expectedHex, 'hex');
    if (derived.length !== expected.length) return false;
    return crypto.timingSafeEqual(derived, expected);
  } catch {
    return false;
  }
}

export function createSessionToken(secretBytes, ttlMs = 30 * 60 * 1000) {
  const payload = {
    sub: 'uniphone-admin',
    jti: crypto.randomBytes(16).toString('hex'),
    iat: Date.now(),
    exp: Date.now() + ttlMs,
  };
  const body = Buffer.from(JSON.stringify(payload), 'utf8').toString('base64url');
  const sig = crypto.createHmac('sha256', secretBytes).update(body).digest('base64url');
  return {
    token: `${body}.${sig}`,
    jti: payload.jti,
    expiresAtMillis: payload.exp,
  };
}

export function verifySessionToken(token, secretBytes, revokedJtis) {
  if (typeof token !== 'string') return null;
  const parts = token.split('.');
  if (parts.length !== 2) return null;
  const [body, sig] = parts;
  if (!body || !sig) return null;
  try {
    const expectedSig = crypto.createHmac('sha256', secretBytes).update(body).digest('base64url');
    const sigBuf = Buffer.from(sig, 'utf8');
    const expBuf = Buffer.from(expectedSig, 'utf8');
    if (sigBuf.length !== expBuf.length || !crypto.timingSafeEqual(sigBuf, expBuf)) {
      return null;
    }
    const payload = JSON.parse(Buffer.from(body, 'base64url').toString('utf8'));
    if (payload.sub !== 'uniphone-admin') return null;
    if (typeof payload.exp !== 'number' || Date.now() > payload.exp) return null;
    if (revokedJtis.has(payload.jti)) return null;
    return payload;
  } catch {
    return null;
  }
}

export function generateActivationCode() {
  const alphabet = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';
  const group = () => {
    const bytes = crypto.randomBytes(4);
    let out = '';
    for (let i = 0; i < 4; i++) {
      out += alphabet[bytes[i] % alphabet.length];
    }
    return out;
  };
  return `UNIP-${group()}-${group()}-${group()}`;
}

export function generateOrderId() {
  const randomPart = crypto.randomBytes(3).toString('hex').toUpperCase();
  const timePart = Date.now().toString(36).toUpperCase().slice(-5);
  return `UP-${timePart}-${randomPart}`;
}

export function maskSecretValue(value) {
  if (!value || typeof value !== 'string') return '';
  if (value.length <= 4) return '****';
  return `${value.slice(0, 4)}-****-${value.slice(-4)}`;
}

export class LoginRateLimiter {
  constructor({ maxAttempts = 5, windowMs = 15 * 60 * 1000, lockoutMs = 15 * 60 * 1000 } = {}) {
    this.maxAttempts = maxAttempts;
    this.windowMs = windowMs;
    this.lockoutMs = lockoutMs;
    this.records = new Map();
  }

  check(key, now = Date.now()) {
    const rec = this.records.get(key);
    if (!rec) return { allowed: true, retryAfterSeconds: 0 };
    if (rec.lockedUntil && now < rec.lockedUntil) {
      return {
        allowed: false,
        retryAfterSeconds: Math.ceil((rec.lockedUntil - now) / 1000),
      };
    }
    if (now - rec.firstAttemptAt > this.windowMs) {
      this.records.delete(key);
      return { allowed: true, retryAfterSeconds: 0 };
    }
    return { allowed: true, retryAfterSeconds: 0 };
  }

  recordFailure(key, now = Date.now()) {
    let rec = this.records.get(key);
    if (!rec || now - rec.firstAttemptAt > this.windowMs) {
      rec = { attempts: 0, firstAttemptAt: now, lockedUntil: 0 };
    }
    rec.attempts += 1;
    if (rec.attempts >= this.maxAttempts) {
      rec.lockedUntil = now + this.lockoutMs;
    }
    this.records.set(key, rec);
    return {
      attempts: rec.attempts,
      remaining: Math.max(0, this.maxAttempts - rec.attempts),
      lockedUntil: rec.lockedUntil,
    };
  }

  reset(key) {
    this.records.delete(key);
  }
}
