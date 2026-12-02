/* Host tests for AirPlay 1 ANNOUNCE parsing (macOS Music): sdp.c + raop_announce.c + base64. */
#include "check.h"
#include "raop_announce.h"
#include "crypto.h"

#include <openssl/evp.h>

/* base64 without '=' padding, as Apple sends it */
static void b64(const unsigned char *in, int len, char *out) {
    int n = EVP_EncodeBlock((unsigned char *) out, in, len);
    while (n > 0 && out[n - 1] == '=') out[--n] = '\0';
}

static int build_sdp(char *buf, size_t cap, const char *rtpmap, const char *fmtp,
                     const char *fpkey, const char *iv, const char *eol) {
    return snprintf(buf, cap,
        "v=0%so=iTunes 3413821438 0 IN IP4 192.168.1.2%ss=iTunes%sc=IN IP4 192.168.1.3%st=0 0%s"
        "m=audio 0 RTP/AVP 96%sa=rtpmap:%s%sa=fmtp:%s%sa=fpaeskey:%s%sa=aesiv:%s%sa=min-latency:11025%s",
        eol, eol, eol, eol, eol, eol, rtpmap, eol, fmtp, eol, fpkey, eol, iv, eol, eol);
}

int main(void) {
    unsigned char key[RAOP_ANNOUNCE_FPAESKEY_LEN], iv[RAOP_ANNOUNCE_AESIV_LEN];
    for (int i = 0; i < (int) sizeof(key); i++) key[i] = (unsigned char) (i * 7 + 1);
    for (int i = 0; i < (int) sizeof(iv); i++) iv[i] = (unsigned char) (0xF0 - i);
    char k64[128], iv64[40];
    b64(key, sizeof(key), k64);
    b64(iv, sizeof(iv), iv64);
    const char *ALAC = "96 AppleLossless";
    const char *FMTP = "96 352 0 16 40 10 14 2 255 0 0 44100";
    char sdp[2048];
    raop_announce_t a;

    /* valid, CRLF and LF line endings */
    const char *eols[] = { "\r\n", "\n" };
    for (int e = 0; e < 2; e++) {
        int n = build_sdp(sdp, sizeof(sdp), ALAC, FMTP, k64, iv64, eols[e]);
        CHECK(raop_announce_parse(sdp, n, &a) == RAOP_ANNOUNCE_OK);
        CHECK(a.ct == 2 && a.spf == 352 && a.sample_rate == 44100);
        CHECK(memcmp(a.fpaeskey, key, sizeof(key)) == 0);
        CHECK(memcmp(a.aesiv, iv, sizeof(iv)) == 0);
    }

    /* standard '='-padded base64 is accepted too */
    {
        char k64p[128], iv64p[40];
        EVP_EncodeBlock((unsigned char *) k64p, key, sizeof(key));
        EVP_EncodeBlock((unsigned char *) iv64p, iv, sizeof(iv));
        int n = build_sdp(sdp, sizeof(sdp), ALAC, FMTP, k64p, iv64p, "\r\n");
        CHECK(raop_announce_parse(sdp, n, &a) == RAOP_ANNOUNCE_OK);
        CHECK(memcmp(a.aesiv, iv, sizeof(iv)) == 0);
    }

    /* unsupported formats */
    int n = build_sdp(sdp, sizeof(sdp), "96 mpeg4-generic/44100/2", FMTP, k64, iv64, "\r\n");
    CHECK(raop_announce_parse(sdp, n, &a) == RAOP_ANNOUNCE_UNSUPPORTED);
    n = build_sdp(sdp, sizeof(sdp), ALAC, "96 4096 0 16 40 10 14 2 255 0 0 44100", k64, iv64, "\r\n");
    CHECK(raop_announce_parse(sdp, n, &a) == RAOP_ANNOUNCE_UNSUPPORTED);
    n = build_sdp(sdp, sizeof(sdp), ALAC, "96 352 0 24 40 10 14 2 255 0 0 96000", k64, iv64, "\r\n");
    CHECK(raop_announce_parse(sdp, n, &a) == RAOP_ANNOUNCE_UNSUPPORTED);
    n = build_sdp(sdp, sizeof(sdp), ALAC, "96 352", k64, iv64, "\r\n");
    CHECK(raop_announce_parse(sdp, n, &a) == RAOP_ANNOUNCE_UNSUPPORTED);

    /* key / iv problems */
    char short64[64];
    b64(key, 40, short64);
    n = build_sdp(sdp, sizeof(sdp), ALAC, FMTP, short64, iv64, "\r\n");
    CHECK(raop_announce_parse(sdp, n, &a) == RAOP_ANNOUNCE_NO_FP_KEY);
    n = build_sdp(sdp, sizeof(sdp), ALAC, FMTP, "!!!not-base64!!!", iv64, "\r\n");
    CHECK(raop_announce_parse(sdp, n, &a) == RAOP_ANNOUNCE_NO_FP_KEY);
    n = build_sdp(sdp, sizeof(sdp), ALAC, FMTP, k64, "AAAA", "\r\n");
    CHECK(raop_announce_parse(sdp, n, &a) == RAOP_ANNOUNCE_BAD_IV);
    {
        /* RSA-only announce (AirPort-style a=rsaaeskey): no FairPlay key */
        const char *rsa = "v=0\r\nm=audio 0 RTP/AVP 96\r\na=rtpmap:96 AppleLossless\r\n"
                          "a=fmtp:96 352 0 16 40 10 14 2 255 0 0 44100\r\na=rsaaeskey:AAAA\r\na=aesiv:AAAA\r\n";
        CHECK(raop_announce_parse(rsa, (int) strlen(rsa), &a) == RAOP_ANNOUNCE_NO_FP_KEY);
    }
    /* a huge base64 value must be rejected, not overflow */
    {
        static char big[8192];
        memset(big, 'A', sizeof(big) - 1);
        big[sizeof(big) - 1] = '\0';
        static char bigsdp[16384];
        n = build_sdp(bigsdp, sizeof(bigsdp), ALAC, FMTP, big, iv64, "\r\n");
        CHECK(raop_announce_parse(bigsdp, n, &a) == RAOP_ANNOUNCE_NO_FP_KEY);
    }

    /* empty / garbage / oversized bodies */
    CHECK(raop_announce_parse(NULL, 10, &a) == RAOP_ANNOUNCE_BAD_SDP);
    CHECK(raop_announce_parse("", 0, &a) == RAOP_ANNOUNCE_BAD_SDP);
    CHECK(raop_announce_parse("x", -5, &a) == RAOP_ANNOUNCE_BAD_SDP);
    {
        static char huge[20000];
        memset(huge, 'a', sizeof(huge));
        CHECK(raop_announce_parse(huge, (int) sizeof(huge), &a) == RAOP_ANNOUNCE_BAD_SDP);
    }

    /* fuzz: random bytes and truncations of a valid body never crash */
    n = build_sdp(sdp, sizeof(sdp), ALAC, FMTP, k64, iv64, "\r\n");
    for (int cut = 0; cut <= n; cut++) (void) raop_announce_parse(sdp, cut, &a);
    char junk[512];
    for (int i = 0; i < 3000; i++) {
        int len = (int) (rnd() % sizeof(junk));
        for (int j = 0; j < len; j++) junk[j] = (char) (rnd() & 0xff);
        if (len > 4 && (rnd() & 1)) memcpy(junk, "a=fpaeskey:", 11 < len ? 11 : len);
        (void) raop_announce_parse(junk, len, &a);
    }
    CHECK(1);

    TEST_MAIN_END("raop_announce");
}
