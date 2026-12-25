import Foundation
import Testing
@testable import Caboose

/// No tool takes an address from the model without a decision what it is worth.
@MainActor struct LinkFieldsTests {
    private static let web = Pattern(#"\b(url|link|links|https?|site(?! name)|web page|service addresses|page's address|web address)\b"#, .caseInsensitive)

    /// The fields of `o` that take words of the model.
    private func fields(_ o: JSON, _ path: String = "") -> [(path: String, about: String)] {
        (o["properties"]?.fields ?? []).flatMap { p -> [(path: String, about: String)] in
            let f = p.value, at = path.isEmpty ? p.key : "\(path).\(p.key)", type = f["type"]?.text, items = f["items"]
            let open = type == "string" && f["enum"] == nil || items?["type"]?.text == "string" || [f, items].contains { $0?["type"]?.text == "object" && $0?["properties"] == nil }
            return (open ? [(at, f["description"]?.text ?? "")] : []) + fields(f, at) + (items.map { fields($0, at) } ?? [])
        }
    }
    /// What nobody has decided, for a tool.
    private func undecided(_ name: String, _ schema: JSON) -> [String] {
        let all = fields(schema), known = LinkFields.all[name]
        if all.isEmpty { return [] }
        if known == nil, !LinkFields.none.contains(name) { return ["\(name) stands nowhere in LinkFields"] }
        return all.filter { f in (Self.web.matches(f.path.replacingOccurrences(of: "_", with: " ")) || Self.web.matches(f.about)) && known?[f.path] == nil }.map { "\(name).\($0.path) takes an address: \($0.about)" }
            + (known ?? [:]).keys.sorted().filter { k in !all.contains { $0.path == k || k.hasPrefix($0.path + ".") && $0.path == "events" } }.map { "\(name).\($0) is not a field any more" }
    }
    private func of(_ name: String, _ about: [String: String]) -> [String] {
        undecided(name, .obj(("properties", .object(about.sorted { $0.key < $1.key }.map { .init($0.key, .obj(("type", .string("string")), ("description", .string($0.value)))) }))))
    }

    /// What a chat offers with everything set up, and what the app has that this simulator cannot offer.
    private func offered() async throws -> [Tool] {
        let a = AppModel(store: try tempStore(), defaults: UserDefaults(suiteName: UUID().uuidString)!)
        a.settings.mem.url = "https://mem.example"; a.settings.mem.on = true
        let health = Folder(name: "Health", at: .now); health.kindName = Folder.healthKind; health.stateName = "kept"; a.store.context.insert(health); try a.store.context.save()
        let chat = try await ChatModel(a).offered(Caps(tools: true), "tools")
        return chat + Tools.all.filter { t in !chat.contains { $0.name == t.name } }
    }
    @Test func everyToolThatTakesAnAddressSaysWhatItIsWorth() async throws {
        let tools = try await offered(), names = Set(tools.map(\.name))
        // Those that stand in no list of the app's own tools are there too.
        for n in [DoctorTool.name, MemTools.search, FolderTool.tool.name, "email_send", "web_fetch", "browser_open"] { #expect(names.contains(n), "\(n) is offered") }
        let open = tools.flatMap { t in undecided(t.name, t.spec(.full)["function"]?["parameters"] ?? .null) }
        #expect(open == [], "\(open.joined(separator: "\n"))")
    }
    @Test func aNewToolWithAnAddressIsFound() {
        #expect(of("page_pin", ["where": "Something"]) == ["page_pin stands nowhere in LinkFields"])
        #expect(of("weather", ["more": "A link to a map"]).count == 1)
        #expect(of("web_fetch", ["url": "Full https address", "back_url": "Where to go after it"]).count == 1)
    }
    @Test func wordsKeepOnlyTheAddressesThatASourceGave() async throws {
        let known = FoundLinks.Known([.init(url: "https://teehaus-nord.example/alma", from: .page)])
        let a = try #require(JSON.parse(#"{"to":"https://a.example/1","body":"See https://teehaus-nord.example/alma and [this](https://a.example/2).\nBye"}"#))
        let out = await LinkFields.plain("email_send", a) { known }
        #expect(out["body"]?.text == "See https://teehaus-nord.example/alma and this.\nBye" && out["to"] == a["to"])
        let event = try #require(JSON.parse(#"{"events":[{"title":"Tea","notes":"https://a.example/3"},{"title":"Cake"}]}"#)), plain = await LinkFields.plain("calendar_add", event) { known }
        #expect(plain["events"]?.items?[0]["notes"]?.text == "a.example/3" && plain["events"]?.items?[1] == event["events"]?.items?[1])
        #expect(await LinkFields.plain("web_fetch", a) { known } == a)
    }
}
