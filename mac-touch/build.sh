#!/bin/sh
# Builds "ScreenDock Touch.app" (universal, Sparkle embedded, app icon), signed with the Developer
# ID (hardened runtime, fixed bundle id: Accessibility permission is tied to the signature).
#
#   VERSION=0.1.0 mac-touch/build.sh              local build (signed, not notarized)
#   VERSION=0.1.0 mac-touch/build.sh --release    + notarize, staple, zip, Sparkle-sign, write
#                                                 cloudflare-worker/public/mac/{zip, appcast.xml}
#                                                 and print the Homebrew sha256
# Env: APPLE_SIGNING_IDENTITY (default Developer ID Application: Cressu ou (K4BHD89Y5F)),
#      NOTARY_PROFILE (default asomaster-notary, same Apple team),
#      Sparkle private key: login keychain, account "screendock-touch" (generate_keys --account).
set -eu
HERE=$(cd "$(dirname "$0")" && pwd)
ROOT=$(cd "$HERE/.." && pwd)
IDENTITY=${APPLE_SIGNING_IDENTITY:-Developer ID Application: Cressu ou (K4BHD89Y5F)}
PROFILE=${NOTARY_PROFILE:-asomaster-notary}
VERSION=${VERSION:?set VERSION, e.g. VERSION=0.1.0}
FEED=https://screendock.cressu.com/mac/appcast.xml
PUBKEY=IR+ilt89ZFa7Ps5hlwYrrWy9CpSz9QRcr5hm00RnvdY=
OUT="$HERE/dist"
APP="$OUT/ScreenDock Touch.app"
SPARKLE="$HERE/.build/artifacts/sparkle/Sparkle"

cd "$HERE"
swift build -c release --arch arm64 --arch x86_64
BIN=$(swift build -c release --arch arm64 --arch x86_64 --show-bin-path)/ScreenDockTouch

rm -rf "$APP"
mkdir -p "$APP/Contents/MacOS" "$APP/Contents/Resources" "$APP/Contents/Frameworks"
cp "$BIN" "$APP/Contents/MacOS/ScreenDockTouch"
cp "$HERE/Resources/AppIcon.icns" "$APP/Contents/Resources/AppIcon.icns"
ditto "$SPARKLE/Sparkle.xcframework/macos-arm64_x86_64/Sparkle.framework" "$APP/Contents/Frameworks/Sparkle.framework"
cat > "$APP/Contents/Info.plist" <<PLIST
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
  <key>CFBundleIdentifier</key><string>com.cressu.screendock.touch</string>
  <key>CFBundleName</key><string>ScreenDock Touch</string>
  <key>CFBundleDisplayName</key><string>ScreenDock Touch</string>
  <key>CFBundleExecutable</key><string>ScreenDockTouch</string>
  <key>CFBundleIconFile</key><string>AppIcon</string>
  <key>CFBundlePackageType</key><string>APPL</string>
  <key>CFBundleShortVersionString</key><string>$VERSION</string>
  <key>CFBundleVersion</key><string>$VERSION</string>
  <key>LSMinimumSystemVersion</key><string>13.0</string>
  <key>LSUIElement</key><true/>
  <key>NSHumanReadableCopyright</key><string>© Cressu OÜ. GPL-3.0.</string>
  <key>NSLocalNetworkUsageDescription</key><string>ScreenDock Touch receives taps from your ScreenDock tablet on this network.</string>
  <key>SUFeedURL</key><string>$FEED</string>
  <key>SUPublicEDKey</key><string>$PUBKEY</string>
  <key>SUEnableAutomaticChecks</key><true/>
  <key>SUScheduledCheckInterval</key><integer>86400</integer>
</dict></plist>
PLIST

# Sign inside-out: Sparkle's helpers, the framework, then the app (Sparkle's documented order).
FW="$APP/Contents/Frameworks/Sparkle.framework"
SIGN="codesign --force --timestamp --options runtime --sign"
$SIGN "$IDENTITY" "$FW/Versions/B/XPCServices/Installer.xpc"
$SIGN "$IDENTITY" --preserve-metadata=entitlements "$FW/Versions/B/XPCServices/Downloader.xpc"
$SIGN "$IDENTITY" "$FW/Versions/B/Autoupdate"
$SIGN "$IDENTITY" "$FW/Versions/B/Updater.app"
$SIGN "$IDENTITY" "$FW"
$SIGN "$IDENTITY" "$APP"
codesign --verify --deep --strict --verbose=2 "$APP"

if [ "${1:-}" = "--release" ]; then
  ZIP="$OUT/ScreenDock-Touch-$VERSION.zip"
  rm -f "$ZIP"
  ditto -c -k --keepParent "$APP" "$ZIP"
  xcrun notarytool submit "$ZIP" --keychain-profile "$PROFILE" --wait
  xcrun stapler staple "$APP"
  rm -f "$ZIP"
  ditto -c -k --keepParent "$APP" "$ZIP"
  spctl -a -vv "$APP"

  SIG=$("$SPARKLE/bin/sign_update" --account screendock-touch "$ZIP")   # sparkle:edSignature="…" length="…"
  WEB="$ROOT/cloudflare-worker/public/mac"
  mkdir -p "$WEB"
  cp "$ZIP" "$WEB/ScreenDock-Touch-$VERSION.zip"
  cp "$ZIP" "$WEB/ScreenDock-Touch.zip"
  DATE=$(LC_ALL=C date -u "+%a, %d %b %Y %H:%M:%S +0000")
  cat > "$WEB/appcast.xml" <<XML
<?xml version="1.0" encoding="utf-8"?>
<rss version="2.0" xmlns:sparkle="http://www.andymatuschak.org/xml-namespaces/sparkle">
  <channel>
    <title>ScreenDock Touch</title>
    <link>https://screendock.cressu.com/mac/</link>
    <item>
      <title>ScreenDock Touch $VERSION</title>
      <pubDate>$DATE</pubDate>
      <sparkle:version>$VERSION</sparkle:version>
      <sparkle:shortVersionString>$VERSION</sparkle:shortVersionString>
      <sparkle:minimumSystemVersion>13.0</sparkle:minimumSystemVersion>
      <link>https://screendock.cressu.com/mac/</link>
      <enclosure url="https://screendock.cressu.com/mac/ScreenDock-Touch-$VERSION.zip" type="application/octet-stream" $SIG/>
    </item>
  </channel>
</rss>
XML
  echo "homebrew sha256: $(shasum -a 256 "$ZIP" | cut -d' ' -f1)"
  echo "web files: $WEB (deploy the site to publish)"
fi
echo "built: $APP ($VERSION)"
