import sys, json
import numpy as np
from PIL import Image, ImageDraw, ImageFont
ROOT = sys.argv[1]; OUT = sys.argv[2]
SRC = f"{ROOT}/store/screenshots/v030"
# name: (english head, english sub, measured head box (top,x0,x1), measured sub box, clear band)
SHOTS = {
 "tablet_1": ("Mirror your Mac to Android", "Wireless second screen over Wi-Fi", (100,820,1740), (187,988,1570), (60,240)),
 "tablet_2": ("AirPlay receiver. No ads.", "Works with Mac, iPhone and iPad", (99,864,1691), (187,995,1562), (60,240)),
 "tablet_3": ("One-time Pro unlock", "Fit, fill or stretch · H.265 · up to 4K", (98,928,1633), (186,992,1570), (60,240)),
 "phone_1": ("AirPlay receiver. No ads.", "Mirror your Mac, iPhone or iPad", (118,43,1031), (223,217,863), (80,295)),
 "phone_2": ("One-time Pro unlock", "No subscription. Up to 4K · 60 fps", (117,119,962), (223,194,887), (80,295)),
 "phone_3": ("Your screen, your rules", "Optional PIN and device approval", (119,69,1008), (222,197,881), (80,295)),
}
T = json.load(open(sys.argv[3]))

def font(size, bold, cjk):
    if cjk:
        return ImageFont.truetype(f"/System/Library/Fonts/ヒラギノ角ゴシック W{6 if bold else 3}.ttc", size)
    f = ImageFont.truetype("/System/Library/Fonts/SFNS.ttf", size)
    f.set_variation_by_name("Bold" if bold else "Regular")
    return f

def calibrate(text, width, bold):
    lo, hi = 10, 200
    while lo < hi:
        m = (lo + hi + 1) // 2
        w = font(m, bold, False).getbbox(text)[2] - font(m, bold, False).getbbox(text)[0]
        if w <= width: lo = m
        else: hi = m - 1
    return lo

def clear(img, band):
    a = np.asarray(img).astype(float).copy()
    H, W, _ = a.shape
    y0, y1 = band
    xs = np.linspace(0, 1, W)[:, None]
    for y in range(y0, y1):
        l = a[y, 4]; r = a[y, W - 5]
        a[y] = l * (1 - xs) + r * xs
    return Image.fromarray(a.clip(0, 255).astype(np.uint8))

def draw_line(img, text, size, top, bold, color, cjk, maxw):
    d = ImageDraw.Draw(img)
    if cjk: size = int(size * 0.85)
    f = font(size, bold, cjk)
    eng_top = font(size, bold, False).getbbox("Ag", anchor="ls")[1]  # cap top vs baseline, from Latin
    base = top - eng_top
    while d.textlength(text, font=f) > maxw and size > 10:
        size -= 2; f = font(size, bold, cjk)
    d.text((img.width / 2, base), text, font=f, fill=color, anchor="ms")

for name, (eh, es, hb, sb, band) in SHOTS.items():
    src = Image.open(f"{SRC}/{name}.png").convert("RGB")
    W = src.width
    hs = calibrate(eh, hb[2] - hb[1] + 1, True)
    ss = calibrate(es, sb[2] - sb[1] + 1, False)
    maxw = W - (240 if W > 2000 else 60)
    for loc, caps in {"en-US": {name: [eh, es]}, **T}.items():
        head, sub = caps[name]
        img = clear(src, band)
        cjk = loc == "ja-JP"
        draw_line(img, head, hs, hb[0], True, (255, 255, 255), cjk, maxw)
        draw_line(img, sub, ss, sb[0], False, (205, 208, 238), cjk, maxw)
        img.save(f"{OUT}/{name}_{loc}.png", optimize=True)
    print(name, hs, ss)
