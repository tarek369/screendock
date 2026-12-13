// GET /revenue?token=… → the revenue log as JSON for the analytics script. Token = secret REVENUE_TOKEN.
import { safeEqual } from './rtdn.js';
import { DEFAULT_TZ, localDay } from './summary.js';

const COLUMNS = 'order_id, event_ms, country, currency, price, revenue, price_usd, revenue_usd, state, refunded_ms, source';
const JSON_HEADERS = { 'content-type': 'application/json; charset=utf-8', 'cache-control': 'no-store' };

export async function handleRevenue(request, env) {
  if (request.method !== 'GET') return new Response('method not allowed', { status: 405 });
  const url = new URL(request.url);
  if (!env.DB || !env.REVENUE_TOKEN || !safeEqual(url.searchParams.get('token'), env.REVENUE_TOKEN)) {
    return new Response('forbidden', { status: 403 });
  }
  const days = Math.min(Math.max(Number(url.searchParams.get('days')) || 90, 1), 400);
  const since = Date.now() - days * 86400000;
  try {
    const { results } = await env.DB.prepare(`SELECT ${COLUMNS} FROM purchases WHERE event_ms >= ? ORDER BY event_ms`)
      .bind(since).all();
    const tz = env.REPORT_TZ || DEFAULT_TZ;
    const purchases = (results || []).map((r) => ({ ...r, day: localDay(r.event_ms, tz) }));
    return new Response(JSON.stringify({ success: true, data: { tz, purchases }, error: null }), { headers: JSON_HEADERS });
  } catch (err) {
    console.error('revenue api failed', err && err.message);
    return new Response(JSON.stringify({ success: false, data: null, error: 'database error' }), { status: 500, headers: JSON_HEADERS });
  }
}
