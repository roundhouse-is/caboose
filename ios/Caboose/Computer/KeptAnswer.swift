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

    /// `here` bytes have arrived. On a slow line each try brings only a piece, so it goes on as long as one brings something new. `ask` gets the
    /// byte to begin at.
    static func takeUp(_ here: Int, isolation: isolated (any Actor)? = #isolation, _ ask: (Int) async throws -> Piece) async throws -> End {
        var from = here
        while true {
            let piece = try await ask(from)
            from += piece.bytes
            if piece.end != .brokeOff || piece.bytes <= 0 { return piece.end }
        }
    }
}
