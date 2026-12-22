# Runbook

How ScreenDock is built, released, checked and rolled back. This repository is public: write names
of secrets here, never values.

**A merge to `main` deploys nothing.** There is no CI in this repository. The app, the website and
the Mac helper are each released by hand.

| Part | Goes to | How |
|---|---|---|
| Android app, `play` flavor | Google Play | [upload a bundle](#google-play) |
| Android app, `amazon` flavor | Amazon Appstore | [AMAZON_APPSTORE.md](AMAZON_APPSTORE.md) |
| Website and purchase worker | Cloudflare | [`wrangler deploy`](#website-and-worker) |
| Mac helper ScreenDock Touch | the website, Sparkle, Homebrew | [`mac-touch/build.sh --release`](#mac-helper) |

Every store release beyond internal testing, every website deploy and every change to production
data needs the owner's approval first.

## Set up a checkout

```sh
git submodule update --init --recursive
export JAVA_HOME="/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home"
export ANDROID_NDK_ROOT=~/Library/Android/sdk/ndk/27.0.12077973
```

Signed builds need `keystore.properties` and the `keystore/` folder. Both are gitignored: in a
worktree, link them from the main checkout, never copy them.

## Tests

```sh
./gradlew :app:testPlayDebugUnitTest :app:testAmazonDebugUnitTest
sh app/src/test/native/run_tests.sh
node --test cloudflare-worker/test/summary.test.mjs cloudflare-worker/test/revenue.test.mjs
(cd mac-touch && swift test)
python3 store/listing/validate.py
```

An emulator cannot send AirPlay. Before production, mirror from a real iPhone or Mac.

## Android release

1. Raise `versionCode` and `versionName` in `app/build.gradle.kts` and the version string in
   `app/src/main/cpp/native_bridge.cpp`. Both flavors share one `versionCode`, and a code used in
   either store is taken.
2. Add `store/release_notes/<version>.txt` and a Changelog entry in `AGENTS.md`.
3. Run the tests, then build. Never pass `-PtouchDevUnlock=true` or `-PfreeLimitTestSeconds=…` to a
   store build: they are for tests only.

### Google Play

```sh
./gradlew :app:bundlePlayRelease   # app/build/outputs/bundle/playRelease/app-play-release.aab
```

There is no upload script in this repository. Upload with the Play Developer API (or in Play
Console), in one edit:

1. Resumable upload of the bundle in 2 MB chunks. The service account file is
   `~/.config/nutrisnap/play-service-account.json`.
2. Set `tracks/internal`, then `:validate`, then `:commit`. In zsh write `${E}:commit`, not
   `$E:commit`.
3. Read the tracks back and write the result in the Changelog.

Do not open a second Play edit in the meantime. To promote, the build must have passed the test with
a real Apple sender.

- **Never promote versionCode 24.** It still stops at 10 minutes while the texts say 5.
- When the free limit changes, put listing texts and release in one edit.
- Do not publish a listing from ASOMaster before its drafts carry the 5-minute text: it would
  rewrite all 87 languages.

### Amazon Appstore

`./gradlew :app:bundleAmazonRelease`. It needs the gitignored
`app/src/amazon/assets/AppstoreAuthenticationKey.pem`. Steps, tests and console notes:
[AMAZON_APPSTORE.md](AMAZON_APPSTORE.md).

### Roll back an app release

Phones never go back to a lower `versionCode`.

1. Stop the release: Play Console → the track → *Manage rollout* → *Halt rollout*. For a release
   that already reached 100%, Play then serves the previous completed release to users who have not
   updated yet. This works on every track except internal testing, and not for the first release on
   a track ([Google's page](https://support.google.com/googleplay/android-developer/answer/16285429)).
2. Users who already updated keep the bad version. Ship a fix with a higher `versionCode`.

Amazon: no rollback was ever done; steps not recorded.

## Website and worker

Everything is in `cloudflare-worker/`: static pages in `public/`, code in `src/`. The worker is
called `screendock-legal` and serves `screendock.cressu.com`.

```sh
cd cloudflare-worker
npx wrangler@4 deploy      # needs `wrangler login`
```

Which texts to update on an app release, and how to rebuild the generated pages, is in `AGENTS.md` →
"Website upkeep".

### Health checks

```sh
curl -s https://screendock.cressu.com/healthz                    # ok
for p in / /de/ /compare/ /mac/ /privacy /llms.txt /mac/appcast.xml; do
  curl -s -o /dev/null -w "%{http_code} $p\n" "https://screendock.cressu.com$p"   # 200 each
done
```

`/healthz` only shows that the worker answers. It does not check the database, the secrets or the
schedule. For those, look at `npx wrangler@4 tail` and at whether the daily summary arrived.

### Routes

| Route | Purpose |
|---|---|
| `/privacy` (`/privacypolicy` redirects to it) | Privacy policy; the text is in `src/worker.js` |
| `/healthz` | Health check |
| `POST /play-rtdn?token=` | Purchase messages from Google Play |
| `GET /revenue?token=` | Revenue log for `tools/analytics/play_report.py` |
| everything else | Files in `public/` |

### Settings

| Name | Kind | Used for |
|---|---|---|
| `RTDN_TOKEN` | secret | Protects `/play-rtdn` |
| `REVENUE_TOKEN` | secret | Protects `/revenue` |
| `NTFY_TOPIC` | secret | Where sale messages and the daily summary go |
| `PLAY_SA_JSON` | secret | Google service account that reads the order |
| `REPORT_TZ` | variable in `wrangler.toml` | Day boundary for the daily summary |
| `DB` | D1 database `screendock-revenue` | Revenue log |
| `ASSETS` | static files | `public/` |

Set a secret with `npx wrangler@4 secret put <NAME>`; this changes production at once. The owner's
local copy is in `~/.config/screendock/rtdn.env`. Never print or commit it.

### Scheduled job

Every 5 minutes (`[triggers]` in `wrangler.toml`): sends sale messages that still wait for Google's
revenue figure, and once a day, from 23:50 in `REPORT_TZ`, the daily summary.

### Database migrations

Files are in `cloudflare-worker/migrations/`. This writes to the production database:

```sh
cd cloudflare-worker
npx wrangler@4 d1 migrations apply screendock-revenue --remote
```

Apply a migration before you deploy code that needs it. `tools/analytics/backfill_revenue.py` only
prints SQL; running that SQL with `--remote` also writes production data.

### Roll back the website

```sh
cd cloudflare-worker
npx wrangler@4 rollback     # asks for confirmation; takes a version id to pick an older one
```

This changes the live site within moments. It brings back older code and pages, not older data: D1 rows and applied
migrations stay as they are, and Cloudflare refuses the rollback if a bound resource was removed or
changed since ([Cloudflare's page](https://developers.cloudflare.com/workers/versions-and-deployments/rollbacks/)).
Then revert the commit on `main`, or the next deploy brings the problem back.

Files under `public/assets/` are cached for one year. To replace one, use a new file name.

## Mac helper

```sh
VERSION=x.y.z mac-touch/build.sh --release
```

Needs `APPLE_SIGNING_IDENTITY`, `NOTARY_PROFILE` and the Sparkle private key in the login keychain
(account `screendock-touch`). If that key is lost, installed helpers can never update.

1. The script writes the versioned zip, `ScreenDock-Touch.zip` and `appcast.xml` to
   `cloudflare-worker/public/mac/` and prints the Homebrew checksum.
2. Deploy the website. From then on installed helpers see the update.
3. Put the version and checksum in the tap repository `tarek369/homebrew-screendock` and in the copy
   under `mac-touch/homebrew/Casks/`.

To undo a helper release, ship a higher version: Sparkle does not install an older one.

## Store graphics

`tools/store/render_l10n.sh` renders them. `tools/store/play_images.py … --commit` replaces the
images in the live Play listing, so it needs the owner's approval. After `render_l10n.sh`, look for
`FAIL` lines: it does not stop on an error.

## When something breaks

| Problem | Look here |
|---|---|
| Sender does not see the receiver | `adb logcat -s AirplayNsd AirplayNative AirPlayService`; then "OnePlus power-management gotcha" in `AGENTS.md` |
| Connected, but no picture | `adb logcat -s AirplayVideo AirplayQuality` |
| A user reports a drop | The support email: "Last session", "Last exit" and "Auto quality" lines |
| No sale message | `npx wrangler@4 tail`, then the four secrets above |
| Gradle or OpenSSL fails in a new worktree | `JAVA_HOME`, `ANDROID_NDK_ROOT`, submodules; delete `app/.cxx` |
