"""Localized captions on the phone/tablet store screenshots.

Clears the English caption band of each captioned source and draws the translated headline and
subline at the same place and size (text drawn through svgtext, so every script works).

usage: python3 tools/store/caption_l10n.py <repo root> <out dir> <captions json> [locale ...]
captions json: {locale: {shot: [headline, subline], ...}, ...}
"""
import json
import sys

import numpy as np
from PIL import Image, ImageFont

sys.path.insert(0, __file__.rsplit("/", 1)[0])
import svgtext  # noqa: E402

V030 = "store/screenshots/v030"
V0311 = "store/screenshots/v0311"
HEAD_COLOR = (255, 255, 255)
SUB_COLOR = (205, 208, 238)
CJK_SCALE = 0.85
CJK_LANGS = ("ja", "zh", "ko")
# name: (source, english head, english sub, head box (top,x0,x1), sub box, clear band)
SHOTS = {
    "tablet_1": (f"{V030}/tablet_1.png", "Mirror your Mac to Android", "Wireless second screen over Wi-Fi",
                 (100, 820, 1740), (187, 988, 1570), (60, 240)),
    "tablet_2": (f"{V030}/tablet_2.png", "AirPlay receiver. No ads.", "Works with Mac, iPhone and iPad",
                 (99, 864, 1691), (187, 995, 1562), (60, 240)),
    "tablet_3": (f"{V030}/tablet_3.png", "One-time Pro unlock", "Fit, fill or stretch · H.265 · up to 4K",
                 (98, 928, 1633), (186, 992, 1570), (60, 240)),
    "tablet_4": (f"{V0311}/tablet_4_now_playing_en-US.png", "Stream music from Mac or iPhone",
                 "Cover art · play/pause · skip · seek", (98, 660, 1899), (187, 1004, 1556), (60, 240)),
    "phone_1": (f"{V030}/phone_1.png", "AirPlay receiver. No ads.", "Mirror your Mac, iPhone or iPad",
                (118, 43, 1031), (223, 217, 863), (80, 295)),
    "phone_2": (f"{V030}/phone_2.png", "One-time Pro unlock", "No subscription. Up to 4K · 60 fps",
                (117, 119, 962), (223, 194, 887), (80, 295)),
    "phone_3": (f"{V030}/phone_3.png", "Your screen, your rules", "Optional PIN and device approval",
                (119, 69, 1008), (222, 197, 881), (80, 295)),
}


def sfns(size, bold):
    f = ImageFont.truetype("/System/Library/Fonts/SFNS.ttf", size)
    f.set_variation_by_name("Bold" if bold else "Regular")
    return f


def calibrate(text, width, bold):
    """Largest SFNS size at which the English text fits the measured width."""
    lo, hi = 10, 200
    while lo < hi:
        m = (lo + hi + 1) // 2
        box = sfns(m, bold).getbbox(text)
        if box[2] - box[0] <= width:
            lo = m
        else:
            hi = m - 1
    return lo


def clear(img, band):
    """Replace the caption rows with a left-to-right blend of their edge colours."""
    a = np.asarray(img).astype(float).copy()
    w = a.shape[1]
    y0, y1 = band
    xs = np.linspace(0, 1, w)[:, None]
    for y in range(y0, y1):
        a[y] = a[y, 4] * (1 - xs) + a[y, w - 5] * xs
    return Image.fromarray(a.clip(0, 255).astype(np.uint8))


def draw_line(img, text, size, top, bold, color, locale, maxw):
    base = top - sfns(size, bold).getbbox("Ag", anchor="ls")[1]  # cap top -> baseline (Latin metrics)
    if locale.split("-")[0] in CJK_LANGS:
        size = int(size * CJK_SCALE)
    img, _ = svgtext.draw(img, text, size, base, bold, color, maxw, svgtext.is_rtl(locale))
    return img


def render_all(root, out, captions, only=None):
    for name, (src_path, eh, es, hb, sb, band) in SHOTS.items():
        src = Image.open(f"{root}/{src_path}").convert("RGB")
        hs = calibrate(eh, hb[2] - hb[1] + 1, True)
        ss = calibrate(es, sb[2] - sb[1] + 1, False)
        maxw = src.width - (240 if src.width > 2000 else 60)
        for loc, caps in captions.items():
            if only and loc not in only or name not in caps:
                continue
            head, sub = caps[name]
            img = clear(src, band)
            img = draw_line(img, head, hs, hb[0], True, HEAD_COLOR, loc, maxw)
            img = draw_line(img, sub, ss, sb[0], False, SUB_COLOR, loc, maxw)
            img.save(f"{out}/{name}_{loc}.png", optimize=True)
        print(name, hs, ss, flush=True)


def main():
    root, out, captions_path = sys.argv[1], sys.argv[2], sys.argv[3]
    only = set(sys.argv[4:]) or None
    render_all(root, out, json.load(open(captions_path, encoding="utf-8")), only)


if __name__ == "__main__":
    main()
