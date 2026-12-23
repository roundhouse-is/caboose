import Foundation
import Network
import Synchronization

/// The way back from a sign-in page that only knows `https` and an address of this iPhone. It listens on this iPhone alone, sends the one
/// browser request it waits for on to the app's own scheme, and that ends the sheet. OpenRouter and OpenAI document a local address for apps
/// and no scheme, and an `https` link that opens the app would need a server file and a signed entitlement.
nonisolated final class Loopback: Sendable {
    private let host: String, path: String
    private struct State { var listener: NWListener?, port: NWEndpoint.Port? }
    private let state = Mutex(State())
    private let queue = DispatchQueue(label: "sign-in")
    /// Seconds for the listener of iOS to open or to let go. It takes a moment, and on a busy GitHub Mac a listener did neither for minutes.
    private static let bound = 10.0

    var callback: String { "http://\(host):\(state.withLock { $0.port?.rawValue ?? 0 })\(path)" }

    /// Nil when the phone gives no port.
    static func open(host: String = "localhost", path: String = "/signed-in") async -> Loopback? {
        let l = Loopback(host, path)
        return await l.listen() ? l : nil
    }
    private init(_ host: String, _ path: String) { self.host = host; self.path = path }
    deinit { state.withLock { $0.listener?.cancel() } }
    func close() { state.withLock { $0.listener?.cancel(); $0.listener = nil } }

    /// iOS takes the port from an app that was in the background, for example while a code was read from a mail. It is opened again under the
    /// same number, because the page already knows it.
    func reopen() async {
        // The old one lets go of the port once it is cancelled.
        if let old = state.withLock({ let l = $0.listener; $0.listener = nil; return l }) {
            await withCheckedContinuation { (gone: CheckedContinuation<Void, Never>) in
                let once = Mutex(false)
                old.stateUpdateHandler = { s in
                    guard case .cancelled = s, once.withLock({ let was = $0; $0 = true; return !was }) else { return }
                    gone.resume()
                }
                // Without that word the port may still be held, and then the new one fails and says so.
                DispatchQueue.global().asyncAfter(deadline: .now() + Self.bound) { if once.withLock({ let was = $0; $0 = true; return !was }) { gone.resume() } }
                nonisolated(unsafe) let listener = old
                queue.async { listener.cancel() }
            }
        }
        _ = await listen()
    }

    private func listen() async -> Bool {
        let p = NWParameters.tcp
        p.requiredInterfaceType = .loopback
        p.allowLocalEndpointReuse = true
        guard let l = try? NWListener(using: p, on: state.withLock { $0.port } ?? .any) else { return false }
        l.newConnectionHandler = { [weak self] c in guard let self else { return }; c.start(queue: queue); read(c, Data()) }
        nonisolated(unsafe) let listener = l
        let ready = await withCheckedContinuation { (done: CheckedContinuation<Bool, Never>) in
            let once = Mutex(false)
            l.stateUpdateHandler = { s in
                let ok: Bool? = switch s { case .ready: true; case .failed, .cancelled, .waiting: false; default: nil }
                guard let ok, once.withLock({ let was = $0; $0 = true; return !was }) else { return }
                done.resume(returning: ok)
            }
            DispatchQueue.global().asyncAfter(deadline: .now() + Self.bound) { if once.withLock({ let was = $0; $0 = true; return !was }) { done.resume(returning: false) } }
            queue.async { if once.withLock({ !$0 }) { listener.start(queue: self.queue) } }
        }
        guard ready else { queue.async { listener.cancel() }; return false }
        state.withLock { $0.listener = l; $0.port = l.port }
        return true
    }

    /// Where the browser goes from here. Nil for anything that is not the page coming back, such as a request for an icon.
    static func next(_ request: String, path: String = "/signed-in") -> String? {
        let first = request.prefix { $0 != "\r\n" && $0 != "\n" }.split(separator: " ")
        guard first.count == 3, first[0] == "GET", let c = URLComponents(string: String(first[1])), c.path == path else { return nil }
        return "\(OAuth.scheme):/signed-in" + (c.percentEncodedQuery.map { "?\($0)" } ?? "")
    }

    private func read(_ c: NWConnection, _ had: Data) {
        c.receive(minimumIncompleteLength: 1, maximumLength: 16_384) { [weak self] data, _, end, _ in
            guard let self else { c.cancel(); return }
            let all = had + (data ?? Data())
            // A browser that tries `https` first says something else than a word here, and then waits. Hung up on, it comes with `http`.
            if let first = all.first, first != UInt8(ascii: "G") { c.cancel(); return }
            guard all.range(of: Data("\r\n\r\n".utf8)) != nil else { if end || all.count > 16_384 { c.cancel() } else { read(c, all) }; return }
            let to = Self.next(String(decoding: all, as: UTF8.self), path: path)
            let head = to.map { "HTTP/1.1 302 Found\r\nLocation: \($0)" } ?? "HTTP/1.1 404 Not Found"
            c.send(content: Data("\(head)\r\nContent-Length: 0\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n".utf8), contentContext: .finalMessage, isComplete: true, completion: .contentProcessed { _ in c.cancel() })
        }
    }
}
