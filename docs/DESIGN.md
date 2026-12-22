# Technical Design — Android AirPlay Receiver (UxPlay-via-JNI)

> **Status:** Implemented and live. This is the architecture document of ScreenDock. Sections 1 to 11
> started as the v1 design; statements that no longer matched the code were corrected on 2026-12-22.
> Start with §13 "Where to change what". Reasons for choices: [DECISIONS.md](DECISIONS.md).
> Release, deploy and rollback: [RUNBOOK.md](RUNBOOK.md).

This document captures the architecture, first scoped by the project brief
(§3): a GPLv3 Android app that wraps UxPlay's C core via JNI to act as an
AirPlay / RAOP receiver (screen mirroring + audio streaming). It is informed by
study of the upstream UxPlay core (`FDH2/UxPlay`), the closest prior art
(`jqssun/android-airplay-server`), and the AirPlay/RAOP protocol.

Two corrections to the brief's working model surfaced during study:

1. **UxPlay's FairPlay is a static reply table + stored key message, not a live
   elliptic-curve exchange.** The live Curve25519/Ed25519 math belongs to the
   *separate* pairing layer (`/pair-setup` via `lib/pairing.c` + `lib/srp.c`).
   We reuse both verbatim and do not reimplement either.
2. **Video is AES-128-CTR** (key derived as
   `SHA256("AirPlayStreamKey"||streamConnectionID||audioAESkey)[:16]`). CBC is
   used only on the audio channel. The C core handles both; the JNI layer never
   touches crypto.

---

## 1. Goals & non-goals (restated for context)

**Goals (v1):** mDNS discovery (FR-1), FairPlay/RTSP session (FR-2), H.264/H.265
mirroring (FR-3), AAC+ALAC audio with sync (FR-4), clean connect/disconnect
lifecycle (FR-5), idle/active UI (FR-6), settings (FR-7), foreground service
(FR-8).

**Added after v1:** PIN and "ask before allowing", Now Playing with cover art and
playback controls (DACP), AirPlay video (HLS), touch control for a Mac through a
helper app (`mac-touch/`), ScreenDock Pro, the Amazon flavor, Auto video quality.

**Non-goals:** HomeKit / AirPlay 2 buffered playback and multi-room, sender-side
mirroring, and **DRM-protected content**
(FairPlay-DRM streams such as the Apple TV app are permanently undecryptable by
the open-source stack — handled gracefully + documented, never "fixed").

---

## 2. Dependency decisions

| Dependency | Source | How provided | License |
|---|---|---|---|
| UxPlay protocol core (`lib/*.c`, `lib/*.h`) | `FDH2/UxPlay` | Vendored (not a submodule) under `app/src/main/cpp/third_party/UxPlay`, because the app patches it | GPLv3 |
| UxPlay `lib/mdnsd/` | vendored in UxPlay | **NOT compiled** — replaced by `android_dnssd_shim.c` (see §6) | LGPLv2.1+ |
| UxPlay `lib/llhttp/` | vendored in UxPlay | Compiled as static lib (HTTP parser) | MIT |
| UxPlay `lib/playfair/` | vendored in UxPlay | Compiled as static lib (FairPlay decrypt) | GPLv3 |
| UxPlay `renderers/`, `uxplay.cpp`, `lib/dns_sd/` | upstream | **Excluded** — GStreamer/X11/desktop-only | — |
| **libplist** | `libimobiledevice/libplist` | Git submodule, static lib | LGPLv2.1+ (see §9) |
| **OpenSSL libcrypto** | `viaduck/openssl-cmake` (OpenSSL 3.5.5) | Git submodule, static lib. Used by `lib/crypto.c` (AES-CTR/CBC/GCM, X25519, Ed25519, SHA, RAND) | Apache-2.0 |
| **ALAC** (software fallback) | `macosforge/alac` | Vendored, compiled into the `.so` | Apache-2.0 |
| **Oboe** (optional low-latency audio) | `google/oboe` | Git submodule | Apache-2.0 |
| **Media3** (AirPlay video) | AndroidX | Gradle dependency, 1.6.1 | Apache-2.0 |
| Store purchases | Google Play Billing (`play`), Amazon Appstore SDK (`amazon`) | Gradle dependency per flavor | proprietary |
| mDNS advertisement | Android platform | `NsdManager` in Kotlin, plus our own Kotlin responder on some devices (see §6) | — |
| Video decode | Android platform | `MediaCodec` → `Surface` | — |
| Audio decode | Android platform | `MediaCodec` (AAC) + bundled ALAC fallback + `AudioTrack` | — |

**Why this set:** the protocol core is GPLv3 and statically linked, so the whole
app is a GPLv3 derivative (brief §2, hard constraint). The native and media parts
are chosen to be license-compatible and to minimize the surface we maintain; the
closed store SDKs are used only in their own store flavor. No zlib
(UxPlay `lib/` does not use it). No Avahi/Bonjour.

---

## 3. Module layout

```
Airplay/                                   # repo root (Gradle project)
├── settings.gradle.kts
├── build.gradle.kts                       # root
├── gradle/libs.versions.toml              # version catalog
├── .gitmodules                            # 3 submodules (libplist, openssl-cmake, oboe)
├── docs/
│   ├── DESIGN.md                          # this file
│   ├── DECISIONS.md, RUNBOOK.md           # why; release, deploy, rollback
│   └── AMAZON_APPSTORE.md                 # the Amazon build
├── cloudflare-worker/                     # website, purchase worker (see §13)
├── mac-touch/                             # Mac helper, PROTOCOL.md
├── store/ , tools/                        # listings, graphics, reports
├── LICENSE                                # GPLv3 full text
├── NOTICE                                 # third-party attributions
├── README.md
└── app/
    ├── build.gradle.kts
    ├── proguard-rules.pro
    └── src/
        ├── main/
        │   ├── AndroidManifest.xml
        │   ├── cpp/                        # ===== NATIVE LAYER =====
        │   │   ├── CMakeLists.txt
        │   │   ├── native_bridge.cpp       # JNI downward surface (Java -> C)
        │   │   ├── android_raop_callbacks.{c,h}  # raop_callbacks_t impl (C -> Java)
        │   │   ├── android_dnssd_shim.c    # TXT-record builder, no networking
        │   │   └── third_party/            # vendored code and submodules
        │   │       ├── UxPlay/ , alac/     # vendored
        │   │       └── libplist/ , openssl-cmake/ , oboe/   # submodules
        │   ├── java/com/cressu/screendock/ # ===== APP LAYER (Kotlin) =====
        │   │   ├── bridge/                 # NativeBridge, RaopCallbackHandler
        │   │   ├── discovery/              # NsdServiceManager, UsbMdnsAdvertiser (mDNS)
        │   │   ├── service/               # AirPlayService (foreground service), session limit, HLS
        │   │   ├── renderer/              # VideoRenderer, VideoPipeline, AudioRenderer
        │   │   ├── remote/ , touch/        # DACP controls; touch link to the Mac helper
        │   │   ├── billing/                # ProBilling (store-neutral contract)
        │   │   ├── logs/                   # in-app logs, support report
        │   │   ├── ui/                    # idle + render screens (Compose)
        │   │   ├── settings/              # DataStore-backed settings
        │   │   └── model/                 # HwAddressProvider (device id)
        │   └── res/                       # drawables, strings, themes
        ├── play/ , amazon/                # store flavors: BillingManager, review, rating link
        ├── debug/                         # QaReceiver (debug builds only)
        └── test/ , androidTest/           # JVM, native (test/native) and instrumented tests
```

App name and package id: **ScreenDock**, `com.cressu.screendock`.

---

## 4. Layering & responsibilities

```
┌──────────────────────────────────────────────────────────────┐
│  UI (Compose Activity)                                       │
│  idle screen · full-screen render surface · settings         │
└───────────────▲───────────────────────────▲──────────────────┘
                │ state (StateFlow)          │ Surface / settings
┌───────────────┴───────────────────────────┴──────────────────┐
│  App layer (Kotlin)                                          │
│  AirPlayService (foreground) ── owns lifecycle ──┐           │
│   ├─ NsdServiceManager : advertise _airplay/_raop via NsdManager │
│   ├─ VideoRenderer : MediaCodec(decode) → VideoPipeline (EGL)  │
│   ├─ AudioRenderer : MediaCodec(AAC) / SW-ALAC → AudioTrack    │
│   ├─ HlsPlayerController : AirPlay video through Media3       │
│   └─ SettingsRepository : DataStore                          │
└───────────────▲───────────────────────────▲──────────────────┘
                │ JNI downward calls         │ JNI upward callbacks
┌───────────────┴───────────────────────────┴──────────────────┐
│  JNI bridge (C++/C)                                          │
│  native_bridge.cpp           android_raop_callbacks.c        │
│  (RegisterNatives table)     (raop_callbacks_t → RaopCallbackHandler) │
└───────────────▲───────────────────────────▲──────────────────┘
                │ raop_* / dnssd_* API       │ audio/video_process
┌───────────────┴───────────────────────────┴──────────────────┐
│  Native core (C, NDK)                                        │
│  UxPlay lib/*.c (raop, rtsp, rtp, rtp_mirror, ntp,           │
│    fairplay_playfair, pairing, srp, crypto, httpd, ...)      │
│  + android_dnssd_shim.c (TXT records only)                   │
│  + static: playfair, llhttp, libplist, OpenSSL, ALAC         │
└──────────────────────────────────────────────────────────────┘
```

**Key responsibilities:**

- **Native core** does: mDNS TXT construction (shim), RTSP/HTTP session,
  FairPlay handshake, pairing, RTP receive, AES-CTR/CBC decryption, NAL/ALAC
  framing. Emits *plaintext* frames upward.
- **JNI bridge** is the *only* coupling. Downward: start/stop/configure.
  Upward: lifecycle, video frame, audio frame, format/size, metadata, HLS commands. No protocol types
  leak across; structs are flattened to primitives + byte arrays.
- **App layer** owns all platform policy: MediaCodec, AudioTrack, NsdManager,
  foreground service, permissions, UI. No business logic in native.

---

## 5. JNI surface (the contract that must be stable early)

### 5.1 Downward (Java → native) — `NativeBridge.kt` / `native_bridge.cpp`

| Kotlin `external fun` | Behavior |
|---|---|
| `nativeInit(cb: RaopCallbackHandler, hwAddr: ByteArray, name: String, keyFile: String, requirePin: Boolean): Long` | `raop_init` + `raop_init2` (gen Ed25519 key, persist to `keyFile`), build device-id string. Returns opaque `server_ctx_t*` as `Long`. |
| `nativeStart(handle: Long, requestedPort: Int): Int` | `raop_set_*_ports`, `raop_start_httpd`, populate shim TXT records, return bound TCP port (for NsdManager to advertise). |
| `nativeStop(handle: Long)` | `raop_stop_httpd`, unregister. |
| `nativeDestroy(handle: Long)` | `raop_destroy`, free ctx. |
| `nativeSetDisplaySize(handle: Long, w: Int, h: Int, fps: Int)` | `raop_set_plist` (width/height/refreshRate/maxFPS) — what senders negotiate against. |
| `nativeSetH265Enabled(handle: Long, enabled: Boolean)` | Toggle `features` bit 42 (`SupportsScreenMultiCodec`) + codec whitelist. |
| `nativeSetCodecs(handle: Long, alac: Boolean, aac: Boolean)` | Build RAOP `cn` TXT list (0,1,2,3 numbering). |
| `nativeGetRaopTxtRecords(handle: Long): Map<String,String>` | Expose shim's RAOP TXT map to NsdManager. |
| `nativeGetAirplayTxtRecords(handle: Long): Map<String,String>` | Expose shim's AirPlay TXT map. |
| `nativeGetRaopServiceName(handle: Long): String` | `"<hexmac>@<name>"` instance name. |
| `nativeAlacInit(frameLen, ch, bitDepth, pb, mb, kb): Long` | Build 24-byte `ALACSpecificConfig`, `new ALACDecoder`, return handle. |
| `nativeAlacDecode(handle: Long, input: ByteArray): ByteArray` | Decode one ALAC packet → PCM. |
| `nativeAlacDestroy(handle: Long)` | Release ALAC decoder. |

Added since v1 (exact signatures: `NativeBridge.kt`): `nativeGetVersion`,
`nativeSelfTest`, `nativeGetSenderAddress`, `nativeSetPin`, `nativeSetHlsEnabled`,
`nativeUpdateHlsPlaybackInfo`, `nativeSendTouchEvent`, and the Oboe engine
(`nativeAudioOpen`, `Write`, `SetGain`, `Flush`, `Stats`, `Close`).

### 5.2 Upward (native → Java) — `RaopCallbackHandler.kt`

Implemented by `AirPlayService`. JNI descriptors are load-bearing — frozen here
so C and Kotlin stay in lockstep:

```kotlin
interface RaopCallbackHandler {
    // lifecycle
    fun onConnectionInit()
    fun onConnectionDestroy()
    fun onConnectionReset(reason: Int)

    // video: data = one or more Annex-B NALUs (00 00 00 01 prefixed), already decrypted
    fun onVideoData(data: ByteArray, ntpTimeNs: Long, isH265: Boolean)
    fun onVideoSize(w: Float, h: Float, par: Float, rotation: Float)

    // audio: data = one AAC-ELD/LC frame or one ALAC packet (post-decrypt);
    //        ct: 2=ALAC, 4=AAC-LC, 8=AAC-ELC
    fun onAudioData(data: ByteArray, ct: Int, ntpTimeNs: Long, seqNum: Int)
    fun onAudioFormat(ct: Int, samplesPerFrame: Int, usingScreen: Boolean)
    fun onVolumeChange(volume: Float)

    fun onAudioFlush()

    // sender identity, PIN, approval
    fun onDacpId(dacpId: String, activeRemote: String)
    fun onDisplayPin(pin: String)
    fun onClientRequest(deviceId: String, model: String, name: String): Boolean

    // Now Playing
    fun onAudioMetadata(title: String?, artist: String?, album: String?)
    fun onCoverArt(data: ByteArray)
    fun onAudioProgress(positionSec: Float, durationSec: Float)

    // AirPlay video (HLS)
    fun onHlsPlay(location: String, startPositionSec: Float)
    fun onHlsStop()
    fun onHlsScrub(positionSec: Float)
    fun onHlsRate(rate: Float)
    fun getHlsPlaybackInfo(): FloatArray
}
```

### 5.3 Marshalling decision

- **In use: `byte[]` + `SetByteArrayRegion`.** Matches prior art, simplest, correct.
  Per-frame copy is acceptable at the bitrates mirroring produces (≤ ~30 Mbps
  HEVC).
- **Deferred optimization (not built):** if profiling shows NALU marshalling as a hot
  spot on HEVC, switch the video path to a `DirectByteBuffer` ring with
  `NewDirectByteBuffer` or `GetPrimitiveArrayCritical`. The
  JNI surface above is forward-compatible (an overload), so we can add it without
  rewriting the contract.

### 5.4 Critical robustness rule (from prior-art post-mortem)

Native callbacks run on UxPlay's own pthreads (httpd, rtp_video, rtp_audio). The
JNI `_get_env()` helper **must `AttachCurrentThread` AND clear any pending
exception** before every up-call. A stale pending exception makes the next
`NewByteArray` abort the process. This is non-negotiable in the bridge.

---

## 6. mDNS strategy (TXT in C, advertise in Kotlin)

**Decision:** replicate the prior-art substitution, validated by study.

- Compile all of UxPlay `lib/*.c`, including `dnssd.c` (it holds the public API and
  calls a backend). Leave out the `lib/mdnsd/` and `lib/dns_sd/` backends.
- `android_dnssd_shim.c` is our backend (`dnssd_private_init`). Its `register_*` functions only populate an in-memory TXT map + service
  name. No sockets.
- Kotlin `NsdServiceManager` registers `_airplay._tcp` and `_raop._tcp` via
  `NsdManager`, applying TXT records fetched through
  `nativeGet{Raop,Airplay}TxtRecords`.
- **`WifiManager.MulticastLock`** (reference-counted=false, acquired for the
  service lifetime) is **mandatory** — without it Android drops mDNS multicast
  while dozing and the device never appears in the sender's list.

- **Own responder (`UsbMdnsAdvertiser`)**, fed with the same TXT records, where
  `NsdManager` is not enough: on USB tethering links up to API 36, and as a Wi-Fi
  fallback on Android 7.x, Android 14 and later, Huawei/Honor and Amazon Fire
  (`isLegacyWifiFallbackNeeded` in `MdnsCodec.kt`). The fallback stays quiet while
  the system answers.

This keeps the protocol-significant TXT construction (the part Apple changes
across iOS versions) inside the maintained UxPlay core, and lets Android own
battery/network-aware advertisement. **Brief §6 anticipated NsdManager might
fail to express the TXT records; study confirms it can** (it accepts arbitrary
key/value attributes).

The TXT records the shim must produce (verified against upstream
`dnssd_mdnsd.c` + `dnssdint.h`):

- `_airplay._tcp`: `deviceid`, `features=0x5A7FFEE6,0x0`, `flags=0x4`, `model`,
  `pk` (64-hex Ed25519 public key), `pi`, `srcvers=220.68`, `vv=2`, `pw=false`.
- `_raop._tcp` (name `<hexmac>@<name>`): `ch=2`, `cn=0,1,2,3`, `da=true`,
  `et=0,3,5`, `vv=2`, `ft=0x5A7FFEE6,0x0`, `am`, `md=0,1,2`, `rhd=5.6.0.0`,
  `pw`, `sr=44100`, `ss=16`, `sv=false`, `tp=UDP`, `txtvers=1`, `sf=0x4`,
  `vs=220.68`, `vn=65537`, `pk`.

`features`/`ft = 0x5A7FFEE6,0x0` sets bit 7 (ScreenMirroring), bit 12
(FPSAPv2pt5_AES_GCM — the FairPlay-SAP v2.5 cipher), and bit 27
(SupportsLegacyPairing) so iOS falls back to the **APv1 / NTP-timing path** that
UxPlay speaks. We do **not** implement the AirPlay 2 / PTP / HomeKit-auth path
(`features` bit 41) — deliberately out of scope and `http_handler_fpsetup2` is a
no-op in upstream.

---

## 7. Media pipelines

### 7.1 Video

1. `video_set_codec` callback tells us H.264 (`video/avc`) vs H.265
   (`video/hevc`). Configure `MediaCodec` decoder for that MIME. We rely on
   MediaCodec's internal format detection from the first NALs (SPS/PPS arrive
   in-band as unencrypted type-7/8 NALs and are prepended to the next IDR by the
   core); `VideoRenderer` also passes them as CSD-0/CSD-1.
2. `onVideoData` → `VideoRenderer.feedFrame`: detect keyframe (H.264 NAL type
   5/7; H.265 type 19/20/21/32/33) and put the frame in a `BoundedFrameQueue`. It
   never touches the codec. The "VideoDecoder" thread starts the codec and feeds it
   from the asynchronous `onInputBufferAvailable` callback. On overflow the backlog
   is dropped and the decoder restarts from the last keyframe.
3. Decode to an **`SurfaceTexture` owned by `VideoPipeline`** (an external OES
   texture), **not** directly to the display `Surface`. A dedicated EGL thread
   blits the texture onto the display surface. **Why:** this decouples codec
   lifecycle from Activity/Surface lifecycle (rotation, PiP, fullscreen toggle)
   — codec need not restart on surface changes.
4. A/V sync: decoded frames are shown at once (`releaseOutputBuffer(idx, true)`).
   Lip sync is done before decoding: `AvSyncPolicy.videoHoldMs` holds a frame while
   audio is active. "Fast mirroring" (`responsiveMirroring`) turns the hold off.

### 7.2 Audio

1. `onAudioFormat(ct, spf, usingScreen)` → configure AAC or ALAC. AAC-ELD:
   `KEY_AAC_PROFILE=39`, `csd-0={0xF8,0xE8,0x50,0x00}`. AAC-LC: profile 2,
   `csd-0={0x12,0x10}`. ALAC via MediaCodec with the 36-byte ALAC atom csd-0.
2. Software ALAC fallback: if MediaCodec throws (no hardware ALAC, common on
   cheaper TV boxes), use `nativeAlacInit/Decode` (bundled ALAC) → write PCM to
   `AudioTrack`. Blacklist the failed `ct` so we don't retry-storm.
3. `AudioTrack`: 44100 Hz, stereo, PCM-16, `MODE_STREAM`. Optional: the Oboe engine
   (`oboe_audio_engine.cpp`), off by default, which falls back to `AudioTrack`.
4. **A/V sync:** audio and video are presented at the sender's NTP time plus one
   fixed delay (`AvSync.kt`).

### 7.3 Resilience (NFR-6)

Any unexpected packet / codec error must fail the **session**, not crash the app.
On codec `IllegalStateException`: blacklist `ct`, drop to fallback if any, and
let the RAOP layer's `conn_reset`/`conn_teardown` return us to idle (FR-5).

---

## 8. Threading model

| Thread | Owner | Work |
|---|---|---|
| Native httpd / rtp_video / rtp_audio / ntp | UxPlay pthreads | protocol, decrypt, framing. Invoke `raop_callbacks_t` **synchronously** here. |
| JNI callback dispatch | (rides the native threads) | `AttachCurrentThread`, clear exceptions, up-call into `RaopCallbackHandler`. Video frames are only queued here; decoding runs on its own thread. |
| VideoDecoder | app, `HandlerThread` in `VideoRenderer` | codec start, stop, restart and input. The network thread never waits for it (issue #7). |
| VideoPipeline (EGL) | app, dedicated thread | `SurfaceTexture.onFrameAvailable` → blit to display. |
| MediaCodec async | app / platform | decode callbacks. |
| Main / UI | app | Compose, settings, notification. |

Renderers exposed to native threads use `@Volatile` fields + dedicated pipeline
thread for safety. UI updates go through `MutableStateFlow` (thread-safe
emission).

---

## 9. Build system (Gradle + CMake / externalNativeBuild)

- **NDK:** 27.0.12077973 (installed). **CMake:** 3.22.1 (installed).
- **ABIs (NFR-5):** `arm64-v8a`, `armeabi-v7a`; `x86_64` in debug builds only (emulator).
- **`minSdk` 24**, `compileSdk` 36, `targetSdk` 36.
- **Flavors:** `play` (default) and `amazon`, with one shared `versionCode`.
- **Single `.so`** `libairplay_native.so` from: UxPlay `lib/*.c` +
  `android_dnssd_shim.c` + `android_raop_callbacks.c` +
  `native_bridge.cpp` + `android_event_channel.c` + `paired_clients.c` +
  `oboe_audio_engine.cpp` + ALAC sources, linking static `playfair`, `llhttp`,
  `libplist`, OpenSSL `libcrypto`, `log`, `android`. `-DANDROID_STL=c++_static`.
- **UxPlay compile defines:** `-DNOHOLD -DSTANDALONE -D__STDC_CONSTANT_MACROS
  -DTARGET_POSIX -D_LINUX -DPLIST_210 -DOPENSSL_API_COMPAT=0x10101000L
  -DTARGET_RT_LITTLE_ENDIAN=1`. **Do not** set `-DSYS_ENDIAN_H`, `-DDBUS`,
  `-DUSE_DNS_SD`, or `-march=native` (cross-compile).
- **Submodules** fetched recursively; OpenSSL built from source via
  `openssl-cmake` (reproducible). Build needs `git submodule update --init
  --recursive` — documented in README.

**LGPL note (libplist):** statically linking LGPL into the `.so` is allowed
provided object files remain relinkable. We will keep build artifacts / object
files producible from source on request; documented in NOTICE. (OpenSSL is
Apache-2.0; ALAC is Apache-2.0 — no such concern.)

---

## 10. Milestone mapping (brief §8) — each ends in a checkpoint

| M | Scope | Definition of done |
|---|---|---|
| **M0** Skeleton & native build | AS project, CMake compiling UxPlay for `arm64-v8a`+`x86_64`, app launches, `System.loadLibrary` succeeds, native version logged. | App runs; `.so` loads on a device + emulator. |
| **M1** Discovery + handshake (no media) | NsdManager advertises both services with correct TXT; FairPlay + pairing complete; sender shows "connected". | iOS sender connects without error (black screen OK). |
| **M2** Video mirroring | H.264 decode → Surface; H.265 toggle. | iOS/Mac screen visibly mirrors. |
| **M3** Audio + sync + lifecycle | AAC + ALAC (+sw fallback), AudioTrack, A/V sync pass, clean disconnect/reconnect. | Mirror a video with in-sync audio; reconnect cleanly. |
| **M4** Form-factor polish | Idle UI, foreground service + notification, settings, D-pad + touch, 30-min soak, reconnect soak. | AC-1..AC-7 pass on one TV box + one phone. |

Tests (brief §10): unit tests for JNI marshalling + TXT construction + settings
(JVM); instrumented for codec config; manual integration against real senders
with versions recorded in README.

---

## 11. Risks carried forward (brief §11, updated with study findings)

- **Protocol drift (primary risk):** UxPlay rides the **APv1 / NTP** mirroring
  path. Apple has kept this fallback alive iOS 9→18, but a future iOS could drop
  it. **Mitigation:** UxPlay is vendored at a tested version; upstream fixes are
  picked by hand; tested senders are listed in README.
- **A/V sync:** classic hard part. **Mitigation:** one shared time base (§7.2) and a
  "Fast mirroring" setting.
- **mDNS on aggressive OEMs:** some Android TV OEMs mangle multicast. **Mitigation:**
  MulticastLock + foreground service (FR-8) + our own responder (§6).
- **GPLv3:** hard constraint. Whole app GPLv3, source-available. NOTICE + LICENSE
  + per-component attribution shipped. No Apple trademarks/artwork.
- **DRM content:** permanently unsupported; handled gracefully (session fails
  with a clear message), documented to user. Not a bug to fix.
- **OpenSSL size:** static OpenSSL bloats the APK. **Mitigation (v1.1, not
  blocking):** consider BoringSSL/mbedTLS shim later; v1 ships OpenSSL for
  fidelity with UxPlay's `crypto.c`.

---

## 12. Data and outside services

**On the device** (there are no user accounts):

| Store | Content | In Android backup |
|---|---|---|
| DataStore `airplay_settings` | Settings from `SettingsRepository` | yes |
| DataStore `airplay_local_state` | Cached Pro status, free-session limiter, approved senders | no |
| `airplay_key.pem`, `airplay_key.pem.clients` | Receiver key and paired senders | no |
| Preferences `touch_link` | Pairing with the Mac helper | no |
| Preferences `screendock_service` | Receiver on or off | no |
| Preferences `auto_quality`, `last_session`, `ui_state` | Decoder test result, last session record, seen hints | yes |
| `cacheDir` | Log report, only when the user shares it | no |

**On the server:** the Cloudflare D1 database `screendock-revenue` holds the app's own Google Play
sales: `purchases` (one row per purchase, no buyer name or email), `fx` (exchange rates) and `meta`.
Schema: `cloudflare-worker/migrations/`.

**Outside services**

| Service | Used by | For |
|---|---|---|
| Google Play Billing, In-App Review | `src/play` | Pro purchase, rating prompt |
| Amazon Appstore SDK | `src/amazon` | Pro purchase |
| Google Play purchase messages (Pub/Sub) and orders API | `cloudflare-worker/src/rtdn.js` | Revenue log, sale messages |
| ntfy | `cloudflare-worker/` | Sends sale messages and the daily summary to the owner |
| Cloudflare Workers, D1 | `cloudflare-worker/` | Website and revenue log |
| Sparkle, Homebrew | `mac-touch/` | Updates and installation of the Mac helper |

**A Google Play sale:** Google Play → Pub/Sub → worker `/play-rtdn` → row in D1 → orders API for
the revenue → message through ntfy. A job every five minutes sends what is still waiting. Amazon
sales are not part of this.

## 13. Where to change what

App paths are under `app/src/main/java/com/cressu/screendock/`.

| To change | Go to |
|---|---|
| Discovery: the sender does not see the receiver | `discovery/`; TXT records in `app/src/main/cpp/android_dnssd_shim.c` |
| Connection, start and stop, notification, boot | `service/AirPlayService.kt`, `service/BootReceiver.kt`, `service/ReceiverNotification.kt` |
| Calls between Kotlin and C | `bridge/` together with `native_bridge.cpp` and `android_raop_callbacks.c` (both sides in one change) |
| AirPlay protocol | `app/src/main/cpp/third_party/UxPlay/lib/` |
| Mirroring picture, decoder problems | `renderer/VideoRenderer.kt`, `renderer/VideoPipeline.kt` |
| Which size, frame rate and codec is offered | `renderer/DecoderSizing.kt`, `renderer/DecoderProbe.kt`, `service/AutoQualityController.kt` |
| Sound and lip sync | `renderer/AudioRenderer.kt`, `renderer/AvSync.kt`, `oboe_audio_engine.cpp` |
| AirPlay video | `service/HlsPlayerController.kt` |
| Now Playing and its buttons | `ui/NowPlayingScreen.kt`, `service/MediaSessionController.kt`, `remote/` |
| Free session length | `service/SessionLimiter.kt`; then the store and website texts (see the runbook) |
| Purchase | `billing/ProBilling.kt`, `BillingManager` in `app/src/play` and `app/src/amazon` |
| Settings | `settings/SettingsRepository.kt`, `ui/SettingsScreen.kt` |
| PIN and approval of senders | `service/ApprovalGate.kt`, `settings/`, `paired_clients.c` |
| Touch control of the Mac | `touch/` and `mac-touch/`; the protocol is in `mac-touch/PROTOCOL.md` |
| Logs and support email | `logs/`, `ui/SupportLogic.kt`, `service/LastSession.kt` |
| Website texts | `cloudflare-worker/public/`; guide pages in `cloudflare-worker/pages/`; German in `cloudflare-worker/tools/make_de.py` |
| Privacy policy | `cloudflare-worker/src/worker.js` |
| Sale messages and daily summary | `cloudflare-worker/src/` |
| Store texts and images | `store/`, `tools/store/` |

## 14. Open question

- Which sender OS versions have priority for testing? Until decided: the latest iOS and macOS.
