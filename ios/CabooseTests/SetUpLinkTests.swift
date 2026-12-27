import Foundation
import Testing
@testable import Caboose

/// Set up from a link, with the cases of `set-up-from-link.json`, which the Android app runs too. Korbwerk is invented.
@MainActor struct SetUpLinkTests {
    private func cases(_ section: String) throws -> [JSON] { try #require(vectors("set-up-from-link")[section]?.items) }

    private func offer(_ o: JSON) -> SetUpOffer {
        let k = o["skill"].flatMap { $0 == .null ? nil : $0 }, s = o["service"].flatMap { $0 == .null ? nil : $0 }
        return SetUpOffer(name: o["name"]?.text ?? "",
                          skill: k.map { .init(name: $0["name"]?.text ?? "", description: $0["description"]?.text ?? "") },
                          service: s.map { .init(name: $0["name"]?.text ?? "", url: $0["url"]?.text ?? "", about: $0["about"]?.text ?? "", tools: $0["tools"]?.count ?? 0, signIn: $0["signIn"]?.flag ?? false) },
                          newer: o["newer"]?.flag ?? false)
    }

    @Test func aSkillIsFoundByTheImportCheck() throws {
        for c in try cases("skills") { #expect(SetUpLink.skillName(c["text"]?.text ?? "") == c["name"]?.text, "\(c["case"]?.text ?? "")") }
    }

    @Test func aPageGivesItsFilesAndItsLinks() throws {
        for c in try cases("pages") {
            let found = SetUpLink.links(page: c["page"]?.text ?? "", text: c["text"]?.text ?? "")
            let files = (c["files"]?.items ?? []).map { SetUpLink.Linked(path: $0["path"]?.text ?? "", url: $0["url"]?.text ?? "") }
            #expect(found.files == files, "\(c["case"]?.text ?? "")")
            #expect(found.links == (c["links"]?.items ?? []).compactMap(\.text), "\(c["case"]?.text ?? "")")
        }
    }

    @Test func aServiceIsNamedByItselfOrItsHost() throws {
        for c in try cases("names") {
            #expect(SetUpLink.name(title: c["title"]?.text ?? "", name: c["name"]?.text ?? "", url: c["url"]?.text ?? "") == c["expect"]?.text, "\(c.encoded)")
        }
    }

    @Test func itsLineIsOneLineCutAtAWord() throws {
        for c in try cases("abouts") {
            #expect(SetUpLink.about(description: c["description"]?.text ?? "", instructions: c["instructions"]?.text ?? "") == c["expect"]?.text, "\(c.encoded)")
        }
    }

    @Test func theCardSaysTheWordsOfBothPhones() throws {
        for c in try cases("cards") {
            let w = SetUpLink.words(offer(try #require(c["offer"]))), name = c["case"]?.text ?? ""
            func same(_ got: String?, _ key: String) { #expect(got == c[key]?.text, "\(name): \(key)") }
            same(w.title, "title"); same(w.note, "note"); same(w.button, "button")
            same(w.serviceLine, "serviceLine"); same(w.skillLine, "skillLine"); same(w.skillLineLarge, "skillLineLarge")
            same(w.serviceDone, "serviceDone"); same(w.serviceDoneLine, "serviceDoneLine"); same(w.serviceDoneLineAuto, "serviceDoneLineAuto")
            same(w.skillDone, "skillDone"); same(w.skillDoneLine, "skillDoneLine"); same(w.result, "result"); same(w.resultAuto, "resultAuto")
        }
    }

    @Test func nothingToOfferHasItsOwnWords() throws {
        for c in try cases("nothing") {
            #expect(SetUpLink.nothing(newer: c["newer"]?.flag ?? false, already: (c["already"]?.items ?? []).compactMap(\.text)) == c["result"]?.text, "\(c["case"]?.text ?? "")")
        }
    }

    @Test func theStateComesFromWhatIsStored() throws {
        for c in try cases("states") {
            let s = SetUpLink.state(service: c["service"]?.flag ?? false, skill: c["skill"]?.flag ?? false, serviceAdded: c["serviceAdded"]?.flag ?? false,
                                    skillSaved: c["skillSaved"]?.flag ?? false, dismissed: c["dismissed"]?.flag ?? false)
            #expect(s.rawValue == c["expect"]?.text, "\(c["case"]?.text ?? "")")
        }
        #expect(try SetUpLink.pageLine == #require(vectors("set-up-from-link")["pageLine"]?.text))
    }

    // MARK: The tool

    nonisolated private static let page = "https://korbwerk.example/skills/shopper/SKILL.md"
    nonisolated private static let skillPage = "---\nname: korbwerk-shopper\ndescription: How to shop with Korbwerk. Use when asked to shop.\n---\n# Shopping\n\nRead [the reference](references/http.md) and [a missing one](references/gone.md).\nConnect [the service](https://mcp.korbwerk.example/mcp) or see [help](https://korbwerk.example/help).\n"

    private func context(_ reach: SetUpLinkTool.Reach, found: [String] = [SetUpLinkTests.page], _ shown: @escaping @MainActor (SetUpOffer) -> Void) -> ToolContext {
        var c = ToolContext(draw: { _, _ in "" }, alarm: { _ in }, search: { _ in "" })
        c.setUpLink = reach; c.onSetUp = shown
        c.found = { FoundLinks.Known(found.map { .init(url: $0, from: .page) }) }
        return c
    }
    private func reach(text: String = SetUpLinkTests.skillPage, said: Scored = .missing, probe: @escaping (String) -> SetUpProbe.Result) -> SetUpLinkTool.Reach {
        var r = SetUpLinkTool.Reach()
        r.read = { url in
            if url == Self.page { return Web.Page(url: url, text: text) }
            if url.hasSuffix("references/http.md") { return Web.Page(url: url, text: "# HTTP\n\nSearch first.") }
            throw ToolFault("gone")
        }
        r.decide = { _, _ in said }
        r.probe = { probe($0) }
        return r
    }

    @Test func theOfferCarriesTheSkillWithItsFilesAndTheServiceTheDecisionModelFound() async throws {
        var probed: [String] = [], shown: SetUpOffer?
        let said = Scored.of(.obj(("l0", .obj(("noul", .of(0.9)))), ("l1", .obj(("noul", .of(0.1))))))
        let r = reach(said: said) { probed.append($0); return .ready(name: "Korbwerk", about: "Finds products.", tools: 9) }
        let out = try await SetUpLinkTool.run(Arguments(#"{"url":"\#(Self.page)"}"#)!, context(r) { shown = $0 })
        #expect(probed == ["https://mcp.korbwerk.example/mcp"])
        let o = try #require(shown)
        #expect(o.skill?.name == "korbwerk-shopper" && o.skill?.files.map(\.path) == ["references/http.md"] && o.service?.tools == 9 && !o.auto)
        #expect(out == "Card shown: service Korbwerk (9 tools, no account needed), skill korbwerk-shopper. \(SetUpLink.wait)")
    }

    @Test func withoutADecisionModelOnlyPassedAddressesAreProbedAtMostThree() async throws {
        var probed: [String] = []
        let r = reach { probed.append($0); return $0.contains("new") ? .newer(name: "Korbwerk") : .none }
        let out = try await SetUpLinkTool.run(Arguments(#"{"url":"\#(Self.page)","services":"https://a.example/mcp https://new.example/mcp https://a.example/mcp https://c.example/mcp https://d.example/mcp"}"#)!, context(r, found: [Self.page] + ["a", "new", "c", "d"].map { "https://\($0).example/mcp" }) { _ in })
        #expect(probed == ["https://a.example/mcp", "https://new.example/mcp", "https://c.example/mcp"])
        #expect(out.hasPrefix("Card shown: skill korbwerk-shopper. The service on the page needs a newer version of Caboose"))
    }

    @Test func anAddressTheModelMadeUpIsNotUsed() async throws {
        var probed: [String] = []
        let r = reach { probed.append($0); return .none }, a = Arguments(#"{"url":"\#(Self.page)","services":"https://guess.example/mcp https://mcp.korbwerk.example/mcp"}"#)!
        _ = try await SetUpLinkTool.run(a, context(r) { _ in })
        #expect(probed == ["https://mcp.korbwerk.example/mcp"], "the page names this one")
        #expect(try await SetUpLinkTool.run(a, context(r, found: []) { _ in Issue.record("no card") }).hasPrefix("Error: nothing was set up."))
    }

    @Test func autoModeSetsUpAndWhatIsThereIsNotOfferedAgain() async throws {
        var r = reach { _ in .signIn(name: "Korbwerk") }
        var applied: SetUpOffer?, shown: SetUpOffer?
        r.auto = { true }; r.apply = { applied = $0; return .init(service: nil, skill: "k") }
        let a = Arguments(#"{"url":"\#(Self.page)","services":"https://mcp.korbwerk.example/mcp"}"#)!
        let out = try await SetUpLinkTool.run(a, context(r) { shown = $0 })
        #expect(applied?.service?.signIn == true && shown?.auto == true)
        #expect(shown?.made?.skill == "k", "the card knows what it added")
        #expect(out == "Set up: service Korbwerk added (needs sign-in), skill korbwerk-shopper saved and off until the person reads it. \(SetUpLink.goOn)")
        r.added = { _ in "Korbwerk" }; r.saved = { _ in true }
        #expect(try await SetUpLinkTool.run(a, context(r) { _ in Issue.record("no card") }) == "Already set up: Korbwerk and korbwerk-shopper. \(SetUpLink.goOn)")
    }

    @Test func aPageWithNothingSaysSo() async throws {
        let r = reach(text: "# Korbwerk\n\nInstall the plugin.\n") { _ in .none }
        #expect(try await SetUpLinkTool.run(Arguments(#"{"url":"\#(Self.page)"}"#)!, context(r) { _ in Issue.record("no card") }) == SetUpLink.nothing(newer: false, already: []))
    }

    // MARK: Undo

    @Test func undoTakesOutOnlyWhatTheCardAdded() throws {
        var ids: [String: UUID] = [:]
        func id(_ j: JSON?) -> UUID? { j?.text.map { s in ids[s] ?? { let n = UUID(); ids[s] = n; return n }() } }
        for c in try cases("undo") {
            var o = SetUpOffer(name: "Korbwerk", skill: .init(name: "korbwerk-shopper", description: ""), service: .init(name: "Korbwerk", url: "https://mcp.korbwerk.example/mcp"))
            if let m = c["made"], m != .null { o.made = .init(service: id(m["service"]), skill: m["skill"]?.text) }
            let want = SetUpLink.TakeOut(service: c["takesService"]?.flag ?? false, skill: c["takesSkill"]?.flag ?? false, stays: c["stays"]?.text ?? "")
            #expect(SetUpLink.takeOut(o, service: id(c["service"]), skill: c["skill"]?.text, head: c["head"]?.count ?? 0) == want, "\(c["case"]?.text ?? "")")
        }
    }

    @Test func aServiceAddedAgainByHandAndAnEditedSkillStayAfterUndo() throws {
        let app = AppModel(store: try Store.temporary(), defaults: UserDefaults(suiteName: "set-up-\(UUID().uuidString)")!, secrets: Secrets(saved: false))
        for c in app.connections.all { app.connections.remove(c) }
        var o = SetUpOffer(page: Self.page, name: "Korbwerk", skill: .init(name: "korbwerk-shopper", description: "", text: "---\nname: korbwerk-shopper\ndescription: How to shop with Korbwerk.\n---\nAsk first.\n"),
                           service: .init(name: "Korbwerk", url: "https://mcp.korbwerk.example/mcp", signIn: true))
        o.made = try app.setUp(o)
        app.undoSetUp(o)
        #expect(app.connections.all.isEmpty && app.skills.named("korbwerk-shopper") == nil)
        o.made = try app.setUp(o)
        for c in app.connections.all { app.connections.remove(c) }
        let again = try app.connections.add(name: "Korbwerk", url: "https://mcp.korbwerk.example/mcp", key: "of the person")
        let skill = try #require(app.skills.named("korbwerk-shopper"))
        var t = try #require(skill.text); t.body = "Ask first, and never over 50 EUR.\n"
        try app.skills.save(skill, t, .edit)
        app.undoSetUp(o)
        #expect(app.connections.all.map(\.id) == [again.id] && app.skills.named("korbwerk-shopper") != nil)
    }

    // MARK: The probe and the page reader, against stand-ins

    @Test func theProbeReadsWhatTheServiceSaysOfItself() async throws {
        let s = try ToolServer("search", "orders")
        s.hello = #"{"protocolVersion":"2025-03-26","serverInfo":{"name":"com.korbwerk/shop","title":"Korbwerk","description":"Finds products in many shops."}}"#
        #expect(await SetUpProbe.probe(url: s.url) == .ready(name: "Korbwerk", about: "Finds products in many shops.", tools: 2))
    }

    @Test func onlyNewerVersionsMeansNewerAndA401MeansSignIn() async throws {
        let web = try StandIn()
        web.on("/old") { _ in .json(400, #"{"jsonrpc":"2.0","id":1,"error":{"code":-32022,"message":"Unsupported protocol version","data":{"supported":["2099-01-01"]}}}"#) }
        web.on("/locked") { _ in .json(401, "") }
        web.on("/page") { _ in StandIn.Reply(code: 200, type: "text/html", pieces: [Data("<p>Hello</p>".utf8)]) }
        #expect(await SetUpProbe.probe(url: web.url + "/old") == .newer(name: "127.0.0.1"))
        #expect(await SetUpProbe.probe(url: web.url + "/locked") == .signIn(name: "127.0.0.1"))
        #expect(await SetUpProbe.probe(url: web.url + "/page") == .none)
    }

    @Test func webFetchSaysThatAPageIsASkill() async throws {
        let web = try StandIn()
        web.on("/skill.md") { _ in StandIn.Reply(code: 200, type: "text/markdown", pieces: [Data(Self.skillPage.utf8)]) }
        web.on("/note.md") { _ in StandIn.Reply(code: 200, type: "text/markdown", pieces: [Data("# Notes\n\nNothing here.".utf8)]) }
        #expect(try await WebPages.read(web.url + "/skill.md", search: "", parts: "", room: 8_000).hasSuffix("\n\n" + SetUpLink.pageLine))
        #expect(try await !WebPages.read(web.url + "/note.md", search: "", parts: "", room: 8_000).contains(SetUpLink.pageLine))
        #expect(web.paths == ["/skill.md", "/note.md"], "another stand-in answered")
    }
}
