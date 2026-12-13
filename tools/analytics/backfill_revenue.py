#!/usr/bin/env python3
"""Write SQL that backfills the worker's D1 revenue log from Play's sales reports.

Each ScreenDock order in the given months is looked up in the Play orders API
(exact "developer revenue", like the live log). Rows are INSERT OR IGNORE with
notified=1, so the worker never pushes for them and live rows are never touched.

    python3 tools/analytics/backfill_revenue.py --key KEY.json \
        --bucket pubsite_prod_<developer id> --months 202610 202611 202612 > /tmp/backfill.sql
    cd cloudflare-worker && npx wrangler@4 d1 execute screendock-revenue --remote --file /tmp/backfill.sql
"""
from __future__ import annotations

import argparse
import json
import sys
import time
import urllib.error
import urllib.request
from datetime import datetime
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent))
import play_report  # noqa: E402  (shared auth + zip/csv helpers)

ORDERS_URL = "https://androidpublisher.googleapis.com/androidpublisher/v3/applications/{pkg}/orders/{order}"
FX_URL = "https://open.er-api.com/v6/latest/USD"
SCOPES = "https://www.googleapis.com/auth/devstorage.read_only https://www.googleapis.com/auth/androidpublisher"


def money(m: dict | None) -> float | None:
    if not m or not m.get("currencyCode"):
        return None
    return int(m.get("units", 0)) + int(m.get("nanos", 0)) / 1e9


def sql_value(v) -> str:
    if v is None:
        return "NULL"
    if isinstance(v, (int, float)):
        return repr(round(v, 4) if isinstance(v, float) else v)
    return "'" + str(v).replace("'", "''") + "'"


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--key", type=Path, required=True)
    parser.add_argument("--bucket", required=True)
    parser.add_argument("--months", nargs="+", required=True, help="YYYYMM")
    args = parser.parse_args()

    play_report.SCOPE = SCOPES
    token = play_report.access_token(args.key)
    with urllib.request.urlopen(FX_URL, timeout=30) as resp:
        rates = json.load(resp)["rates"]

    rows = []
    for month in args.months:
        name = f"sales/salesreport_{month}.zip"
        try:
            raw = play_report.http_get(play_report.GCS_MEDIA.format(bucket=args.bucket, name=name), token)
        except urllib.error.HTTPError as err:
            print(f"-- skip {name}: {err.code}", file=sys.stderr)
            continue
        for r in play_report.read_zip_csv(raw):
            if r.get("Package ID") != play_report.PACKAGE or r.get("Financial Status") == "Cancelled":
                continue
            order_id = r["Order Number"]
            try:
                order = json.loads(play_report.http_get(
                    ORDERS_URL.format(pkg=play_report.PACKAGE, order=order_id), token))
            except urllib.error.HTTPError as err:
                print(f"-- order {order_id}: {err.code}", file=sys.stderr)
                continue
            total, rev = order.get("total"), order.get("developerRevenueInBuyerCurrency")
            cur = (total or rev or {}).get("currencyCode")
            rate = rates.get(cur) if cur else None
            to_usd = lambda v: round(v / rate, 2) if v is not None and rate else None  # noqa: E731
            state = {"REFUNDED": "refunded", "CANCELED": "canceled"}.get(order.get("state"), "purchased")
            created = order.get("createTime") or f'{r["Order Charged Date"]}T12:00:00Z'
            event_ms = int(datetime.fromisoformat(created.replace("Z", "+00:00")).timestamp() * 1000)
            rows.append([
                order.get("purchaseToken") or f"backfill:{order_id}", order_id, r.get("SKU ID"), event_ms,
                (order.get("buyerAddress") or {}).get("buyerCountry") or r.get("Country of Buyer"),
                cur, money(total), money(rev), to_usd(money(total)), to_usd(money(rev)), state,
                event_ms if state == "refunded" else None, 1, "backfill", int(time.time() * 1000),
            ])

    cols = ("purchase_token, order_id, sku, event_ms, country, currency, price, revenue, price_usd, "
            "revenue_usd, state, refunded_ms, notified, source, updated_ms")
    for row in rows:
        print(f"INSERT OR IGNORE INTO purchases ({cols}) VALUES ({', '.join(sql_value(v) for v in row)});")
    print(f"-- {len(rows)} orders", file=sys.stderr)
    return 0


if __name__ == "__main__":
    sys.exit(main())
