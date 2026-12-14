import CryptoKit
import Foundation

/// The sign-in of Google and the part of Drive that backups use, in memory, on a `StandIn`.
nonisolated final class DriveStandIn: @unchecked Sendable {
    struct Stored { var id: String, name: String, marks: [String: String], bytes = Data(), folder = false }
    struct Session { var name: String, marks: [String: String], size: Int, got = Data(), done: String? = nil }

    let web: StandIn
    private let lock = NSRecursiveLock()
    private var n = 0
    private(set) var files: [Stored] = [], sessions: [String: Session] = [:], log: [String] = [], forms: [String] = []
    var token = "t1", scope = "https://www.googleapis.com/auth/drive.file", damage = false
    /// Answers a request in the place of Drive.
    var first: (@Sendable (String) -> StandIn.Reply?)?
    var renewal: (@Sendable () -> StandIn.Reply)?
    /// The next upload breaks off after this much.
    var cut: Int?

    init(_ web: StandIn) {
        self.web = web
        for p in ["/auth", "/token", "/drive/v3/about", "/drive/v3/files", "/upload/drive/v3/files"] { web.on(p) { [unowned self] in answer($0) } }
    }
    private func locked<T>(_ f: () -> T) -> T { lock.lock(); defer { lock.unlock() }; return f() }
    var names: Set<String> { locked { Set(files.filter { !$0.folder }.map(\.name)) } }
    var puts: [String] { locked { log.filter { $0.hasPrefix("PUT") }.map { String($0.split(separator: "bytes ").last ?? "") } } }
    func forget() { locked { log = []; forms = [] } }
    func stored(_ id: String) -> Data? { locked { files.first { $0.id == id }?.bytes } }
    func arrived(_ count: Int, of whole: Data) { locked { for k in sessions.keys { sessions[k]?.got = whole.prefix(count) } } }
    @discardableResult func add(_ name: String, at: Int, phone: String, device: String = "", _ bytes: Data = Data(count: 3)) -> String {
        locked { n += 1; keep(Stored(id: "f\(n)", name: name, marks: ["caboose": "backup", "at": "\(at)", "phone": phone, "device": device], bytes: bytes)); return "f\(n)" }
    }
    private func keep(_ f: Stored) { files.append(f); web.on("/drive/v3/files/\(f.id)") { [unowned self] in answer($0) } }

    static func error(_ code: Int, _ reason: String) -> StandIn.Reply { .json(code, #"{"error":{"code":\#(code),"errors":[{"reason":"\#(reason)"}]}}"#) }
    private func show(_ f: Stored) -> [String: Any] {
        var o: [String: Any] = ["id": f.id, "name": f.name, "appProperties": f.marks, "createdTime": "2026-12-12T10:00:00.000Z"]
        if !f.folder { o["size"] = "\(f.bytes.count)"; o["md5Checksum"] = damage ? "0" : Insecure.MD5.hash(data: f.bytes).map { String(format: "%02x", $0) }.joined() }
        return o
    }
    private static func json(_ o: Any) -> StandIn.Reply { StandIn.Reply(type: "application/json", pieces: [try! JSONSerialization.data(withJSONObject: o)]) }

    private func answer(_ r: StandIn.Request) -> StandIn.Reply {
        locked {
            let url = URLComponents(string: r.path)!, path = url.path, range = r.headers["content-range"] ?? ""
            func query(_ k: String) -> String { url.queryItems?.first { $0.name == k }?.value ?? "" }
            let call = "\(r.method) \(path)" + (range.isEmpty ? "" : " \(range)")
            log.append(call)
            if let a = first?(call) { return a }
            // A person would press a button here. This one says yes at once.
            if path == "/auth" { return .init(code: 302, type: "text/html", headers: ["Location": "\(query("redirect_uri"))?code=abc&state=\(query("state"))"], pieces: []) }
            if path == "/token" {
                forms.append(r.body)
                if let renewal { return renewal() }
                n += 1; token = "t\(n + 1)"
                var o: [String: Any] = ["access_token": token, "expires_in": 3600, "scope": scope]
                if r.body.contains("authorization_code") { o["refresh_token"] = "refresh-1" }
                return Self.json(o)
            }
            guard r.headers["authorization"] == "Bearer \(token)" else { return Self.error(401, "authError") }
            let body = (try? JSONSerialization.jsonObject(with: r.bytes)) as? [String: Any] ?? [:], marks = body["appProperties"] as? [String: String] ?? [:]
            switch path {
            case "/drive/v3/about": return Self.json(["user": ["emailAddress": "sam@example.com"]])
            case "/drive/v3/files" where r.method == "GET": return Self.json(["files": files.filter { $0.folder == query("q").contains("value='folder'") }.map(show)])
            case "/drive/v3/files": n += 1; let f = Stored(id: "f\(n)", name: body["name"] as? String ?? "", marks: marks, folder: true); keep(f); return Self.json(show(f))
            case "/upload/drive/v3/files":
                n += 1
                sessions["s\(n)"] = Session(name: body["name"] as? String ?? "", marks: marks, size: Int(r.headers["x-upload-content-length"] ?? "") ?? 0)
                open("s\(n)")
                return .init(type: "application/json", headers: ["Location": "\(web.url)/upload/s\(n)"], pieces: [])
            case _ where path.hasPrefix("/drive/v3/files/"):
                guard let i = files.firstIndex(where: { path.hasSuffix("/" + $0.id) }) else { return Self.error(404, "notFound") }
                if r.method == "DELETE" { files.remove(at: i); return .json(204, "") }
                guard query("alt") == "media" else { return Self.json(show(files[i])) }
                guard let m = r.headers["range"]?.firstMatch(of: /bytes=(\d+)-(\d+)/) else { return .init(type: "application/octet-stream", pieces: [files[i].bytes]) }
                return .init(code: 206, type: "application/octet-stream", pieces: [files[i].bytes[Int(m.1)!...min(Int(m.2)!, files[i].bytes.count - 1)]])
            default: return put(path.split(separator: "/").last.map(String.init) ?? "", range, r.bytes)
            }
        }
    }
    func open(_ session: String) { web.on("/upload/\(session)") { [unowned self] in answer($0) } }
    private func put(_ id: String, _ range: String, _ bytes: Data) -> StandIn.Reply {
        guard var s = sessions[id] else { return Self.error(404, "notFound") }
        defer { sessions[id] = s }
        if let d = s.done, let f = files.first(where: { $0.id == d }) { return Self.json(show(f)) }
        if let m = range.firstMatch(of: /bytes (\d+)-/), let from = Int(m.1), from <= s.got.count {
            s.got = s.got.prefix(from) + bytes
            if let c = cut { cut = nil; s.got = s.got.prefix(c); return .init(pieces: [], silent: true) }
        }
        guard s.got.count == s.size else { return .init(code: 308, type: "text/plain", headers: s.got.isEmpty ? [:] : ["Range": "bytes=0-\(s.got.count - 1)"], pieces: []) }
        n += 1
        let f = Stored(id: "f\(n)", name: s.name, marks: s.marks, bytes: Data(s.got))
        keep(f); s.done = f.id
        return Self.json(show(f))
    }
}
