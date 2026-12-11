<p align="center">
  <img src="store/store_icon_512.png" alt="ScreenDock icon" width="128" height="128">
</p>

<h1 align="center">ScreenDock: AirPlay Receiver for Android</h1>

<p align="center">
  Turn your Android phone, tablet or TV into an AirPlay receiver.<br>
  Mirror your Mac, iPhone or iPad over Wi-Fi, with no cables and no ads.
</p>

<p align="center">
  <a href="https://play.google.com/store/apps/details?id=com.cressu.screendock&utm_source=github&utm_campaign=readme">
    <img alt="Get it on Google Play" height="80"
         src="https://play.google.com/intl/en_us/badges/static/images/badges/en_badge_web_generic.png">
  </a>
</p>

<p align="center">
  <img src="store/screenshots/v030/tablet_1.png" alt="Mac mirrored to an Android tablet" width="720">
</p>

<p align="center">
  <img src="store/screenshots/v0311/tablet_4_now_playing_en-US.png" alt="Now Playing with cover art and playback controls" width="720">
</p>

<p align="center">
  <img src="docs/screenshots/idle_how_to_connect.png" alt="Ready to receive, with How to connect steps" width="720">
</p>

<p align="center">
  <img src="store/screenshots/v030/phone_1.png" alt="Idle screen" width="230">
  <img src="store/screenshots/v030/phone_2.png" alt="Settings" width="230">
  <img src="store/screenshots/v030/phone_3.png" alt="Security settings" width="230">
</p>

## Features

- **Screen mirroring** from macOS, iOS and iPadOS. H.264 and H.265 (HEVC), up to
  4K at 60 fps, at your display's native resolution.
- **Second display for your Mac.** Use a spare Android tablet as a wireless monitor.
- **Touch control for Mac (new, Pro).** Tap to click, tap twice to double-click, drag,
  two-finger swipe to scroll, two-finger tap to right-click, and type with the tablet
  keyboard (⌘ shortcuts included), on a mirrored or extended Mac. Needs the free
  [ScreenDock Touch](#screendock-touch-for-mac) helper on the Mac.
- **AirPlay audio** with AAC and Apple Lossless (ALAC), including the **Music app on
  macOS**. The Now Playing screen shows the title, artist, cover art and a live progress
  bar, with **play/pause, next, previous and seek** that control the sender (also from
  the lock screen and notification).
- **Low latency:** lip sync tuned from measurements, or **Fast mirroring** (no lip-sync
  hold) for working on a Mac desktop.
- **AirPlay video.** Send YouTube and web videos with the AirPlay button; they play on
  Android using Media3.
- **Security:** an optional PIN (random or fixed) and "ask before allowing" for each
  new device.
- **Fit, Fill or Stretch** picture modes, and picture-in-picture.
- **Help built in:** an illustrated *How to connect* for iPhone, iPad and Mac, a
  "No picture?" helper that lowers the quality automatically if a device can't decode
  the stream, and support emails with network, audio and video diagnostics.
- **Settings save instantly** and can be opened while mirroring; leaving a session asks
  "Stop streaming?" first.
- **Android TV and Google TV** support, with D-pad navigation.
- **Receiver controls:** stop from the notification, optional start at boot, and a
  Wi-Fi low-latency lock while a session is active.
- **No ads, no tracking.** Open source under GPLv3.

## Free and Pro

The app on Google Play is free. It gives you 10 minutes of mirroring or video, then a
30-minute break. Music streaming is always free. **ScreenDock Pro** is a single
one-time in-app purchase that removes the limit. There's no subscription.

The source code here is the full app (GPLv3). You're free to build it yourself.
Buying Pro on Google Play supports development.

## Requirements

- An Android device running Android 7.0 or later
- A **shared Wi-Fi network** (5 GHz recommended), or a Wi-Fi hotspot hosted by the
  ScreenDock device on Android 16 or later
- A Mac, iPhone or iPad with Screen Mirroring or AirPlay

### Connect through the Android hotspot

1. Turn on the Wi-Fi hotspot in Android Settings on the device running ScreenDock.
2. Join that hotspot from the iPhone's Wi-Fi settings.
3. Open ScreenDock on Android. On the iPhone, open **Control Center → Screen
   Mirroring** and select **ScreenDock** (or the receiver name you set).

## Known limitations

- **DRM-protected content** (Netflix, Disney+, Apple TV+ and similar) cannot be
  mirrored. This is a technical limitation of FairPlay DRM, not a bug.
- The app implements AirPlay mirroring, audio and video. AirPlay 2 multi-room and
  HomeKit are out of scope.
- Touch control works for **Mac** senders through the ScreenDock Touch helper. iPhone
  and iPad cannot be controlled from the receiver (iOS has no such input path).

## ScreenDock Touch for Mac

<p align="center">
  <img src="docs/screenshots/mac_touch_icon.png" alt="ScreenDock Touch icon" width="96" height="96">
</p>

macOS ignores input sent back over AirPlay, so touch control uses a small, free menu-bar
helper on the Mac. Download it from **[screendock.cressu.com/mac](https://screendock.cressu.com/mac/)**
or install it with Homebrew:

```sh
brew install --cask tarek369/screendock/screendock-touch
```

| On the tablet | On the Mac |
|---|---|
| Tap | Click |
| Tap twice | Double-click |
| Touch and move | Drag, select text |
| Two-finger swipe | Scroll |
| Two-finger tap | Right-click |
| Keyboard button | Typing, Esc/Tab/arrows, ⌘ ⌥ ⌃ ⇧ shortcuts |

- **Setup:** open the helper, allow it under System Settings → Privacy & Security →
  Accessibility, mirror the Mac to ScreenDock, and click **Allow** on the Mac when it
  shows the same 6-digit code as the tablet (first time only).
- **Security:** local network only. Each connection uses fresh keys (P-256 ECDH);
  only paired tablets are accepted, and every touch or key message is signed (HMAC) and
  numbered. Protocol: [`mac-touch/PROTOCOL.md`](./mac-touch/PROTOCOL.md).
- **Works in both modes:** mirrored and "Use as Separate Display".
- **Updates itself** with Sparkle (signed updates); `brew upgrade` works too.
- Signed with a Developer ID and notarized by Apple. macOS 13 or later, Apple silicon
  or Intel. Source in [`mac-touch/`](./mac-touch) (Swift, GPLv3).
- Touch control is part of ScreenDock Pro on Android; the Mac helper is free.

## Tested

| Receiver | Sender |
|---|---|
| OnePlus Pad 3 (Android 16) | Mac (macOS 27): mirroring, extended display, audio, Music app, touch control |
| Samsung Galaxy S23+ (Android 16) | Mac (macOS), mirroring |

Open-source AirPlay receivers are sensitive to sender OS versions.
[Open an issue](https://github.com/tarek369/screendock/issues) with your device and
sender version if something doesn't work.

## How it works

ScreenDock wraps the [UxPlay](https://github.com/FDH2/UxPlay) C core (RAOP/AirPlay
protocol, FairPlay handshake) through JNI. Kotlin handles the rest:

- **Discovery:** the `_airplay._tcp` and `_raop._tcp` services are advertised with
  Android `NsdManager`. TXT records are built in C.
- **Video:** `MediaCodec`, in async low-latency mode, decodes to an EGL/OES pipeline
  that draws onto a `SurfaceView`.
- **Audio:** `MediaCodec` (AAC-ELD/LC) or a hardened Apple ALAC decoder plays through
  `AudioTrack`, paced to the sender's NTP timeline.
- **AirPlay video (HLS):** UxPlay serves the playlist locally, and Media3 ExoPlayer
  plays it.
- **UI:** Jetpack Compose, with a foreground service that owns the receiver lifecycle.

See [`docs/DESIGN.md`](./docs/DESIGN.md) for the full design.

## Build from source

Requirements:
- Android Studio with NDK 27.0.12077973 and CMake 3.22.1
- JDK 17
- `perl`, `python3`, `make` and `patch` (needed to build OpenSSL)

```sh
git clone https://github.com/tarek369/screendock.git
cd screendock
git submodule update --init --recursive   # libplist + openssl-cmake (UxPlay and ALAC are vendored)
export JAVA_HOME=/path/to/jdk-17
./gradlew :app:assemblePlayDebug   # Fire TV / Amazon build: see docs/AMAZON_APPSTORE.md
adb install -r app/build/outputs/apk/play/debug/app-play-debug.apk
```

The first build compiles OpenSSL for each ABI, which takes 2–3 minutes per ABI.

To run the tests:

```sh
./gradlew :app:testDebugUnitTest          # JVM unit tests
sh app/src/test/native/run_tests.sh       # native tests (ASan/UBSan), macOS/Linux host
```

The Mac helper (needs Xcode 15+):

```sh
cd mac-touch && swift test                 # protocol tests (shared vectors with the Android app)
VERSION=0.1.1 ./build.sh                   # signed .app in mac-touch/dist (set APPLE_SIGNING_IDENTITY)
```

| | |
|---|---|
| `minSdk` | 24 (Android 7.0) |
| `targetSdk` | 36 |
| ABIs | `arm64-v8a`, `armeabi-v7a` (release); `x86_64` is debug-only, for the emulator |

## Privacy

ScreenDock does not collect personal data. Streams go directly from your Apple device
to your Android device over your local network. Privacy policy:
<https://screendock.cressu.com/privacy>

## License

**GPL-3.0-or-later.** See [LICENSE](./LICENSE) and [NOTICE](./NOTICE). The app
statically links UxPlay (GPLv3), so the whole app is a GPLv3 derivative. Bundled
third-party code: UxPlay (GPLv3), playfair, llhttp (MIT), libplist (LGPL-2.1),
OpenSSL (Apache-2.0), Apple ALAC (Apache-2.0).

ScreenDock is an independent project. It is not affiliated with or endorsed by Apple
Inc. AirPlay, Mac, iPhone and iPad are trademarks of Apple Inc. Google Play and the
Google Play logo are trademarks of Google LLC.
