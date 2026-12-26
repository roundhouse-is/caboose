import Foundation
import Observation

/// A password or a code for one field of a website, as the person types it on the card that asks. It is only in here until `take` gives it to
/// the line to the computer: no chat, no draft, no notice, no log and no model has it. So this prints nothing of it.
@MainActor @Observable final class TypedSecret: Equatable, CustomStringConvertible, CustomReflectable {
    /// A code, not a password.
    let code: Bool
    /// Where it goes, which stays in sight above the field.
    let website: String
    /// The keyboard is open for it.
    var typing = false
    var text = "" { didSet { if text.count > Self.most { text = String(text.prefix(Self.most)) } } }
    var ready: Bool { !text.isEmpty }
    /// The contract takes no more.
    nonisolated static let most = 2_000

    init(code: Bool, website: String = "") { self.code = code; self.website = website }
    /// Gives it once and forgets it.
    func take() -> String { defer { text = "" }; return text }

    nonisolated static func == (a: TypedSecret, b: TypedSecret) -> Bool { a === b }
    nonisolated var description: String { "TypedSecret" }
    nonisolated var customMirror: Mirror { Mirror(self, children: []) }
}
