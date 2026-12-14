import CryptoKit
import Foundation

/// One backup in the Drive. `phone` is the random name of the phone that it came from.
nonisolated struct DriveFile: Identifiable, Equatable, Sendable {
    var id: String, name = "", size = 0, at = Date.distantPast, md5 = "", device = "", phone = ""
    init(id: String, at: Date, phone: String) { self.id = id; self.at = at; self.phone = phone }
    init(_ o: JSON) {
        let p = o["appProperties"], made = o["createdTime"]?.text.flatMap { try? Date($0, strategy: .iso8601.year().month().day().time(includingFractionalSeconds: true)) }
        id = o["id"]?.text ?? ""; name = o["name"]?.text ?? ""; size = o["size"]?.text.flatMap(Int.init) ?? 0; md5 = o["md5Checksum"]?.text ?? ""
        at = p?["at"]?.text.flatMap(Int.init).map { Date(milliseconds: $0) } ?? made ?? .distantPast
        device = p?["device"]?.text ?? ""; phone = p?["phone"]?.text ?? ""
    }
}

nonisolated struct DriveAnswer: Sendable {
    var code: Int, headers: [String: String] = [:], data = Data()
    init(_ r: URLResponse?, _ data: Data) {
        let h = r as? HTTPURLResponse
        code = h?.statusCode ?? 0; self.data = data
        headers = Dictionary((h?.allHeaderFields ?? [:]).compactMap { k, v in (k as? String).map { ($0.lowercased(), "\(v)") } }) { a, _ in a }
    }
}

/// The Drive REST API, version 3, as far as backups need it. Every failure is a `DriveFault` with a line for the person.
struct DriveApi {
    static let folder = "Caboose backups", tries = 5
    /// The private mark on the folder and the files. Only this app sees it.
    private static let mark = "caboose", type = "application/octet-stream", fields = "id,name,size,createdTime,md5Checksum,appProperties", piece = 4 << 20
    private static let web: URLSession = {
        let c = URLSessionConfiguration.ephemeral
        c.timeoutIntervalForRequest = 30; c.httpCookieAcceptPolicy = .never
        return URLSession(configuration: c)
    }()

    let hosts: DriveHosts, carrier: any DriveCarrier, pause: (Int) async throws -> Void
    /// Gets the token that was refused, or nothing.
    let token: (String) async throws -> String

    /// No answer is a fault that passes.
    static func fault(_ e: Error) -> Error {
        if Task.isCancelled || e is CancellationError { return CancellationError() }
        return e is DriveFault ? e : DriveFault(.offline)
    }
    static func ask(_ r: URLRequest) async throws -> DriveAnswer {
        do { let (d, resp) = try await web.data(for: r, delegate: SameHost()); return DriveAnswer(resp, d) } catch { throw fault(error) }
    }
    private func send(_ r: URLRequest, by how: (URLRequest) async throws -> DriveAnswer = Self.ask) async throws -> DriveAnswer {
        var r = r, used = try await token("")
        for again in [true, false] {
            r.setValue("Bearer \(used)", forHTTPHeaderField: "Authorization")
            let a: DriveAnswer
            do { a = try await how(r) } catch { throw Self.fault(error) }
            if a.code == 401, again { used = try await token(used); continue }
            return a
        }
        throw DriveFault(.signIn)
    }
    private func good(_ a: DriveAnswer) throws -> DriveAnswer { if (200..<300).contains(a.code) { a } else { throw DriveFault.of(a.code, a.data) } }
    private func json(_ a: DriveAnswer) throws -> JSON {
        guard let o = JSON.parse(String(decoding: try good(a).data, as: UTF8.self)), o.fields != nil else { throw DriveFault.strange }
        return o
    }
    private func request(_ base: String, _ path: String, _ query: [(String, String)] = [], _ method: String = "GET", body: JSON? = nil) throws -> URLRequest {
        guard let u = URL(string: "\(base)/\(path)")?.appending(queryItems: query.map { URLQueryItem(name: $0.0, value: $0.1) }) else { throw DriveFault.strange }
        var r = URLRequest(url: u)
        r.httpMethod = method
        if let body { r.httpBody = Data(body.encoded.utf8); r.setValue("application/json; charset=UTF-8", forHTTPHeaderField: "Content-Type") }
        return r
    }

    /// The address of the account, to show which one it is.
    func email() async throws -> String { try json(try await send(request(hosts.api, "about", [("fields", "user(emailAddress)")])))["user"]?["emailAddress"]?.text ?? "" }

    /// The folder for backups, made when it is not there. It is found by its mark and not by its name, so the person can rename or move it.
    func home() async throws -> String {
        if let f = try await files("folder").first?["id"]?.text { return f }
        let what = JSON.obj(("name", .string(Self.folder)), ("mimeType", .string("application/vnd.google-apps.folder")), ("appProperties", .obj((Self.mark, .string("folder")))))
        return try json(try await send(request(hosts.api, "files", [("fields", "id")], "POST", body: what)))["id"]?.text ?? ""
    }
    /// Every backup that this app can see in the Drive, the newest first.
    func backups() async throws -> [DriveFile] { try await files("backup").map(DriveFile.init).sorted { $0.at > $1.at } }

    private func files(_ kind: String) async throws -> [JSON] {
        var out: [JSON] = [], page = ""
        // A page can be short or empty while there are more.
        for _ in 0..<20 {
            let q = [("q", "appProperties has { key='\(Self.mark)' and value='\(kind)' } and trashed=false"), ("spaces", "drive"), ("pageSize", "100"), ("fields", "nextPageToken,files(\(Self.fields))")]
            let o = try json(try await send(request(hosts.api, "files", q + (page.isEmpty ? [] : [("pageToken", page)]))))
            out += o["files"]?.items ?? []
            page = o["nextPageToken"]?.text ?? ""
            if page.isEmpty { break }
        }
        return out
    }
    func get(_ id: String) async throws -> DriveFile { DriveFile(try json(try await send(request(hosts.api, "files/\(id)", [("fields", Self.fields)])))) }
    /// Deletes for good, not to the trash, where it would go on using the person's storage. One that is already gone is fine.
    func delete(_ id: String) async throws {
        let a = try await send(request(hosts.api, "files/\(id)", [], "DELETE"))
        if a.code != 404 { _ = try good(a) }
    }

    // MARK: Sending

    /// Opens an upload and returns its address, which Google keeps for a week.
    func begin(_ u: DriveUpload, in folder: String, device: String, phone: String) async throws -> String {
        let marks = JSON.obj((Self.mark, .string("backup")), ("at", .string("\(u.at.milliseconds)")), ("device", .string(device)), ("phone", .string(phone)))
        var r = try request(hosts.upload, "files", [("uploadType", "resumable"), ("fields", Self.fields)], "POST", body: .obj(("name", .string(u.name)), ("mimeType", .string(Self.type)), ("parents", .array([.string(folder)])), ("appProperties", marks)))
        r.setValue(Self.type, forHTTPHeaderField: "X-Upload-Content-Type"); r.setValue("\(u.size)", forHTTPHeaderField: "X-Upload-Content-Length")
        let to = try good(try await send(r)).headers["location"] ?? ""
        guard let url = URL(string: to), hosts.owns(url) else { throw DriveFault(.refused, "Google Drive gave no address to upload to.") }
        return to
    }

    /// Sends `file` to the upload and returns what Drive has then. After a break it asks how much arrived and sends the rest. `fresh`: nothing was
    /// sent yet. The fault `gone` means that the upload is over and has to begin again.
    func upload(_ u: DriveUpload, _ file: URL, fresh: Bool, progress: @escaping (Int) -> Void) async throws -> DriveFile {
        guard let url = URL(string: u.session), hosts.owns(url) else { throw DriveFault(.gone) }
        var at: Int? = fresh ? 0 : nil, best = 0, misses = 0
        // iOS may still be sending since the last time that Caboose ran.
        if !fresh { await carrier.settle(url, progress); try Task.checkCancellation() }
        func miss(_ e: DriveFault) async throws {
            misses += 1
            if !e.kind.passes || misses >= Self.tries { throw e }
            try await pause(misses)
        }
        while true {
            do {
                var r = URLRequest(url: url)
                r.httpMethod = "PUT"
                let a: DriveAnswer
                if let from = at {
                    r.setValue("bytes \(from)-\(u.size - 1)/\(u.size)", forHTTPHeaderField: "Content-Range"); r.setValue(Self.type, forHTTPHeaderField: "Content-Type")
                    r.allowsExpensiveNetworkAccess = u.byHand
                    let rest = from == 0 ? file : try await Self.rest(of: file, from: from)
                    defer { if from > 0 { try? FileManager.default.removeItem(at: rest) } }
                    a = try await send(r) { try await carrier.put($0, rest) { progress(from + $0) } }
                } else {
                    r.setValue("bytes */\(u.size)", forHTTPHeaderField: "Content-Range"); r.httpBody = Data()
                    a = try await send(r)
                }
                guard a.code == 308 else { let f = DriveFile(try json(a)); progress(u.size); return f }
                let asked = at == nil, next = a.headers["range"].flatMap { $0.split(separator: "-").last }.flatMap { Int($0) }.map { $0 + 1 } ?? 0
                at = next; progress(next)
                if next > best { best = next; misses = 0 } else if !asked { try await miss(DriveFault(.busy)) }
            } catch let e as DriveFault {
                // What was thrown by `miss` itself is the end.
                if misses >= Self.tries || !e.kind.passes { throw e }
                try await miss(e); at = nil
            }
        }
    }
    /// What has not arrived, as a file of its own, because a session in the background sends only whole files.
    @concurrent private static func rest(of file: URL, from: Int) async throws -> URL {
        let to = file.deletingLastPathComponent().appending(path: "rest.cbk")
        do {
            try Data().write(to: to, options: .completeFileProtectionUntilFirstUserAuthentication)
            let input = try FileHandle(forReadingFrom: file), out = try FileHandle(forWritingTo: to)
            defer { try? input.close(); try? out.close() }
            try input.seek(toOffset: UInt64(from))
            while let d = try input.read(upToCount: 1 << 20), !d.isEmpty { try Task.checkCancellation(); try out.write(contentsOf: d) }
            return to
        } catch {
            try? FileManager.default.removeItem(at: to)
            throw error is CancellationError ? error : DriveFault(.refused, "This iPhone has too little free space for the backup.")
        }
    }

    // MARK: Fetching

    /// Fetches `f` in pieces, so a break costs no more than one of them, and compares the sum that Drive keeps for it.
    func download(_ f: DriveFile, to: URL, progress: (Double) -> Void) async throws {
        var have = 0, misses = 0, done = false
        defer { if !done { try? FileManager.default.removeItem(at: to) } }
        do { try Data().write(to: to, options: .completeFileProtection) } catch { throw Self.noRoom(error) }
        while have < f.size {
            do {
                var r = try request(hosts.api, "files/\(f.id)", [("alt", "media")])
                r.setValue("bytes=\(have)-\(min(have + Self.piece, f.size) - 1)", forHTTPHeaderField: "Range"); r.setValue("identity", forHTTPHeaderField: "Accept-Encoding")
                let a = try good(try await send(r))
                guard !a.data.isEmpty else { throw DriveFault(.busy) }
                // A server that gives no pieces begins at the start.
                if a.code != 206 { have = 0 }
                do { try await Self.write(a.data, to, at: have) } catch { throw Self.noRoom(error) }
                have += a.data.count; misses = 0
                progress(Double(have) / Double(f.size))
            } catch let e as DriveFault {
                misses += 1
                if !e.kind.passes || misses >= Self.tries { throw e }
                try await pause(misses)
            }
        }
        let sum = f.md5.isEmpty ? "" : try await Self.md5(to)
        guard have == f.size, sum == f.md5 else { throw DriveFault(.damaged) }
        done = true
    }
    private static func noRoom(_ e: Error) -> DriveFault { DriveFault(.refused, BackupFile.full(e) ? "This iPhone has too little free space for the backup." : "The backup could not be kept on this iPhone. Try again.") }
    @concurrent private static func write(_ d: Data, _ to: URL, at: Int) async throws {
        let h = try FileHandle(forWritingTo: to)
        defer { try? h.close() }
        try h.truncate(atOffset: UInt64(at)); try h.write(contentsOf: d)
    }
    @concurrent static func md5(_ file: URL) async throws -> String {
        let h = try FileHandle(forReadingFrom: file)
        defer { try? h.close() }
        var sum = Insecure.MD5()
        while let d = try h.read(upToCount: 1 << 20), !d.isEmpty { sum.update(data: d) }
        return sum.finalize().map { String(format: "%02x", $0) }.joined()
    }
}
