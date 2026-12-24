import Foundation

/// One value in the query of an address. `urlQueryAllowed` leaves "&" and "+" as they are: the first ends the value, and a server reads the
/// second as a blank.
nonisolated enum QueryText {
    private static let free = CharacterSet(charactersIn: "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~")
    static func of(_ s: String) -> String { s.addingPercentEncoding(withAllowedCharacters: free) ?? "" }
}

nonisolated extension URL {
    /// `appending(queryItems:)`, with each "+" encoded.
    func asking(_ items: [URLQueryItem]) -> URL {
        let u = appending(queryItems: items)
        guard var c = URLComponents(url: u, resolvingAgainstBaseURL: false), let q = c.percentEncodedQuery, q.contains("+") else { return u }
        c.percentEncodedQuery = q.replacing("+", with: "%2B")
        return c.url ?? u
    }
}
