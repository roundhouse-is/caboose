import Foundation

/// Takes up an answer that the computer kept when its line broke off. The Android app has the same rule, held by `computer/works.json`.
nonisolated enum KeptAnswer {
    enum End: Equatable, Sendable {
        case whole, brokeOff
        /// The computer said why there is no more of it, see `Refusal.repeat`.
        case refused(Refusal?)
    }

    /// What one try brought.
    struct Piece: Sendable { let bytes: Int, end: End }

    /// `here` bytes have arrived. On a slow line each try brings only a piece, so it goes on as long as one brings something new. When one
    /// brings nothing, `back` waits for the line, and is false when that takes too long: then one more try is the last. It
    /// hears whether this is the first time since something came. `ask` gets the byte to begin at.
    static func takeUp(_ here: Int, back: ((Bool) async -> Bool)? = nil, isolation: isolated (any Actor)? = #isolation, _ ask: (Int) async throws -> Piece) async throws -> End {
        var from = here, last = false, first = true
        while true {
            let piece = try await ask(from)
            from += piece.bytes
            if piece.end != .brokeOff || last { return piece.end }
            if piece.bytes <= 0 { guard let back else { return piece.end }; last = await !back(first); first = false } else { first = true }
        }
    }
}
