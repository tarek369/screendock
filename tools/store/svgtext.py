"""Draw one centred caption line on a PIL image through rsvg-convert (pango).

Pango shapes every script (Arabic, Hebrew, Indic, Khmer, Ethiopic, CJK...), falls back to a
system font per script, and keeps Latin words such as "AirPlay" in the system font. PIL alone
cannot do the fallback, so non-Latin captions would render as boxes.
"""
import io
import subprocess
from xml.sax.saxutils import escape

from PIL import Image

FAMILY = "System Font"
RTL_LANGS = ("ar", "fa", "iw", "he", "ur")
MIN_SIZE = 10
# pango sets the system font looser than the PIL-drawn English captions (measured per gap, in em)
TRACKING_BOLD, TRACKING_REGULAR = -0.031, -0.039
SIMPLE_SCRIPT_END = 0x0530  # Latin, Greek, Cyrillic: safe to track; joined scripts are not
SAFE_SYMBOLS = "·–—’‘“”…"


def is_rtl(locale):
    return locale.split("-")[0] in RTL_LANGS


def _tracking(text, bold):
    if any(ord(c) >= SIMPLE_SCRIPT_END and c not in SAFE_SYMBOLS for c in text):
        return 0.0
    return TRACKING_BOLD if bold else TRACKING_REGULAR


def _render(text, size, bold, color, rtl, width, height, baseline):
    attrs = ' direction="rtl" unicode-bidi="embed"' if rtl else ""
    spacing = _tracking(text, bold)
    if spacing:
        attrs += f' letter-spacing="{spacing * size:.2f}"'
    svg = (
        f'<svg xmlns="http://www.w3.org/2000/svg" width="{width}" height="{height}">'
        f'<text x="{width / 2}" y="{baseline}" text-anchor="middle" font-family="{FAMILY}" '
        f'font-weight="{700 if bold else 400}" font-size="{size}" '
        f'fill="rgb{tuple(color)}"{attrs}>{escape(text)}</text></svg>'
    )
    out = subprocess.run(["rsvg-convert", "-f", "png"], input=svg.encode("utf-8"),
                         capture_output=True, check=True).stdout
    return Image.open(io.BytesIO(out)).convert("RGBA")


def draw(img, text, size, baseline, bold, color, maxw, rtl=False):
    """Draw text centred at the image's middle with its baseline at `baseline`; shrinks to `maxw`."""
    while True:
        layer = _render(text, size, bold, color, rtl, img.width, img.height, baseline)
        box = layer.getbbox()
        if box is None or box[2] - box[0] <= maxw or size <= MIN_SIZE:
            break
        size -= 2
    base = img.convert("RGBA")
    base.alpha_composite(layer)
    return base.convert("RGB"), size
