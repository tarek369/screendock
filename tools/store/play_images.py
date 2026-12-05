"""Replace the Play listing graphics per language (screenshots + feature graphic).

Per locale: phone = [tablet_1, phone_1, phone_2, phone_3, tablet_4] (the live order), 7" and 10"
tablet = [tablet_1..tablet_4], TV = [tv_1..tv_4] (framed), feature graphic. Images are sent as
JPEG (smaller, no alpha). One edit per batch of locales; a batch is committed only when every
upload in it worked, otherwise the edit is deleted and nothing in that batch changes.

usage: python3 tools/store/play_images.py <images dir> <locale ...> [--dry-run] [--commit]
       images dir holds {shot}_{locale}.png / tv_*_{locale}.png / feature_graphic_{locale}.jpg
Auth: the Cressu Play service account (same file the NutriSnap store-connect script uses).
"""
import io
import json
import sys
import time
from pathlib import Path

import jwt
import requests
from PIL import Image

PKG = "com.cressu.screendock"
SA_FILE = Path.home() / ".config" / "nutrisnap" / "play-service-account.json"
SCOPE = "https://www.googleapis.com/auth/androidpublisher"
API = f"https://androidpublisher.googleapis.com/androidpublisher/v3/applications/{PKG}"
UPLOAD = f"https://androidpublisher.googleapis.com/upload/androidpublisher/v3/applications/{PKG}"
TIMEOUT_S = 120
RETRIES = 4
JPEG_QUALITY = 90
BATCH = 8
TABLET = ["tablet_1", "tablet_2", "tablet_3", "tablet_4"]
SETS = {
    "phoneScreenshots": ["tablet_1", "phone_1", "phone_2", "phone_3", "tablet_4"],
    "sevenInchScreenshots": TABLET,
    "tenInchScreenshots": TABLET,
    "tvScreenshots": ["tv_1_idle", "tv_2_settings", "tv_3_troubleshooting", "tv_4_onboarding"],
}


def token():
    sa = json.loads(SA_FILE.read_text())
    now = int(time.time())
    assertion = jwt.encode({"iss": sa["client_email"], "scope": SCOPE, "aud": sa["token_uri"],
                            "iat": now, "exp": now + 3600}, sa["private_key"], algorithm="RS256")
    r = requests.post(sa["token_uri"], timeout=TIMEOUT_S, data={
        "grant_type": "urn:ietf:params:oauth:grant-type:jwt-bearer", "assertion": assertion})
    r.raise_for_status()
    return r.json()["access_token"]


def call(session, method, url, **kw):
    for attempt in range(RETRIES):
        try:
            r = session.request(method, url, timeout=TIMEOUT_S, **kw)
        except requests.RequestException as e:
            err = str(e)
        else:
            if r.status_code < 300:
                return r.json() if r.text else {}
            if r.status_code < 500 and r.status_code != 429:
                raise SystemExit(f"{method} {url} -> {r.status_code} {r.text[:300]}")
            err = f"{r.status_code} {r.text[:200]}"
        print(f"  retry {attempt + 1}: {err}", flush=True)
        time.sleep(2 ** attempt)
    raise SystemExit(f"{method} {url} failed after {RETRIES} tries")


def jpeg(path):
    buf = io.BytesIO()
    Image.open(path).convert("RGB").save(buf, "JPEG", quality=JPEG_QUALITY)
    return buf.getvalue()


def files_for(images, loc):
    plan = {kind: [images / f"{shot}_{loc}.png" for shot in shots] for kind, shots in SETS.items()}
    plan["featureGraphic"] = [images / f"feature_graphic_{loc}.jpg"]
    missing = [str(p) for ps in plan.values() for p in ps if not p.exists()]
    if missing:
        raise SystemExit(f"{loc}: missing {missing[:3]}{'…' if len(missing) > 3 else ''}")
    return plan


def upload_locale(s, edit, loc, plan):
    for kind, paths in plan.items():
        call(s, "DELETE", f"{API}/edits/{edit}/listings/{loc}/{kind}")
        for p in paths:
            call(s, "POST", f"{UPLOAD}/edits/{edit}/listings/{loc}/{kind}?uploadType=media",
                 data=jpeg(p), headers={"Content-Type": "image/jpeg"})
    print(f"{loc}: {sum(len(v) for v in plan.values())} images", flush=True)


def main():
    args = [a for a in sys.argv[1:] if not a.startswith("--")]
    dry, commit = "--dry-run" in sys.argv, "--commit" in sys.argv
    images, locales = Path(args[0]), args[1:]
    plans = {loc: files_for(images, loc) for loc in locales}
    print(f"{len(plans)} locales, {sum(len(p) for v in plans.values() for p in v.values())} images, all files present")
    if dry:
        return
    if not commit:
        raise SystemExit("refusing to change the live listing without --commit")
    s = requests.Session()
    for i in range(0, len(locales), BATCH):
        s.headers["Authorization"] = f"Bearer {token()}"
        batch = locales[i:i + BATCH]
        edit = call(s, "POST", f"{API}/edits")["id"]
        try:
            existing = {l["language"] for l in call(s, "GET", f"{API}/edits/{edit}/listings").get("listings", [])}
            absent = [loc for loc in batch if loc not in existing]
            if absent:
                raise SystemExit(f"no listing yet for {absent}: publish the text first")
            for loc in batch:
                upload_locale(s, edit, loc, plans[loc])
            call(s, "POST", f"{API}/edits/{edit}:commit")
            print(f"committed {batch}", flush=True)
        except BaseException:
            s.delete(f"{API}/edits/{edit}", timeout=TIMEOUT_S)
            print(f"edit for {batch} discarded", flush=True)
            raise


if __name__ == "__main__":
    main()
