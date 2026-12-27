/*
 * Pure text formatting for the INFO lines that say what a mirror session did: stream size,
 * which TEARDOWN arrived, and why the mirror thread ended. Header-only and free of any
 * networking, so it is unit-tested on the host (app/src/test/native/test_stream_log.c).
 *
 * A support case ("iPhone connects, then drops", Galaxy A03s) could not be told apart from
 * an app crash because none of this reached the log at a visible level.
 */
#ifndef RAOP_STREAM_LOG_H
#define RAOP_STREAM_LOG_H

#include <stdio.h>
#include <stddef.h>
#include <math.h>

/* True (and remembers the size) when a stream-size report differs from the last one logged. */
static inline int
raop_stream_size_changed(float *last_w, float *last_h, float w, float h)
{
    if (*last_w == w && *last_h == h) return 0;
    *last_w = w;
    *last_h = h;
    return 1;
}

/* "mirror stream size: encoded 1048x468 (source 1048x468)". Sizes are whole pixels sent as floats. */
static inline int
raop_format_stream_size(char *buf, size_t n, float width, float height, float source_w, float source_h)
{
    return snprintf(buf, n, "mirror stream size: encoded %dx%d (source %dx%d)",
                    (int) lroundf(width), (int) lroundf(height),
                    (int) lroundf(source_w), (int) lroundf(source_h));
}

/* What a TEARDOWN request ends: only audio, only the mirror video, or the whole session. */
static inline int
raop_format_teardown(char *buf, size_t n, int teardown_96, int teardown_110)
{
    const char *scope = teardown_96 ? "audio stream" : (teardown_110 ? "mirror stream" : "whole session (no stream list)");
    return snprintf(buf, n, "TEARDOWN request: 96=%d 110=%d -> %s", teardown_96 ? 1 : 0, teardown_110 ? 1 : 0, scope);
}

/* "mirror thread ended: reason=peer_closed_payload, errno=0, frames=1234". */
static inline int
raop_format_mirror_end(char *buf, size_t n, const char *reason, int err, unsigned long frames)
{
    return snprintf(buf, n, "mirror thread ended: reason=%s, errno=%d, video packets=%lu",
                    reason ? reason : "unknown", err, frames);
}

/* A JNI hand-off to Kotlin that took this long is reported (the sender's TCP stream backs up behind it). */
#define RAOP_SLOW_CALLBACK_MS 100

static inline int
raop_format_slow_callback(char *buf, size_t n, const char *what, long ms)
{
    return snprintf(buf, n, "%s took %ld ms on the network thread (stream stalls while it runs)", what, ms);
}

#endif /* RAOP_STREAM_LOG_H */
