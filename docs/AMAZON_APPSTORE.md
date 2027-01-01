# Amazon Appstore (Fire TV) — build, test, submit

The `amazon` product flavor is ScreenDock for Fire TV and Fire tablets. It is the same app as the
Play build except for the store layer:

| | `play` (default) | `amazon` |
|---|---|---|
| Pro purchase | Google Play Billing 8 (`src/play/.../billing/BillingManager.kt`) | Amazon Appstore SDK 3.0.8 IAP (`src/amazon/.../billing/BillingManager.kt`) |
| In-app review | Play In-App Review | none (Amazon has no API); asks are skipped, not recorded |
| "Rate" button | Play listing | Amazon listing (`amzn://apps/android?p=…`) |
| Store wording | "Google account", "Google Play" | `src/amazon/res/values*/strings_store.xml` |

Shared UI talks to `billing/ProBilling.kt` only. Same `applicationId` (`com.cressu.screendock`) and
`versionCode` as Play. Support emails say which store build it is (`App: …, amazon`).

## Which devices

Only **Fire OS** devices can install the app: Fire OS 7 (Android 9, API 28), Fire OS 8 (Android 11,
API 30) and Fire OS 14 (Android 14, API 34) — Fire TV Stick / Lite / 4K / 4K Max, Fire TV Cube,
Fire TV smart TVs, Fire tablets.
The newest sticks run **Vega OS** and cannot run Android apps: Fire TV Stick 4K Select (2025),
Fire TV Stick 4K 3rd gen (2026), Fire TV Stick HD (2026). The Appstore filters them out; say
nothing about them in the listing.

## Build

```sh
export JAVA_HOME="/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home"
export ANDROID_NDK_ROOT=~/Library/Android/sdk/ndk/27.0.12077973
./gradlew :app:assembleAmazonRelease          # → app/build/outputs/apk/amazon/release/app-amazon-release.apk
./gradlew :app:testAmazonDebugUnitTest
```

`assembleAmazonRelease` / `bundleAmazonRelease` **fail on purpose** until
`app/src/amazon/assets/AppstoreAuthenticationKey.pem` exists (Developer Console → your app →
*Upload your app file* → *App public key* → download the .pem). The key is public; commit it.
For a local sideload test only: `-PamazonKeyOptional=true`.
Signing uses the same `keystore.properties` as Play (without it the APK is unsigned and will not
install). Amazon re-signs submitted apps by default — that is fine; nothing depends on the signature.

The Play tasks are now flavored too: `bundlePlayRelease` → `app/build/outputs/bundle/playRelease/app-play-release.aab`.

## Test on a Fire TV (sideload)

1. Fire TV: Settings → My Fire TV → About → click the device name 7× (developer options) →
   Developer options → ADB debugging ON, Apps from Unknown Sources ON. Note the IP under
   Settings → My Fire TV → About → Network.
2. `adb connect <ip>:5555`, accept the prompt on the TV, then
   `adb install -r app/build/outputs/apk/amazon/release/app-amazon-release.apk`.
3. Test checklist (record results + Fire OS version in AGENTS.md):
   - [ ] Discovery: iPhone and Mac see ScreenDock under Screen Mirroring. **Fire OS 7/8 (API 28/30)
         rely on NsdManager only** (the fallback mDNS responder runs on ≤ 25 and ≥ 34) — if not
         visible, capture `adb logcat -s AirplayNsd AirplayNative AirPlayService`.
   - [ ] Mirroring video + audio, lip sync, 5-min free limit → cooldown.
   - [ ] AirPlay video (YouTube in Safari), music with cover art.
   - [ ] Remote: every screen reachable with D-pad, Back closes overlays, Settings → Rate opens the
         Amazon listing.
   - [ ] Boot autostart (if enabled), app survives backgrounding.
   - [ ] H.265 toggle only shown/advertised when the stick has an HEVC decoder.

### Test the Pro purchase (App Tester sandbox)

App Tester opens its dialog through another path than the real store, so it cannot show the
"button not responding" bug of vc28 (see AGENTS.md, 2026-12-25). Always also check on the release
build: force-stop, start, Settings → Unlock Pro must open the window on the first tap.

1. Install **Amazon App Tester** from the Appstore on the Fire TV.
   Then: `adb shell appops set com.amazon.sdktestclient SYSTEM_ALERT_WINDOW allow`.
2. Push the item definition:
   ```sh
   cat > amazon.sdktester.json <<'JSON'
   {"unlock_pro":{"itemType":"ENTITLED","price":9.99,"title":"ScreenDock Pro",
     "description":"Unlimited mirroring and AirPlay video","smallIconUrl":"https://screendock.cressu.com/favicon.ico"}}
   JSON
   adb push amazon.sdktester.json /sdcard/amazon.sdktester.json
   adb shell setprop debug.amazon.sandboxmode debug
   ```
3. Open ScreenDock → Settings → Unlock Pro → App Tester's purchase dialog → Pro unlocks.
   Check: relaunch keeps Pro; App Tester → Manage transactions → cancel the receipt → next resume
   revokes Pro; "Purchase response = FAILED" leaves the button idle without an error.
4. `adb shell setprop debug.amazon.sandboxmode none` when done.

### Test without a Fire device (stand-in store)

`tools/amazon-teststore/build.sh` builds a fake Appstore for an emulator, with slow answers or a
missing product on request. It tests our code, not Amazon's servers. Run it before every submission.

## Rejection history: read before changing the purchase code

| Submitted | Build | Amazon said | Cause | Fix |
|---|---|---|---|---|
| Dec 8 | vc22 | IAP displays error | `unlock_pro` was not live | item submitted; purchase blocked until validated |
| Dec 11 | vc23 | "AirPlay" in the title | Apple trademark | renamed to "Screen Mirroring Receiver" |
| Dec 16 | vc23 | TV not shown to the phone | discovery on Fire OS | fallback mDNS responder on Amazon devices |
| Dec 21 | vc28 | Unlock Pro not responding | SDK registered after the activity resumed | register in `onCreate` |
| Dec 24 | vc31 | IAP displays error | our own block: product data not there yet (likely, see below) | vc32 |

vc31: the SDK runs all requests one after another. We queued account and history first, twice, and
product data last, and refused a tap until it arrived. The stand-in store with slow answers gives the
reviewer's exact screen on vc31. What the reviewer's device really got from Amazon is not known.

Rules:
- Register in `onCreate`, never later.
- Ask for product data first on resume, and never queue a request that is still unanswered.
- Never refuse a tap because an answer is late. Wait visibly, then try the purchase. Only a clear
  "unavailable" from Amazon blocks it.
- Never leave a tap without an answer, and never show a price Amazon did not send.
- Keep the code in the error text (`Code: ..., product ...`): it makes the next review video readable.

## Submit (Amazon Developer Console)

Owner steps — there is no Amazon developer account yet:

1. Create the account at developer.amazon.com (company: Cressu OÜ; tax interview + payout bank).
2. Apps & Services → Add new app → Android → title "ScreenDock: Screen Mirroring Receiver" (no "AirPlay" in the title: Amazon rejects it as Apple's trademark),
   category Utilities.
3. Download `AppstoreAuthenticationKey.pem` → `app/src/amazon/assets/`, then build
   `assembleAmazonRelease` and upload `app-amazon-release.apk`.
   Device support: tick Fire TV (all Fire OS models) + Fire tablets; untick non-Amazon Android.
4. In-App Items → Add Single IAP → **Entitlement**, SKU `unlock_pro`, title ScreenDock Pro,
   USD 9.99 base price, submit the item.
5. Store listing: copy from `store/amazon/listing/en-US.md` and `de-DE.md`.
   Images (`store/amazon/images/` + existing screenshots):
   - Fire TV app icon 1280×720: `firetv_icon_1280x720.png`
   - Fire TV background 1920×1080: `firetv_background_1920x1080.png`
   - Fire TV screenshots 1920×1080 (3–10): `store/screenshots/tv/tv_1_idle.png` … `tv_4_onboarding.png`
     (or the captioned `store/screenshots/tv_framed/*_en-US.png` / `*_de-DE.png`). These are 0.3.2
     captures — recapture on a real Fire TV when possible.
   - Small icon 114×114 + large icon 512×512: `small_icon_114.png`, `large_icon_512.png`
   - Tablet screenshots: `store/screenshots/v030/` tablet_1 and tablet_2, plus
     `store/amazon/images/tablet_screenshot_3_settings_2560x1600.png`.
   - The Settings picture for Fire TV is `store/amazon/images/firetv_screenshot_2_settings_1920x1080.png`
     (the one in `tv_framed/` still says 10 minutes).
6. Content rating: no violence, no user content, no ads; app uses the network (local only).
   Privacy policy URL: https://screendock.cressu.com/privacy (deploy the updated policy first —
   it now names the Amazon Appstore).
7. Submit. Amazon's review usually tests on real Fire TVs; DRM-protected apps cannot be mirrored —
   the listing says so.

Optional later: Real-Time Notifications for purchases (Amazon → SNS) to mirror the Play RTDN →
ntfy push in `cloudflare-worker/src/rtdn.js`.
