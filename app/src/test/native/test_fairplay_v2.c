/* Host tests for the FairPlay v2 (FPLY version 2, macOS Music) /fp-setup path and
 * the fairplay_playfair.c v2/v3 dispatch (FDH2/UxPlay 6ab8bf6 port).
 *
 * fairplay_v2.c is #included so the test can act as the sender with its static
 * SAP cipher. NOTE: the handshake/key round trip below is self-consistent only;
 * interop with a real macOS Music sender still needs on-device validation. */
#include "check.h"
#include "fairplay_v2/fairplay_v2.c"
#include "fairplay.h"

/* Exact 16-byte /fp-setup body observed from macOS 27 Music */
static const uint8_t MUSIC_SETUP[16] = {
    0x46, 0x50, 0x4c, 0x59, 0x02, 0x01, 0x01, 0x00, 0x00, 0x00, 0x00, 0x04, 0x02, 0x00, 0x02, 0xbb
};

static int
aes_ecb_encrypt(const uint8_t key[16], const uint8_t in[16], uint8_t out[16])
{
    EVP_CIPHER_CTX *c = EVP_CIPHER_CTX_new();
    int n = 0, f = 0;
    int ok = c && EVP_EncryptInit_ex(c, EVP_aes_128_ecb(), NULL, key, NULL) == 1 &&
             EVP_CIPHER_CTX_set_padding(c, 0) == 1 && EVP_EncryptUpdate(c, out, &n, in, 16) == 1 &&
             EVP_EncryptFinal_ex(c, out + n, &f) == 1 && n == 16;
    EVP_CIPHER_CTX_free(c);
    return ok;
}

/* Sender side: build the 164-byte handshake from the receiver's setup reply. */
static int
build_handshake(const uint8_t reply[142], const uint8_t sender_sap[128], uint8_t req[164])
{
    uint8_t receiver_sap[128], confirm[20];
    uint8_t mode = reply[13];
    if (fairplay_v2_decrypt_sap(mode, reply + 14, receiver_sap) != FAIRPLAY_V2_OK) return 0;
    memset(req, 0, 164);
    record_header(req, 3, 152);
    req[12] = mode;
    req[13] = 0x8f; req[14] = 0x1a; req[15] = 0x9c;
    if (fairplay_v2_encrypt_sap(mode, sender_sap, req + 16) != FAIRPLAY_V2_OK) return 0;
    if (confirmation(sender_sap, receiver_sap, confirm) != FAIRPLAY_V2_OK) return 0;
    memcpy(req + 144, confirm, 20);
    return 1;
}

/* Sender side: wrap a 16-byte media key into the 72-byte ekey record. */
static int
build_ekey(const uint8_t sender_sap[128], const uint8_t receiver_sap[128], const uint8_t key[16], uint8_t ekey[72])
{
    uint8_t wrap[16], mac[20], block[16], auth[52], tag[20];
    unsigned taglen = 0;
    memset(ekey, 0, 72);
    memcpy(ekey, "FPLY\x01\x02\x01\x00", 8);
    store_be32(ekey + 8, 60);
    store_be32(ekey + 12, 0);
    for (int i = 0; i < 16; i++) ekey[16 + i] = (uint8_t) (0xa0 + i);
    store_be32(ekey + 32, 16);
    if (derive_wrapping_key(sender_sap, receiver_sap, wrap) != FAIRPLAY_V2_OK) return 0;
    for (int i = 0; i < 16; i++) block[i] = key[i] ^ ekey[16 + i];
    if (!aes_ecb_encrypt(wrap, block, ekey + 56)) return 0;
    if (derive_mac_key(sender_sap, receiver_sap, mac) != FAIRPLAY_V2_OK) return 0;
    memcpy(auth, ekey, 36);
    memcpy(auth + 36, key, 16);
    if (!HMAC(EVP_sha1(), mac, sizeof(mac), auth, sizeof(auth), tag, &taglen) || taglen != 20) return 0;
    memcpy(ekey + 36, tag, 20);
    return 1;
}

static void
test_sap_cipher_roundtrip(void)
{
    uint8_t plain[128], enc[128], back[128];
    for (int i = 0; i < 128; i++) plain[i] = (uint8_t) rnd();
    for (uint8_t mode = 0; mode < 4; mode++) {
        CHECK(fairplay_v2_encrypt_sap(mode, plain, enc) == FAIRPLAY_V2_OK);
        CHECK(fairplay_v2_decrypt_sap(mode, enc, back) == FAIRPLAY_V2_OK);
        CHECK(memcmp(plain, back, 128) == 0);
    }
    CHECK(fairplay_v2_encrypt_sap(4, plain, enc) == FAIRPLAY_V2_INVALID);
    CHECK(fairplay_v2_decrypt_sap(0xff, enc, back) == FAIRPLAY_V2_INVALID);
}

static void
test_music_setup_and_key(void)
{
    fairplay_v2_t *fp = fairplay_v2_init();
    CHECK(fp != NULL);
    if (!fp) return;
    uint8_t reply[142];
    CHECK(fairplay_v2_setup(fp, MUSIC_SETUP, reply) == FAIRPLAY_V2_OK);
    /* FPLY v2 type-2 record, 130-byte payload, mode echoed */
    static const uint8_t hdr[14] = { 'F','P','L','Y', 2, 1, 2, 0, 0, 0, 0, 130, 2, 2 };
    CHECK(memcmp(reply, hdr, sizeof(hdr)) == 0);

    /* receiver SAP decrypts to the [0,1,random...] layout */
    uint8_t receiver_sap[128];
    CHECK(fairplay_v2_decrypt_sap(2, reply + 14, receiver_sap) == FAIRPLAY_V2_OK);
    CHECK(memcmp(receiver_sap, fp->receiver_sap, 128) == 0);

    /* key before handshake is refused */
    uint8_t ekey[72] = {0}, key_out[16];
    CHECK(fairplay_v2_decrypt_key(fp, ekey, key_out) == FAIRPLAY_V2_INVALID);

    uint8_t sender_sap[128];
    for (int i = 0; i < 128; i++) sender_sap[i] = (uint8_t) rnd();
    uint8_t hs[164], hs_reply[32];
    CHECK(build_handshake(reply, sender_sap, hs));

    /* tampered confirmation is rejected */
    uint8_t bad[164];
    memcpy(bad, hs, sizeof(bad));
    bad[150] ^= 1;
    CHECK(fairplay_v2_handshake(fp, bad, hs_reply) == FAIRPLAY_V2_INVALID);
    /* wrong mode / magic rejected */
    memcpy(bad, hs, sizeof(bad)); bad[12] = 1;
    CHECK(fairplay_v2_handshake(fp, bad, hs_reply) == FAIRPLAY_V2_INVALID);
    memcpy(bad, hs, sizeof(bad)); bad[13] = 0;
    CHECK(fairplay_v2_handshake(fp, bad, hs_reply) == FAIRPLAY_V2_INVALID);

    CHECK(fairplay_v2_handshake(fp, hs, hs_reply) == FAIRPLAY_V2_OK);
    static const uint8_t hs_hdr[12] = { 'F','P','L','Y', 2, 1, 4, 0, 0, 0, 0, 20 };
    CHECK(memcmp(hs_reply, hs_hdr, 12) == 0);
    CHECK(memcmp(hs_reply + 12, hs + 144, 20) == 0);

    uint8_t key[16];
    for (int i = 0; i < 16; i++) key[i] = (uint8_t) (0x10 * i + 3);
    CHECK(build_ekey(sender_sap, receiver_sap, key, ekey));
    CHECK(fairplay_v2_decrypt_key(fp, ekey, key_out) == FAIRPLAY_V2_OK);
    CHECK(memcmp(key, key_out, 16) == 0);

    /* tampered MAC / wrong header / wrong lengths refused and output zeroed */
    uint8_t ek2[72];
    memcpy(ek2, ekey, 72); ek2[40] ^= 0x80;
    CHECK(fairplay_v2_decrypt_key(fp, ek2, key_out) == FAIRPLAY_V2_INVALID);
    uint8_t zero[16] = {0};
    CHECK(memcmp(key_out, zero, 16) == 0);
    memcpy(ek2, ekey, 72); ek2[4] = 2;
    CHECK(fairplay_v2_decrypt_key(fp, ek2, key_out) == FAIRPLAY_V2_INVALID);
    memcpy(ek2, ekey, 72); ek2[35] = 17;
    CHECK(fairplay_v2_decrypt_key(fp, ek2, key_out) == FAIRPLAY_V2_INVALID);
    fairplay_v2_destroy(fp);
}

static void
test_setup_rejects_malformed(void)
{
    fairplay_v2_t *fp = fairplay_v2_init();
    uint8_t req[16], reply[142];
    for (int field = 0; field < 16; field++) {
        if (field >= 8 && field <= 10) continue;   /* covered by the be32 length below */
        memcpy(req, MUSIC_SETUP, 16);
        req[field] ^= 0x40;
        CHECK(fairplay_v2_setup(fp, req, reply) == FAIRPLAY_V2_INVALID);
    }
    memcpy(req, MUSIC_SETUP, 16); req[14] = 4;
    CHECK(fairplay_v2_setup(fp, req, reply) == FAIRPLAY_V2_INVALID);
    /* handshake without a setup is refused */
    uint8_t hs[164] = {0}, out[32];
    CHECK(fairplay_v2_handshake(fp, hs, out) == FAIRPLAY_V2_INVALID);
    /* random fuzz never crashes (ASan/UBSan) and is refused */
    for (int iter = 0; iter < 2000; iter++) {
        for (int i = 0; i < 164; i++) hs[i] = (uint8_t) rnd();
        memcpy(req, hs, 16);
        (void) fairplay_v2_setup(fp, req, reply);
        CHECK(fairplay_v2_handshake(fp, hs, out) != FAIRPLAY_V2_OK);
    }
    fairplay_v2_destroy(fp);
}

static void
test_playfair_dispatch(void)
{
    fairplay_t *fp = fairplay_init(NULL);
    CHECK(fp != NULL);
    if (!fp) return;
    uint8_t reply[142], hs_reply[32], ekey[72] = {0}, key[16];

    /* v2 (Music) is accepted by the dispatcher */
    CHECK(fairplay_setup(fp, MUSIC_SETUP, reply) == 0);
    CHECK(reply[4] == 2 && reply[6] == 2);
    /* key before the v2 handshake fails cleanly */
    CHECK(fairplay_decrypt(fp, ekey, key) != 0);

    /* v1 / unknown versions refused */
    uint8_t req[16];
    memcpy(req, MUSIC_SETUP, 16); req[4] = 1;
    CHECK(fairplay_setup(fp, req, reply) == -1);

    /* v3: valid modes 0..3, out-of-range mode (indexes reply_message[4]) refused */
    static const uint8_t V3[16] = { 'F','P','L','Y', 3, 1, 1, 0, 0, 0, 0, 4, 2, 0, 0, 0xbb };
    for (uint8_t mode = 0; mode < 4; mode++) {
        memcpy(req, V3, 16); req[14] = mode;
        CHECK(fairplay_setup(fp, req, reply) == 0);
        CHECK(reply[4] == 3 && reply[13] == mode);
    }
    memcpy(req, V3, 16); req[14] = 4;
    CHECK(fairplay_setup(fp, req, reply) == -1);
    memcpy(req, V3, 16); req[14] = 0xff;
    CHECK(fairplay_setup(fp, req, reply) == -1);

    /* v3 happy path (what every current iOS/macOS mirroring sender uses):
     * setup -> handshake echoes the 20-byte tail -> playfair key decrypt runs */
    uint8_t ok_hs[164] = { 'F','P','L','Y', 3, 1, 3, 0, 0, 0, 0, 152, 1 };
    for (int i = 13; i < 164; i++) ok_hs[i] = (uint8_t) rnd();
    memcpy(req, V3, 16); req[14] = 1;
    CHECK(fairplay_setup(fp, req, reply) == 0);
    CHECK(fairplay_handshake(fp, ok_hs, hs_reply) == 0);
    CHECK(memcmp(hs_reply, "FPLY\x03\x01\x04\x00\x00\x00\x00\x14", 12) == 0);
    CHECK(memcmp(hs_reply + 12, ok_hs + 144, 20) == 0);
    memcpy(ekey, "FPLY\x01\x02\x01\x00\x00\x00\x00\x3c\x00\x00\x00\x00", 16);
    CHECK(fairplay_decrypt(fp, ekey, key) == 0);

    /* v3 handshake: out-of-range mode refused, decrypt refused afterwards */
    uint8_t hs[164] = { 'F','P','L','Y', 3, 1, 3, 0, 0, 0, 0, 152, 7 };
    CHECK(fairplay_handshake(fp, hs, hs_reply) == -1);
    CHECK(fairplay_decrypt(fp, ekey, key) == -1);
    /* v2 handshake record without a v2 setup is refused */
    hs[4] = 2; hs[12] = 2;
    CHECK(fairplay_handshake(fp, hs, hs_reply) != 0);

    fairplay_destroy(fp);
    fairplay_destroy(NULL);
}

int
main(void)
{
    test_sap_cipher_roundtrip();
    test_music_setup_and_key();
    test_setup_rejects_malformed();
    test_playfair_dispatch();
    TEST_MAIN_END("fairplay_v2");
}
