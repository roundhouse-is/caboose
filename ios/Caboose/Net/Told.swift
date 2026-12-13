import Foundation

/// An error whose words were written for the person who reads them. The words of any other are for a developer and never reach a screen.
nonisolated protocol Told: LocalizedError {
    /// What the model reads instead, when a server said more than a person should see.
    var said: String { get }
}
extension Told { nonisolated var said: String { "" } }

extension Error {
    /// Its own words when they are meant for a person, else `other`.
    nonisolated func told(_ other: String) -> String { (self as? Told)?.errorDescription.flatMap { $0.isEmpty ? nil : $0 } ?? other }
}

/// The reason a server gave, for a line on the screen.
nonisolated enum Reason {
    /// " It said: No capacity." or nothing. A page, JSON, the text of an exception and the names of fields are for a developer.
    static func quote(_ said: String) -> String {
        let s = said.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !s.isEmpty, s.count <= 300, s.range(of: #"[{}<>\[\]\\\n]|\w_\w|\w::\w|\w\(|https?://|\b\w*(Error|Exception|Traceback)\b|0x[0-9a-fA-F]+"#, options: .regularExpression) == nil else { return "" }
        return " It said: \(s)" + (".!?".contains(s.last!) ? "" : ".")
    }
}
