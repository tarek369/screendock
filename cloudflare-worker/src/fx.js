// Daily exchange rates (units per 1 USD), cached in D1 so each day costs one fetch.
const SOURCES = [
  { url: 'https://open.er-api.com/v6/latest/USD', pick: (j) => j && j.result === 'success' && j.rates },
  { url: 'https://api.frankfurter.dev/v1/latest?base=USD', pick: (j) => j && j.rates && { ...j.rates, USD: 1 } },
];

export async function ratesFor(db, day) {
  const cached = await db.prepare('SELECT rates FROM fx WHERE day = ?').bind(day).first();
  if (cached) return JSON.parse(cached.rates);
  for (const source of SOURCES) {
    try {
      const res = await fetch(source.url, { cf: { cacheTtl: 3600 } });
      if (!res.ok) continue;
      const rates = source.pick(await res.json());
      if (rates && rates.EUR) {
        await db.prepare('INSERT OR REPLACE INTO fx (day, rates) VALUES (?, ?)').bind(day, JSON.stringify(rates)).run();
        return rates;
      }
    } catch (err) {
      console.error('fx fetch failed', source.url, err && err.message);
    }
  }
  const last = await db.prepare('SELECT rates FROM fx ORDER BY day DESC LIMIT 1').first();
  return last ? JSON.parse(last.rates) : { USD: 1 };
}
