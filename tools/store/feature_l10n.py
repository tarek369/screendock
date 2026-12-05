"""Localized Play feature graphics (1024x500 JPEG) from store/feature_graphic.svg.

Swaps the English tagline for the caption json's "feature" entry, shrinking it until it fits
right of the wordmark, and rasterises with rsvg-convert (pango shapes every script).

usage: python3 tools/store/feature_l10n.py <repo root> <out dir> <captions json> [locale ...]
"""
import io
import json
import subprocess
import sys
from xml.sax.saxutils import escape

from PIL import Image

sys.path.insert(0, __file__.rsplit("/", 1)[0])
import svgtext  # noqa: E402

ENGLISH = "AirPlay receiver for Android"
SIZE_ATTR = 'font-size="27" font-weight="400" fill="#A7B0C0">'
TAGLINE_X = 524
RIGHT_MARGIN = 40
WIDTH = 1024
MIN_SIZE = 14
JPEG_QUALITY = 92
# RTL paragraph, still left-aligned under the wordmark: in RTL "end" is the left edge
RTL_ATTRS = ' direction="rtl" unicode-bidi="embed" text-anchor="end"'


def rasterise(svg):
    out = subprocess.run(["rsvg-convert", "-f", "png"], input=svg.encode("utf-8"),
                         capture_output=True, check=True).stdout
    return Image.open(io.BytesIO(out)).convert("RGB")


def tagline_width(text, size, rtl):
    """Width of the tagline alone: render it on an otherwise empty canvas."""
    svg = (f'<svg xmlns="http://www.w3.org/2000/svg" width="{WIDTH}" height="500">'
           f'<text x="{TAGLINE_X}" y="330" font-family="Helvetica Neue, Helvetica, Arial, sans-serif" '
           f'font-size="{size}" font-weight="400" fill="#fff"{RTL_ATTRS if rtl else ""}>{escape(text)}</text></svg>')
    out = subprocess.run(["rsvg-convert", "-f", "png"], input=svg.encode("utf-8"),
                         capture_output=True, check=True).stdout
    box = Image.open(io.BytesIO(out)).getbbox()
    return 0 if box is None else box[2] - TAGLINE_X


def render(template, text, rtl):
    size = 27
    while tagline_width(text, size, rtl) > WIDTH - TAGLINE_X - RIGHT_MARGIN and size > MIN_SIZE:
        size -= 1
    svg = template.replace(f"{SIZE_ATTR}{ENGLISH}<",
                           f'font-size="{size}" font-weight="400" fill="#A7B0C0"{RTL_ATTRS if rtl else ""}>{escape(text)}<')
    if svg == template and text != ENGLISH:
        raise SystemExit("feature_graphic.svg tagline changed; update ENGLISH/SIZE_ATTR")
    return rasterise(svg)


def main():
    root, out, captions_path = sys.argv[1], sys.argv[2], sys.argv[3]
    only = set(sys.argv[4:]) or None
    template = open(f"{root}/store/feature_graphic.svg", encoding="utf-8").read()
    for loc, caps in json.load(open(captions_path, encoding="utf-8")).items():
        if (only and loc not in only) or "feature" not in caps:
            continue
        render(template, caps["feature"][0], svgtext.is_rtl(loc)).save(f"{out}/feature_graphic_{loc}.jpg", quality=JPEG_QUALITY)
        print(loc, flush=True)


if __name__ == "__main__":
    main()
