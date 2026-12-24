import Foundation

/// A key or a sign-in that is there, and that the Keychain does not give just now. Nothing is sent without it, and nothing is written over it.
nonisolated struct KeyShut: Told, Equatable {
    let message: String
    init(_ what: String = "key") { message = Self.words(what) }
    var errorDescription: String? { message }
    static func words(_ what: String) -> String { "This iPhone cannot open the saved \(what) right now. Nothing is lost, and Caboose tries again by itself." }
    /// The same as a reason inside a longer sentence.
    static let why = "this iPhone cannot open its key right now", whys = "this iPhone cannot open their keys right now"
}
