// ScreenDock Touch: lets a paired ScreenDock tablet click, drag, scroll and right-click on this Mac
// while it is mirrored over AirPlay. GPL-3.0, part of ScreenDock (github.com/tarek369/screendock).
import AppKit

let app = NSApplication.shared
let delegate = AppDelegate()
app.delegate = delegate
app.setActivationPolicy(.accessory) // menu bar only, no Dock icon
app.run()
