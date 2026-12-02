/* ScreenDock: base64 decoder for SDP keys (ANNOUNCE). Declared in crypto.h. */
#include <stdint.h>
#include <string.h>

#include <openssl/crypto.h>
#include <openssl/evp.h>

#include "crypto.h"

/* adapted from FDH2/UxPlay e791342 (GPL-3.0): base64 decode for SDP keys (ANNOUNCE) */
#define AIRPLAY_B64_MAX_PADDED 256U
#define AIRPLAY_B64_MAX_DECODED ((AIRPLAY_B64_MAX_PADDED / 4U) * 3U)

int airplay_b64_decode(const char *b64_in, unsigned char *out, size_t out_cap) {
    if (!b64_in || !out) return -1;

    /* Strip trailing whitespace/newlines */
    size_t len = strcspn(b64_in, "\r\n \t");
    if (len == 0) return -1;

    /* Calculate required '=' padding (0, 1, or 2 bytes) */
    size_t pad = (4 - (len % 4)) % 4;
    if (pad == 3) return -1; /* Invalid Base64 length */

    size_t padded_len = len + pad;
    if (padded_len >= AIRPLAY_B64_MAX_PADDED) return -1;

    char padded[AIRPLAY_B64_MAX_PADDED];
    uint8_t scratch[AIRPLAY_B64_MAX_DECODED];

    memcpy(padded, b64_in, len);
    memset(padded + len, '=', pad);
    padded[padded_len] = '\0';

    int decoded_len = EVP_DecodeBlock(scratch, (const unsigned char *)padded, (int)padded_len);
    if (decoded_len < (int)pad) {
        OPENSSL_cleanse(scratch, sizeof(scratch));
        return -1;
    }
    /* EVP_DecodeBlock counts '=' padding as zero bytes; drop them (input may already carry '=') */
    int actual_len = decoded_len;
    size_t eq = 0;
    while (eq < len && eq < 2 && b64_in[len - 1 - eq] == '=') eq++;
    actual_len -= (int)(pad + eq);
    if (actual_len < 0 || (size_t)actual_len > out_cap) {
        OPENSSL_cleanse(scratch, sizeof(scratch));
        return -1;
    }

    memcpy(out, scratch, (size_t)actual_len);
    OPENSSL_cleanse(scratch, sizeof(scratch));
    return actual_len;
}
