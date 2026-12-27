// Cron (every 5 min): finish pending purchase pushes; once a day near midnight, push the day's totals.
import { processPending, rowsSince } from './revenue.js';
import { DEFAULT_TZ, localDay, localTime, lastDays, totals, dailyMessage } from './summary.js';

/** Local time at or after which the daily summary goes out (once per day). */
export const SUMMARY_AT = { hour: 23, minute: 50 };

export function isSummaryTime({ hour, minute }) {
  return hour === SUMMARY_AT.hour && minute >= SUMMARY_AT.minute;
}

export async function buildDaily(env, nowMs) {
  const tz = env.REPORT_TZ || DEFAULT_TZ;
  const day = localDay(nowMs, tz);
  const rows = await rowsSince(env.DB, nowMs - 33 * 86400000);
  const monthDays = lastDays(day, 31).filter((d) => d.slice(0, 7) === day.slice(0, 7));
  return {
    day,
    msg: dailyMessage(day, totals(rows, [day], tz), totals(rows, lastDays(day, 7), tz), totals(rows, monthDays, tz)),
  };
}

export async function sendDailyIfDue(env, notify, nowMs = Date.now()) {
  const tz = env.REPORT_TZ || DEFAULT_TZ;
  if (!isSummaryTime(localTime(nowMs, tz))) return false;
  const { day, msg } = await buildDaily(env, nowMs);
  const sent = await env.DB.prepare("SELECT value FROM meta WHERE key = 'daily_sent'").first();
  if (sent && sent.value === day) return false;
  await notify(env.NTFY_TOPIC, msg);
  await env.DB.prepare("INSERT OR REPLACE INTO meta (key, value) VALUES ('daily_sent', ?)").bind(day).run();
  return true;
}

export async function runCron(env, notify) {
  if (!env.DB || !env.NTFY_TOPIC) return;
  await processPending(env, notify).catch((err) => console.error('cron pending failed', err && err.message));
  await sendDailyIfDue(env, notify).catch((err) => console.error('cron daily failed', err && err.message));
}
