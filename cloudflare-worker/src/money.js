// Pure money helpers shared by the RTDN handler, the cron and the /revenue endpoint.

/** Google Money {currencyCode, units, nanos} -> number, or null when absent. */
export function moneyValue(m) {
  if (!m || !m.currencyCode) return null;
  return Number(m.units || 0) + Number(m.nanos || 0) / 1e9;
}

/** Converts an amount to USD with rates given as units of each currency per 1 USD. */
export function toUsd(amount, currency, rates) {
  if (amount == null || !currency) return null;
  if (currency === 'USD') return round2(amount);
  const rate = rates && Number(rates[currency]);
  return rate > 0 ? round2(amount / rate) : null;
}

export function round2(n) {
  return Math.round(n * 100) / 100;
}

/** "BR" -> flag emoji; '' for anything that is not two letters. */
export function flag(country) {
  if (!/^[A-Za-z]{2}$/.test(country || '')) return '';
  return String.fromCodePoint(...[...country.toUpperCase()].map((c) => 0x1f1e6 + c.charCodeAt(0) - 65));
}

export const usd = (n) => `$${(n || 0).toFixed(2)}`;

/** "8.49 EUR"; amounts in currencies without decimals keep two for consistency. */
export const local = (n, cur) => (n == null || !cur ? '' : `${n.toFixed(2)} ${cur}`);

/** Order (Play orders API) -> the fields we store. Pure. */
export function orderFields(order, rates) {
  const item = (order.lineItems || [])[0] || {};
  const priceMoney = order.total || item.total || item.listingPrice;
  const revenueMoney = order.developerRevenueInBuyerCurrency;
  const currency = (priceMoney && priceMoney.currencyCode) || (revenueMoney && revenueMoney.currencyCode) || null;
  const price = moneyValue(priceMoney);
  const revenue = moneyValue(revenueMoney);
  return {
    orderId: order.orderId || null,
    country: (order.buyerAddress && order.buyerAddress.buyerCountry) || null,
    currency,
    price,
    revenue,
    priceUsd: toUsd(price, currency, rates),
    revenueUsd: toUsd(revenue, currency, rates),
    eventMs: order.createTime ? Date.parse(order.createTime) : null,
  };
}
