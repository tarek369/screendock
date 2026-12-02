cask "screendock-touch" do
  version "0.1.1"
  sha256 "4bca4be3abe93b1eb6c2faebecee07628a8a9639c45e8779b0045b596dd3e68b"

  url "https://screendock.cressu.com/mac/ScreenDock-Touch-#{version}.zip"
  name "ScreenDock Touch"
  desc "Touch control for a screen mirrored to a ScreenDock tablet"
  homepage "https://screendock.cressu.com/mac/"

  livecheck do
    url "https://screendock.cressu.com/mac/appcast.xml"
    strategy :sparkle
  end

  auto_updates true
  depends_on macos: :ventura

  app "ScreenDock Touch.app"

  zap trash: [
    "~/Library/Caches/com.cressu.screendock.touch",
    "~/Library/HTTPStorages/com.cressu.screendock.touch",
    "~/Library/Preferences/com.cressu.screendock.touch.plist",
  ]
end
