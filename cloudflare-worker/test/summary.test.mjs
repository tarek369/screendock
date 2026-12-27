import test from 'node:test';
import assert from 'node:assert/strict';
import { localDay, localTime, lastDays, totals, purchaseMessage, refundMessage, dailyMessage } from '../src/summary.js';
import { orderFields, toUsd, moneyValue } from '../src/money.js';
import { isSummaryTime } from '../src/daily.js';

const TZ = 'Europe/Tallinn';
const at = (iso) => Date.parse(iso);
const row = (o) => ({ state: 'purchased', country: 'US', currency: 'USD', price: 10.65, revenue: 8.49,
  price_usd: 10.65, revenue_usd: 8.49, refunded_ms: null, order_id: 'GPA.1', ...o });

test('localDay and localTime follow the report time zone', () => {
  assert.equal(localDay(at('2026-12-13T22:30:00Z'), TZ), '2026-12-14'); // UTC+2
  assert.equal(localDay(at('2026-12-13T21:59:00Z'), TZ), '2026-12-13');
  assert.deepEqual(localTime(at('2026-12-13T21:55:00Z'), TZ), { hour: 23, minute: 55 });
});

test('lastDays counts back inclusively across months', () => {
  assert.deepEqual(lastDays('2026-12-02', 3), ['2026-12-02', '2026-12-01', '2026-11-30']);
});

test('totals counts sales, refunds and missing revenue', () => {
  const rows = [
    row({ event_ms: at('2026-12-13T10:00:00Z') }),
    row({ event_ms: at('2026-12-13T11:00:00Z'), country: 'DE', currency: 'EUR', revenue_usd: null, price_usd: 10.5 }),
    row({ event_ms: at('2026-12-10T11:00:00Z'), state: 'refunded', refunded_ms: at('2026-12-13T12:00:00Z') }),
    row({ event_ms: at('2026-12-13T12:00:00Z'), state: 'canceled' }),
  ];
  const t = totals(rows, ['2026-12-13'], TZ);
  assert.equal(t.sales, 2);
  assert.equal(t.refunds, 1);
  assert.equal(t.revenueUsd, 0); // 8.49 sold - 8.49 refunded
  assert.equal(t.grossUsd, 21.15);
  assert.equal(t.missing, 1);
  assert.deepEqual(t.byCountry, [['DE', 1], ['US', 1]]);
});

test('purchase push always states what we get, or that Google has not reported it', () => {
  const today = { sales: 3, revenueUsd: 22.1 };
  const eur = purchaseMessage(row({ currency: 'EUR', revenue: 7.13, revenue_usd: 8.36, price: 9.99, country: 'DE' }), today);
  assert.match(eur.title, /DE$/);
  assert.match(eur.body, /You get: 7\.13 EUR \(\$8\.36\)/);
  assert.match(eur.body, /Today: 3 sales · you get \$22\.10/);
  const pending = purchaseMessage(row({ revenue: null, revenue_usd: null }), { sales: 1, revenueUsd: 0 });
  assert.match(pending.body, /not reported by Google yet/);
  assert.match(pending.body, /Today: 1 sale ·/);
});

test('refund push works with and without a logged row', () => {
  assert.match(refundMessage(row({ event_ms: at('2026-12-01T00:00:00Z') })).body, /You lose: 8\.49 USD/);
  assert.match(refundMessage(null).body, /not found/);
});

test('daily push sums today, week and month', () => {
  const t = { sales: 2, refunds: 0, revenueUsd: 16.98, grossUsd: 21.3, missing: 0, byCountry: [['US', 2]] };
  const m = dailyMessage('2026-12-13', t, { ...t, sales: 9, revenueUsd: 70 }, { ...t, sales: 30, revenueUsd: 230.5 });
  assert.equal(m.title, 'ScreenDock 2026-12-13: 2 sales · $16.98');
  assert.match(m.body, /This month: 30 sales · \$230\.50/);
  const empty = dailyMessage('2026-12-14', { ...t, sales: 0, revenueUsd: 0, grossUsd: 0, byCountry: [] }, t, t);
  assert.doesNotMatch(empty.body, /Countries/);
});

test('orderFields reads the Play order and converts to USD', () => {
  const f = orderFields({
    orderId: 'GPA.9', createTime: '2026-12-13T01:04:01.549Z', buyerAddress: { buyerCountry: 'CA' },
    total: { currencyCode: 'CAD', units: '15', nanos: 810000000 },
    developerRevenueInBuyerCurrency: { currencyCode: 'CAD', units: '11', nanos: 890000000 },
  }, { CAD: 1.4 });
  assert.equal(f.price, 15.81);
  assert.equal(f.revenueUsd, 8.49);
  assert.equal(f.country, 'CA');
  assert.equal(orderFields({ total: { currencyCode: 'XXX', units: '1' } }, {}).revenue, null);
  assert.equal(toUsd(5, 'ZZZ', {}), null);
  assert.equal(moneyValue(null), null);
});

test('summary fires only in the last minutes of the day', () => {
  assert.equal(isSummaryTime({ hour: 23, minute: 50 }), true);
  assert.equal(isSummaryTime({ hour: 23, minute: 49 }), false);
  assert.equal(isSummaryTime({ hour: 0, minute: 55 }), false);
});
