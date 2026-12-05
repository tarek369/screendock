#!/bin/bash
# Render every localized store graphic for the given locales, 8 at a time.
# usage: PY=<python with numpy+Pillow> tools/store/render_l10n.sh <captions json> <out dir> <locale ...>
set -u
CAPS=$1; OUT=$2; shift 2
DIR=$(dirname "$0")
PY=${PY:-python3}
PARALLEL=8
mkdir -p "$OUT"
one() {
  "$PY" "$DIR/caption_l10n.py" . "$OUT" "$CAPS" "$1" >/dev/null &&
  "$PY" "$DIR/tv_frames.py" . "$OUT" "$CAPS" "$1" >/dev/null &&
  "$PY" "$DIR/feature_l10n.py" . "$OUT" "$CAPS" "$1" >/dev/null &&
  echo "ok $1" || echo "FAIL $1"
}
for loc in "$@"; do
  one "$loc" &
  while [ "$(jobs -r | wc -l)" -ge "$PARALLEL" ]; do sleep 1; done
done
wait
