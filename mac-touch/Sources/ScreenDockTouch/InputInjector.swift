import AppKit
import CoreGraphics
import TouchCore

/// Replays verified touch messages as mouse input (CGEvent) on the mirrored display.
/// Needs Accessibility permission; without it macOS drops the events silently.
final class InputInjector {
    private let streamWidth: Int
    private let streamHeight: Int
    private var buttonDown = false
    private var lastUp: (time: TimeInterval, point: CGPoint)?
    private var clickCount: Int64 = 1

    init(streamWidth: Int, streamHeight: Int) {
        self.streamWidth = streamWidth
        self.streamHeight = streamHeight
    }

    func handle(_ m: TouchMessage) {
        if m.kind == .text { typeText(m.text); return }
        if m.kind == .key { pressKey(m.key, mods: m.mods); return }
        guard let display = targetDisplay() else { return }
        let p = DisplayMapping.point(m.x, m.y, on: display)
        switch m.kind {
        case .down:
            let now = ProcessInfo.processInfo.systemUptime
            if let last = lastUp, now - last.time < 0.45, hypot(last.point.x - p.x, last.point.y - p.y) < 8 {
                clickCount += 1
            } else {
                clickCount = 1
            }
            post(.mouseMoved, p, .left)
            post(.leftMouseDown, p, .left)
            buttonDown = true
        case .move:
            post(buttonDown ? .leftMouseDragged : .mouseMoved, p, .left)
        case .up:
            post(.leftMouseUp, p, .left)
            buttonDown = false
            lastUp = (ProcessInfo.processInfo.systemUptime, p)
        case .rclick:
            clickCount = 1
            post(.mouseMoved, p, .right)
            post(.rightMouseDown, p, .right)
            post(.rightMouseUp, p, .right)
        case .text, .key:
            return
        case .scroll:
            post(.mouseMoved, p, .left)
            // Natural scrolling: content follows the fingers, like a trackpad.
            let dy = Int32((m.dy * display.frame.height).rounded())
            let dx = Int32((m.dx * display.frame.width).rounded())
            if dy != 0 || dx != 0,
               let e = CGEvent(scrollWheelEvent2Source: nil, units: .pixel, wheelCount: 2, wheel1: dy, wheel2: dx, wheel3: 0) {
                e.post(tap: .cghidEventTap)
            }
        }
    }

    /// Types characters as Unicode (works for any layout, accents and emoji).
    private func typeText(_ text: String) {
        for ch in text {
            if ch == "\n" || ch == "\r" { pressKey("enter", mods: []); continue }
            if ch == "\t" { pressKey("tab", mods: []); continue }
            let utf16 = Array(String(ch).utf16)
            for down in [true, false] {
                guard let e = CGEvent(keyboardEventSource: nil, virtualKey: 0, keyDown: down) else { continue }
                e.flags = []
                e.keyboardSetUnicodeString(stringLength: utf16.count, unicodeString: utf16)
                e.post(tap: .cghidEventTap)
            }
        }
    }

    /// Named key or shortcut ("char:c" + ["cmd"]) as a real key press with modifiers.
    private func pressKey(_ key: String, mods: [String]) {
        guard let code = KeyCodes.code(for: key) else { return }
        var flags: CGEventFlags = []
        if mods.contains("cmd") { flags.insert(.maskCommand) }
        if mods.contains("shift") { flags.insert(.maskShift) }
        if mods.contains("alt") { flags.insert(.maskAlternate) }
        if mods.contains("ctrl") { flags.insert(.maskControl) }
        for down in [true, false] {
            guard let e = CGEvent(keyboardEventSource: nil, virtualKey: code, keyDown: down) else { continue }
            e.flags = flags
            e.post(tap: .cghidEventTap)
        }
    }

    /// Release the button if the tablet goes away mid-drag.
    func reset() {
        if buttonDown, let d = targetDisplay() {
            post(.leftMouseUp, CGPoint(x: d.frame.midX, y: d.frame.midY), .left)
        }
        buttonDown = false
    }

    private func post(_ type: CGEventType, _ p: CGPoint, _ button: CGMouseButton) {
        guard let e = CGEvent(mouseEventSource: nil, mouseType: type, mouseCursorPosition: p, mouseButton: button) else { return }
        if type == .leftMouseDown || type == .leftMouseUp || type == .rightMouseDown || type == .rightMouseUp {
            e.setIntegerValueField(.mouseEventClickState, value: clickCount)
        }
        e.post(tap: .cghidEventTap)
    }

    private func targetDisplay() -> DisplayMapping.Display? {
        var count: UInt32 = 0
        CGGetActiveDisplayList(0, nil, &count)
        var ids = [CGDirectDisplayID](repeating: 0, count: Int(count))
        CGGetActiveDisplayList(count, &ids, &count)
        let main = CGMainDisplayID()
        let displays = ids.map { id -> DisplayMapping.Display in
            let mode = CGDisplayCopyDisplayMode(id)
            return DisplayMapping.Display(
                id: id, frame: CGDisplayBounds(id),
                pixelWidth: mode?.pixelWidth ?? CGDisplayPixelsWide(id),
                pixelHeight: mode?.pixelHeight ?? CGDisplayPixelsHigh(id),
                isMain: id == main,
                model: CGDisplayModelNumber(id),
                mirrorsId: CGDisplayMirrorsDisplay(id))
        }
        return DisplayMapping.target(displays: displays, streamWidth: streamWidth, streamHeight: streamHeight)
    }
}
