import Foundation

/// Brings the end of each work onto the phone, with every page of the files that did not work. Each page is on the disk before the next one is
/// asked for, so it goes on from there when the app was closed in between. `showList` asks the computer, with the work and `after`.
struct WorkEnds {
    let keep: ComputerKeep, computer: ComputerId
    let now: () -> Int
    let showList: (ComputerId, String?) async throws -> ComputerCallResult

    /// Whether everything that the computer has of this end is on the phone. Only then does the book hear `stored`, and only then may the
    /// computer hear `seen`. `shown` is the work in the state, nil when it is not there. After false or an error it is tried again.
    func fetch(_ work: ComputerId, _ shown: ComputerWork?) async throws -> Bool {
        var kept = try keep[computer, work]
        if kept?.whole == true { return true }
        if let shown, !WorkRules.isOver(shown) { return false }
        if let shown, kept?.shown == nil {
            kept = try keep.change(computer, work, now: now()) { $0.shown = shown.with(nil); $0.tried = shown.tried; $0.whole = shown.tried?.more == nil }
        }
        while kept?.whole != true {
            let after = kept?.tried?.more
            switch try await showList(work, after) {
            case .tried(let page): kept = try keep.change(computer, work, now: now()) { Self.add(page, after, to: &$0) }
            // Nothing failed, or the list is gone there. An older computer has none.
            case .fault(let f) where [.notFound, .expired, .callNotKnown].contains(f.why): kept = try keep.change(computer, work, now: now()) { $0.whole = true }
            default: return false
            }
        }
        return true
    }

    /// A page that does not go on from what is here came twice. One that leads nowhere is the last.
    private static func add(_ page: ComputerTried, _ after: String?, to kept: inout KeptWork) {
        guard !kept.whole, kept.tried?.more == after else { return }
        kept.tried = .init(asked: page.asked, worked: page.worked, failed: page.failed, files: (kept.tried?.files ?? []) + page.files, more: page.more)
        kept.whole = page.more == nil || page.more == after
    }
}
