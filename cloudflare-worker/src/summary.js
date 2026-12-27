// Pure: totals and push texts for the revenue log. Unit-tested in test/summary.test.mjs.
import { flag, local, usd, round2 } from './money.js';

export const DEFAULT_TZ = 'Europe/Tallinn';

/** Calendar day (YYYY-MM-DD) of a timestamp in the given time zone. */
export function localDay(ms, tz = DEFAULT_TZ) {
  return new Intl.DateTimeFormat('en-CA', { timeZone: tz, year: 'numeric', month: '2-digit', day: '2-digit' })
    .format(new Date(ms));
}

/** Hour and minute of a timestamp in the given time zone. */
export function localTime(ms, tz = DEFAULT_TZ) {
  const parts = new Intl.DateTimeFormat('en-GB', { timeZone: tz, hour: '2-digit', minute: '2-digit', hourCycle: 'h23' })
    .formatToParts(new Date(ms));
  const get = (type) => Number(parts.find((p) => p.type === type).value);
  return { hour: get('hour'), minute: get('minute') };
}

/** Days back from `day` (inclusive), as YYYY-MM-DD strings. */
export function lastDays(day, count) {
  const base = Date.parse(`${day}T12:00:00Z`);
  return Array.from({ length: count }, (_, i) => new Date(base - i * 86400000).toISOString().slice(0, 10));
}

/**
 * Totals over rows whose purchase day (or refund day) is in `days`.
 * A refunded sale counts as a sale on its purchase day and as a refund on its refund day.
 */
export function totals(rows, days, tz = DEFAULT_TZ) {
  const inRange = new Set(days);
  const sold = rows.filter((r) => r.state !== 'canceled' && inRange.has(localDay(r.event_ms, tz)));
  const refunded = rows.filter((r) => r.state === 'refunded' && r.refunded_ms && inRange.has(localDay(r.refunded_ms, tz)));
  const sum = (list, key) => round2(list.reduce((acc, r) => acc + (Number(r[key]) || 0), 0));
  const byCountry = {};
  for (const r of sold) byCountry[r.country || '??'] = (byCountry[r.country || '??'] || 0) + 1;
  return {
    sales: sold.length,
    refunds: refunded.length,
    revenueUsd: round2(sum(sold, 'revenue_usd') - sum(refunded, 'revenue_usd')),
    grossUsd: sum(sold, 'price_usd'),
    missing: sold.filter((r) => r.revenue_usd == null).length,
    byCountry: Object.entries(byCountry).sort((a, b) => b[1] - a[1] || a[0].localeCompare(b[0])),
  };
}

const plural = (n, word) => `${n} ${word}${n === 1 ? '' : 's'}`;

/** Push for one purchase. `today` = totals for the purchase's day, including it. */
export function purchaseMessage(row, today) {
  const where = row.country ? ` ${flag(row.country)} ${row.country}` : '';
  const youGet = row.revenue != null
    ? `You get: ${local(row.revenue, row.currency)}${row.currency !== 'USD' && row.revenue_usd != null ? ` (${usd(row.revenue_usd)})` : ''}`
    : 'You get: not reported by Google yet';
  const lines = [
    youGet,
    row.price != null && `Buyer paid: ${local(row.price, row.currency)} (incl. tax)`,
    today && `Today: ${plural(today.sales, 'sale')} · you get ${usd(today.revenueUsd)}`,
    row.order_id && `Order: ${row.order_id}`,
  ].filter(Boolean);
  return { title: `ScreenDock Pro sold 💰${where}`, tags: 'moneybag', priority: '4', body: lines.join('\n') };
}

/** Push for a refund. */
export function refundMessage(row) {
  const where = row && row.country ? ` ${flag(row.country)} ${row.country}` : '';
  const lines = row ? [
    row.revenue != null && `You lose: ${local(row.revenue, row.currency)}${row.revenue_usd != null && row.currency !== 'USD' ? ` (${usd(row.revenue_usd)})` : ''}`,
    row.event_ms && `Bought: ${new Date(row.event_ms).toISOString().slice(0, 10)}`,
    row.order_id && `Order: ${row.order_id}`,
  ].filter(Boolean) : ['Purchase not found in the revenue log.'];
  return { title: `ScreenDock purchase refunded ↩️${where}`, tags: 'leftwards_arrow_with_hook', priority: '4', body: lines.join('\n') };
}

const countryLine = (t, max = 6) => t.byCountry.slice(0, max).map(([c, n]) => `${flag(c)} ${c} ${n}`).join(' · ')
  + (t.byCountry.length > max ? ` · +${t.byCountry.length - max} more` : '');

/** End-of-day push. */
export function dailyMessage(day, today, week, month) {
  const lines = [
    `Sales: ${today.sales}${today.refunds ? ` · refunds: ${today.refunds}` : ''}`,
    `You get: ${usd(today.revenueUsd)} (buyers paid ${usd(today.grossUsd)} incl. tax)`,
    today.sales && `Countries: ${countryLine(today)}`,
    '',
    `Last 7 days: ${plural(week.sales, 'sale')} · ${usd(week.revenueUsd)}`,
    `This month: ${plural(month.sales, 'sale')} · ${usd(month.revenueUsd)}${month.refunds ? ` · ${plural(month.refunds, 'refund')}` : ''}`,
    (today.missing || month.missing) && `(${plural(month.missing, 'sale')} this month still without Google's revenue figure)`,
  ].filter((line) => line !== false && line !== 0 && line != null);
  return {
    title: `ScreenDock ${day}: ${plural(today.sales, 'sale')} · ${usd(today.revenueUsd)}`,
    tags: 'bar_chart', priority: '3', body: lines.join('\n'),
  };
}
