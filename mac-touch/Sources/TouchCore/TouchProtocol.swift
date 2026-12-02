// ScreenDock Touch protocol v1 — Mac side. Mirrors app/.../touch/TouchProtocol.kt (see PROTOCOL.md).
// GPL-3.0, part of ScreenDock.
import CoreGraphics
import CryptoKit
import Foundation

public enum TouchProtocol {
    public static let port: UInt16 = 47610
    public static let version = 1

    /// 6-digit code both screens show while pairing.
    public static func sas(shared: Data, pkTablet: Data, pkMac: Data) -> String {
        var input = Data("screendock-touch sas".utf8)
        input.append(shared); input.append(pkTablet); input.append(pkMac)
        let h = Array(SHA256.hash(data: input))
        let n = (UInt64(h[0]) << 24) | (UInt64(h[1]) << 16) | (UInt64(h[2]) << 8) | UInt64(h[3])
        return String(format: "%06llu", n % 1_000_000)
    }

    public static func pairSecret(shared: Data) -> Data {
        hmac(key: shared, Data("screendock-touch pair".utf8))
    }

    public static func sessionKey(pairSecret: Data, nonceMac: Data, pkTablet: Data, pkMac: Data) -> Data {
        var d = Data("session".utf8); d.append(nonceMac); d.append(pkTablet); d.append(pkMac)
        return hmac(key: pairSecret, d)
    }

    public static func authProof(pairSecret: Data, nonceMac: Data, pkTablet: Data, pkMac: Data) -> Data {
        var d = Data("auth".utf8); d.append(nonceMac); d.append(pkTablet); d.append(pkMac)
        return hmac(key: pairSecret, d)
    }

    public static func hmac(key: Data, _ data: Data) -> Data {
        Data(HMAC<SHA256>.authenticationCode(for: data, using: SymmetricKey(data: key)))
    }

    /// ECDH (P-256) with the tablet's X9.63 public key -> raw 32-byte shared secret.
    public static func sharedSecret(own: P256.KeyAgreement.PrivateKey, peerX963: Data) throws -> Data {
        let peer = try P256.KeyAgreement.PublicKey(x963Representation: peerX963)
        let secret = try own.sharedSecretFromKeyAgreement(with: peer)
        return secret.withUnsafeBytes { Data($0) }
    }

    /// Constant-time comparison for proofs and line MACs.
    public static func equal(_ a: Data, _ b: Data) -> Bool {
        guard a.count == b.count else { return false }
        var diff: UInt8 = 0
        for i in 0..<a.count { diff |= a[a.startIndex + i] ^ b[b.startIndex + i] }
        return diff == 0
    }

    public static func hex(_ d: Data) -> String { d.map { String(format: "%02x", $0) }.joined() }

    public static func unhex(_ s: String) -> Data? {
        guard s.count % 2 == 0 else { return nil }
        var out = Data(capacity: s.count / 2)
        var i = s.startIndex
        while i < s.endIndex {
            let j = s.index(i, offsetBy: 2)
            guard let b = UInt8(s[i..<j], radix: 16) else { return nil }
            out.append(b)
            i = j
        }
        return out
    }
}

/// A verified touch or keyboard message.
public struct TouchMessage: Equatable {
    public enum Kind: String { case down, move, up, rclick, scroll, text, key }
    public let seq: Int64
    public let kind: Kind
    public let x: Double
    public let y: Double
    public let dx: Double
    public let dy: Double
    /// `text`: characters to type (at most 64 per message).
    public let text: String
    /// `key`: a named key ("enter", "left", ...) or "char:<c>" for a shortcut like cmd+c.
    public let key: String
    /// `key`: modifiers held, any of "cmd", "shift", "alt", "ctrl".
    public let mods: [String]
}

/// Verifies `<json>\t<hex mac>` lines and enforces increasing sequence numbers.
public struct LineVerifier {
    private let key: Data
    public private(set) var lastSeq: Int64 = 0

    public init(sessionKey: Data) { key = sessionKey }

    public enum Failure: Error { case malformed, badMac, replay, badMessage }

    public mutating func verify(_ line: String) throws -> TouchMessage {
        guard let tab = line.lastIndex(of: "\t") else { throw Failure.malformed }
        let json = String(line[..<tab])
        guard let mac = TouchProtocol.unhex(String(line[line.index(after: tab)...])),
              TouchProtocol.equal(mac, TouchProtocol.hmac(key: key, Data(json.utf8))) else { throw Failure.badMac }
        guard let obj = try? JSONSerialization.jsonObject(with: Data(json.utf8)) as? [String: Any],
              let seq = (obj["s"] as? NSNumber)?.int64Value,
              let t = obj["t"] as? String, let kind = TouchMessage.Kind(rawValue: t)
        else { throw Failure.badMessage }
        let x = (obj["x"] as? NSNumber)?.doubleValue
        let y = (obj["y"] as? NSNumber)?.doubleValue
        let pointer = kind != .text && kind != .key
        if pointer && (x == nil || y == nil) { throw Failure.badMessage }
        let text = String((obj["text"] as? String ?? "").prefix(64))
        let keyName = String((obj["k"] as? String ?? "").prefix(16))
        if kind == .text && text.isEmpty { throw Failure.badMessage }
        if kind == .key && keyName.isEmpty { throw Failure.badMessage }
        guard seq > lastSeq else { throw Failure.replay }
        lastSeq = seq
        func clamp(_ v: Double) -> Double { min(max(v, -1), 1) }
        let mods = (obj["m"] as? [String] ?? []).filter { ["cmd", "shift", "alt", "ctrl"].contains($0) }
        return TouchMessage(
            seq: seq, kind: kind, x: clamp(x ?? 0), y: clamp(y ?? 0),
            dx: clamp((obj["dx"] as? NSNumber)?.doubleValue ?? 0),
            dy: clamp((obj["dy"] as? NSNumber)?.doubleValue ?? 0),
            text: text, key: keyName, mods: mods)
    }
}

/// macOS virtual key codes (ANSI layout) for named keys and shortcut letters.
public enum KeyCodes {
    public static let named: [String: UInt16] = [
        "enter": 36, "tab": 48, "space": 49, "backspace": 51, "esc": 53, "delete": 117,
        "left": 123, "right": 124, "down": 125, "up": 126,
        "home": 115, "end": 119, "pageup": 116, "pagedown": 121,
    ]
    private static let letters: [Character: UInt16] = [
        "a": 0, "s": 1, "d": 2, "f": 3, "h": 4, "g": 5, "z": 6, "x": 7, "c": 8, "v": 9, "b": 11, "q": 12,
        "w": 13, "e": 14, "r": 15, "y": 16, "t": 17, "1": 18, "2": 19, "3": 20, "4": 21, "6": 22, "5": 23,
        "=": 24, "9": 25, "7": 26, "-": 27, "8": 28, "0": 29, "]": 30, "o": 31, "u": 32, "[": 33, "i": 34,
        "p": 35, "l": 37, "j": 38, "'": 39, "k": 40, ";": 41, "\\": 42, ",": 43, "/": 44, "n": 45, "m": 46,
        ".": 47, "`": 50,
    ]

    /// Key code for "enter" / "char:c"; nil when unknown.
    public static func code(for key: String) -> UInt16? {
        if key.hasPrefix("char:"), let c = key.dropFirst(5).lowercased().first { return letters[c] }
        return named[key]
    }
}

/// Pick which display the tablet shows, and map normalized points onto it.
public enum DisplayMapping {
    /// AirPlay displays report vendor 'aapl' and model 'airp' (CGDisplayModelNumber, FourCC).
    public static let airPlayModel: UInt32 = 0x6169_7270

    public struct Display: Equatable {
        public let id: UInt32
        public let frame: CGRect   // global coordinates, points
        public let pixelWidth: Int
        public let pixelHeight: Int
        public let isMain: Bool
        public let model: UInt32
        /// CGDisplayMirrorsDisplay: the display this one mirrors (0 = none).
        public let mirrorsId: UInt32
        public init(id: UInt32, frame: CGRect, pixelWidth: Int, pixelHeight: Int, isMain: Bool,
                    model: UInt32 = 0, mirrorsId: UInt32 = 0) {
            self.id = id; self.frame = frame; self.pixelWidth = pixelWidth; self.pixelHeight = pixelHeight
            self.isMain = isMain; self.model = model; self.mirrorsId = mirrorsId
        }
        public var isAirPlay: Bool { model == DisplayMapping.airPlayModel }
    }

    /// - Extended ("Use as Separate Display"): the AirPlay display itself.
    /// - Mirroring: the display the AirPlay display mirrors (usually the main one); macOS may
    ///   also not list a mirrored AirPlay display at all, then the main display.
    /// Several AirPlay displays: prefer the one whose pixel size matches the stream.
    public static func target(displays: [Display], streamWidth: Int, streamHeight: Int) -> Display? {
        let airplay = displays.filter { $0.isAirPlay }
        let ap = airplay.first(where: { $0.pixelWidth == streamWidth && $0.pixelHeight == streamHeight }) ?? airplay.first
        if let ap {
            if ap.mirrorsId != 0 { return displays.first(where: { $0.id == ap.mirrorsId }) ?? main(displays) }
            return ap
        }
        if streamWidth > 0, streamHeight > 0,
           let ext = displays.first(where: { !$0.isMain && $0.pixelWidth == streamWidth && $0.pixelHeight == streamHeight }) {
            return ext
        }
        return main(displays)
    }

    private static func main(_ displays: [Display]) -> Display? { displays.first(where: { $0.isMain }) ?? displays.first }

    public static func point(_ x: Double, _ y: Double, on d: Display) -> CGPoint {
        let cx = min(max(x, 0), 1), cy = min(max(y, 0), 1)
        return CGPoint(x: d.frame.minX + cx * (d.frame.width - 1), y: d.frame.minY + cy * (d.frame.height - 1))
    }
}
