#!/usr/bin/env python3
"""Pull ScreenDock's Google Play reports and write aggregated JSON datasets.

Where users come from, which devices (phone / tablet / TV) install, and which
devices pay. Source: the Play Console reports bucket (Download reports), read
with a service account that has access to the developer account.

    python3 tools/analytics/play_report.py \
        --key ~/.config/nutrisnap/play-service-account.json \
        --bucket pubsite_prod_<developer id> \
        --out /tmp/screendock-analytics

Output files are AGGREGATES only: no order numbers, postal codes or cities.
Each file is {"rows": [...], "meta": [...]}.

Form factor is not in Play's reports (only a device codename), so it is
classified from Google's public supported_devices.csv (brand, marketing name,
model) with keyword rules. Anything the rules cannot place is "Unknown".
"""
from __future__ import annotations

import argparse
import base64
import collections
import csv
import io
import json
import os
import re
import sys
import time
import urllib.parse
import urllib.request
import zipfile
from datetime import datetime, timezone
from pathlib import Path

PACKAGE = "com.cressu.screendock"
SUPPORTED_DEVICES_URL = "https://storage.googleapis.com/play_public/supported_devices.csv"
GCS_API = "https://storage.googleapis.com/storage/v1/b/{bucket}/o"
GCS_MEDIA = "https://storage.googleapis.com/{bucket}/{name}"
SCOPE = "https://www.googleapis.com/auth/devstorage.read_only"
HTTP_TIMEOUT_S = 60

TV_PATTERN = re.compile(
    r"\b(tv|television|box|stick|chromecast|shield|bravia|mibox|fire ?tv|"
    r"set.?top|iptv|stb|projector|dongle|streamer|hismart|androidtv|googletv)\b|xstream"
    r"|_atv|atv\d|smart ?tv|hi37\d\d|mt58\d\d|mt96\d\d|rtd\d{4}"
    r"|\b[248]k\b|[248]k\b|xgimi|adt-?\d|altice|\bstream\b|fuse"
    r"|epson|elpap|aurzen|boomair|rebotai|dangbei|wanbo|yaber",
    re.IGNORECASE,
)
# Codenames with no catalog row: looser, underscore-tolerant matches.
TV_CODENAME_PATTERN = re.compile(
    r"box|stb|tv|atv|b866|xview|t9[05]|x96|tx\d|h96|rk3[23]\d{2}_box|amlogic|hi37",
    re.IGNORECASE,
)
TABLET_CODENAME_PATTERN = re.compile(r"^tb\d{3}|tab|pad|gta\d", re.IGNORECASE)
TABLET_PATTERN = re.compile(
    r"\b(tab|tablet|pad|matepad|mediapad|ipad|fire hd|lenovo tb|tb-|galaxy tab|"
    r"xpad|kindle)\b|pad ?\d|tab ?[a-z]?\d|gta\d|\bp\d{2}[a-z]?\b",
    re.IGNORECASE,
)


# ---------- auth + fetch ----------

def access_token(key_path: Path) -> str:
    from cryptography.hazmat.primitives import hashes, serialization
    from cryptography.hazmat.primitives.asymmetric import padding

    key = json.loads(key_path.read_text())
    b64 = lambda raw: base64.urlsafe_b64encode(raw).rstrip(b"=")  # noqa: E731
    now = int(time.time())
    header = b64(json.dumps({"alg": "RS256", "typ": "JWT"}).encode())
    claims = b64(json.dumps({
        "iss": key["client_email"], "scope": SCOPE, "aud": key["token_uri"],
        "iat": now, "exp": now + 3600,
    }).encode())
    signer = serialization.load_pem_private_key(key["private_key"].encode(), None)
    signature = b64(signer.sign(header + b"." + claims, padding.PKCS1v15(), hashes.SHA256()))
    body = urllib.parse.urlencode({
        "grant_type": "urn:ietf:params:oauth:grant-type:jwt-bearer",
        "assertion": (header + b"." + claims + b"." + signature).decode(),
    }).encode()
    with urllib.request.urlopen(key["token_uri"], body, timeout=HTTP_TIMEOUT_S) as resp:
        return json.load(resp)["access_token"]


def http_get(url: str, token: str | None = None) -> bytes:
    req = urllib.request.Request(url, headers={"User-Agent": "screendock-analytics/1.0"})
    if token:
        req.add_header("Authorization", f"Bearer {token}")
    with urllib.request.urlopen(req, timeout=HTTP_TIMEOUT_S) as resp:
        return resp.read()


def list_objects(bucket: str, token: str, prefix: str) -> list[dict]:
    items, page = [], None
    while True:
        query = {"prefix": prefix, "fields": "items(name,updated),nextPageToken", "maxResults": "1000"}
        if page:
            query["pageToken"] = page
        data = json.loads(http_get(GCS_API.format(bucket=bucket) + "?" + urllib.parse.urlencode(query), token))
        items += data.get("items", [])
        page = data.get("nextPageToken")
        if not page:
            return items


def decode_csv(raw: bytes) -> list[dict]:
    """Play stats CSVs are UTF-16; financial ones are UTF-8."""
    text = raw.decode("utf-16") if raw[:2] in (b"\xff\xfe", b"\xfe\xff") else raw.decode("utf-8-sig")
    return list(csv.DictReader(io.StringIO(text)))


def read_zip_csv(raw: bytes) -> list[dict]:
    rows: list[dict] = []
    with zipfile.ZipFile(io.BytesIO(raw)) as archive:
        for name in archive.namelist():
            if name.endswith(".csv"):
                rows += decode_csv(archive.read(name))
    return rows


# ---------- helpers ----------

def to_int(value: str | None) -> int:
    try:
        return int(float(value or 0))
    except ValueError:
        return 0


def to_float(value: str | None) -> float:
    try:
        return float((value or "0").replace(",", ""))
    except ValueError:
        return 0.0


def month_of(name: str) -> str:
    match = re.search(r"_(\d{6})", name)
    return f"{match.group(1)[:4]}-{match.group(1)[4:]}" if match else ""


def load_catalog() -> dict[str, dict]:
    catalog: dict[str, dict] = {}
    for row in decode_csv(http_get(SUPPORTED_DEVICES_URL)):
        catalog.setdefault(row["Device"], row)
    return catalog


def classify(codename: str, info: dict | None) -> tuple[str, str, str]:
    """Returns (brand, marketing name, form factor)."""
    brand = (info or {}).get("Retail Branding", "") or ""
    name = (info or {}).get("Marketing Name", "") or ""
    model = (info or {}).get("Model", "") or ""
    if not codename or codename.lower() == "unknown":
        return "", "", "Unknown"
    text = " ".join([brand, name, model, codename])
    if re.search(r"chromebook|chromebase|_cheets", text, re.IGNORECASE):
        return brand, name, "Chromebook"
    if TV_PATTERN.search(text):
        return brand, name, "TV"
    if TABLET_PATTERN.search(text):
        return brand, name, "Tablet"
    if TV_CODENAME_PATTERN.search(text):
        return brand, name, "TV"
    if TABLET_CODENAME_PATTERN.search(codename):
        return brand, name, "Tablet"
    return brand, name, "Phone" if info else "Unknown"


# ---------- builders ----------

def fetch_live_revenue(url: str | None, token: str | None) -> dict[str, float]:
    """order id -> revenue in USD from the worker's live log (/revenue). {} when not configured."""
    if not url or not token:
        return {}
    query = urllib.parse.urlencode({"token": token, "days": 400})
    payload = json.loads(http_get(f"{url}?{query}"))
    if not payload.get("success"):
        raise RuntimeError(f"revenue endpoint: {payload.get('error')}")
    return {p["order_id"]: p["revenue_usd"] for p in payload["data"]["purchases"]
            if p.get("order_id") and p.get("revenue_usd") is not None}


def build(bucket: str, token: str, live_revenue: dict[str, float] | None = None) -> dict[str, list[dict]]:
    objects = list_objects(bucket, token, "stats/") + list_objects(bucket, token, "sales/") \
        + list_objects(bucket, token, "earnings/")
    fetch = lambda name: http_get(GCS_MEDIA.format(bucket=bucket, name=urllib.parse.quote(name)), token)  # noqa: E731
    mine = lambda kind: sorted(o["name"] for o in objects if f"{kind}_{PACKAGE}_" in o["name"])  # noqa: E731

    catalog = load_catalog()
    device_info: dict[str, tuple[str, str, str]] = {}

    def info_for(codename: str) -> tuple[str, str, str]:
        if codename not in device_info:
            device_info[codename] = classify(codename, catalog.get(codename) if codename else None)
        return device_info[codename]

    # Daily totals
    daily = []
    for name in mine("installs"):
        if name.endswith("_overview.csv"):
            for r in decode_csv(fetch(name)):
                daily.append({
                    "date": r["Date"], "installs": to_int(r["Daily User Installs"]),
                    "uninstalls": to_int(r["Daily User Uninstalls"]),
                    "active_devices": to_int(r["Active Device Installs"]),
                })
    daily.sort(key=lambda row: row["date"])

    # Devices: installs summed, active = latest day's snapshot (never summed)
    dev_installs: collections.Counter = collections.Counter()
    dev_active: dict[str, tuple[str, int]] = {}
    for name in mine("installs"):
        if name.endswith("_device.csv"):
            for r in decode_csv(fetch(name)):
                dev = r["Device"]
                dev_installs[dev] += to_int(r["Daily User Installs"])
                if dev not in dev_active or r["Date"] >= dev_active[dev][0]:
                    dev_active[dev] = (r["Date"], to_int(r["Active Device Installs"]))
    latest_day = max((d for d, _ in dev_active.values()), default="")
    active_now = {dev: n for dev, (d, n) in dev_active.items() if d == latest_day}

    # Countries
    country_installs: collections.Counter = collections.Counter()
    for name in mine("installs"):
        if name.endswith("_country.csv"):
            for r in decode_csv(fetch(name)):
                country_installs[r["Country"] or "??"] += to_int(r["Daily User Installs"])

    # Store listing traffic
    sources: dict[tuple, list[int]] = collections.defaultdict(lambda: [0, 0])
    terms: dict[str, list[int]] = collections.defaultdict(lambda: [0, 0])
    utm: dict[tuple, list[int]] = collections.defaultdict(lambda: [0, 0])
    for name in mine("store_performance"):
        rows = decode_csv(fetch(name))
        if name.endswith("_traffic_source.csv"):
            for r in rows:
                acq, vis = to_int(r["Store listing acquisitions"]), to_int(r["Store listing visitors"])
                agg = sources[(month_of(name), r["Traffic source"])]
                agg[0] += acq; agg[1] += vis
                if r["Search term"] not in ("Other", "", "No search terms specified"):
                    terms[r["Search term"]][0] += acq; terms[r["Search term"]][1] += vis
                if r["UTM source"] not in ("Other", "No UTM source specified", ""):
                    u = utm[(r["UTM source"], r["UTM campaign"])]
                    u[0] += acq; u[1] += vis

    # Purchases: sales report = every order; earnings = what we were paid (USD)
    orders: dict[str, dict] = {}
    for name in sorted(o["name"] for o in objects if o["name"].startswith("sales/")):
        for r in read_zip_csv(fetch(name)):
            if r.get("Package ID") != PACKAGE:
                continue
            orders[r["Order Number"]] = {
                "date": r["Order Charged Date"], "status": r["Financial Status"],
                "device": r["Device Model"] or "", "country": r["Country of Buyer"] or "??",
                "variant": (re.search(r"\((.*)\)", r.get("Price Experiment ID", "")) or [None, ""])[1],
                "price_local": f'{r["Charged Amount"]} {r["Currency of Sale"]}', "revenue_usd": None,
                "revenue_source": "",
            }
    for name in sorted(o["name"] for o in objects if o["name"].startswith("earnings/")):
        for r in read_zip_csv(fetch(name)):
            if r.get("Package ID") != PACKAGE:
                continue
            order = orders.setdefault(r["Description"], {
                "date": "", "status": "", "device": r["Hardware"] or "", "country": r["Buyer Country"] or "??",
                "variant": "", "price_local": "", "revenue_usd": None, "revenue_source": "",
            })
            order["revenue_usd"] = round((order["revenue_usd"] or 0) + to_float(r["Amount (Merchant Currency)"]), 2)
            order["revenue_source"] = "earnings"
            if r["Transaction Type"] == "Charge" and not order["date"]:
                order["date"] = datetime.strptime(r["Transaction Date"], "%b %d, %Y").strftime("%Y-%m-%d")
            if r["Transaction Type"].lower().startswith("charge refund"):
                order["status"] = "Refund"
            order["device"] = order["device"] or r["Hardware"] or ""

    # Orders the monthly earnings report has not paid out yet: Google's figure from the live log.
    for order_id, order in orders.items():
        if order["revenue_usd"] is None and order_id in (live_revenue or {}):
            order["revenue_usd"] = live_revenue[order_id]
            order["revenue_source"] = "live log"

    purchases = []
    for n, order in enumerate(sorted(orders.values(), key=lambda o: o["date"]), start=1):
        brand, mname, factor = info_for(order["device"])
        purchases.append({"n": n, **order, "brand": brand, "name": mname, "form_factor": factor})

    # Per-device / per-form-factor / per-country rollups
    buyers_by_dev = collections.Counter(p["device"] for p in purchases if p["status"] != "Refund")
    devices = []
    for dev in set(dev_installs) | set(active_now) | set(buyers_by_dev):
        brand, mname, factor = info_for(dev)
        devices.append({
            "device": dev or "(not reported)", "brand": brand, "name": mname, "form_factor": factor,
            "installs": dev_installs[dev], "active_devices": active_now.get(dev, 0),
            "buyers": buyers_by_dev[dev],
        })
    devices.sort(key=lambda row: (-row["installs"], -row["buyers"], row["device"]))

    factors = collections.defaultdict(lambda: {"installs": 0, "active_devices": 0, "models": 0,
                                               "buyers": 0, "revenue_usd": 0.0})
    for row in devices:
        f = factors[row["form_factor"]]
        f["installs"] += row["installs"]; f["active_devices"] += row["active_devices"]
        f["models"] += 1 if row["installs"] or row["active_devices"] else 0
        f["buyers"] += row["buyers"]
    for p in purchases:
        factors[p["form_factor"]]["revenue_usd"] += p["revenue_usd"] or 0
    form_factor = [{"form_factor": k, **{**v, "revenue_usd": round(v["revenue_usd"], 2)}}
                   for k, v in factors.items()]
    order_ff = {"TV": 0, "Tablet": 1, "Phone": 2, "Chromebook": 3, "Unknown": 4}
    form_factor.sort(key=lambda row: order_ff.get(row["form_factor"], 9))

    buyers_by_country = collections.Counter(p["country"] for p in purchases if p["status"] != "Refund")
    rev_by_country: collections.Counter = collections.Counter()
    for p in purchases:
        rev_by_country[p["country"]] += p["revenue_usd"] or 0
    countries = [{
        "country": c, "installs": country_installs[c],
        "buyers": buyers_by_country[c], "revenue_usd": round(rev_by_country[c], 2),
    } for c in set(country_installs) | set(buyers_by_country)]
    countries.sort(key=lambda row: (-row["installs"], -row["buyers"]))

    return {
        "daily": daily,
        "form_factor": form_factor,
        "devices": devices,
        "sources": [{"month": m, "source": s, "acquisitions": a, "visitors": v}
                    for (m, s), (a, v) in sorted(sources.items())],
        "search_terms": sorted(({"term": t, "acquisitions": a, "visitors": v} for t, (a, v) in terms.items()),
                               key=lambda row: -row["acquisitions"]),
        "utm": [{"utm_source": s, "utm_campaign": c, "acquisitions": a, "visitors": v}
                for (s, c), (a, v) in sorted(utm.items(), key=lambda kv: -kv[1][0])],
        "countries": countries,
        "purchases": [{k: p[k] for k in ("n", "date", "country", "device", "brand", "name", "form_factor",
                                         "price_local", "revenue_usd", "revenue_source", "status", "variant")}
                      for p in purchases],
        "_coverage": [{
            "latest_installs_day": daily[-1]["date"] if daily else "",
            "latest_traffic_month": max((m for m, _ in sources), default=""),
            "sales_months": [month_of(o["name"]) for o in objects if o["name"].startswith("sales/")],
            "files": len(objects),
        }],
    }


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--key", type=Path, required=True, help="service-account JSON key")
    parser.add_argument("--bucket", required=True, help="pubsite_prod_… bucket id (no gs://)")
    parser.add_argument("--out", type=Path, required=True, help="output directory")
    parser.add_argument("--revenue-url", default="https://screendock.cressu.com/revenue",
                        help="worker live revenue log; token from env REVENUE_TOKEN (skipped when unset)")
    args = parser.parse_args()

    if not args.key.is_file():
        print(f"error: key file not found: {args.key}", file=sys.stderr)
        return 2
    try:
        live = fetch_live_revenue(args.revenue_url, os.environ.get("REVENUE_TOKEN"))
        datasets = build(args.bucket, access_token(args.key), live)
    except urllib.error.HTTPError as err:
        print(f"error: {err.code} {err.reason} on {err.url.split('?')[0]}", file=sys.stderr)  # no tokens in logs
        return 1

    args.out.mkdir(parents=True, exist_ok=True)
    generated = datetime.now(timezone.utc).isoformat(timespec="seconds")
    script = Path(__file__).read_text()
    for name, rows in datasets.items():
        meta = [{"label": "Generated", "value": generated},
                {"label": "Input", "value": f"gs://{args.bucket} ({PACKAGE})"},
                {"label": "play_report.py", "value": script, "type": "code", "lang": "python"}]
        (args.out / f"{name.lstrip('_')}.json").write_text(json.dumps({"rows": rows, "meta": meta}, indent=1))
        print(f"{name}: {len(rows)} rows")
    return 0


if __name__ == "__main__":
    sys.exit(main())
