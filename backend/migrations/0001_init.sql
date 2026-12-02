-- DynamicHyper Billing & License Schema (Cloudflare D1 / SQLite)

CREATE TABLE IF NOT EXISTS devices (
    device_hash TEXT PRIMARY KEY,
    trial_started_at INTEGER,
    trial_expires_at INTEGER,
    first_seen_at INTEGER NOT NULL,
    last_seen_at INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS licenses (
    license_key TEXT PRIMARY KEY,
    plan_type TEXT NOT NULL, -- MONTHLY | QUARTERLY | YEARLY | LIFETIME
    status TEXT NOT NULL DEFAULT 'ACTIVE', -- ACTIVE | REVOKED
    max_devices INTEGER NOT NULL DEFAULT 1,
    duration_days INTEGER, -- NULL for LIFETIME
    expires_at INTEGER, -- NULL for LIFETIME (ms epoch; set on first activation if issued manually)
    note TEXT,
    created_at INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS license_activations (
    license_key TEXT NOT NULL,
    device_hash TEXT NOT NULL,
    activated_at INTEGER NOT NULL,
    PRIMARY KEY (license_key, device_hash),
    FOREIGN KEY (license_key) REFERENCES licenses(license_key) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS orders (
    order_code TEXT PRIMARY KEY, -- e.g. DH839201
    device_hash TEXT NOT NULL,
    plan_type TEXT NOT NULL,
    amount_vnd INTEGER NOT NULL,
    status TEXT NOT NULL DEFAULT 'PENDING', -- PENDING | PAID | EXPIRED
    license_key TEXT,
    gateway_tx_id TEXT,
    created_at INTEGER NOT NULL,
    expires_at INTEGER NOT NULL,
    paid_at INTEGER
);

CREATE INDEX IF NOT EXISTS idx_orders_device ON orders(device_hash);
CREATE INDEX IF NOT EXISTS idx_orders_status ON orders(status);
CREATE INDEX IF NOT EXISTS idx_activations_device ON license_activations(device_hash);
