import CryptoKit
import Foundation
import XCTest
@testable import TouchCore

/// Same vectors as the Android TouchProtocolTest (computed with Python hashlib/hmac).
final class TouchCoreTests: XCTestCase {
    let shared = Data(repeating: 1, count: 32)
    let pkT = Data([4]) + Data(repeating: 2, count: 64)
    let pkM = Data([4]) + Data(repeating: 3, count: 64)
    let nonce = Data(repeating: 9, count: 16)

    func testVectors() throws {
        XCTAssertEqual(TouchProtocol.sas(shared: shared, pkTablet: pkT, pkMac: pkM), "980145")
        let pair = TouchProtocol.pairSecret(shared: shared)
        XCTAssertEqual(TouchProtocol.hex(pair), "56efec2ae8fae151619afbcac4ec2bcbcb1041ca3859ffc77690371310eec166")
        let session = TouchProtocol.sessionKey(pairSecret: pair, nonceMac: nonce, pkTablet: pkT, pkMac: pkM)
        XCTAssertEqual(TouchProtocol.hex(session), "654e0142592bddb138849e9ab31ef0492fd309fead26cc83f91b5924e21b2bc3")
        XCTAssertEqual(TouchProtocol.hex(TouchProtocol.authProof(pairSecret: pair, nonceMac: nonce, pkTablet: pkT, pkMac: pkM)),
                       "f0b9410d56c3032646fbbfcd7ef7ffb81543e06c320c0cc0119428bbbba77a7b")
        var v = LineVerifier(sessionKey: session)
        let line = #"{"s":1,"t":"down","x":0.50000,"y":0.25000}"# + "\tbcaceeb4bf118f74bdd340d958072e1267298a7ed441417c8c1d523318e3f959"
        let m = try v.verify(line)
        XCTAssertEqual(m.kind, .down); XCTAssertEqual(m.x, 0.5); XCTAssertEqual(m.y, 0.25)
        XCTAssertThrowsError(try v.verify(line)) // replay
    }

    func testKeyboardMessages() throws {
        let key = Data(repeating: 5, count: 32)
        var v = LineVerifier(sessionKey: key)
        func line(_ json: String) -> String { json + "\t" + TouchProtocol.hex(TouchProtocol.hmac(key: key, Data(json.utf8))) }
        let t = try v.verify(line(#"{"s":1,"t":"text","text":"héllo 👋"}"#))
        XCTAssertEqual(t.kind, .text); XCTAssertEqual(t.text, "héllo 👋")
        let k = try v.verify(line(#"{"s":2,"t":"key","k":"char:c","m":["cmd","evil"]}"#))
        XCTAssertEqual(k.key, "char:c"); XCTAssertEqual(k.mods, ["cmd"])
        XCTAssertThrowsError(try v.verify(line(#"{"s":3,"t":"text","text":""}"#)))
        XCTAssertThrowsError(try v.verify(line(#"{"s":4,"t":"down"}"#))) // pointer needs x/y
        XCTAssertEqual(KeyCodes.code(for: "char:C"), 8)
        XCTAssertEqual(KeyCodes.code(for: "enter"), 36)
        XCTAssertNil(KeyCodes.code(for: "char:é"))
        XCTAssertNil(KeyCodes.code(for: "f13"))
    }

    func testRejectsForgedLines() {
        var v = LineVerifier(sessionKey: Data(repeating: 7, count: 32))
        XCTAssertThrowsError(try v.verify(#"{"s":1,"t":"down","x":0.5,"y":0.5}"# + "\t00"))
        XCTAssertThrowsError(try v.verify("no tab here"))
        XCTAssertThrowsError(try v.verify("\tzz"))
    }

    func testEcdhInterop() throws {
        let a = P256.KeyAgreement.PrivateKey(), b = P256.KeyAgreement.PrivateKey()
        XCTAssertEqual(a.publicKey.x963Representation.count, 65)
        let s1 = try TouchProtocol.sharedSecret(own: a, peerX963: b.publicKey.x963Representation)
        let s2 = try TouchProtocol.sharedSecret(own: b, peerX963: a.publicKey.x963Representation)
        XCTAssertEqual(s1, s2); XCTAssertEqual(s1.count, 32)
    }

    func testAirPlayExtendedVersusMirrored() {
        let main = DisplayMapping.Display(id: 1, frame: CGRect(x: 0, y: 0, width: 1710, height: 1112), pixelWidth: 3420, pixelHeight: 2224, isMain: true)
        // Real values from a MacBook extending to ScreenDock (OnePlus Pad 3), Dec 2026.
        let ext = DisplayMapping.Display(id: 31, frame: CGRect(x: 1710, y: 0, width: 3052, height: 2160), pixelWidth: 3052, pixelHeight: 2160,
                                         isMain: false, model: 1634300528, mirrorsId: 0)
        XCTAssertTrue(ext.isAirPlay)
        // Extended: the AirPlay display, even when the tablet reported a different (advertised) size.
        XCTAssertEqual(DisplayMapping.target(displays: [main, ext], streamWidth: 3392, streamHeight: 2400), ext)
        // Mirrored: the display it mirrors.
        let mirrored = DisplayMapping.Display(id: 31, frame: CGRect(x: 0, y: 0, width: 1710, height: 1112), pixelWidth: 3420, pixelHeight: 2224,
                                              isMain: false, model: 1634300528, mirrorsId: 1)
        XCTAssertEqual(DisplayMapping.target(displays: [main, mirrored], streamWidth: 3052, streamHeight: 2160), main)
        // Mirrored and not listed: main.
        XCTAssertEqual(DisplayMapping.target(displays: [main], streamWidth: 3052, streamHeight: 2160), main)
    }

    func testDisplayTarget() {
        let main = DisplayMapping.Display(id: 1, frame: CGRect(x: 0, y: 0, width: 1470, height: 956), pixelWidth: 2940, pixelHeight: 1912, isMain: true)
        let airplay = DisplayMapping.Display(id: 2, frame: CGRect(x: 1470, y: 0, width: 1920, height: 1080), pixelWidth: 1920, pixelHeight: 1080, isMain: false)
        XCTAssertEqual(DisplayMapping.target(displays: [main, airplay], streamWidth: 1920, streamHeight: 1080), airplay)
        XCTAssertEqual(DisplayMapping.target(displays: [main, airplay], streamWidth: 3840, streamHeight: 2160), main)
        XCTAssertEqual(DisplayMapping.point(0, 0, on: airplay), CGPoint(x: 1470, y: 0))
        XCTAssertEqual(DisplayMapping.point(1, 1, on: main), CGPoint(x: 1469, y: 955))
        XCTAssertEqual(DisplayMapping.point(2, -1, on: main), CGPoint(x: 1469, y: 0))
    }
}
