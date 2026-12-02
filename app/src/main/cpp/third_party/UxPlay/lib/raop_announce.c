/*
 * ScreenDock: AirPlay 1 ANNOUNCE (SDP) parsing. See raop_announce.h. GPL-3.0.
 *
 * Example body from macOS Music (AirPlay 1 / RAOP):
 *   v=0
 *   o=iTunes 3413821438 0 IN IP4 192.168.1.2
 *   s=iTunes
 *   c=IN IP4 192.168.1.3
 *   t=0 0
 *   m=audio 0 RTP/AVP 96
 *   a=rtpmap:96 AppleLossless
 *   a=fmtp:96 352 0 16 40 10 14 2 255 0 0 44100
 *   a=fpaeskey:RlBMWQECAQAAAAA8AAAAAOG6...
 *   a=aesiv:VZTaHn4wSJ84Jjzlb94m0Q
 *   a=min-latency:11025
 */
#include "raop_announce.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "sdp.h"

/* The bundled ALAC decoder (and the Kotlin side) is fixed at these parameters. */
#define ALAC_FRAME_LENGTH 352
#define ALAC_BIT_DEPTH 16
#define ALAC_CHANNELS 2
#define ALAC_SAMPLE_RATE 44100

/* "96 352 0 16 40 10 14 2 255 0 0 44100": payload type, then the ALAC magic-cookie fields
 * frameLength, compatibleVersion, bitDepth, pb, mb, kb, numChannels, maxRun, maxFrameBytes,
 * avgBitRate, sampleRate. */
static bool parse_alac_fmtp(const char *fmtp, raop_announce_t *out) {
    if (!fmtp) return false;
    unsigned long v[12] = {0};
    int n = sscanf(fmtp, "%lu %lu %lu %lu %lu %lu %lu %lu %lu %lu %lu %lu",
                   &v[0], &v[1], &v[2], &v[3], &v[4], &v[5], &v[6], &v[7], &v[8], &v[9], &v[10], &v[11]);
    if (n < 12) return false;
    if (v[1] != ALAC_FRAME_LENGTH || v[3] != ALAC_BIT_DEPTH || v[7] != ALAC_CHANNELS ||
        v[11] != ALAC_SAMPLE_RATE) {
        return false;
    }
    out->spf = (unsigned short) v[1];
    out->sample_rate = (unsigned int) v[11];
    return true;
}

raop_announce_result_t raop_announce_parse(const char *body, int len, raop_announce_t *out) {
    if (!body || !out || len <= 0) return RAOP_ANNOUNCE_BAD_SDP;
    memset(out, 0, sizeof(*out));

    sdp_t *sdp = sdp_init(body, len);
    if (!sdp) return RAOP_ANNOUNCE_BAD_SDP;

    raop_announce_result_t result = RAOP_ANNOUNCE_OK;
    const char *rtpmap = sdp_get_rtpmap(sdp);
    if (!rtpmap || !strstr(rtpmap, "AppleLossless")) {
        result = RAOP_ANNOUNCE_UNSUPPORTED;   /* AAC / PCM AirPlay 1 streams are not handled */
    } else if (!parse_alac_fmtp(sdp_get_fmtp(sdp), out)) {
        result = RAOP_ANNOUNCE_UNSUPPORTED;
    } else if (sdp_get_fpaeskey(sdp, out->fpaeskey, sizeof(out->fpaeskey)) != RAOP_ANNOUNCE_FPAESKEY_LEN) {
        result = RAOP_ANNOUNCE_NO_FP_KEY;
    } else if (sdp_get_aesiv(sdp, out->aesiv, sizeof(out->aesiv)) != RAOP_ANNOUNCE_AESIV_LEN) {
        result = RAOP_ANNOUNCE_BAD_IV;
    } else {
        out->ct = 2;
    }
    sdp_destroy(sdp);
    if (result != RAOP_ANNOUNCE_OK) memset(out, 0, sizeof(*out));
    return result;
}

const char *raop_announce_result_str(raop_announce_result_t r) {
    switch (r) {
    case RAOP_ANNOUNCE_OK: return "ok";
    case RAOP_ANNOUNCE_BAD_SDP: return "bad SDP";
    case RAOP_ANNOUNCE_UNSUPPORTED: return "unsupported format (only ALAC 352/16/2/44100)";
    case RAOP_ANNOUNCE_NO_FP_KEY: return "no FairPlay key (fpaeskey)";
    case RAOP_ANNOUNCE_BAD_IV: return "bad aesiv";
    }
    return "?";
}
