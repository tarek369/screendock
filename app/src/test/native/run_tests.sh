#!/bin/sh
# Host unit tests for the native AirPlay code (plain C, clang, ASan + UBSan).
#   sh app/src/test/native/run_tests.sh
set -eu
HERE="$(cd "$(dirname "$0")" && pwd)"
CPP="$HERE/../../main/cpp"
LIB="$CPP/third_party/UxPlay/lib"
OUT="${TMPDIR:-/tmp}/screendock-native-tests"
CC="${CC:-clang}"
mkdir -p "$OUT"

# android_dmap_parse / android_track_position live in a JNI-dependent file: extract just the pure code.
awk '/^#define AIRPLAY_RTP_RATE/{print} /^#define DMAP_STR_MAX/{p=1} /^static void cb_audio_set_metadata/{p=0} p' \
    "$CPP/android_raop_callbacks.c" > "$OUT/dmap_extract.inc"
[ -s "$OUT/dmap_extract.inc" ] || { echo "could not extract android_dmap_parse" >&2; exit 2; }

# Direct-URL /play hold: extract cb_on_video_wait_ready + android_hls_update_info.
awk '/^#ifndef HLS_WAIT_READY_MS/{p=1} /^static void cb_on_video_scrub/{p=0} p' \
    "$CPP/android_raop_callbacks.c" > "$OUT/wait_extract.inc"
awk '/^void android_hls_update_info/{p=1} /^\/\* ---- audio metadata/{p=0} p' \
    "$CPP/android_raop_callbacks.c" >> "$OUT/wait_extract.inc"
[ -s "$OUT/wait_extract.inc" ] || { echo "could not extract wait_ready" >&2; exit 2; }

FLAGS="-std=c11 -g -O1 -Wall -Wextra -Wno-unused-parameter -Wno-unused-function -fsanitize=address,undefined -fno-sanitize-recover=undefined"
status=0

echo "== hls_playlist + airplay_video store"
$CC $FLAGS -I"$LIB" -I"$HERE" "$HERE/test_hls_playlist.c" "$LIB/hls_playlist.c" "$LIB/airplay_video.c" \
    -lm -o "$OUT/test_hls_playlist"
"$OUT/test_hls_playlist" || status=1

echo "== dmap parser"
$CC $FLAGS -I"$OUT" -I"$HERE" "$HERE/test_dmap.c" -o "$OUT/test_dmap"
"$OUT/test_dmap" || status=1

echo "== direct-URL wait_ready"
$CC $FLAGS -I"$OUT" -I"$HERE" "$HERE/test_wait_ready.c" -lpthread -o "$OUT/test_wait_ready"
"$OUT/test_wait_ready" || status=1

echo "== mirror session INFO-line formatters"
$CC $FLAGS -I"$LIB" -I"$HERE" "$HERE/test_stream_log.c" -lm -o "$OUT/test_stream_log"
"$OUT/test_stream_log" || status=1

echo "== paired-sender registry"
$CC $FLAGS -I"$CPP" -I"$HERE" "$HERE/test_paired_clients.c" "$CPP/paired_clients.c" -lpthread \
    -o "$OUT/test_paired_clients"
"$OUT/test_paired_clients" "$OUT" || status=1

echo "== raop audio RTP buffer + receive loop (incl. loopback UDP)"
case "$(uname -s)" in
    Darwin) PLAT="-include libkern/OSByteOrder.h -Dhtonll=OSSwapHostToBigInt64 -Dntohll=OSSwapBigToHostInt64 -D_DARWIN_C_SOURCE" ;;
    *) PLAT="-D_DEFAULT_SOURCE" ;;
esac
# shellcheck disable=SC2086
$CC -std=c17 -D_POSIX_C_SOURCE=200809L $PLAT -g -O1 -fno-omit-frame-pointer \
    -fsanitize=address,undefined -fno-sanitize-recover=undefined \
    -I"$LIB" "$HERE/test_raop_audio.c" "$LIB/byteutils.c" "$LIB/logger.c" "$LIB/netutils.c" \
    -pthread -lm -o "$OUT/test_raop_audio"
AIRPLAY_TEST_UDP="${AIRPLAY_TEST_UDP:-1}" "$OUT/test_raop_audio" || status=1

echo "== FairPlay v2 /fp-setup (macOS Music) + v2/v3 dispatch (needs host OpenSSL 3)"
OSSL_CFLAGS="$(pkg-config --cflags openssl 2>/dev/null || true)"
OSSL_LIBS="$(pkg-config --libs openssl 2>/dev/null || true)"
if [ -z "$OSSL_LIBS" ] && command -v brew >/dev/null 2>&1 && OSSL="$(brew --prefix openssl@3 2>/dev/null)"; then
    OSSL_CFLAGS="-I$OSSL/include"; OSSL_LIBS="-L$OSSL/lib -lcrypto"
fi
if [ -n "$OSSL_LIBS" ]; then
    # The vendored playfair blob has known signed-shift/overflow UB (modified_md5.c,
    # hand_garble.c); build it with ASan only (no UBSan) so the suite tests our code.
    mkdir -p "$OUT/playfair"
    for f in "$LIB"/playfair/*.c; do
        # shellcheck disable=SC2086
        $CC $FLAGS -fno-sanitize=undefined -w -c "$f" -o "$OUT/playfair/$(basename "$f" .c).o"
    done
    # shellcheck disable=SC2086
    $CC $FLAGS $OSSL_CFLAGS -I"$LIB" -I"$HERE" "$HERE/test_fairplay_v2.c" \
        "$LIB/fairplay_playfair.c" "$OUT"/playfair/*.o $OSSL_LIBS -o "$OUT/test_fairplay_v2"
    "$OUT/test_fairplay_v2" || status=1
    echo "== AirPlay 1 ANNOUNCE / SDP parsing (macOS Music)"
    # shellcheck disable=SC2086
    $CC $FLAGS $OSSL_CFLAGS -I"$LIB" -I"$HERE" "$HERE/test_raop_announce.c" \
        "$LIB/raop_announce.c" "$LIB/sdp.c" "$LIB/airplay_b64.c" $OSSL_LIBS -o "$OUT/test_raop_announce"
    "$OUT/test_raop_announce" || status=1
else
    echo "SKIP: host OpenSSL not found (pkg-config openssl / brew openssl@3)"
fi

echo "== oboe timeline buffer (header-only; no Oboe needed)"
${CXX:-clang++} -std=c++17 -g -O1 -Wall -Wextra -fsanitize=address,undefined -fno-sanitize-recover=undefined \
    -I"$CPP" -I"$HERE" "$HERE/test_timeline_buffer.cpp" -o "$OUT/test_timeline_buffer"
"$OUT/test_timeline_buffer" || status=1

exit $status
