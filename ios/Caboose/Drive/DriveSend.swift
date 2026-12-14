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

    private struct Wait { let progress: (Int) -> Void, done: CheckedContinuation<DriveAnswer, Error> }
    private var waits: [Int: Wait] = [:], data: [Int: Data] = [:]
    /// What ended while nobody waited for it.
    private var over: Set<Int> = []
    private let configuration: URLSessionConfiguration
    private lazy var session = URLSession(configuration: configuration, delegate: self, delegateQueue: .main)
    init(_ configuration: URLSessionConfiguration) { self.configuration = configuration }

    func put(_ r: URLRequest, _ file: URL, progress: @escaping (Int) -> Void) async throws -> DriveAnswer {
        let t = session.uploadTask(with: r, fromFile: file)
        return try await wait(t, progress) { t.resume() }
    }
    func settle(_ url: URL, _ progress: @escaping (Int) -> Void) async {
        for t in await session.allTasks where t.originalRequest?.url == url && (t.state == .running || t.state == .suspended) && !over.contains(t.taskIdentifier) {
            // The count of such a task begins where its file does.
            let from = t.originalRequest?.value(forHTTPHeaderField: "Content-Range")?.split(separator: " ").last?.split(separator: "-").first.flatMap { Int($0) } ?? 0
            _ = try? await wait(t, { progress(from + $0) }) {}
        }
    }
    func drop() { session.getAllTasks { @Sendable in $0.forEach { $0.cancel() } } }

    private func wait(_ t: URLSessionTask, _ progress: @escaping (Int) -> Void, _ begin: () -> Void) async throws -> DriveAnswer {
        let id = t.taskIdentifier
        return try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { c in
                if Task.isCancelled { return c.resume(throwing: CancellationError()) }
                waits[id] = Wait(progress: progress, done: c)
                begin()
            }
        } onCancel: { Task { @MainActor in self.waits.removeValue(forKey: id)?.done.resume(throwing: CancellationError()) } }
    }

    // The queue of the delegate is the main one.
    nonisolated func urlSession(_ s: URLSession, task: URLSessionTask, didSendBodyData n: Int64, totalBytesSent all: Int64, totalBytesExpectedToSend: Int64) {
        MainActor.assumeIsolated { waits[task.taskIdentifier]?.progress(Int(all)) }
    }
    nonisolated func urlSession(_ s: URLSession, dataTask: URLSessionDataTask, didReceive new: Data) {
        MainActor.assumeIsolated { data[dataTask.taskIdentifier, default: Data()] += new }
    }
    nonisolated func urlSession(_ s: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse, newRequest: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
        completionHandler(SameHost.next(task.originalRequest, newRequest))
    }
    nonisolated func urlSession(_ s: URLSession, task: URLSessionTask, didCompleteWithError e: Error?) {
        let response = task.response
        MainActor.assumeIsolated {
            let id = task.taskIdentifier, body = data.removeValue(forKey: id) ?? Data()
            guard let w = waits.removeValue(forKey: id) else { over.insert(id); return }
            if let e { w.done.resume(throwing: e) } else { w.done.resume(returning: DriveAnswer(response, body)) }
        }
    }
}
