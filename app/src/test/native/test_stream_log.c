/* Host tests for the mirror-session INFO line formatters (raop_stream_log.h). */
#include "check.h"
#include "raop_stream_log.h"

int main(void)
{
    char buf[200];

    /* stream size line */
    raop_format_stream_size(buf, sizeof(buf), 1048.0f, 468.0f, 1048.0f, 468.0f);
    CHECK_STR(buf, "mirror stream size: encoded 1048x468 (source 1048x468)");
    raop_format_stream_size(buf, sizeof(buf), 1170.0f, 2532.0f, 1179.0f, 2556.0f);
    CHECK_STR(buf, "mirror stream size: encoded 1170x2532 (source 1179x2556)");

    /* logged once per size, again on change (rotation), not on repeats */
    float lw = -1.0f, lh = -1.0f;
    CHECK(raop_stream_size_changed(&lw, &lh, 1048.0f, 468.0f) == 1);
    CHECK(raop_stream_size_changed(&lw, &lh, 1048.0f, 468.0f) == 0);
    CHECK(raop_stream_size_changed(&lw, &lh, 468.0f, 1048.0f) == 1);
    CHECK(raop_stream_size_changed(&lw, &lh, 468.0f, 1048.0f) == 0);

    /* teardown scope */
    raop_format_teardown(buf, sizeof(buf), 1, 0);
    CHECK_STR(buf, "TEARDOWN request: 96=1 110=0 -> audio stream");
    raop_format_teardown(buf, sizeof(buf), 0, 1);
    CHECK_STR(buf, "TEARDOWN request: 96=0 110=1 -> mirror stream");
    raop_format_teardown(buf, sizeof(buf), 0, 0);
    CHECK_STR(buf, "TEARDOWN request: 96=0 110=0 -> whole session (no stream list)");

    /* mirror thread end reason */
    raop_format_mirror_end(buf, sizeof(buf), "recv_error_payload", 104, 1234UL);
    CHECK_STR(buf, "mirror thread ended: reason=recv_error_payload, errno=104, video packets=1234");
    raop_format_mirror_end(buf, sizeof(buf), NULL, 0, 0UL);
    CHECK_STR(buf, "mirror thread ended: reason=unknown, errno=0, video packets=0");

    /* slow JNI hand-off */
    raop_format_slow_callback(buf, sizeof(buf), "onVideoData", 850L);
    CHECK_STR(buf, "onVideoData took 850 ms on the network thread (stream stalls while it runs)");
    CHECK(RAOP_SLOW_CALLBACK_MS == 100);

    /* truncation is safe */
    char tiny[8];
    raop_format_teardown(tiny, sizeof(tiny), 1, 1);
    CHECK(strlen(tiny) == 7);

    TEST_MAIN_END("stream_log");
}
