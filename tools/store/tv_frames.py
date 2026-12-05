"""Frame the Android TV screenshots like the phone/tablet ones: purple gradient, headline,
subline, and the screenshot inside a TV (bezel + stand). One PNG per screenshot and locale.

usage: python3 tools/store/tv_frames.py <repo root> <out dir> <captions json> [locale ...]
"""
import json
import sys

import numpy as np
from PIL import Image, ImageDraw, ImageFilter

sys.path.insert(0, __file__.rsplit("/", 1)[0])
import svgtext  # noqa: E402

W, H = 1920, 1080
SCREEN_W, SCREEN_H = 1280, 720
SCREEN_TOP = 228
BEZEL = 16
RADIUS = 18
TOP_LEFT, TOP_RIGHT = (38, 41, 94), (57, 35, 91)
MID, BOTTOM = (15, 14, 31), (3, 4, 5)
HEAD_COLOR = (255, 255, 255)
SUB_COLOR = (178, 182, 242)
RIM_COLOR = (124, 132, 232)
BEZEL_COLOR = (12, 13, 18)
STAND_COLOR = (26, 27, 36)
HEAD_SIZE, SUB_SIZE = 62, 34
HEAD_BASE, SUB_BASE = 112, 172
MAX_TEXT_W = W - 200
CJK_LANGS = ("ja", "zh", "ko")
CJK_SCALE = 0.85
SHOTS = ["tv_1_idle", "tv_2_settings", "tv_3_troubleshooting", "tv_4_onboarding"]


def background():
    x = np.linspace(0, 1, W)[None, :, None]
    y = np.linspace(0, 1, H)[:, None, None]
    top = np.array(TOP_LEFT) * (1 - x) + np.array(TOP_RIGHT) * x
    mid = np.broadcast_to(np.array(MID, float), top.shape)
    bottom = np.broadcast_to(np.array(BOTTOM, float), top.shape)
    upper = top * (1 - np.clip(y / 0.5, 0, 1)) + mid * np.clip(y / 0.5, 0, 1)
    t = np.clip((y - 0.5) / 0.5, 0, 1)
    img = np.where(y < 0.5, upper, mid * (1 - t) + bottom * t)
    return Image.fromarray(img.clip(0, 255).astype(np.uint8))


def draw_text(img, text, size, base, bold, color, locale):
    if locale.split("-")[0] in CJK_LANGS:
        size = int(size * CJK_SCALE)
    img, _ = svgtext.draw(img, text, size, base, bold, color, MAX_TEXT_W, svgtext.is_rtl(locale))
    return img


def draw_tv(img, shot):
    x0 = (W - SCREEN_W) // 2
    y0 = SCREEN_TOP
    outer = (x0 - BEZEL, y0 - BEZEL, x0 + SCREEN_W + BEZEL, y0 + SCREEN_H + BEZEL)
    # soft shadow under the set
    shadow = Image.new("L", (W, H), 0)
    ImageDraw.Draw(shadow).rounded_rectangle(
        (outer[0] + 20, outer[1] + 40, outer[2] - 20, outer[3] + 50), RADIUS, fill=150)
    img.paste((0, 0, 0), (0, 0), shadow.filter(ImageFilter.GaussianBlur(40)))
    d = ImageDraw.Draw(img)
    # stand: neck + foot
    cx = W // 2
    d.rectangle((cx - 60, outer[3], cx + 60, outer[3] + 34), fill=STAND_COLOR)
    d.rounded_rectangle((cx - 230, outer[3] + 30, cx + 230, outer[3] + 44), 7, fill=STAND_COLOR)
    # bezel with the brand rim (as on the tablet frame)
    d.rounded_rectangle(outer, RADIUS, fill=BEZEL_COLOR, outline=RIM_COLOR, width=3)
    screen = shot.convert("RGB").resize((SCREEN_W, SCREEN_H), Image.LANCZOS)
    mask = Image.new("L", screen.size, 0)
    ImageDraw.Draw(mask).rounded_rectangle((0, 0, SCREEN_W - 1, SCREEN_H - 1), 4, fill=255)
    img.paste(screen, (x0, y0), mask)


def render(src_dir, name, head, sub, locale):
    img = background()
    img = draw_text(img, head, HEAD_SIZE, HEAD_BASE, True, HEAD_COLOR, locale)
    img = draw_text(img, sub, SUB_SIZE, SUB_BASE, False, SUB_COLOR, locale)
    draw_tv(img, Image.open(f"{src_dir}/{name}.png"))
    return img


def main():
    root, out, captions_path = sys.argv[1], sys.argv[2], sys.argv[3]
    captions = json.load(open(captions_path, encoding="utf-8"))
    src = f"{root}/store/screenshots/tv"
    only = set(sys.argv[4:]) or None
    for locale, caps in captions.items():
        if only and locale not in only:
            continue
        for name in SHOTS:
            head, sub = caps[name]
            render(src, name, head, sub, locale).save(f"{out}/{name}_{locale}.png", optimize=True)
            print(f"{name}_{locale}.png")


if __name__ == "__main__":
    main()
