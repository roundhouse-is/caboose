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
}
