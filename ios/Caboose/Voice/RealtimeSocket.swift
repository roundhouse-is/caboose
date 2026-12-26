import Foundation

/// Why a realtime session did not open or ended. `code` is the HTTP status of a refused upgrade, or the code of the server's error event.
nonisolated struct RealtimeFault: Error, Equatable {
    var status: Int?
    var code: String
}

/// One realtime session on the wire: JSON events both ways over `URLSessionWebSocketTask`, with the key in the upgrade request as on every
/// other request, and a ping every 20 seconds so that a quiet room does not look like a dead connection.
nonisolated final class RealtimeSocket: NSObject, URLSessionWebSocketDelegate, @unchecked Sendable {
    static let ping = Duration.seconds(20)
    private let request: URLRequest
    private var session: URLSession!
    private let lock = NSLock()
    private var events: AsyncThrowingStream<JSON, Error>.Continuation?
    private var current: URLSessionWebSocketTask?
    private var pinging: Task<Void, Never>?

    init(_ url: URL, key: String) {
        var r = URLRequest(url: url)
        if !key.isEmpty { r.setValue("Bearer \(key)", forHTTPHeaderField: "Authorization") }
        // The upgrade may wait until the server has loaded the model. Who waits for how long is decided in `RealtimeVoice`.
        r.timeoutInterval = 3_600
        request = r
        super.init()
        session = URLSession(configuration: .default, delegate: self, delegateQueue: nil)
    }

    /// What the server sends, until the session ends. A refused upgrade or a lost connection ends it with a `RealtimeFault` or the error.
    func open() -> AsyncThrowingStream<JSON, Error> {
        let (stream, c) = AsyncThrowingStream<JSON, Error>.makeStream()
        let t = session.webSocketTask(with: request)
        lock.withLock { events = c; current = t }
        t.resume()
        receive(t)
        pinging = Task { [weak self] in
            while (try? await Task.sleep(for: Self.ping)) != nil { self?.lock.withLock { self?.current }?.sendPing { _ in } }
        }
        c.onTermination = { [weak self] _ in self?.close() }
        return stream
    }
    private func receive(_ t: URLSessionWebSocketTask) {
        t.receive { [weak self] r in
            guard let self else { return }
            switch r {
            case .success(.string(let s)): if let j = JSON.parse(s) { yield(j) }; receive(t)
            case .success(.data(let d)): if let j = JSON.parse(String(decoding: d, as: UTF8.self)) { yield(j) }; receive(t)
            case .success: receive(t)
            case .failure(let e): end(fault(t) ?? e)
            }
        }
    }
    private func yield(_ j: JSON) { _ = lock.withLock { events }?.yield(j) }
    private func end(_ e: Error?) {
        let c = lock.withLock { let c = events; events = nil; return c }
        if let e { c?.finish(throwing: e) } else { c?.finish() }
    }
    /// The status of an upgrade that the server refused, or that it took the socket and it went.
    private func fault(_ t: URLSessionWebSocketTask) -> RealtimeFault? {
        guard let code = (t.response as? HTTPURLResponse)?.statusCode else { return nil }
        return code == 101 ? RealtimeFault(status: nil, code: RealtimeProbeRules.closed) : RealtimeFault(status: code, code: "http_\(code)")
    }

    func send(_ j: JSON) async throws {
        guard let t = lock.withLock({ current }) else { throw CancellationError() }
        try await t.send(.string(j.encoded))
    }

    /// Ends the session normally.
    func close() {
        pinging?.cancel(); pinging = nil
        lock.withLock { current }?.cancel(with: .normalClosure, reason: nil)
        end(nil)
        session.finishTasksAndInvalidate()
    }

    func urlSession(_ session: URLSession, webSocketTask: URLSessionWebSocketTask, didCloseWith code: URLSessionWebSocketTask.CloseCode, reason: Data?) {
        end(code == .normalClosure ? nil : RealtimeFault(status: nil, code: RealtimeProbeRules.closed))
    }
    func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        if let t = task as? URLSessionWebSocketTask, let f = fault(t) { end(f) } else if let error { end(error) }
    }
}
