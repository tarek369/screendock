import AppKit
import ApplicationServices
import Sparkle

/// Menu-bar UI: on/off, status, paired tablets (forget), Accessibility shortcut.
final class AppDelegate: NSObject, NSApplicationDelegate, NSMenuDelegate {
    private var statusItem: NSStatusItem!
    private let server = TouchServer()
    /// Sparkle: daily background checks against SUFeedURL (Info.plist), signed with SUPublicEDKey.
    private let updater = SPUStandardUpdaterController(startingUpdater: true, updaterDelegate: nil, userDriverDelegate: nil)
    private let defaults = UserDefaults.standard
    private var enabled: Bool {
        get { defaults.object(forKey: "enabled") as? Bool ?? true }
        set { defaults.set(newValue, forKey: "enabled") }
    }

    func applicationDidFinishLaunching(_ notification: Notification) {
        statusItem = NSStatusBar.system.statusItem(withLength: NSStatusItem.variableLength)
        statusItem.button?.image = NSImage(systemSymbolName: "hand.tap", accessibilityDescription: "ScreenDock Touch")
        let menu = NSMenu()
        menu.delegate = self
        statusItem.menu = menu
        server.onStatusChange = { [weak self] in DispatchQueue.main.async { self?.updateIcon() } }
        if !AXIsProcessTrusted() { promptAccessibility() }
        if enabled { server.start() }
        updateIcon()
    }

    private func updateIcon() {
        let name = !enabled ? "hand.raised.slash" : (server.controller != nil ? "hand.tap.fill" : "hand.tap")
        statusItem.button?.image = NSImage(systemSymbolName: name, accessibilityDescription: "ScreenDock Touch")
    }

    func menuNeedsUpdate(_ menu: NSMenu) {
        menu.removeAllItems()
        let title = NSMenuItem(title: "ScreenDock Touch", action: nil, keyEquivalent: "")
        title.isEnabled = false
        menu.addItem(title)
        let status: String
        if !AXIsProcessTrusted() {
            status = "Needs Accessibility permission"
        } else if !enabled {
            status = "Off"
        } else if let c = server.controller {
            status = "Controlled by \(c)"
        } else {
            status = "Waiting for a ScreenDock tablet"
        }
        let st = NSMenuItem(title: status, action: nil, keyEquivalent: "")
        st.isEnabled = false
        menu.addItem(st)
        if !AXIsProcessTrusted() {
            menu.addItem(item("Grant Accessibility Permission…", #selector(openAccessibility)))
        }
        menu.addItem(.separator())
        let toggle = item(enabled ? "Turn Touch Control Off" : "Turn Touch Control On", #selector(toggleEnabled))
        menu.addItem(toggle)

        let paired = PairingStore.all()
        let sub = NSMenu()
        if paired.isEmpty {
            let none = NSMenuItem(title: "No tablets paired yet", action: nil, keyEquivalent: "")
            none.isEnabled = false
            sub.addItem(none)
        } else {
            for p in paired {
                let forget = NSMenuItem(title: "Forget \(p.name)", action: #selector(forget(_:)), keyEquivalent: "")
                forget.target = self
                forget.representedObject = p.id
                sub.addItem(forget)
            }
        }
        let pairedItem = NSMenuItem(title: "Paired Tablets", action: nil, keyEquivalent: "")
        pairedItem.submenu = sub
        menu.addItem(pairedItem)
        menu.addItem(.separator())
        let check = NSMenuItem(title: "Check for Updates…", action: #selector(SPUStandardUpdaterController.checkForUpdates(_:)), keyEquivalent: "")
        check.target = updater
        menu.addItem(check)
        let version = NSMenuItem(title: "Version \(AppInfo.version)", action: nil, keyEquivalent: "")
        version.isEnabled = false
        menu.addItem(version)
        menu.addItem(item("Quit ScreenDock Touch", #selector(quit), key: "q"))
    }

    private func item(_ title: String, _ action: Selector, key: String = "") -> NSMenuItem {
        let i = NSMenuItem(title: title, action: action, keyEquivalent: key)
        i.target = self
        return i
    }

    @objc private func toggleEnabled() {
        enabled.toggle()
        if enabled { server.start() } else { server.stop() }
        updateIcon()
    }

    @objc private func forget(_ sender: NSMenuItem) {
        guard let id = sender.representedObject as? String else { return }
        PairingStore.remove(id: id)
        server.disconnect(deviceId: id)
    }

    @objc private func openAccessibility() { promptAccessibility() }

    private func promptAccessibility() {
        let opts = [kAXTrustedCheckOptionPrompt.takeUnretainedValue() as String: true] as CFDictionary
        _ = AXIsProcessTrustedWithOptions(opts)
    }

    @objc private func quit() { NSApp.terminate(nil) }
}

enum AppInfo {
    static var version: String { Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "dev" }
}
