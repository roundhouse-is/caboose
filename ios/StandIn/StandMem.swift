import Foundation

/// A small Nowledge Mem for tests, with invented memories. It takes the key "nmem_test" and keeps the chats it was sent as Mem does: an import
/// adds what is missing, a part needs the right count, and a repeat adds nothing.
nonisolated final class StandMem: @unchecked Sendable {
    let server: StandIn
    private let lock = NSLock()
    private var kept: [String: [(id: String, words: String)]] = [:], list: String? = StandMem.spaces(["default": "Default", "sp-work": "Harbour work", "sp-home": "Home"]), words = StandMem.usual
    var url: String { server.url }
    func thread(_ id: String) -> [String] { lock.withLock { kept[id]?.map(\.words) ?? [] } }
    func forget() { lock.withLock { kept = [:] } }
    /// What `GET /spaces` gives. Nil when this Mem has no such call.
    func set(spaces: String?) { lock.withLock { list = spaces } }
    func set(working: String) { lock.withLock { words = working } }
    /// The requests to `path`, so that a stranger on the same port counts for nothing.
    func asked(_ path: String) -> [StandIn.Request] { server.requests.filter { $0.path.prefix { $0 != "?" } == path } }
    /// The space that each request named, by its path.
    var named: [String: String?] {
        var out: [String: String?] = [:]
        for r in server.requests { out.updateValue(Self.space(r), forKey: String(r.path.prefix { $0 != "?" })) }
        return out
    }

    static let usual = "# Working Memory\n\n## Focus Areas\n1. **Harbour crane**: order the rope before Friday ([4bf92e1a](nowledgemem://memory/4bf92e1a-0c11-4d22-8e33-5f6677889900))\n2. **Garden gate**: oil the hinges\n3. **Timetable poster**: proofread the spring edition\n\n## Recent\n- The model railway club meets on the first Tuesday."
    static func spaces(_ all: [String: String]) -> String { #"{"enabled":true,"spaces":[\#(all.sorted { $0.key < $1.key }.map { #"{"id":"\#($0.key)","name":"\#($0.value)","aliases":[],"key":null}"# }.joined(separator: ","))]}"# }
    private static func body(_ r: StandIn.Request) -> [String: Any] { (try? JSONSerialization.jsonObject(with: Data(r.body.utf8)) as? [String: Any]) ?? [:] }
    private static func space(_ r: StandIn.Request) -> String? { URLComponents(string: r.path)?.queryItems?.first { $0.name == "space_id" }?.value ?? body(r)["space_id"] as? String }
    private static func json(_ o: Any) -> StandIn.Reply { .json(200, String(decoding: try! JSONSerialization.data(withJSONObject: o), as: UTF8.self)) }

    init() throws {
        server = try StandIn()
        func on(_ path: String, _ f: @escaping @Sendable (StandMem, StandIn.Request) -> StandIn.Reply) {
            server.on(path) { [weak self] r in
                guard let self else { return .json(500, "{}") }
                guard r.headers["x-nmem-api-key"] == "nmem_test", r.headers["authorization"] == "Bearer nmem_test" else { return .json(401, "{}") }
                if let s = Self.space(r), let all = lock.withLock({ self.list }), !all.contains("\"id\":\"\(s)\"") { return .json(404, #"{"detail":"Space not found"}"#) }
                return f(self, r)
            }
        }
        server.on("/health") { _ in .json(200, #"{"status":"ok"}"#) }
        on("/spaces") { m, _ in m.lock.withLock { m.list }.map { .json(200, $0) } ?? .json(404, "{}") }
        on("/agent/working-memory") { m, r in Self.json(["content": m.lock.withLock { m.words } + (Self.space(r).map { "\n- In \($0)" } ?? "")]) }
        on("/memories/search") { _, r in Self.json([["memory": ["id": "m1", "title": "Harbour crane", "content": "The rope of the harbour crane is 40 m long and from " + (Self.space(r) ?? "the default space") + "."], "similarity_score": 0.9]]) }
        on("/memories") { _, _ in .json(200, #"{"action":"created","memory":{"id":"new-1"}}"#) }
        on("/memories/new-1") { _, _ in .json(200, "{}") }
        on("/skills") { _, _ in .json(200, #"{"skills":[{"id":"s1","name":"harbour-report","description":"Writes the harbour report. Use when asked for the state of the harbour.","version":3},{"id":"s2","name":"Not A Name","description":"x"},{"id":"s3","name":"two","description":"Second one."}]}"#) }
        on("/skills/s1") { _, _ in Self.json(["id": "s1", "body": "---\nname: harbour-report\ndescription: Writes the harbour report.\n---\n1. Name the crane.\n2. Name the rope."]) }
        on("/threads/import") { m, r in
            let b = Self.body(r), id = b["thread_id"] as? String ?? ""
            return m.lock.withLock {
                var all = m.kept[id] ?? []
                if let n = b["expected_message_count"] as? Int, n != all.count || m.kept[id] == nil { return Self.json(["success": false, "results": [["success": false, "error_code": "checkpoint_conflict", "message_count": 0]]]) }
                for l in b["messages"] as? [[String: Any]] ?? [] {
                    let e = (l["metadata"] as? [String: Any])?["external_id"] as? String ?? ""
                    if !all.contains(where: { $0.id == e }) { all.append((e, l["content"] as? String ?? "")) }
                }
                m.kept[id] = all
                return Self.json(["success": true, "results": [["success": true, "thread_id": id, "message_count": all.count]]])
            }
        }
    }
}
