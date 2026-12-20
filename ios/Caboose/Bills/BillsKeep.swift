import Foundation

/// A bill read in a chat and Your bills, see docs/design/bills-folder.md, slice 2: once the folder is there, a bill to pay goes into it by itself
/// and its card says so, with a way back; before, the card offers to start it. A temporary chat keeps nothing. Pure. The same as `BillsKeep` of
/// the Android app.
nonisolated enum BillsKeep {
    /// What the card says about Your bills.
    enum Line: Equatable { case none, kept, start }

    /// True when `b` goes into Your bills by itself now. `yours`: the folder is there.
    static func keeps(_ b: Bill, temporary: Bool, yours: Bool) -> Bool { yours && open(b, temporary) && b.keptIn == nil }

    static func line(_ b: Bill, temporary: Bool, yours: Bool) -> Line {
        if temporary || b.kind != .pay { return .none }
        if b.keptIn != nil, b.keepDone != true { return .kept }
        return !yours && open(b, false) && b.keptIn == nil ? .start : .none
    }

    /// The card after Undo or Not a bill: its paper is out of the folder, and it does not go in again by itself.
    static func out(_ b: Bill) -> Bill { var b = b; b.keptIn = nil; b.keptPaper = nil; b.keepDone = true; return b }

    private static func open(_ b: Bill, _ temporary: Bool) -> Bool { !temporary && b.keepDone != true && b.kind == .pay }
}
