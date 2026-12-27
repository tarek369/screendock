-- Live revenue log: one row per ScreenDock Pro purchase (Play RTDN + orders API).
CREATE TABLE IF NOT EXISTS purchases (
  purchase_token TEXT PRIMARY KEY,
  order_id       TEXT UNIQUE,
  sku            TEXT,
  event_ms       INTEGER NOT NULL,          -- purchase time (ms since epoch)
  country        TEXT,
  currency       TEXT,                      -- buyer currency
  price          REAL,                      -- what the buyer paid, incl. tax
  revenue        REAL,                      -- what Google pays us (buyer currency)
  price_usd      REAL,
  revenue_usd    REAL,
  state          TEXT NOT NULL DEFAULT 'purchased',  -- purchased | canceled | refunded
  refunded_ms    INTEGER,
  notified       INTEGER NOT NULL DEFAULT 0,          -- purchase push sent
  source         TEXT NOT NULL DEFAULT 'rtdn',        -- rtdn | backfill
  updated_ms     INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_purchases_event ON purchases(event_ms);
CREATE TABLE IF NOT EXISTS fx (day TEXT PRIMARY KEY, rates TEXT NOT NULL);  -- currency units per 1 USD
CREATE TABLE IF NOT EXISTS meta (key TEXT PRIMARY KEY, value TEXT);
