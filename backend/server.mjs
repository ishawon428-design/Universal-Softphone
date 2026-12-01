import http from 'node:http';
import crypto from 'node:crypto';
import path from 'node:path';
import {
  LoginRateLimiter,
  createSessionToken,
  generateActivationCode,
  generateOrderId,
  hashPassword,
  maskSecretValue,
  verifyPassword,
  verifySessionToken,
} from './security.mjs';
import { JsonDataStore } from './store.mjs';

const MAX_BODY_BYTES = 64 * 1024;
const BKASH_NUMBER = '01326202270';
const WHATSAPP_INTL = '8801326202270';

function sendJson(res, statusCode, payload, extraHeaders = {}) {
  const body = JSON.stringify(payload);
  res.writeHead(statusCode, {
    'Content-Type': 'application/json; charset=utf-8',
    'Cache-Control': 'no-store',
    'X-Content-Type-Options': 'nosniff',
    ...extraHeaders,
  });
  res.end(body);
}

function readJsonBody(req) {
  return new Promise((resolve, reject) => {
    let size = 0;
    const chunks = [];
    req.on('data', (chunk) => {
      size += chunk.length;
      if (size > MAX_BODY_BYTES) {
        reject(Object.assign(new Error('Request body too large'), { statusCode: 413 }));
        req.destroy();
        return;
      }
      chunks.push(chunk);
    });
    req.on('end', () => {
      if (chunks.length === 0) {
        resolve({});
        return;
      }
      try {
        resolve(JSON.parse(Buffer.concat(chunks).toString('utf8')));
      } catch {
        reject(Object.assign(new Error('Invalid JSON request payload'), { statusCode: 400 }));
      }
    });
    req.on('error', reject);
  });
}

function sanitizeText(value, maxLen = 120) {
  if (typeof value !== 'string') return '';
  return value.trim().replace(/[\r\n\t]+/g, ' ').slice(0, maxLen);
}

function computeSubscriptionStatus(sub, now = Date.now()) {
  if (sub.status === 'REVOKED') return 'REVOKED';
  if (sub.isLifetime) return 'ACTIVE';
  if (typeof sub.expiresAtMillis === 'number' && now > sub.expiresAtMillis) {
    return 'EXPIRED';
  }
  return 'ACTIVE';
}

export function createSubscriptionBackend(options = {}) {
  const store = options.store ?? new JsonDataStore(options.dataFilePath ?? null);
  const rateLimiter = options.rateLimiter ?? new LoginRateLimiter({
    maxAttempts: options.maxLoginAttempts ?? 5,
    windowMs: options.loginWindowMs ?? 15 * 60 * 1000,
    lockoutMs: options.loginLockoutMs ?? 15 * 60 * 1000,
  });
  const tokenSecret = options.tokenSecret
    ? Buffer.from(options.tokenSecret, 'utf8')
    : process.env.ADMIN_TOKEN_SECRET
      ? Buffer.from(process.env.ADMIN_TOKEN_SECRET, 'utf8')
      : crypto.randomBytes(32);

  const revokedJtis = new Set();

  // Resolve server-side admin password hash ONLY from protected server environment variables or persisted hash
  let envAdminPasswordHash = options.adminPasswordHash ?? process.env.ADMIN_PASSWORD_HASH ?? null;
  const envBootstrapPassword = options.adminInitialPassword ?? process.env.ADMIN_INITIAL_PASSWORD ?? null;
  if (!envAdminPasswordHash && envBootstrapPassword) {
    envAdminPasswordHash = hashPassword(envBootstrapPassword);
  }

  function getEffectiveAdminHash() {
    return envAdminPasswordHash || store.state.adminPasswordHash || null;
  }

  function getClientIp(req) {
    const fwd = req.headers['x-forwarded-for'];
    if (typeof fwd === 'string' && fwd.trim()) {
      return fwd.split(',')[0].trim();
    }
    return req.socket?.remoteAddress || 'unknown';
  }

  function requireAdminAuth(req, res) {
    const authHeader = req.headers.authorization || '';
    if (!authHeader.startsWith('Bearer ')) {
      sendJson(res, 401, { error: 'UNAUTHORIZED', message: 'Administrator authentication required.' });
      return null;
    }
    const token = authHeader.slice(7).trim();
    const session = verifySessionToken(token, tokenSecret, revokedJtis);
    if (!session) {
      sendJson(res, 401, { error: 'INVALID_SESSION', message: 'Administrator session is invalid or expired.' });
      return null;
    }
    return session;
  }

  const server = http.createServer(async (req, res) => {
    try {
      const urlObj = new URL(req.url || '/', 'http://localhost');
      const pathname = urlObj.pathname;
      const method = (req.method || 'GET').toUpperCase();

      // Health check
      if (method === 'GET' && pathname === '/api/v1/health') {
        return sendJson(res, 200, {
          status: 'ok',
          service: 'Universal Softphone Subscription & Admin API',
          adminConfigured: Boolean(getEffectiveAdminHash()),
        });
      }

      // Public: Get active subscription plans & bKash payment configuration
      if (method === 'GET' && pathname === '/api/v1/plans') {
        return sendJson(res, 200, {
          plans: store.state.plans.filter((p) => p.active !== false),
          paymentConfig: {
            method: 'bKash',
            paymentNumber: BKASH_NUMBER,
            paymentType: 'Manual Send Money',
            whatsappIntlNumber: WHATSAPP_INTL,
          },
        });
      }

      // Public: Submit manual bKash payment request (ALWAYS starts as PENDING — never activates Premium!)
      if (method === 'POST' && pathname === '/api/v1/orders') {
        const body = await readJsonBody(req);
        const planId = sanitizeText(body.planId, 40);
        const trxId = sanitizeText(body.bkashTrxId, 60).toUpperCase();
        const senderNumber = sanitizeText(body.senderBkashNumber, 32);
        const customerName = sanitizeText(body.customerName, 80);
        const customerPhone = sanitizeText(body.customerPhone, 32);
        const deviceId = sanitizeText(body.deviceId, 80);
        const clientOrderId = sanitizeText(body.orderId, 40);

        const plan = store.state.plans.find((p) => p.id === planId);
        if (!plan) {
          return sendJson(res, 400, { error: 'INVALID_PLAN', message: 'Selected subscription plan does not exist.' });
        }
        if (trxId.length < 4) {
          return sendJson(res, 400, { error: 'INVALID_TRX_ID', message: 'Enter a valid bKash Transaction ID.' });
        }
        if (senderNumber.replace(/\D/g, '').length < 10) {
          return sendJson(res, 400, { error: 'INVALID_SENDER', message: 'Enter a valid sender bKash number.' });
        }
        const dupOrder = store.state.paymentOrders.find(
          (o) => o.bkashTrxId.toUpperCase() === trxId && o.status !== 'REJECTED'
        );
        if (dupOrder) {
          return sendJson(res, 409, {
            error: 'DUPLICATE_TRX_ID',
            message: `Transaction ID ${trxId} has already been submitted under Order ${dupOrder.orderId}.`,
            order: dupOrder,
          });
        }

        const orderId = clientOrderId && /^UP-[A-Z0-9-]{4,30}$/.test(clientOrderId)
          ? clientOrderId
          : generateOrderId();

        const order = {
          orderId,
          planId: plan.id,
          planName: plan.name,
          amountBdt: plan.priceBdt,
          bkashTrxId: trxId,
          senderBkashNumber: senderNumber,
          customerName,
          customerPhone,
          deviceId,
          status: 'PENDING',
          createdAtMillis: Date.now(),
          updatedAtMillis: Date.now(),
          adminNote: '',
          issuedCodeMasked: null,
        };
        store.state.paymentOrders.unshift(order);
        store.appendAudit('PAYMENT_SUBMITTED', 'customer', `Order ${orderId} submitted for ${plan.name} (৳${plan.priceBdt})`, {
          orderId,
          planId: plan.id,
          amountBdt: plan.priceBdt,
        });
        return sendJson(res, 201, { order });
      }

      // Public: Check payment order status
      const orderStatusMatch = pathname.match(/^\/api\/v1\/orders\/([A-Za-z0-9-]+)$/);
      if (method === 'GET' && orderStatusMatch) {
        const orderId = orderStatusMatch[1];
        const order = store.state.paymentOrders.find((o) => o.orderId === orderId);
        if (!order) {
          return sendJson(res, 404, { error: 'ORDER_NOT_FOUND', message: 'Payment order not found.' });
        }
        return sendJson(res, 200, {
          order: {
            orderId: order.orderId,
            planId: order.planId,
            planName: order.planName,
            amountBdt: order.amountBdt,
            status: order.status,
            createdAtMillis: order.createdAtMillis,
            updatedAtMillis: order.updatedAtMillis,
            adminNote: order.adminNote,
          },
        });
      }

      // Public: Redeem one-time server-generated Activation Code
      if (method === 'POST' && pathname === '/api/v1/activations/redeem') {
        const body = await readJsonBody(req);
        const rawCode = sanitizeText(body.activationCode, 60).toUpperCase().replace(/\s+/g, '');
        const deviceId = sanitizeText(body.deviceId, 80);
        const customerName = sanitizeText(body.customerName, 80);
        const customerPhone = sanitizeText(body.customerPhone, 32);

        if (!rawCode || !deviceId) {
          return sendJson(res, 400, { error: 'MISSING_FIELDS', message: 'Activation code and device identifier are required.' });
        }

        const record = store.state.activationCodes.find((c) => c.code === rawCode);
        if (!record) {
          store.appendAudit('CODE_REDEEM_FAILED', 'customer', `Invalid activation code attempt`, {
            codeMasked: maskSecretValue(rawCode),
            deviceId,
          });
          return sendJson(res, 404, { error: 'INVALID_CODE', message: 'Activation code is invalid.' });
        }
        if (record.status === 'REVOKED') {
          store.appendAudit('CODE_REDEEM_FAILED', 'customer', `Revoked code redemption attempt`, {
            codeMasked: maskSecretValue(rawCode),
            deviceId,
          });
          return sendJson(res, 410, { error: 'CODE_REVOKED', message: 'This activation code has been revoked by the administrator.' });
        }
        if (record.status === 'USED') {
          store.appendAudit('CODE_REDEEM_FAILED', 'customer', `Duplicate redemption attempt on already-used code`, {
            codeMasked: maskSecretValue(rawCode),
            deviceId,
          });
          return sendJson(res, 409, { error: 'CODE_ALREADY_USED', message: 'This activation code has already been redeemed.' });
        }
        const now = Date.now();
        if (typeof record.codeExpiresAtMillis === 'number' && now > record.codeExpiresAtMillis) {
          record.status = 'EXPIRED';
          store.save();
          return sendJson(res, 410, { error: 'CODE_EXPIRED', message: 'This activation code has expired. Contact support for a replacement.' });
        }

        // Atomic single-use transition
        record.status = 'USED';
        record.redeemedAtMillis = now;
        record.redeemedByDeviceId = deviceId;

        const isLifetime = Boolean(record.isLifetime);
        const durationDays = isLifetime ? null : Math.max(1, Number(record.durationDays) || 30);
        const expiresAtMillis = isLifetime ? null : now + durationDays * 24 * 60 * 60 * 1000;

        let sub = store.state.subscriptions.find((s) => s.deviceId === deviceId);
        if (sub) {
          sub.planId = record.planId;
          sub.planName = record.planName;
          sub.isLifetime = isLifetime;
          sub.status = 'ACTIVE';
          sub.activatedAtMillis = now;
          sub.expiresAtMillis = expiresAtMillis;
          sub.activationCodeMasked = maskSecretValue(record.code);
          sub.orderId = record.orderId || sub.orderId || '';
          if (customerName) sub.customerName = customerName;
          if (customerPhone) sub.customerPhone = customerPhone;
          sub.updatedAtMillis = now;
        } else {
          sub = {
            id: `SUB-${now.toString(36).toUpperCase()}-${crypto.randomBytes(2).toString('hex').toUpperCase()}`,
            deviceId,
            customerName: customerName || record.customerName || 'UniPhone User',
            customerPhone: customerPhone || record.customerPhone || '',
            planId: record.planId,
            planName: record.planName,
            isLifetime,
            status: 'ACTIVE',
            activatedAtMillis: now,
            expiresAtMillis,
            activationCodeMasked: maskSecretValue(record.code),
            orderId: record.orderId || '',
            updatedAtMillis: now,
          };
          store.state.subscriptions.unshift(sub);
        }

        store.appendAudit('CODE_REDEEMED', 'customer', `Activated ${record.planName} on device ${deviceId.slice(0, 8)}`, {
          subscriptionId: sub.id,
          planId: record.planId,
          orderId: record.orderId || null,
          codeMasked: maskSecretValue(record.code),
        });

        return sendJson(res, 200, {
          activated: true,
          subscription: {
            ...sub,
            effectiveStatus: computeSubscriptionStatus(sub, now),
          },
          message: `${record.planName} activated successfully.`,
        });
      }

      // Public: Query current subscription status for a device
      if (method === 'GET' && pathname === '/api/v1/subscriptions/status') {
        const deviceId = sanitizeText(urlObj.searchParams.get('deviceId') || '', 80);
        if (!deviceId) {
          return sendJson(res, 400, { error: 'MISSING_DEVICE_ID', message: 'deviceId query parameter is required.' });
        }
        const sub = store.state.subscriptions.find((s) => s.deviceId === deviceId);
        if (!sub) {
          return sendJson(res, 200, { active: false, subscription: null });
        }
        const effectiveStatus = computeSubscriptionStatus(sub);
        return sendJson(res, 200, {
          active: effectiveStatus === 'ACTIVE',
          subscription: {
            ...sub,
            effectiveStatus,
          },
        });
      }

      // --- ADMIN AUTHENTICATION ENDPOINTS ---

      if (method === 'GET' && pathname === '/api/v1/admin/bootstrap-status') {
        return sendJson(res, 200, {
          configured: Boolean(getEffectiveAdminHash()),
          envManaged: Boolean(envAdminPasswordHash),
        });
      }

      // One-time atomic first-run admin setup ONLY if no env secret AND no saved hash exist
      if (method === 'POST' && pathname === '/api/v1/admin/bootstrap') {
        if (getEffectiveAdminHash()) {
          return sendJson(res, 409, { error: 'ALREADY_CONFIGURED', message: 'Administrator password is already configured.' });
        }
        const body = await readJsonBody(req);
        const password = typeof body.password === 'string' ? body.password : '';
        if (password.length < 8) {
          return sendJson(res, 400, { error: 'WEAK_PASSWORD', message: 'Administrator password must be at least 8 characters.' });
        }
        store.state.adminPasswordHash = hashPassword(password);
        store.appendAudit('ADMIN_BOOTSTRAP', 'admin', 'Initial administrator password hash configured on server');
        return sendJson(res, 201, { configured: true });
      }

      // Admin Login with strict rate limiting & scrypt hash verification
      if (method === 'POST' && pathname === '/api/v1/admin/login') {
        const ip = getClientIp(req);
        const limitCheck = rateLimiter.check(ip);
        if (!limitCheck.allowed) {
          store.appendAudit('ADMIN_LOGIN_BLOCKED', 'anonymous', `Rate-limited admin login attempt from ${ip}`, {
            retryAfterSeconds: limitCheck.retryAfterSeconds,
          });
          return sendJson(
            res,
            429,
            {
              error: 'TOO_MANY_ATTEMPTS',
              message: `Too many failed login attempts. Try again in ${limitCheck.retryAfterSeconds} seconds.`,
              retryAfterSeconds: limitCheck.retryAfterSeconds,
            },
            { 'Retry-After': String(limitCheck.retryAfterSeconds) }
          );
        }

        const effectiveHash = getEffectiveAdminHash();
        if (!effectiveHash) {
          return sendJson(res, 503, {
            error: 'ADMIN_NOT_CONFIGURED',
            message: 'Set ADMIN_PASSWORD_HASH or ADMIN_INITIAL_PASSWORD on the backend server before logging in.',
          });
        }

        const body = await readJsonBody(req);
        const password = typeof body.password === 'string' ? body.password : '';
        const ok = verifyPassword(password, effectiveHash);
        if (!ok) {
          const failure = rateLimiter.recordFailure(ip);
          store.appendAudit('ADMIN_LOGIN_FAILED', 'anonymous', `Failed admin login attempt from ${ip}`, {
            attempts: failure.attempts,
            locked: failure.lockedUntil > 0,
          });
          return sendJson(res, 401, {
            error: 'INVALID_CREDENTIALS',
            message: failure.lockedUntil > 0
              ? 'Too many failed attempts. Account temporarily locked.'
              : `Invalid administrator credentials (${failure.remaining} attempt(s) remaining before lockout).`,
            remainingAttempts: failure.remaining,
          });
        }

        rateLimiter.reset(ip);
        const session = createSessionToken(tokenSecret);
        store.appendAudit('ADMIN_LOGIN_SUCCESS', 'admin', `Administrator signed in from ${ip}`);
        return sendJson(res, 200, {
          token: session.token,
          expiresAtMillis: session.expiresAtMillis,
        });
      }

      if (method === 'POST' && pathname === '/api/v1/admin/logout') {
        const session = requireAdminAuth(req, res);
        if (!session) return;
        revokedJtis.add(session.jti);
        store.appendAudit('ADMIN_LOGOUT', 'admin', 'Administrator signed out');
        return sendJson(res, 200, { loggedOut: true });
      }

      // --- PROTECTED ADMIN-ONLY MANAGEMENT ENDPOINTS ---

      if (pathname.startsWith('/api/v1/admin/')) {
        const session = requireAdminAuth(req, res);
        if (!session) return;

        // 1. Dashboard Summary
        if (method === 'GET' && pathname === '/api/v1/admin/dashboard') {
          const now = Date.now();
          let activeSubscriptions = 0;
          let expiredSubscriptions = 0;
          let lifetimeUsers = 0;
          for (const sub of store.state.subscriptions) {
            const eff = computeSubscriptionStatus(sub, now);
            if (eff === 'ACTIVE') {
              activeSubscriptions++;
              if (sub.isLifetime) lifetimeUsers++;
            } else if (eff === 'EXPIRED') {
              expiredSubscriptions++;
            }
          }
          const pendingPaymentRequests = store.state.paymentOrders.filter((o) => o.status === 'PENDING').length;
          return sendJson(res, 200, {
            dashboard: {
              totalPremiumUsers: store.state.subscriptions.length,
              activeSubscriptions,
              pendingPaymentRequests,
              expiredSubscriptions,
              lifetimeUsers,
            },
            plans: store.state.plans,
          });
        }

        // Admin-configurable plan pricing
        if (method === 'PUT' && pathname === '/api/v1/admin/plans') {
          const body = await readJsonBody(req);
          if (!Array.isArray(body.plans) || body.plans.length === 0) {
            return sendJson(res, 400, { error: 'INVALID_PLANS', message: 'Plans array is required.' });
          }
          const updatedPlans = body.plans.map((p) => {
            const id = sanitizeText(p.id, 40);
            const name = sanitizeText(p.name, 60);
            const priceBdt = Math.max(1, Math.round(Number(p.priceBdt) || 0));
            const isLifetime = Boolean(p.isLifetime);
            const durationDays = isLifetime ? null : Math.max(1, Math.round(Number(p.durationDays) || 30));
            const durationLabel = sanitizeText(p.durationLabel, 30) || (isLifetime ? 'One-Time' : `${durationDays} Days`);
            const badge = sanitizeText(p.badge || '', 24);
            if (!id || !name) {
              throw Object.assign(new Error('Each plan requires id and name'), { statusCode: 400 });
            }
            return { id, name, priceBdt, durationLabel, durationDays, isLifetime, badge, active: p.active !== false };
          });
          store.state.plans = updatedPlans;
          store.appendAudit('PLANS_UPDATED', 'admin', `Updated ${updatedPlans.length} subscription plan(s)`);
          return sendJson(res, 200, { plans: store.state.plans });
        }

        // 2. Payment Management
        if (method === 'GET' && pathname === '/api/v1/admin/payments') {
          return sendJson(res, 200, { payments: store.state.paymentOrders });
        }

        const approveMatch = pathname.match(/^\/api\/v1\/admin\/payments\/([A-Za-z0-9-]+)\/approve$/);
        if (method === 'POST' && approveMatch) {
          const orderId = approveMatch[1];
          const body = await readJsonBody(req);
          const order = store.state.paymentOrders.find((o) => o.orderId === orderId);
          if (!order) return sendJson(res, 404, { error: 'ORDER_NOT_FOUND', message: 'Order not found.' });
          order.status = 'APPROVED';
          order.adminNote = sanitizeText(body.note || 'Approved after bKash verification', 200);
          order.updatedAtMillis = Date.now();
          store.appendAudit('PAYMENT_APPROVED', 'admin', `Approved payment order ${orderId}`, {
            orderId,
            planId: order.planId,
            amountBdt: order.amountBdt,
          });
          return sendJson(res, 200, { order });
        }

        const rejectMatch = pathname.match(/^\/api\/v1\/admin\/payments\/([A-Za-z0-9-]+)\/reject$/);
        if (method === 'POST' && rejectMatch) {
          const orderId = rejectMatch[1];
          const body = await readJsonBody(req);
          const order = store.state.paymentOrders.find((o) => o.orderId === orderId);
          if (!order) return sendJson(res, 404, { error: 'ORDER_NOT_FOUND', message: 'Order not found.' });
          order.status = 'REJECTED';
          order.adminNote = sanitizeText(body.note || 'Rejected by administrator', 200);
          order.updatedAtMillis = Date.now();
          store.appendAudit('PAYMENT_REJECTED', 'admin', `Rejected payment order ${orderId}`, {
            orderId,
            reason: order.adminNote,
          });
          return sendJson(res, 200, { order });
        }

        // 3. Activation Code Generator & Management
        if (method === 'GET' && pathname === '/api/v1/admin/codes') {
          return sendJson(res, 200, { codes: store.state.activationCodes });
        }

        if (method === 'POST' && pathname === '/api/v1/admin/codes/generate') {
          const body = await readJsonBody(req);
          const planId = sanitizeText(body.planId, 40);
          const orderId = sanitizeText(body.orderId || '', 40);
          const validityHours = Math.min(24 * 365, Math.max(1, Math.round(Number(body.validityHours) || 168)));
          const plan = store.state.plans.find((p) => p.id === planId);
          if (!plan) {
            return sendJson(res, 400, { error: 'INVALID_PLAN', message: 'Selected plan not found.' });
          }

          let linkedOrder = null;
          if (orderId) {
            linkedOrder = store.state.paymentOrders.find((o) => o.orderId === orderId);
            if (!linkedOrder) {
              return sendJson(res, 404, { error: 'ORDER_NOT_FOUND', message: 'Linked payment order not found.' });
            }
            if (linkedOrder.status !== 'APPROVED') {
              return sendJson(res, 409, {
                error: 'ORDER_NOT_APPROVED',
                message: 'Payment request must be APPROVED before generating an activation code for this order.',
              });
            }
          }

          const isLifetime = body.isLifetime !== undefined ? Boolean(body.isLifetime) : Boolean(plan.isLifetime);
          const durationDays = isLifetime
            ? null
            : Math.max(1, Math.round(Number(body.durationDays) || plan.durationDays || 30));

          const now = Date.now();
          let code = generateActivationCode();
          while (store.state.activationCodes.some((c) => c.code === code)) {
            code = generateActivationCode();
          }

          const codeRecord = {
            code,
            planId: plan.id,
            planName: plan.name,
            isLifetime,
            durationDays,
            validityHours,
            createdAtMillis: now,
            codeExpiresAtMillis: now + validityHours * 60 * 60 * 1000,
            status: 'ACTIVE',
            orderId: linkedOrder?.orderId || '',
            customerName: linkedOrder?.customerName || sanitizeText(body.customerName || '', 80),
            customerPhone: linkedOrder?.customerPhone || sanitizeText(body.customerPhone || '', 32),
            redeemedAtMillis: null,
            redeemedByDeviceId: null,
          };

          store.state.activationCodes.unshift(codeRecord);
          if (linkedOrder) {
            linkedOrder.issuedCodeMasked = maskSecretValue(code);
            linkedOrder.updatedAtMillis = now;
          }
          store.appendAudit('CODE_GENERATED', 'admin', `Generated ${plan.name} activation code ${maskSecretValue(code)}`, {
            planId: plan.id,
            orderId: linkedOrder?.orderId || null,
            durationDays,
            isLifetime,
            validityHours,
          });
          return sendJson(res, 201, { activationCode: codeRecord });
        }

        const revokeCodeMatch = pathname.match(/^\/api\/v1\/admin\/codes\/([A-Za-z0-9-]+)\/revoke$/);
        if (method === 'POST' && revokeCodeMatch) {
          const targetCode = revokeCodeMatch[1].toUpperCase();
          const rec = store.state.activationCodes.find((c) => c.code === targetCode);
          if (!rec) return sendJson(res, 404, { error: 'CODE_NOT_FOUND', message: 'Activation code not found.' });
          rec.status = 'REVOKED';
          store.appendAudit('CODE_REVOKED', 'admin', `Revoked activation code ${maskSecretValue(targetCode)}`);
          return sendJson(res, 200, { activationCode: rec });
        }

        // 4. Subscription Management
        if (method === 'GET' && pathname === '/api/v1/admin/subscriptions') {
          const now = Date.now();
          const list = store.state.subscriptions.map((s) => ({
            ...s,
            effectiveStatus: computeSubscriptionStatus(s, now),
          }));
          return sendJson(res, 200, { subscriptions: list });
        }

        const extendSubMatch = pathname.match(/^\/api\/v1\/admin\/subscriptions\/([A-Za-z0-9-]+)\/extend$/);
        if (method === 'POST' && extendSubMatch) {
          const subId = extendSubMatch[1];
          const body = await readJsonBody(req);
          const sub = store.state.subscriptions.find((s) => s.id === subId);
          if (!sub) return sendJson(res, 404, { error: 'SUBSCRIPTION_NOT_FOUND', message: 'Subscription not found.' });
          const now = Date.now();
          if (body.makeLifetime) {
            sub.isLifetime = true;
            sub.expiresAtMillis = null;
            sub.planId = 'lifetime';
            sub.planName = 'Lifetime Premium';
            sub.status = 'ACTIVE';
          } else {
            const extraDays = Math.max(1, Math.min(3650, Math.round(Number(body.extraDays) || 30)));
            const baseTime = Math.max(now, sub.expiresAtMillis || now);
            sub.isLifetime = false;
            sub.expiresAtMillis = baseTime + extraDays * 24 * 60 * 60 * 1000;
            sub.status = 'ACTIVE';
          }
          sub.updatedAtMillis = now;
          store.appendAudit('SUBSCRIPTION_EXTENDED', 'admin', `Extended subscription ${subId}`, {
            subscriptionId: subId,
            isLifetime: sub.isLifetime,
            expiresAtMillis: sub.expiresAtMillis,
          });
          return sendJson(res, 200, {
            subscription: { ...sub, effectiveStatus: computeSubscriptionStatus(sub, now) },
          });
        }

        const revokeSubMatch = pathname.match(/^\/api\/v1\/admin\/subscriptions\/([A-Za-z0-9-]+)\/revoke$/);
        if (method === 'POST' && revokeSubMatch) {
          const subId = revokeSubMatch[1];
          const body = await readJsonBody(req);
          const sub = store.state.subscriptions.find((s) => s.id === subId);
          if (!sub) return sendJson(res, 404, { error: 'SUBSCRIPTION_NOT_FOUND', message: 'Subscription not found.' });
          sub.status = 'REVOKED';
          sub.updatedAtMillis = Date.now();
          store.appendAudit('SUBSCRIPTION_REVOKED', 'admin', `Revoked subscription ${subId}`, {
            subscriptionId: subId,
            reason: sanitizeText(body.reason || 'Revoked by administrator', 200),
          });
          return sendJson(res, 200, {
            subscription: { ...sub, effectiveStatus: 'REVOKED' },
          });
        }

        // 5. Security & Audit Logs
        if (method === 'GET' && pathname === '/api/v1/admin/audit-logs') {
          return sendJson(res, 200, { auditLogs: store.state.auditLogs });
        }
      }

      return sendJson(res, 404, { error: 'NOT_FOUND', message: 'Endpoint not found.' });
    } catch (err) {
      const code = err?.statusCode || 500;
      return sendJson(res, code, {
        error: code === 500 ? 'INTERNAL_ERROR' : 'BAD_REQUEST',
        message: code === 500 ? 'Internal server error.' : err.message,
      });
    }
  });

  return { server, store, rateLimiter };
}

// Direct CLI entrypoint when executed via `node server.mjs`
const isMain = process.argv[1] && path.resolve(process.argv[1]) === path.resolve(new URL(import.meta.url).pathname);
if (isMain) {
  const port = Number(process.env.PORT || 8787);
  const dataFilePath = process.env.DATA_FILE_PATH || path.resolve('./data/uniphone-subscriptions.json');
  const { server } = createSubscriptionBackend({ dataFilePath });
  server.listen(port, '0.0.0.0', () => {
    console.log(`UniPhone Subscription & Admin API listening on port ${port}`);
  });
}
