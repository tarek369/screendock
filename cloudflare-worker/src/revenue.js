// Revenue log in D1 (binding DB): store purchases, fill Google's revenue figure, send pushes.
import { playClient } from './play_api.js';
import { orderFields } from './money.js';
import { ratesFor } from './fx.js';
import { DEFAULT_TZ, localDay, lastDays, totals, purchaseMessage, refundMessage } from './summary.js';

/** Give up waiting for Google's revenue figure after this long and push without it. */
export const NOTIFY_WITHOUT_REVENUE_AFTER_MS = 60 * 60 * 1000;
const RETRY_DELAYS_MS = [3000, 8000, 12000]; // inside waitUntil's ~30 s budget

const tzOf = (env) => env.REPORT_TZ || DEFAULT_TZ;
const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

export async function getRow(db, token) {
  return db.prepare('SELECT * FROM purchases WHERE purchase_token = ?').bind(token).first();
}

export async function rowsSince(db, sinceMs) {
  const { results } = await db.prepare('SELECT * FROM purchases WHERE event_ms >= ? OR refunded_ms >= ? ORDER BY event_ms')
    .bind(sinceMs, sinceMs).all();
  return results || [];
}

/** Totals for the local day that contains `ms`. */
export async function dayTotals(env, ms) {
  const tz = tzOf(env);
  const rows = await rowsSince(env.DB, ms - 2 * 86400000);
  return totals(rows, lastDays(localDay(ms, tz), 1), tz);
}

export async function insertPurchase(db, { token, sku, eventMs, source = 'rtdn', notified = 0 }) {
  await db.prepare(`INSERT OR IGNORE INTO purchases (purchase_token, sku, event_ms, source, notified, updated_ms)
    VALUES (?, ?, ?, ?, ?, ?)`).bind(token, sku || null, eventMs, source, notified, Date.now()).run();
}

async function applyOrder(env, token, order) {
  const day = localDay(Date.now(), 'UTC');
  const f = orderFields(order, await ratesFor(env.DB, day));
  await env.DB.prepare(`UPDATE purchases SET order_id = COALESCE(?, order_id), country = COALESCE(?, country),
      currency = COALESCE(?, currency), price = COALESCE(?, price), revenue = COALESCE(?, revenue),
      price_usd = COALESCE(?, price_usd), revenue_usd = COALESCE(?, revenue_usd), updated_ms = ?
    WHERE purchase_token = ?`)
    .bind(f.orderId, f.country, f.currency, f.price, f.revenue, f.priceUsd, f.revenueUsd, Date.now(), token).run();
  return f;
}

/** Looks the purchase up in the Play API and stores what it finds. Returns true once revenue is known. */
export async function fillDetails(env, row) {
  const play = await playClient(env);
  if (!play) return false;
  const orderId = row.order_id || (await play.productPurchase(row.sku || 'unlock_pro', row.purchase_token)).orderId;
  if (!orderId) return false;
  const f = await applyOrder(env, row.purchase_token, await play.order(orderId));
  return f.revenue != null;
}

/** Claims the purchase push (so the RTDN handler and the cron never both send it), then sends it. */
export async function pushPurchase(env, token, notify) {
  const claim = await env.DB.prepare('UPDATE purchases SET notified = 1 WHERE purchase_token = ? AND notified = 0')
    .bind(token).run();
  if (!claim.meta || claim.meta.changes !== 1) return false;
  try {
    const row = await getRow(env.DB, token);
    await notify(env.NTFY_TOPIC, purchaseMessage(row, await dayTotals(env, row.event_ms)));
    return true;
  } catch (err) {
    await env.DB.prepare('UPDATE purchases SET notified = 0 WHERE purchase_token = ?').bind(token).run();
    throw err;
  }
}

/** After a PURCHASED notification: wait for Google's revenue figure, then push. The cron finishes stragglers. */
export async function processPurchase(env, token, notify) {
  for (const delay of [0, ...RETRY_DELAYS_MS]) {
    if (delay) await sleep(delay);
    try {
      const row = await getRow(env.DB, token);
      if (!row || row.notified) return;
      if (row.revenue != null || (await fillDetails(env, row))) {
        await pushPurchase(env, token, notify);
        return;
      }
    } catch (err) {
      console.error('revenue lookup failed', err && err.message);
    }
  }
}

/** Cron: retry purchases whose push is still pending. */
export async function processPending(env, notify) {
  const { results } = await env.DB.prepare(
    "SELECT * FROM purchases WHERE notified = 0 AND state = 'purchased' ORDER BY event_ms LIMIT 10").all();
  for (const row of results || []) {
    let ready = row.revenue != null;
    try {
      ready = ready || (await fillDetails(env, row));
    } catch (err) {
      console.error('pending lookup failed', err && err.message);
    }
    if (ready || Date.now() - row.event_ms > NOTIFY_WITHOUT_REVENUE_AFTER_MS) {
      await pushPurchase(env, row.purchase_token, notify).catch((err) => console.error('pending push failed', err && err.message));
    }
  }
}

/** Refund: mark it in the log and return the push text. */
export async function recordRefund(env, { token, orderId, eventMs }) {
  let row = token ? await getRow(env.DB, token) : null;
  if (!row && orderId) row = await env.DB.prepare('SELECT * FROM purchases WHERE order_id = ?').bind(orderId).first();
  if (row) {
    await env.DB.prepare("UPDATE purchases SET state = 'refunded', refunded_ms = ?, updated_ms = ? WHERE purchase_token = ?")
      .bind(eventMs, Date.now(), row.purchase_token).run();
  }
  return refundMessage(row ? { ...row, order_id: row.order_id || orderId } : null);
}

export async function recordCanceled(env, token) {
  await env.DB.prepare("UPDATE purchases SET state = 'canceled', updated_ms = ? WHERE purchase_token = ?")
    .bind(Date.now(), token).run();
}
