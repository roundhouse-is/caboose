import Foundation

/// The free readers of the search chain, in its order and with its clients: Parallel, Firecrawl and Exa.
@MainActor enum PageReaders {
    private static var picks: [String: (tool: String, field: String, array: Bool)] = [:]
    nonisolated private static let session: URLSession = {
        let c = URLSessionConfiguration.ephemeral
        c.timeoutIntervalForRequest = 30; c.timeoutIntervalForResource = 30
        return URLSession(configuration: c, delegate: NoRedirect(), delegateQueue: nil)
    }()

    static func reset() { picks = [:] }

    static func read(_ kind: SearchKind, url: String, key: String, target: String, ephemeral: Bool = false) async throws -> String {
        let text: String, key = ServerKey.clean(key)
        guard ServerKey.fits(key) else { throw SearchFault(why: ServerKey.badWhy, refused: true, kind: .keyRefused) }
        switch kind {
        case .parallel, .exa: text = try await mcp(kind, url, key, target, ephemeral: ephemeral)
        case .firecrawl: text = try await firecrawl(url, key, target, ephemeral: ephemeral)
        default: throw SearchFault(why: "it cannot read pages", kind: .other)
        }
        try Task.checkCancellation()
        let t = text.trimmingCharacters(in: .whitespacesAndNewlines)
        if t.isEmpty { throw SearchFault(why: "its answer had no words", kind: .fault) }
        return t
    }

    private static func mcp(_ kind: SearchKind, _ base: String, _ key: String, _ target: String, ephemeral: Bool) async throws -> String {
        let endpoint = (base.isEmpty ? kind.base : base).trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        let client = MCPClient(url: endpoint, key: key, ephemeral: ephemeral)
        let pick: (tool: String, field: String, array: Bool)
        if let p = picks[kind.id] { pick = p }
        else {
            let tools = try await client.tools()
            let wanted = kind == .parallel ? "web_fetch" : "web_fetch_exa"
            guard let tool = tools.first(where: { $0.name == wanted }) ?? tools.first(where: { $0.name.contains("fetch") || $0.name.contains("extract") }) else {
                throw SearchFault(why: "its answer could not be read", kind: .fault)
            }
            let props = tool.schema["properties"]?.fields?.map(\.key) ?? []
            let field = ["urls", "url", "links", "urls_to_fetch", "url_to_fetch"].first { props.contains($0) } ?? "url"
            let array = tool.schema["properties"]?[field]?["type"]?.text == "array" || field == "urls"
            pick = (tool.name, field, array)
            picks[kind.id] = pick
        }
        do {
            let value: JSON = pick.array ? .array([.string(target)]) : .string(target)
            let raw = try await client.call(pick.tool, .object([.init(pick.field, value)]))
            return readText(raw)
        } catch let e as SearchFault { throw e
        } catch is CancellationError { throw CancellationError()
        } catch let e as MCPFault {
            if Task.isCancelled { throw CancellationError() }
            if e.code != 0, let f = SearchProvider.statusFault(kind, e.code, retryHeader: nil, body: e.said, hasKey: !key.isEmpty) { throw f }
            let m = e.message.lowercased()
            if m.contains("offline") || m.contains("not found") || m.contains("nothing answers") { throw SearchFault(why: "it could not be reached", kind: .offline, offline: true) }
            throw SearchFault(why: "it could not be reached", kind: .fault)
        } catch {
            if Task.isCancelled { throw CancellationError() }
            throw SearchFault(why: "it could not be reached", kind: .fault)
        }
    }

    private static func firecrawl(_ base: String, _ key: String, _ target: String, ephemeral: Bool) async throws -> String {
        let endpoint = (base.isEmpty ? SearchKind.firecrawl.base : base).trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        guard let at = URL(string: endpoint + "/v2/scrape") else { throw SearchFault(why: "its address is not valid", kind: .other) }
        var r = URLRequest(url: at)
        r.httpMethod = "POST"
        r.setValue(Web.appAgent, forHTTPHeaderField: "User-Agent")
        r.setValue("application/json", forHTTPHeaderField: "Accept")
        r.setValue("application/json", forHTTPHeaderField: "Content-Type")
        if ephemeral { EphemeralHeaders.apply(to: &r) }
        if !key.isEmpty { r.setValue("Bearer \(key)", forHTTPHeaderField: "Authorization") }
        r.httpBody = Data(JSON.obj(("url", .string(target)), ("formats", .array([.string("markdown")]))).encoded.utf8)
        let data: Data, resp: URLResponse
        do { (data, resp) = try await session.data(for: r, hops: SameHost.loose) } catch is CancellationError { throw CancellationError()
        } catch let u as URLError where u.code == .cancelled && Task.isCancelled { throw CancellationError()
        } catch let u as URLError where [.notConnectedToInternet, .cannotFindHost, .dnsLookupFailed, .cannotConnectToHost, .networkConnectionLost].contains(u.code) {
            throw SearchFault(why: "it could not be reached", kind: .offline, offline: true)
        } catch {
            if Task.isCancelled { throw CancellationError() }
            throw SearchFault(why: "it could not be reached", kind: .fault)
        }
        let http = resp as? HTTPURLResponse
        let text = String(decoding: data, as: UTF8.self)
        if let f = SearchProvider.statusFault(.firecrawl, http?.statusCode ?? 0, retryHeader: http?.value(forHTTPHeaderField: "Retry-After"), body: text, hasKey: !key.isEmpty) { throw f }
        guard let root = JSON.parse(text) else { throw SearchFault(why: "its answer could not be read", kind: .fault) }
        let dataObj = root["data"]
        func s(_ k: String) -> String { (dataObj?[k] ?? root[k])?.text ?? "" }
        return [s("markdown"), s("content"), s("text")].first { !$0.isEmpty } ?? ""
    }

    private static func readText(_ raw: String) -> String {
        var text = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        for _ in 0..<3 {
            guard let o = JSON.parse(text) else { break }
            if let c = o["content"]?.items {
                let pieces = c.compactMap { $0["text"]?.text }.filter { !$0.isEmpty }
                if !pieces.isEmpty { text = pieces.joined(separator: "\n"); continue }
            }
            if let r = o["result"] { text = r.encoded; continue }
            if let m = o["markdown"]?.text ?? o["text"]?.text ?? o["content"]?.text { return m }
        }
        return text
    }
}
