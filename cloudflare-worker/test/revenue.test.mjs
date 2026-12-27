// Integration: RTDN purchase -> D1 row -> push with revenue; refund; daily summary. D1 faked with node:sqlite.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { DatabaseSync } from 'node:sqlite';
import { generateKeyPairSync } from 'node:crypto';
import { handleRtdn } from '../src/rtdn.js';
import { processPending } from '../src/revenue.js';
import { sendDailyIfDue } from '../src/daily.js';

function fakeD1() {
  const db = new DatabaseSync(':memory:');
  db.exec(readFileSync(new URL('../migrations/0001_revenue.sql', import.meta.url), 'utf8'));
  const stmt = (sql, args = []) => ({
    bind: (...a) => stmt(sql, a),
    first: async () => db.prepare(sql).get(...args) ?? null,
    all: async () => ({ results: db.prepare(sql).all(...args) }),
    run: async () => ({ meta: { changes: Number(db.prepare(sql).run(...args).changes) } }),
  });
  return { prepare: (sql) => stmt(sql) };
}

const { privateKey } = generateKeyPairSync('rsa', { modulusLength: 2048 });
const SA = JSON.stringify({ client_email: 'x@y', token_uri: 'https://oauth2.test/token',
  private_key: privateKey.export({ type: 'pkcs8', format: 'pem' }) });

function mockFetch(order) {
  const pushes = [];
  globalThis.fetch = async (url, init = {}) => {
    const u = String(url);
    const json = (o) => new Response(JSON.stringify(o), { status: 200 });
    if (u.startsWith('https://oauth2.test')) return json({ access_token: 't' });
    if (u.includes('/purchases/products/')) return json({ orderId: order.current.orderId });
    if (u.includes('/orders/')) return json(order.current);
    if (u.includes('er-api')) return json({ result: 'success', rates: { USD: 1, EUR: 0.85, CAD: 1.4 } });
    if (u.startsWith('https://ntfy.sh')) { pushes.push(JSON.parse(init.body)); return new Response('ok'); }
    throw new Error(`unexpected fetch ${u}`);
  };
  return pushes;
}

const envelope = (n) => ({ message: { data: btoa(JSON.stringify({ packageName: 'com.cressu.screendock', ...n })) } });
const post = (env, n) => {
  const waits = [];
  const req = new Request('https://x/play-rtdn?token=tok', { method: 'POST', body: JSON.stringify(envelope(n)) });
  return handleRtdn(req, env, { waitUntil: (p) => waits.push(p) }).then(async (res) => { await Promise.all(waits); return res; });
};

test('purchase push carries revenue; duplicates and refunds behave', async () => {
  const order = { current: {
    orderId: 'GPA.1', createTime: new Date().toISOString(), buyerAddress: { buyerCountry: 'DE' },
    total: { currencyCode: 'EUR', units: '9', nanos: 990000000 },
    developerRevenueInBuyerCurrency: { currencyCode: 'EUR', units: '7', nanos: 130000000 },
  } };
  const pushes = mockFetch(order);
  const env = { DB: fakeD1(), RTDN_TOKEN: 'tok', NTFY_TOPIC: 'topic', PLAY_SA_JSON: SA, REPORT_TZ: 'Europe/Tallinn' };
  const purchase = { eventTimeMillis: String(Date.now()),
    oneTimeProductNotification: { notificationType: 1, purchaseToken: 'ptok', sku: 'unlock_pro' } };

  assert.equal((await post(env, purchase)).status, 204);
  assert.equal(pushes.length, 1);
  assert.match(pushes[0].message, /You get: 7\.13 EUR \(\$8\.39\)/);
  assert.match(pushes[0].title, /DE$/);

  await post(env, purchase); // Pub/Sub redelivery
  assert.equal(pushes.length, 1, 'no duplicate push');

  await post(env, { eventTimeMillis: String(Date.now()), voidedPurchaseNotification: { purchaseToken: 'ptok', orderId: 'GPA.1' } });
  assert.equal(pushes.length, 2);
  assert.match(pushes[1].message, /You lose: 7\.13 EUR/);
});

test('missing revenue: no push until the cron finds it', async () => {
  const order = { current: { orderId: 'GPA.2', total: { currencyCode: 'USD', units: '10' } } };
  const pushes = mockFetch(order);
  const env = { DB: fakeD1(), RTDN_TOKEN: 'tok', NTFY_TOPIC: 'topic', PLAY_SA_JSON: SA };
  const realTimeout = globalThis.setTimeout;
  globalThis.setTimeout = (fn) => realTimeout(fn, 0); // skip retry waits
  try {
    await post(env, { eventTimeMillis: String(Date.now()),
      oneTimeProductNotification: { notificationType: 1, purchaseToken: 'p2', sku: 'unlock_pro' } });
  } finally {
    globalThis.setTimeout = realTimeout;
  }
  assert.equal(pushes.length, 0);
  order.current = { ...order.current, developerRevenueInBuyerCurrency: { currencyCode: 'USD', units: '8', nanos: 490000000 } };
  await processPending(env, (await import('../src/rtdn.js')).notify);
  assert.equal(pushes.length, 1);
  assert.match(pushes[0].message, /You get: 8\.49 USD/);
  assert.match(pushes[0].message, /Today: 1 sale · you get \$8\.49/);
});

test('daily summary is sent once at 23:50 local', async () => {
  const pushes = mockFetch({ current: {} });
  const env = { DB: fakeD1(), NTFY_TOPIC: 'topic', REPORT_TZ: 'Europe/Tallinn' };
  const now = Date.parse('2026-12-13T21:52:00Z'); // 23:52 in Tallinn
  await env.DB.prepare(`INSERT INTO purchases (purchase_token, event_ms, country, currency, price, revenue, price_usd, revenue_usd, updated_ms)
    VALUES ('a', ?, 'US', 'USD', 10.65, 8.49, 10.65, 8.49, 0)`).bind(now - 3600000).run();
  const { notify } = await import('../src/rtdn.js');
  assert.equal(await sendDailyIfDue(env, notify, now - 10 * 60000), false, 'not before 23:50');
  assert.equal(await sendDailyIfDue(env, notify, now), true);
  assert.equal(await sendDailyIfDue(env, notify, now + 5 * 60000), false, 'once per day');
  assert.equal(pushes[0].title, 'ScreenDock 2026-12-13: 1 sale · $8.49');
});
