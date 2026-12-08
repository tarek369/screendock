# CLAUDE.md

Project instructions live in [AGENTS.md](AGENTS.md) — read it first.

@AGENTS.md

## Release builds (quick reference)

- **Google Play:** `./gradlew :app:bundlePlayRelease` → `app/build/outputs/bundle/playRelease/app-play-release.aab`.
  Do NOT use `bundleRelease`: since the `play`/`amazon` flavors were added it no longer produces the Play bundle.
- **Amazon Appstore:** `./gradlew :app:bundleAmazonRelease` → `app/build/outputs/bundle/amazonRelease/`
  (needs the gitignored `app/src/amazon/assets/AppstoreAuthenticationKey.pem`).
