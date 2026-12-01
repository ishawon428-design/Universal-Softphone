import fs from 'node:fs';
import path from 'node:path';

export const DEFAULT_PLANS = [
  {
    id: 'monthly',
    name: 'Monthly Premium',
    priceBdt: 99,
    durationLabel: '1 Month',
    durationDays: 30,
    isLifetime: false,
    badge: '',
    active: true,
  },
  {
    id: 'six_month',
    name: '6-Month Premium',
    priceBdt: 399,
    durationLabel: '6 Months',
    durationDays: 180,
    isLifetime: false,
    badge: 'Popular',
    active: true,
  },
  {
    id: 'yearly',
    name: 'Yearly Premium',
    priceBdt: 699,
    durationLabel: '1 Year',
    durationDays: 365,
    isLifetime: false,
    badge: 'Best Value',
    active: true,
  },
  {
    id: 'lifetime',
    name: 'Lifetime Premium',
    priceBdt: 999,
    durationLabel: 'One-Time',
    durationDays: null,
    isLifetime: true,
    badge: 'Lifetime',
    active: true,
  },
];

export class JsonDataStore {
  constructor(filePath = null) {
    this.filePath = filePath;
    this.state = this._loadInitialState();
  }

  _defaultState() {
    return {
      adminPasswordHash: null,
      plans: DEFAULT_PLANS.map((p) => ({ ...p })),
      paymentOrders: [],
      activationCodes: [],
      subscriptions: [],
      auditLogs: [],
    };
  }

  _loadInitialState() {
    if (!this.filePath) return this._defaultState();
    try {
      if (fs.existsSync(this.filePath)) {
        const parsed = JSON.parse(fs.readFileSync(this.filePath, 'utf8'));
        return {
          ...this._defaultState(),
          ...parsed,
          plans: Array.isArray(parsed.plans) && parsed.plans.length > 0 ? parsed.plans : DEFAULT_PLANS.map((p) => ({ ...p })),
        };
      }
    } catch {
      // Fall back to clean defaults if storage file is unreadable
    }
    return this._defaultState();
  }

  save() {
    if (!this.filePath) return;
    const dir = path.dirname(this.filePath);
    fs.mkdirSync(dir, { recursive: true });
    const tmpPath = `${this.filePath}.tmp`;
    fs.writeFileSync(tmpPath, JSON.stringify(this.state, null, 2), { mode: 0o600 });
    fs.renameSync(tmpPath, this.filePath);
  }

  appendAudit(action, actor, summary, metadata = {}) {
    // Strip any accidental secret fields before persisting
    const safeMeta = {};
    for (const [k, v] of Object.entries(metadata || {})) {
      if (/pass|secret|token|auth|credential/i.test(k)) continue;
      safeMeta[k] = v;
    }
    this.state.auditLogs.unshift({
      id: `LOG-${Date.now().toString(36).toUpperCase()}-${Math.random().toString(36).slice(2, 6).toUpperCase()}`,
      timestampMillis: Date.now(),
      action,
      actor,
      summary,
      metadata: safeMeta,
    });
    if (this.state.auditLogs.length > 500) {
      this.state.auditLogs.length = 500;
    }
    this.save();
  }
}
