import Foundation
import Synchronization
import Testing

nonisolated enum QueueProbe {
    private static let started = Mutex(false)

    static var enabled: Bool { ProcessInfo.processInfo.environment["QUEUE_PROBE"] != nil }

    static func start() {
        guard enabled else { return }
        let launch = started.withLock { was in
            if was { return false }
            was = true
            return true
        }
        guard launch else { return }
        let thread = Thread { run() }
        thread.name = "CabooseQueueProbe"
        thread.start()
    }

    static func mark(_ suite: String, _ edge: String) {
        guard enabled else { return }
        log("QUEUE_MARK \(suite) \(edge) pid=\(getpid())")
    }

    private static func run() {
        let pid = getpid()
        var lastBack = DispatchTime.now().uptimeNanoseconds
        while true {
            let sent = DispatchTime.now().uptimeNanoseconds
            let done = DispatchSemaphore(value: 0)
            DispatchQueue.global().async { done.signal() }
            if done.wait(timeout: .now() + .seconds(5)) == .timedOut {
                let late = DispatchTime.now().uptimeNanoseconds
                log("QUEUE_STALL pid=\(pid) waited=\(seconds(late - sent)) since=\(seconds(late - lastBack))")
                done.wait()
                let back = DispatchTime.now().uptimeNanoseconds
                log("QUEUE_BACK pid=\(pid) waited=\(seconds(back - sent))")
                lastBack = back
            } else {
                lastBack = DispatchTime.now().uptimeNanoseconds
            }
            let now = DispatchTime.now().uptimeNanoseconds
            let next = sent + 1_000_000_000
            if next > now { Thread.sleep(forTimeInterval: Double(next - now) / 1_000_000_000) }
        }
    }

    private static func seconds(_ nanos: UInt64) -> String {
        let tenths = Int((Double(nanos) / 100_000_000).rounded())
        return "\(tenths / 10).\(tenths % 10)s"
    }

    private static func log(_ line: String) {
        FileHandle.standardError.write(Data((line + "\n").utf8))
    }
}

@_cdecl("CabooseQueueProbeStart")
public nonisolated func CabooseQueueProbeStart() {
    QueueProbe.start()
}

nonisolated struct QueueProbeDriveTrait: SuiteTrait, TestScoping {
    var isRecursive: Bool { false }

    @concurrent func provideScope(for test: Test, testCase: Test.Case?, performing function: @concurrent @Sendable () async throws -> Void) async throws {
        QueueProbe.mark("DriveTests", "start")
        defer { QueueProbe.mark("DriveTests", "end") }
        try await function()
    }
}

extension Trait where Self == QueueProbeDriveTrait {
    nonisolated static var queueProbe: Self { QueueProbeDriveTrait() }
}
