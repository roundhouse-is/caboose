import Foundation

/// What is known of one PDF before a new one is made of it. The Android app has the same rules, held by `computer/look.json` and
/// `computer/works.json`.
nonisolated enum BeforeStart: Equatable, Sendable {
    /// The new PDF will not have these things of it.
    case willLose([LeftBehind])
    case nothingIsLost
    /// Nothing can be made of it.
    case inTheWay(ComputerWhy)
    /// Never the same as `nothingIsLost`: the page says `ComputerWords.beforeAPdf`.
    case notKnown

    /// One for each of `count` files. `answer` is nil when none came.
    static func read(_ count: Int, _ answer: ComputerCallResult?) -> [BeforeStart] {
        var files: [ComputerLook] = []
        if case .looked(let looked) = answer { files = looked.files }
        return (0..<count).map { $0 < files.count ? read(files[$0]) : .notKnown }
    }

    private static func read(_ look: ComputerLook) -> BeforeStart {
        switch look {
        case .willLose(let l):
            let what = LeftBehind.read(l.leftBehind)
            // Something is lost that this app has no word for.
            return l.leftBehind.isEmpty ? .nothingIsLost : what.isEmpty ? .notKnown : .willLose(what)
        case .inTheWay(let l): return .inTheWay(l.why)
        case .notLookedAt: return .notKnown
        }
    }
}

/// Asks what new PDFs will lose while the person still decides. The start does not wait for it. The computer has one look at a time for a
/// phone.
@MainActor final class LookAhead {
    private let call: (ComputerCall) async throws -> ComputerCallResult?
    private var newest = 0
    init(call: @escaping (ComputerCall) async throws -> ComputerCallResult?) { self.call = call }

    /// One for each file of `job`, in its order. Nil when a newer look has begun: that one counts, and this answer is for files of before.
    func into(_ job: ComputerWhatJobInner, can: [String]) async throws -> [BeforeStart]? {
        newest += 1
        let mine = newest
        let asks = switch job.job {
        case .joinPdfs, .splitPdf: ComputerCan.read(can).contains(.lookInto)
        default: false
        }
        var answer: ComputerCallResult?
        if asks { do { answer = try await call(.lookInto(.init(job: job.job, from: job.from))) } catch let e where e is CancellationError || Task.isCancelled { throw e } catch {} }
        return newest == mine ? BeforeStart.read(job.from.count, answer) : nil
    }
}
