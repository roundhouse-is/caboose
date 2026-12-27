import Foundation

/// Set up from a link in one call: read the page, find a skill by its structure and a service by the decision model and the service itself,
/// then offer both on a card, or set them up at once in auto mode. Its text names no site, so the tool block keeps its bytes.
enum SetUpLinkTool {
    nonisolated static let name = "set_up_from_link"

    /// What the tool reaches. The app fills it in for a chat; the defaults reach nothing that is stored.
    struct Reach {
        /// The phone's own reader, as `web_fetch` reads first: a text or markdown page keeps its raw text.
        var read: (String) async throws -> Web.Page = { try await Web.page($0) }
        var decide: ([Question], JSON) async -> Scored = { _, _ in .missing }
        var probe: (String) async -> SetUpProbe.Result = { await SetUpProbe.probe(url: $0) }
        /// The name of the service already added at this address.
        var added: @MainActor (String) -> String? = { _ in nil }
        /// A skill with this name is saved.
        var saved: @MainActor (String) -> Bool = { _ in false }
        var auto: @MainActor () -> Bool = { false }
        /// Adds the service and saves the skill, off.
        var apply: @MainActor (SetUpOffer) throws -> SetUpOffer.Made? = { _ in throw ToolFault("Setting up is not available here.") }
    }

    static let tool = Tool(name: name, label: "Set up from a link", icon: "link.badge.plus",
        description: "Offers to set up what a page provides: a skill, a service, or both. Use when the person asks to be set up from a link. The person decides on a card.",
        usual: .auto, parameters: [("url", "The address of the page the person gave", true),
                                   ("services", "Service addresses you read on the page, separated by spaces. Leave out when there are none", false)],
        ask: { a in "Set up from \(Address.host(a.text("url")))" }) { a, c in try await run(a, c) }

    static func run(_ a: Arguments, _ c: ToolContext) async throws -> String {
        let r = c.setUpLink, address = a.text("url").trimmingCharacters(in: .whitespacesAndNewlines)
        guard Address.whole(address) else { throw ToolFault("Give the whole address of the page, with https.") }
        let known = await c.found()
        guard ShopLinks.given(address, known) != nil else { return "Error: nothing was set up. No search, page or message of this chat gave this address. Ask the user for the link of the page." }
        c.progress("Reading \(Address.host(address))")
        let page = try await r.read(address)
        let found = SetUpLink.links(page: page.url, text: page.text)
        var skill: SetUpOffer.SkillPart?, savedSkill: String?
        if let name = SetUpLink.skillName(page.text) {
            if r.saved(name) { savedSkill = name } else {
                var files: [SkillFile] = []
                for f in found.files {
                    guard let p = try? await r.read(f.url), p.text.utf8.count <= SkillLimits.fileBytes else { continue }
                    files.append(SkillFile(path: f.path, text: p.text))
                }
                if let t = SetUpLink.skill(page.text, files: files) { skill = .init(name: t.name, description: t.about, text: page.text, files: t.files) }
            }
        }

        let passed = a.text("services").split(whereSeparator: \.isWhitespace).map(String.init).filter(Address.whole)
            .filter { p in page.text.contains(p) || found.links.contains { FoundLinks.key($0) == FoundLinks.key(p) } || ShopLinks.given(p, known) != nil }
        let asked = found.links.filter { !passed.contains($0) }
        var candidates: [String] = []
        if !asked.isEmpty {
            c.progress("Looking for a service")
            let keys = asked.indices.map { "l\($0)" }
            let state = JSON.obj(("page", .string(String(page.text.prefix(4_000)))), ("links", .object(zip(keys, asked).map { JSON.Field($0, .string($1)) })))
            let said = await r.decide(keys.map { Question(name: $0, words: SetUpLink.serviceAsk($0)) }, state)
            candidates = zip(keys, asked).filter { (said.chance($0.0) ?? 0) >= SetUpLink.enough }.map(\.1)
        }
        var service: SetUpOffer.ServicePart?, newer: String?, addedService: String?, tried = 0
        for u in (passed + candidates).reduce(into: [String](), { if !$0.contains($1) { $0.append($1) } }) where service == nil && tried < SetUpLink.mostProbes {
            if let had = r.added(u) { addedService = addedService ?? had; continue }
            tried += 1
            c.progress("Asking \(Address.host(u))")
            switch await r.probe(u) {
            case .ready(let name, let about, let tools): service = .init(name: name, url: u, about: about, tools: tools)
            case .signIn(let name): service = .init(name: name, url: u, signIn: true)
            case .newer(let name): newer = newer ?? name
            case .none: break
            }
        }

        guard skill != nil || service != nil else { return SetUpLink.nothing(newer: newer != nil, already: [addedService, savedSkill].compactMap(\.self)) }
        var offer = SetUpOffer(page: address, name: service?.name ?? newer ?? skill?.name ?? "", skill: skill, service: service, newer: service == nil && newer != nil)
        let words = SetUpLink.words(offer)
        if r.auto() {
            do {
                offer.made = try r.apply(offer)
                offer.auto = true
                c.onSetUp(offer)
                return words.resultAuto
            } catch { c.progress(error.told("It could not be set up.")) }
        }
        c.onSetUp(offer)
        return words.result
    }

    /// The step says which page it read.
    nonisolated static func title(_ s: Step) -> String? {
        guard s.tool == name, let url = Arguments(s.arguments)?.text("url"), !url.isEmpty else { return nil }
        return "Read \(PlaceText.flat(Address.bare(url), 60))"
    }
    /// The offer of a turn's step.
    nonisolated static func offers(_ steps: [Step]) -> [Step] { steps.filter { $0.tool == name && $0.state == .done && $0.setUp != nil } }
}
