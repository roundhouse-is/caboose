import Foundation
import Synchronization

/// A request and the redirects after it, each sent as a request of its own. A task of URLSession that followed one redirect and is refused the
/// next can end with no answer and no error (iOS 27.2), and `data(for:)` then stops the app. A task that is refused its first one always
/// has its answer, so no task that may refuse one follows any.
nonisolated struct Hops {
    /// The request to go on with, or nil: what was asked, what URLSession would ask next, and the code of the answer.
    typealias Rule = @Sendable (_ was: URLRequest, _ new: URLRequest, _ code: Int) -> URLRequest?
    private(set) var request: URLRequest
    private let rule: Rule
    private var posted = false, left = 20
    init(_ request: URLRequest, _ rule: @escaping Rule) { self.request = request; self.rule = rule }

    /// Whether `request`, which is the next one then, goes out after this answer. `new`: what URLSession would have asked next. What saves or costs something is sent
    /// again once for the whole chain, so that no server gets it many times.
    mutating func goOn(_ new: URLRequest?, _ answer: URLResponse) throws -> Bool {
        guard let new, let http = answer as? HTTPURLResponse else { return false }
        var was = request
        // iOS can have made https of it by itself.
        was.url = http.url
        guard let to = rule(was, new, http.statusCode) else { return false }
        if to.httpMethod == "POST" { if posted { return false }; posted = true }
        if left == 0 { throw URLError(.httpTooManyRedirects) }
        left -= 1
        // The rest, such as the time it may take, is as it was asked for.
        if to.httpMethod != request.httpMethod { request.httpBody = nil }
        request.url = to.url; request.httpMethod = to.httpMethod
        // Setting them all at once leaves those that `to` does not have, such as a key.
        for name in (request.allHTTPHeaderFields ?? [:]).keys { request.setValue(nil, forHTTPHeaderField: name) }
        request.allHTTPHeaderFields = to.allHTTPHeaderFields
        return true
    }
}

/// Refuses every redirect. The task of one that is gone on with ends there, so nobody waits for its body.
nonisolated final class HeldRedirect: NSObject, URLSessionTaskDelegate {
    private let kept: Mutex<(hops: Hops, went: Bool, fault: Error?)>
    init(_ hops: Hops) { kept = Mutex((hops, false, nil)) }
    /// The chain with its next request, or nil when the answer is the last one.
    func next() throws -> Hops? { try kept.withLock { if let f = $0.fault { throw f }; return $0.went ? $0.hops : nil } }
    // The async form of this method crashes the compiler of Xcode 27.2.
    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse, newRequest: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
        let over = kept.withLock { k in
            do { k.went = try k.hops.goOn(newRequest, response) } catch { k.fault = error }
            return k.went || k.fault != nil
        }
        if over { task.cancel() }
        completionHandler(nil)
    }
}

nonisolated extension URLSession {
    /// As `data(for:)`, with the redirects that `rule` lets through.
    func data(for r: URLRequest, hops rule: @escaping Hops.Rule) async throws -> (Data, URLResponse) {
        try await chain(r, rule) { try await self.data(for: $0, delegate: $1) }
    }
    /// As `bytes(for:)`, with the redirects that `rule` lets through.
    func bytes(for r: URLRequest, hops rule: @escaping Hops.Rule) async throws -> (URLSession.AsyncBytes, URLResponse) {
        try await chain(r, rule) { try await self.bytes(for: $0, delegate: $1) }
    }
    /// The answer of the last request, which has the time and the pauses of any other. The redirects before it have together the time that one
    /// request has for its answer. That of a POST does not count, since its body can take long to go out, and `Hops` sends one twice at the most.
    func chain<T>(_ r: URLRequest, _ rule: @escaping Hops.Rule, _ ask: (URLRequest, HeldRedirect) async throws -> T) async throws -> T {
        // A request that names no limit of its own says 60, and the one of the session counts.
        let own = r.timeoutInterval == 60 ? configuration.timeoutIntervalForRequest : r.timeoutInterval
        let limit = min(own, configuration.timeoutIntervalForResource)
        var hops = Hops(r, rule), request = r, spent = Duration.zero
        while true {
            let stop = HeldRedirect(hops), began = ContinuousClock.now
            do {
                let got = try await ask(request, stop)
                guard let next = try stop.next() else { return got }
                hops = next
            } catch {
                guard let next = try stop.next() else { throw error }
                hops = next
            }
            if request.httpMethod != "POST" { spent += ContinuousClock.now - began }
            if spent / .seconds(1) >= limit { throw URLError(.timedOut) }
            request = hops.request
        }
    }
}

/// Keeps a key with the server it is for: a redirect is followed only to the same host, and never from https to http. `loose`, it is
/// followed anywhere when nothing but a question goes along, for what carries no key of its own. Either way a POST stays one.
nonisolated enum SameHost {
    static let rule: Hops.Rule = { next($0, $1, $2) }
    static let loose: Hops.Rule = { next($0, $1, $2, strict: false) }
    private static let asks: Set = ["GET", "HEAD", "PROPFIND"]
    /// `was` is the request that `code` answered. Nil when it is not sent on. After a 301 or 302 URLSession sends a POST on as a GET without
    /// its body, and the answer to that looks like success. So it goes again as it was when only http became https, and else not at all.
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
        // After a 307 or 308 the method and the body stay, and a conversation does not go to another host.
        guard up || from.host() == to.host() && from.scheme == to.scheme && from.port == to.port else { return strict || !Self.asks.contains(new.httpMethod ?? "GET") ? nil : new }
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
        let same = c.percentEncodedPath.hasSuffix(added)
        // Another page of the server that the person has: its root is no new address.
        if !same, let from = URL(string: base), from.scheme == to.scheme, from.host() == to.host(), from.port == to.port { return nil }
        c.percentEncodedPath = same ? String(c.percentEncodedPath.dropLast(added.count)) : ""
        c.user = nil; c.password = nil; c.query = nil; c.fragment = nil
        return c.string.map(bare).flatMap { $0 == bare(base) ? nil : $0 }
    }
    /// What stands after "sends Caboose on to" when a request was not followed, without a full stop. Nil for an answer that sends nowhere.
    /// `enter`: what the person can do with a new address, see `elsewhere`.
    static func sentOn(_ resp: URLResponse, base: String, enter: String = "enter it in Settings") -> String? {
        if let new = elsewhere(resp, base: base) { return "\(new). If that is its address now, \(enter)" }
        guard let http = resp as? HTTPURLResponse, (300..<400).contains(http.statusCode), let asked = http.url,
              let to = http.value(forHTTPHeaderField: "Location").flatMap({ URL(string: $0, relativeTo: asked)?.absoluteURL }),
              to.scheme == "http" || to.scheme == "https", to.host()?.isEmpty == false, var c = URLComponents(url: to, resolvingAgainstBaseURL: true) else { return nil }
        c.user = nil; c.password = nil; c.query = nil; c.fragment = nil
        guard let at = c.string else { return nil }
        return asked.scheme == "https" && to.scheme == "http" ? "\(at), which is not encrypted, so Caboose does not go there" : "\(at) and gives no answer. Its settings need a look"
    }
}
