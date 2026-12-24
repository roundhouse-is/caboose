import Foundation

/// What is known of the end of a work. Only after `here` the book hears `stored`, and only then may the computer hear `seen`.
nonisolated enum EndOf: Sendable {
    /// Everything that the computer has of it is on the phone.
    case here
    /// It still goes on, or no answer came. Ask again later.
    case notYet
    /// The computer has neither the work nor its list. The page says that the end is not known, and never that all is done.
    case notKnown
}

/// Brings the end of each work onto the phone, with every page of the files that did not work. Each page is on the disk before the next one is
/// asked for, so it goes on from there when the app was closed in between. `showList` asks the computer, with the work and `after`. `state`
/// takes the works of its state anew, nil when none came.
nonisolated struct WorkEnds {
    /// A job has at most 500 files, a zip 5,000, and a sort as many as lie in its folder. What is over it stays in `failed`.
    private static let most = 10_000
    /// In one go. Full ones would be 50.
    private static let pages = 200
    let works: KeptWorks
    let now: () -> Int
    let state: () async throws -> [ComputerWork]?
    let showList: (ComputerId, String?) async throws -> ComputerCallResult?

    /// `shown` is the work in the last state, nil when it is not there: then the state is taken again, because the list alone does not say how
    /// it ended.
    func fetch(_ work: ComputerId, _ shown: ComputerWork?) async throws -> EndOf {
        var kept = try works[work]
        if kept?.whole == true { return .here }
        var end = shown ?? kept?.shown
        if end == nil {
            guard let works = try await state() else { return .notYet }
            end = works.first { $0.work == work }
        }
        if let end {
            if !WorkRules.isOver(end) { return .notYet }
            if kept?.shown == nil {
                kept = try works.change(work, now()) {
                    $0.shown = end.with(nil); $0.tried = end.tried
                    $0.whole = end.tried.map { $0.more == nil || $0.files.count >= min($0.failed, Self.most) } ?? true
                }
            }
        }
        var asked = Set<String?>(), anew = false
        // The mark that the computer refused. The pages of before stay until the first new one is here: it may have none any more.
        var old: String?
        while kept?.whole != true {
            let after = old == nil ? kept?.tried?.more : nil
            // The rest comes with the next look.
            if asked.count == Self.pages { return .notYet }
            asked.insert(after)
            switch try await showList(work, after) {
            case .tried(let page):
                kept = try works.change(work, now()) {
                    if old != nil, !$0.whole, $0.tried?.more == old { $0.tried = nil }
                    Self.add(page, after, asked, to: &$0)
                }
                old = nil
            // The mark is of another list. That one cannot go on, so all of it is fetched once more.
            case .fault(let f) where f.why == .changed && after != nil && !anew:
                anew = true
                asked = []
                old = after
            // The computer does not have it any more: what is here is all. Before contract 3 it has no such list.
            case .fault(let f) where [.notFound, .expired, .callNotKnown].contains(f.why):
                if kept?.shown == nil { return .notKnown }
                kept = try works.change(work, now()) { $0.whole = true }
            default: return .notYet
            }
        }
        return .here
    }

    /// A page that does not go on from what is here came twice. The last one is the one that says so, that has nothing, that leads back to a
    /// page of before, or that brings all that failed. `most` ends it in any case.
    private static func add(_ page: ComputerTried, _ after: String?, _ asked: Set<String?>, to kept: inout KeptWork) {
        guard !kept.whole, kept.tried?.more == after else { return }
        let here = kept.tried?.files ?? [], back = page.more != nil && asked.contains(page.more)
        let files = here + (back ? page.files.filter { !here.contains($0) } : page.files), all = files.count >= min(page.failed, most)
        kept.tried = .init(asked: page.asked, worked: page.worked, failed: page.failed, files: Array(files.prefix(most)), more: all ? nil : page.more)
        kept.whole = all || page.more == nil || back || page.files.isEmpty
    }
}
