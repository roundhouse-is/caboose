import Foundation

/// Keeps a key with the server it is for: a redirect is followed only to the same host, and never from https to http. Not `strict`, it is
/// followed anywhere, for what carries no key of its own. Either way a POST stays one.
nonisolated final class SameHost: NSObject, URLSessionTaskDelegate {
    private let strict: Bool
    init(strict: Bool = true) { self.strict = strict }
    // The async form of this method crashes the compiler of Xcode 27.2.
    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse, newRequest: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
        completionHandler(Self.next(task.originalRequest, newRequest, response.statusCode, strict: strict))
    }
    /// Nil when it is not sent on. After a 301 or 302 URLSession sends a POST on as a GET without its body, and the answer to that looks
    /// like success. So it goes again as it was when only http became https, and else not at all.
    static func next(_ was: URLRequest?, _ new: URLRequest, _ code: Int = 307, strict: Bool = true) -> URLRequest? {
        guard let was, let from = was.url, let to = new.url else { return nil }
        let up = from.host() == to.host() && from.scheme == "http" && to.scheme == "https"
        if (300...302).contains(code), was.httpMethod != new.httpMethod {
            // A body that came from a file is not in `was`.
            guard up, was.httpBody != nil || was.httpMethod != "POST" else { return nil }
            var r = was
            r.url = to
            return r
        }
        guard up || from.host() == to.host() && from.scheme == to.scheme && from.port == to.port else { return strict ? nil : new }
        var r = new
        // URLSession drops this one by itself.
        r.setValue(was.value(forHTTPHeaderField: "Authorization"), forHTTPHeaderField: "Authorization")
        return r
    }
    /// Where a server sent a request that was not followed, as the person would enter it in place of `base`. Nil for an answer that sends
    /// nowhere, and for one that leads from https to http, which nobody should enter.
    static func elsewhere(_ resp: URLResponse, base: String) -> String? {
        guard let http = resp as? HTTPURLResponse, (300..<400).contains(http.statusCode), let asked = http.url,
              let to = http.value(forHTTPHeaderField: "Location").flatMap({ URL(string: $0, relativeTo: asked)?.absoluteURL }),
              to.scheme == "https" || to.scheme == "http" && asked.scheme == "http", to.host()?.isEmpty == false,
              var c = URLComponents(url: to, resolvingAgainstBaseURL: true) else { return nil }
        func bare(_ s: String) -> String { String(s.reversed().drop { $0 == "/" }.reversed()) }
        let root = bare(URLComponents(string: base)?.percentEncodedPath ?? "")
        let path = URLComponents(url: asked, resolvingAgainstBaseURL: true)?.percentEncodedPath ?? ""
        let added = path.hasPrefix(root) ? String(path.dropFirst(root.count)) : path
        c.percentEncodedPath = c.percentEncodedPath.hasSuffix(added) ? String(c.percentEncodedPath.dropLast(added.count)) : ""
        c.user = nil; c.password = nil; c.query = nil; c.fragment = nil
        return c.string.map(bare).flatMap { $0 == bare(base) ? nil : $0 }
    }
}
