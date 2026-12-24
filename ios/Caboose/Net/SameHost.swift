import Foundation

/// Keeps a key with the server it is for: a redirect is followed only to the same host, and never from https to http.
nonisolated final class SameHost: NSObject, URLSessionTaskDelegate {
    // The async form of this method crashes the compiler of Xcode 27.2.
    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse, newRequest: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
        completionHandler(Self.next(task.originalRequest, newRequest))
    }
    static func next(_ was: URLRequest?, _ new: URLRequest) -> URLRequest? {
        guard let was, let from = was.url, let to = new.url, from.host() == to.host(),
              (from.scheme == to.scheme && from.port == to.port) || (from.scheme == "http" && to.scheme == "https") else { return nil }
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
