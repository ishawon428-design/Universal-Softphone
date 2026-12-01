import test from 'node:test';
import assert from 'node:assert/strict';
import { createSubscriptionBackend } from '../server.mjs';
import { hashPassword } from '../security.mjs';

async function startTestServer(overrides = {}) {
  const adminTestPassword = 'TestAdmin!Pass#2026';
  const { server, store } = createSubscriptionBackend({
    adminPasswordHash: hashPassword(adminTestPassword),
    maxLoginAttempts: 3,
    lockoutMs: 60_000,
    ...overrides,
  });
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  const { port } = server.address();
  const baseUrl = `http://127.0.0.1:${port}`;
  return {
    baseUrl,
    adminTestPassword,
    store,
    close: () => new Promise((resolve) => server.close(resolve)),
  };
}

async function api(baseUrl, path, { method = 'GET', token = null, body = null } = {}) {
  const headers = { Accept: 'application/json' };
  if (token) headers.Authorization = `Bearer ${token}`;
  if (body !== null) headers['Content-Type'] = 'application/json';
  const res = await fetch(`${baseUrl}${path}`, {
    method,
    headers,
    body: body !== null ? JSON.stringify(body) : undefined,
  });
  const json = await res.json();
  return { status: res.status, json };
}

test('Ordinary users cannot access any admin endpoints without authentication', async () => {
  const ctx = await startTestServer();
  try {
    const endpoints = [
      ['GET', '/api/v1/admin/dashboard'],
      ['GET', '/api/v1/admin/payments'],
      ['GET', '/api/v1/admin/codes'],
      ['POST', '/api/v1/admin/codes/generate'],
      ['GET', '/api/v1/admin/subscriptions'],
      ['GET', '/api/v1/admin/audit-logs'],
    ];
    for (const [method, path] of endpoints) {
      const res = await api(ctx.baseUrl, path, { method, body: method === 'POST' ? { planId: 'monthly' } : null });
      assert.equal(res.status, 401, `Expected 401 on ${method} ${path}`);
    }
  } finally {
    await ctx.close();
  }
});

test('Admin login enforces scrypt hash verification, rate limiting, and lockout', async () => {
  const ctx = await startTestServer();
  try {
    const fail1 = await api(ctx.baseUrl, '/api/v1/admin/login', { method: 'POST', body: { password: 'wrong1' } });
    assert.equal(fail1.status, 401);

    const fail2 = await api(ctx.baseUrl, '/api/v1/admin/login', { method: 'POST', body: { password: 'wrong2' } });
    assert.equal(fail2.status, 401);

    const fail3 = await api(ctx.baseUrl, '/api/v1/admin/login', { method: 'POST', body: { password: 'wrong3' } });
    assert.equal(fail3.status, 401);

    // 4th attempt should be locked with HTTP 429 even if password is right
    const blocked = await api(ctx.baseUrl, '/api/v1/admin/login', {
      method: 'POST',
      body: { password: ctx.adminTestPassword },
    });
    assert.equal(blocked.status, 429);
    assert.equal(blocked.json.error, 'TOO_MANY_ATTEMPTS');
  } finally {
    await ctx.close();
  }
});

test('Full bKash payment -> Admin approval -> Code generation -> One-time redemption -> Duplicate rejection -> Expiry & Audit', async () => {
  const ctx = await startTestServer();
  try {
    // 1. Public plans return exact initial pricing
    const plansRes = await api(ctx.baseUrl, '/api/v1/plans');
    assert.equal(plansRes.status, 200);
    assert.equal(plansRes.json.plans.length, 4);
    assert.equal(plansRes.json.plans.find((p) => p.id === 'monthly').priceBdt, 99);
    assert.equal(plansRes.json.plans.find((p) => p.id === 'six_month').priceBdt, 399);
    assert.equal(plansRes.json.plans.find((p) => p.id === 'yearly').priceBdt, 699);
    assert.equal(plansRes.json.plans.find((p) => p.id === 'lifetime').priceBdt, 999);
    assert.equal(plansRes.json.paymentConfig.paymentNumber, '01326202270');

    // 2. Customer submits manual bKash payment request -> MUST remain PENDING
    const orderRes = await api(ctx.baseUrl, '/api/v1/orders', {
      method: 'POST',
      body: {
        planId: 'six_month',
        bkashTrxId: 'BKH99887766',
        senderBkashNumber: '01711223344',
        customerName: 'Rahim Uddin',
        customerPhone: '+8801711223344',
        deviceId: 'device-test-001',
      },
    });
    assert.equal(orderRes.status, 201);
    assert.equal(orderRes.json.order.status, 'PENDING');
    const orderId = orderRes.json.order.orderId;

    // Customer is still NOT Premium
    const preStatus = await api(ctx.baseUrl, '/api/v1/subscriptions/status?deviceId=device-test-001');
    assert.equal(preStatus.json.active, false);

    // 3. Admin signs in
    const loginRes = await api(ctx.baseUrl, '/api/v1/admin/login', {
      method: 'POST',
      body: { password: ctx.adminTestPassword },
    });
    assert.equal(loginRes.status, 200);
    const token = loginRes.json.token;
    assert.ok(token);

    // 4. Attempting to issue code BEFORE approving order MUST fail with 409
    const blockedGen = await api(ctx.baseUrl, '/api/v1/admin/codes/generate', {
      method: 'POST',
      token,
      body: { planId: 'six_month', orderId, validityHours: 48 },
    });
    assert.equal(blockedGen.status, 409);
    assert.equal(blockedGen.json.error, 'ORDER_NOT_APPROVED');

    // 5. Admin approves order
    const approveRes = await api(ctx.baseUrl, `/api/v1/admin/payments/${orderId}/approve`, {
      method: 'POST',
      token,
      body: { note: 'Verified in bKash app' },
    });
    assert.equal(approveRes.status, 200);
    assert.equal(approveRes.json.order.status, 'APPROVED');

    // 6. Admin generates activation code after approval
    const genRes = await api(ctx.baseUrl, '/api/v1/admin/codes/generate', {
      method: 'POST',
      token,
      body: { planId: 'six_month', orderId, validityHours: 48, durationDays: 180 },
    });
    assert.equal(genRes.status, 201);
    const code = genRes.json.activationCode.code;
    assert.match(code, /^UNIP-[A-Z0-9]{4}-[A-Z0-9]{4}-[A-Z0-9]{4}$/);

    // 7. Customer redeems activation code -> activates 6-Month Premium
    const redeemRes = await api(ctx.baseUrl, '/api/v1/activations/redeem', {
      method: 'POST',
      body: {
        activationCode: code,
        deviceId: 'device-test-001',
        customerName: 'Rahim Uddin',
        customerPhone: '+8801711223344',
      },
    });
    assert.equal(redeemRes.status, 200);
    assert.equal(redeemRes.json.activated, true);
    assert.equal(redeemRes.json.subscription.planId, 'six_month');
    assert.equal(redeemRes.json.subscription.effectiveStatus, 'ACTIVE');
    assert.ok(redeemRes.json.subscription.expiresAtMillis > Date.now());

    // 8. Re-redeeming same code MUST fail with 409 CODE_ALREADY_USED
    const dupRedeem = await api(ctx.baseUrl, '/api/v1/activations/redeem', {
      method: 'POST',
      body: { activationCode: code, deviceId: 'device-test-002' },
    });
    assert.equal(dupRedeem.status, 409);
    assert.equal(dupRedeem.json.error, 'CODE_ALREADY_USED');

    // 9. Admin extends subscription to Lifetime & verifies dashboard counts
    const subId = redeemRes.json.subscription.id;
    const extRes = await api(ctx.baseUrl, `/api/v1/admin/subscriptions/${subId}/extend`, {
      method: 'POST',
      token,
      body: { makeLifetime: true },
    });
    assert.equal(extRes.status, 200);
    assert.equal(extRes.json.subscription.isLifetime, true);

    const dashRes = await api(ctx.baseUrl, '/api/v1/admin/dashboard', { token });
    assert.equal(dashRes.status, 200);
    assert.equal(dashRes.json.dashboard.totalPremiumUsers, 1);
    assert.equal(dashRes.json.dashboard.activeSubscriptions, 1);
    assert.equal(dashRes.json.dashboard.lifetimeUsers, 1);
    assert.equal(dashRes.json.dashboard.pendingPaymentRequests, 0);

    // 10. Audit logs contain actions and NEVER expose plaintext admin password
    const auditRes = await api(ctx.baseUrl, '/api/v1/admin/audit-logs', { token });
    assert.equal(auditRes.status, 200);
    assert.ok(auditRes.json.auditLogs.length >= 5);
    const serialized = JSON.stringify(auditRes.json.auditLogs);
    assert.equal(serialized.includes(ctx.adminTestPassword), false);

    // 11. Logout revokes Bearer token immediately
    const logoutRes = await api(ctx.baseUrl, '/api/v1/admin/logout', { method: 'POST', token });
    assert.equal(logoutRes.status, 200);
    const afterLogout = await api(ctx.baseUrl, '/api/v1/admin/dashboard', { token });
    assert.equal(afterLogout.status, 401);
  } finally {
    await ctx.close();
  }
});
