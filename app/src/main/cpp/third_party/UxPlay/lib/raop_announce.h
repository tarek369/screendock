/*
 * ScreenDock: AirPlay 1 ANNOUNCE (SDP) parsing, used by macOS Music, which sets up audio the
 * legacy RAOP way (fp-setup v2 -> ANNOUNCE -> SETUP with a Transport header -> RECORD) instead
 * of the AirPlay 2 bplist SETUP. GPL-3.0 (part of ScreenDock).
 */
#ifndef RAOP_ANNOUNCE_H
#define RAOP_ANNOUNCE_H

#include <stdbool.h>
#include <stddef.h>

#define RAOP_ANNOUNCE_FPAESKEY_LEN 72
#define RAOP_ANNOUNCE_AESIV_LEN 16

typedef enum {
    RAOP_ANNOUNCE_OK = 0,
    RAOP_ANNOUNCE_BAD_SDP,        /* empty, oversized or unparsable body */
    RAOP_ANNOUNCE_UNSUPPORTED,    /* codec/format we cannot decode */
    RAOP_ANNOUNCE_NO_FP_KEY,      /* no usable a=fpaeskey (e.g. RSA-only a=rsaaeskey) */
    RAOP_ANNOUNCE_BAD_IV,
} raop_announce_result_t;

typedef struct {
    unsigned char ct;             /* RAOP codec type: 2 = ALAC (only codec accepted) */
    unsigned short spf;           /* samples per frame (ALAC frame length) */
    unsigned int sample_rate;
    unsigned char fpaeskey[RAOP_ANNOUNCE_FPAESKEY_LEN];   /* FairPlay-wrapped AES key */
    unsigned char aesiv[RAOP_ANNOUNCE_AESIV_LEN];
} raop_announce_t;

/* Parses an ANNOUNCE body. Never reads past [len]; [out] is only meaningful on RAOP_ANNOUNCE_OK. */
raop_announce_result_t raop_announce_parse(const char *body, int len, raop_announce_t *out);

const char *raop_announce_result_str(raop_announce_result_t r);

#endif
