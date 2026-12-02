cask "screendock-touch" do
  version "0.1.0"
  sha256 "d53a0bb2a1e1c593566091d57770f89cc0fe88aaee9cc23d1fc9914b480cce28"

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
