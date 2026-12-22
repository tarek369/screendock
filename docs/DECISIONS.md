# Decisions

Append-only log. Add new entries at the bottom; never rewrite an old one. If a decision changes,
add a new entry that names the one it replaces.

Entries up to 2026-12-21 were collected from the Changelog in [AGENTS.md](../AGENTS.md) and the
merged PRs. "Not recorded" means the source gives no reason or no rejected option.

## 2026-07-09: Wrap the UxPlay C core, so the whole app is GPLv3
- **Decision:** use UxPlay's protocol code through JNI instead of writing AirPlay and FairPlay again. The app is GPL-3.0.
- **Reason:** the protocol already works there; UxPlay is GPLv3 and statically linked, so the app must be GPLv3 too.
- **Rejected:** reimplementing the protocol or FairPlay (working agreement, rule 1).
- **Source:** `docs/DESIGN.md` §2. The date is that of the first changelog entry (M0).

## 2026-07-09: Build mDNS TXT records in C, advertise in Kotlin
- **Decision:** `android_dnssd_shim.c` builds the TXT records; `NsdServiceManager` registers the services with Android's `NsdManager`.
- **Reason:** the TXT records follow Apple's protocol and stay next to UxPlay; Android handles network and battery.
- **Rejected:** UxPlay's own `lib/mdnsd` and `lib/dns_sd` backends (not compiled).
- **Source:** `docs/DESIGN.md` §6. The date is that of the first changelog entry (M0).

## 2026-09-19: Free app with one single purchase, no ads
- **Decision:** the app is free with a limited mirroring session. "ScreenDock Pro" (`unlock_pro`, $9.99, one time) removes the limit.
- **Reason:** the AdMob SDK is proprietary and does not fit the GPLv3 licence; ads also bring data-safety declarations and a worse user experience.
- **Rejected:** ads with pay-to-remove.

## 2026-09-19: Public repository with a fresh history
- **Decision:** publish the source on GitHub, starting from one new commit.
- **Reason:** not recorded. (GPLv3 requires that users can get the source.)
- **Rejected:** not recorded.

## 2026-10-11: Media3 stays on 1.6.1
- **Decision:** AirPlay video uses Media3 1.6.1.
- **Reason:** Media3 1.11 needs Kotlin 2.2, which the project did not have then.
- **Rejected:** Media3 1.11.
- **Later:** the Kotlin upgrade of 2026-12-13 removed this block; the Media3 upgrade was left as separate work.

## 2026-10-12: Only the `mediaPlayback` foreground service type
- **Decision:** remove the `connectedDevice` type. On Android 15 and later, start at boot shows a "Tap to start" notification instead.
- **Reason:** Google Play asks for a demo video for each foreground service type.
- **Rejected:** keeping `connectedDevice` for a fully automatic start at boot.

## 2026-12-02: Control the Mac through a helper app, not through AirPlay
- **Decision:** the free Mac app ScreenDock Touch (`mac-touch/`) receives signed touch and key messages from the tablet over the local network. The feature is part of Pro.
- **Reason:** macOS ignores input that a receiver sends back over AirPlay.
- **Rejected:** touch events over the AirPlay event channel. Several message formats were tried; macOS answered none.

## 2026-12-07: A separate `amazon` build flavor
- **Decision:** two flavors, `play` and `amazon`. Shared code sees only `billing/ProBilling.kt`; each flavor has its own `BillingManager`. Both share one version number.
- **Reason:** the two stores have different purchase systems; one interface keeps them from drifting apart.
- **Rejected:** Amazon's Billing Compatibility SDK (English docs missing, last release 2024, old Play Billing API without `Purchase.isAcknowledged`).

## 2026-12-13: Toolchain AGP 9.3.3, Gradle 9.5.1, Kotlin 2.4.21
- **Decision:** move the three together to this set.
- **Reason:** Google Play recommended AGP 9 and optimized resource shrinking; this was the newest set inside Kotlin's supported table.
- **Rejected:** AGP 9.4 or later (needs Gradle 9.6 and Kotlin 2.5.0).

## 2026-12-13: The sale message waits for Google's revenue figure
- **Decision:** the worker stores each purchase at once, but sends the message only when Google reports what we receive. After 60 minutes it sends without the figure.
- **Reason:** the figure appears seconds to minutes after the purchase, so earlier messages sometimes lacked it.
- **Rejected:** not recorded.

## 2026-12-16: No "AirPlay" in the Amazon title
- **Decision:** the Amazon title is "ScreenDock: Screen Mirroring Receiver". The Google Play title keeps "AirPlay".
- **Reason:** Amazon rejected the title because it resembles Apple-owned content.
- **Rejected:** sending proof of permission, which Amazon had asked for.

## 2026-12-16: `unlock_pro` stays in Play's product recommendations
- **Decision:** leave the product in Play's merchandising, although Play may offer it again right after the purchase.
- **Reason:** opting out would also stop Play's reminders for abandoned purchases.
- **Rejected:** opting the product out.

## 2026-12-17: Free session is 5 minutes instead of 10
- **Decision:** 5 minutes of mirroring or video, then the unchanged 30-minute break. Music stays free.
- **Reason:** owner's decision; reason not recorded.
- **Rejected:** not recorded.
- **Rule that came with it:** the store and website texts must never be later than the build. Listing texts and release go out in one Play edit, and the website is deployed the same day.

## 2026-12-17: 0.3.16 is built from the 0.3.13 code, not from `main`
- **Decision:** the production build is the 0.3.13 release code plus the 5-minute change (tag `v0.3.16`).
- **Reason:** `main` had a new toolchain and discovery changes that no real Apple sender had tested yet.
- **Rejected:** releasing `main`.

## 2026-12-20: "Auto" video quality is the default
- **Decision:** the app tests its own decoder and picks the advertised size, frame rate and codec. Users who had chosen a size or rate stay on "Custom", which is never lowered for slow playback.
- **Reason:** weak decoders lost the iPhone connection (issue #7).
- **Rejected:** not recorded.

## 2026-12-21: Our own Wi-Fi discovery fallback also runs on Amazon Fire
- **Decision:** the fallback mDNS responder runs on Android 7.x, Android 14 and later, Huawei and Honor (since 2026-12-09) and Amazon Fire devices. It stays quiet while Android's own answers work.
- **Reason:** in Amazon's review an iPhone never listed ScreenDock on a Fire tablet.
- **Rejected:** relying on `NsdManager` alone on those devices.
