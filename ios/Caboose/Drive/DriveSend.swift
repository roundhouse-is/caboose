import Foundation

/// Takes a file to its address, also when Caboose is not running.
protocol DriveCarrier: AnyObject {
    func put(_ r: URLRequest, _ file: URL, progress: @escaping (Int) -> Void) async throws -> DriveAnswer
    /// Waits for what is still on its way to `url` since an earlier start. How it ended is for Drive to say.
    func settle(_ url: URL, _ progress: @escaping (Int) -> Void) async
    /// Ends all that is on its way.
    func drop()
}

/// A session of iOS that goes on when Caboose was left or ended, and starts it again when a file has arrived. When the wait for a file is
/// cancelled, the file still goes on: only `drop` ends it.
final class DriveSend: NSObject, DriveCarrier, URLSessionDataDelegate {
    static let name = "\(Bundle.main.bundleIdentifier ?? "").drive"
    static let shared = DriveSend({
        let c = URLSessionConfiguration.background(withIdentifier: name)
        // iOS tries again by itself for so long.
        c.timeoutIntervalForResource = BackupPlan.day
        c.httpCookieAcceptPolicy = .never
        return c
    }())

    private nonisolated struct Tasks: @unchecked Sendable { let list: [URLSessionTask] }

    private final class Wait {
        let progress: (Int) -> Void
        var done: CheckedContinuation<DriveAnswer, Error>?
        var last = ContinuousClock.now
        var clock: Task<Void, Never>?

        init(progress: @escaping (Int) -> Void, done: CheckedContinuation<DriveAnswer, Error>) {
            self.progress = progress
            self.done = done
        }
        func finish(_ result: Result<DriveAnswer, Error>) {
            clock?.cancel(); clock = nil
            guard let c = done else { return }
            done = nil
            c.resume(with: result)
        }
    }

    private var waits: [Int: Wait] = [:], data: [Int: Data] = [:]
    /// The last redirect of a task.
    private var led: [Int: URLResponse] = [:]
    /// What ended while nobody waited for it.
    private var over: Set<Int> = []
    nonisolated private let sessionLock = NSLock()
    nonisolated(unsafe) private var _session: URLSession?
    private let configuration: URLSessionConfiguration
    private let quiet: Duration
    private let listTasks: (@Sendable () async -> [URLSessionTask])?
    private var session: URLSession {
        sessionLock.withLock {
            if let _session { return _session }
            let s = URLSession(configuration: configuration, delegate: self, delegateQueue: .main)
            _session = s
            return s
        }
    }
    init(_ configuration: URLSessionConfiguration, quiet: Duration = .seconds(30), allTasks: (@Sendable () async -> [URLSessionTask])? = nil) {
        self.configuration = configuration
        self.quiet = quiet
        self.listTasks = allTasks
    }
    nonisolated func invalidate() {
        sessionLock.withLock { defer { _session = nil }; return _session }?.invalidateAndCancel()
    }

    func put(_ r: URLRequest, _ file: URL, progress: @escaping (Int) -> Void) async throws -> DriveAnswer {
        let t = session.uploadTask(with: r, fromFile: file)
        return try await wait(t, progress) { t.resume() }
    }
    func settle(_ url: URL, _ progress: @escaping (Int) -> Void) async {
        let fetch: @Sendable () async -> [URLSessionTask] = listTasks ?? { [s = session] in await s.allTasks }
        let all = (await first(within: quiet) { Tasks(list: await fetch()) })?.list ?? []
        for t in all where t.originalRequest?.url == url && (t.state == .running || t.state == .suspended) && !over.contains(t.taskIdentifier) {
            // The count of such a task begins where its file does.
            let from = t.originalRequest?.value(forHTTPHeaderField: "Content-Range")?.split(separator: " ").last?.split(separator: "-").first.flatMap { Int($0) } ?? 0
            _ = try? await wait(t, { progress(from + $0) }) {}
        }
    }
    func drop() { sessionLock.withLock { _session }?.getAllTasks { @Sendable in $0.forEach { $0.cancel() } } }

    private func wait(_ t: URLSessionTask, _ progress: @escaping (Int) -> Void, _ begin: () -> Void) async throws -> DriveAnswer {
        let id = t.taskIdentifier, quiet = self.quiet
        return try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { c in
                if Task.isCancelled { return c.resume(throwing: CancellationError()) }
                let w = Wait(progress: progress, done: c)
                w.clock = Task { [weak self] in
                    while !Task.isCancelled {
                        let until = w.last + quiet
                        if until <= .now { break }
                        try? await Task.sleep(until: until, clock: .continuous)
                    }
                    guard !Task.isCancelled, let self, self.waits[id] === w else { return }
                    self.waits.removeValue(forKey: id)
                    self.data.removeValue(forKey: id)
                    t.cancel()
                    w.finish(.failure(DriveFault(.offline)))
                }
                waits[id] = w
                begin()
            }
        } onCancel: { Task { @MainActor in self.waits.removeValue(forKey: id)?.finish(.failure(CancellationError())) } }
    }

    // The queue of the delegate is the main one.
    nonisolated func urlSession(_ s: URLSession, task: URLSessionTask, didSendBodyData n: Int64, totalBytesSent all: Int64, totalBytesExpectedToSend: Int64) {
        MainActor.assumeIsolated {
            guard let w = waits[task.taskIdentifier] else { return }
            w.last = .now
            w.progress(Int(all))
        }
    }
    nonisolated func urlSession(_ s: URLSession, dataTask: URLSessionDataTask, didReceive new: Data) {
        MainActor.assumeIsolated {
            waits[dataTask.taskIdentifier]?.last = .now
            data[dataTask.taskIdentifier, default: Data()] += new
        }
    }
    nonisolated func urlSession(_ s: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse, newRequest: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
        var was = task.currentRequest
        was?.url = response.url; was?.httpBodyStream = nil
        // One task has to do here, since only that goes on without the app. One that followed a redirect and is refused the next can end
        // without an answer, so the redirect is kept for it.
        MainActor.assumeIsolated { led[task.taskIdentifier] = response }
        completionHandler(SameHost.next(was, newRequest, response.statusCode))
    }
    nonisolated func urlSession(_ s: URLSession, task: URLSessionTask, didCompleteWithError e: Error?) {
        let response = task.response
        MainActor.assumeIsolated {
            let id = task.taskIdentifier, body = data.removeValue(forKey: id) ?? Data(), last = led.removeValue(forKey: id)
            guard let w = waits.removeValue(forKey: id) else { over.insert(id); return }
            if let e { w.finish(.failure(e)) } else { w.finish(.success(DriveAnswer(response ?? last, body))) }
        }
    }
    nonisolated func urlSession(_ s: URLSession, didBecomeInvalidWithError e: Error?) {
        MainActor.assumeIsolated {
            let all = waits
            waits.removeAll()
            data.removeAll()
            led.removeAll()
            for w in all.values { w.finish(.failure(e ?? DriveFault(.offline))) }
        }
    }
}
