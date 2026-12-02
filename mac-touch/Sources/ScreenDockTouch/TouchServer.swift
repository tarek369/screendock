import AppKit
import CryptoKit
import Foundation
import Network
import TouchCore

/// TCP listener on port 47610. One tablet controls the Mac at a time; a new tablet must be
/// allowed on the Mac (matching 6-digit code) before any of its input is used.
final class TouchServer {
    private var listener: NWListener?
    private var sessions: [ObjectIdentifier: Session] = [:]
    private let queue = DispatchQueue(label: "screendock.touch.server")
    /// Pairing prompts shown recently (rate limit: a stranger cannot spam the Mac with prompts).
    private var promptTimes: [Date] = []
    private var promptOpen = false
    var onStatusChange: (() -> Void)?

    /// Name of the tablet currently in control, if any.
    var controller: String? { queue.sync { sessions.values.first(where: { $0.ready })?.tabletName } }

    func start() {
        queue.async { [self] in
            guard listener == nil else { return }
            do {
                let l = try NWListener(using: .tcp, on: NWEndpoint.Port(rawValue: TouchProtocol.port)!)
                l.newConnectionHandler = { [weak self] c in self?.accept(c) }
                l.stateUpdateHandler = { state in NSLog("ScreenDock Touch listener: \(state)") }
                l.start(queue: queue)
                listener = l
            } catch {
                NSLog("ScreenDock Touch: cannot listen on \(TouchProtocol.port): \(error)")
            }
        }
    }

    func stop() {
        queue.async { [self] in
            listener?.cancel()
            listener = nil
            sessions.values.forEach { $0.close() }
            sessions.removeAll()
            notify()
        }
    }

    func disconnect(deviceId: String) {
        queue.async { [self] in sessions.values.filter { $0.tabletId == deviceId }.forEach { $0.close() } }
    }

    private func notify() { onStatusChange?() }

    private func accept(_ c: NWConnection) {
        let s = Session(connection: c, server: self)
        sessions[ObjectIdentifier(s)] = s
        s.start(queue: queue)
    }

    fileprivate func ended(_ s: Session) {
        sessions.removeValue(forKey: ObjectIdentifier(s))
        notify()
    }

    fileprivate func becameReady(_ s: Session) {
        // One controller at a time: the newest wins.
        sessions.values.filter { $0 !== s && $0.ready }.forEach { $0.close() }
        notify()
    }

    /// Ask the user (main thread) whether this tablet may control the Mac. Calls back on `queue`.
    fileprivate func askToPair(name: String, code: String, reply: @escaping (Bool) -> Void) {
        let now = Date()
        promptTimes = promptTimes.filter { now.timeIntervalSince($0) < 600 }
        guard !promptOpen, promptTimes.count < 3 else { reply(false); return }
        promptOpen = true
        promptTimes.append(now)
        DispatchQueue.main.async { [self] in
            NSApp.activate(ignoringOtherApps: true)
            let alert = NSAlert()
            alert.messageText = "Allow “\(name)” to control this Mac?"
            alert.informativeText = "Code: \(code)\n\nOnly allow it if the same code is shown on the tablet. The tablet will be able to click, drag and scroll on this Mac while it mirrors the screen."
            alert.addButton(withTitle: "Allow")
            alert.addButton(withTitle: "Don’t Allow")
            let timer = Timer(timeInterval: 60, repeats: false) { _ in NSApp.abortModal() }
            RunLoop.main.add(timer, forMode: .modalPanel)
            let allowed = alert.runModal() == .alertFirstButtonReturn
            timer.invalidate()
            queue.async { [self] in
                promptOpen = false
                reply(allowed)
            }
        }
    }
}

/// One tablet connection: hello -> auth or pair -> verified touch lines.
private final class Session {
    private let connection: NWConnection
    private unowned let server: TouchServer
    private let key = P256.KeyAgreement.PrivateKey()
    private let nonce = Data((0..<16).map { _ in UInt8.random(in: 0...255) })
    private var buffer = Data()
    private var verifier: LineVerifier?
    private var injector: InputInjector?
    private var closed = false
    private(set) var tabletId: String?
    private(set) var tabletName = "ScreenDock tablet"
    var ready: Bool { verifier != nil }

    private static let maxLine = 4096

    init(connection: NWConnection, server: TouchServer) {
        self.connection = connection
        self.server = server
    }

    func start(queue: DispatchQueue) {
        connection.stateUpdateHandler = { [weak self] state in
            switch state {
            case .ready: self?.sendHello()
            case .failed, .cancelled: self?.finish()
            default: break
            }
        }
        connection.start(queue: queue)
        receive()
    }

    func close() {
        connection.cancel()
        finish()
    }

    private func finish() {
        guard !closed else { return }
        closed = true
        injector?.reset()
        server.ended(self)
    }

    private func sendHello() {
        send([
            "t": "hello", "v": TouchProtocol.version, "app": AppInfo.version, "mid": PairingStore.macId,
            "name": Host.current().localizedName ?? "Mac",
            "pk": key.publicKey.x963Representation.base64EncodedString(),
            "nonce": nonce.base64EncodedString(),
        ])
    }

    private func send(_ obj: [String: Any]) {
        guard let d = try? JSONSerialization.data(withJSONObject: obj) else { return }
        connection.send(content: d + Data("\n".utf8), completion: .contentProcessed { _ in })
    }

    private func fail(_ code: String) {
        send(["t": "error", "code": code])
        connection.send(content: nil, isComplete: true, completion: .contentProcessed { [weak self] _ in self?.close() })
    }

    private func receive() {
        connection.receive(minimumIncompleteLength: 1, maximumLength: 16384) { [weak self] data, _, done, error in
            guard let self, !self.closed else { return }
            if let data { self.buffer.append(data) }
            while let nl = self.buffer.firstIndex(of: 0x0A) {
                let lineData = self.buffer[self.buffer.startIndex..<nl]
                self.buffer.removeSubrange(self.buffer.startIndex...nl)
                if let line = String(data: lineData, encoding: .utf8) { self.handle(line) }
                if self.closed { return }
            }
            if self.buffer.count > Session.maxLine { self.close(); return }
            if done || error != nil { self.close(); return }
            self.receive()
        }
    }

    private func handle(_ line: String) {
        if var v = verifier {
            do {
                let m = try v.verify(line)
                verifier = v
                injector?.handle(m)
            } catch {
                NSLog("ScreenDock Touch: dropped a message (\(error))")
            }
            return
        }
        guard let obj = try? JSONSerialization.jsonObject(with: Data(line.utf8)) as? [String: Any],
              let t = obj["t"] as? String, let id = obj["id"] as? String, !id.isEmpty, id.count <= 64,
              let pkB64 = obj["pk"] as? String, let pkT = Data(base64Encoded: pkB64), pkT.count == 65
        else { fail("bad_hello"); return }
        tabletId = id
        tabletName = String((obj["name"] as? String ?? "ScreenDock tablet").prefix(60))
        let w = (obj["w"] as? NSNumber)?.intValue ?? 0
        let h = (obj["h"] as? NSNumber)?.intValue ?? 0
        let pkM = key.publicKey.x963Representation

        switch t {
        case "auth":
            guard let secret = PairingStore.secret(id: id),
                  let proofHex = obj["proof"] as? String, let proof = TouchProtocol.unhex(proofHex),
                  TouchProtocol.equal(proof, TouchProtocol.authProof(pairSecret: secret, nonceMac: nonce, pkTablet: pkT, pkMac: pkM))
            else { fail("unpaired"); return }
            begin(secret: secret, pkT: pkT, pkM: pkM, w: w, h: h, paired: false)
        case "pair":
            guard let shared = try? TouchProtocol.sharedSecret(own: key, peerX963: pkT) else { fail("bad_key"); return }
            let code = TouchProtocol.sas(shared: shared, pkTablet: pkT, pkMac: pkM)
            send(["t": "confirm"]) // tablet shows the code and waits
            server.askToPair(name: tabletName, code: code) { [weak self] allowed in
                guard let self, !self.closed else { return }
                guard allowed else { self.fail("denied"); return }
                let secret = TouchProtocol.pairSecret(shared: shared)
                PairingStore.save(id: id, name: self.tabletName, secret: secret)
                self.begin(secret: secret, pkT: pkT, pkM: pkM, w: w, h: h, paired: true)
            }
        default:
            fail("bad_hello")
        }
    }

    private func begin(secret: Data, pkT: Data, pkM: Data, w: Int, h: Int, paired: Bool) {
        verifier = LineVerifier(sessionKey: TouchProtocol.sessionKey(pairSecret: secret, nonceMac: nonce, pkTablet: pkT, pkMac: pkM))
        injector = InputInjector(streamWidth: w, streamHeight: h)
        send(["t": "ready", "paired": paired, "accessibility": AXIsProcessTrusted()])
        server.becameReady(self)
        NSLog("ScreenDock Touch: \(tabletName) is in control (\(w)x\(h))")
    }
}
