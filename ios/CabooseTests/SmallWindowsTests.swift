import Foundation
import Testing
@testable import Caboose

/// What a small window carries, with the cases of `small-windows.json` and `tool-short.json`, which the Android app runs too.
struct SmallWindowsTests {
    private let windows = [2_925, 4_096, 6_826, 8_192, 16_384, 32_768, 65_536, 131_072, 262_144]
    private static func server(_ name: String, _ n: Int, _ chars: Int) -> [Tool] {
        let words = "Finds, lists or changes the records of the \(name) service for the person. Returns them as JSON. "
        let text = String(String(repeating: words, count: chars / words.count + 1).prefix(chars)).trimmingCharacters(in: .whitespaces)
        let schema = JSON.obj(("type", .string("object")), ("properties", .object((1...4).map { .init("arg_\($0)", .obj(("type", .string("string")), ("description", .string("The value of field \($0), as the service writes it.")))) })))
        return (1...n).map { Tool(name: "\(name.lowercased())__tool_\($0)", label: "", icon: "", description: text, usual: .ask, parameters: [], schema: schema, server: name) { _, _ in "" } }
    }
    private let big = Self.server("Tracker", 30, 420)
    private func ask(_ names: String...) -> String { JSON.obj(("names", .array(names.map(JSON.string)))).encoded }
    private func desc(_ j: JSON) -> String { j["function"]?["description"]?.text ?? "" }

    @Test func theHardLimitLeavesRoomForTheAnswer() throws {
        for c in try #require(vectors("small-windows")["hard"]?.items) {
            #expect(Budget.hardLimit(c["window"]!.count!, c["maxOut"]!.count!) == c["hard"]!.count!)
        }
        for w in windows {
            let b = Budget.of(window: w)
            #expect(b.hard + b.maxOut <= w && b.full <= b.hard, "\(w)")
            #expect(!b.overflows(b.hard) && b.overflows(b.hard + 1))
        }
    }

    @Test func theOverheadIsLearnedFromWhatTheServerCounted() throws {
        for c in try #require(vectors("small-windows")["learn"]?.items) {
            #expect(ToolRoom.learn(c["prev"]?.count, real: c["real"]!.count!, est: c["est"]!.count!) == c["want"]!.count!)
        }
        for c in try #require(vectors("small-windows")["margin"]?.items) {
            #expect(ToolRoom.margin(c["block"]!.count!, all: c["all"]!.flag!) == c["want"]!.count!)
        }
        var l = Learned(), now = Date(timeIntervalSince1970: 0)
        #expect(l.overhead(now) == nil)
        l.counted(real: 919, est: 667, now: now)
        #expect(l.overhead(now) == 252 && l.overhead(now + 8 * 86_400) == nil)
    }

    @Test func pagesSplitAtLinesAndSayWhatComesNext() throws {
        for c in try #require(vectors("small-windows")["pages"]?.items) {
            #expect(MoreTools.pages(c["group"]!.text!, c["lines"]!.items!.compactMap(\.text), c["max"]!.count!) == c["want"]!.items!.compactMap(\.text))
        }
        for c in try #require(vectors("small-windows")["page"]?.items) {
            let (g, p) = MoreTools.page(c["asked"]!.text!)
            #expect(g == c["group"]!.text! && p == c["page"]!.count!)
        }
    }

    @Test func aToolOnOfferCanAlwaysBeAdded() {
        for w in windows {
            for all in [Tools.all, Tools.all + big] {
                let b = Budget.of(window: w)
                guard let more = ToolShape.of(all, b).more else { continue }
                for t in all where desc(more).contains(t.name) {
                    let r = ToolKit(all, b).answer(MoreTools.name, ask(t.name))
                    #expect(r.hasPrefix(StepText.modelMark + "Ready:"), "\(w) \(t.name): \(r)")
                }
            }
        }
    }

    @Test func aWindowThatCannotAddAToolDoesNotOfferMoreTools() {
        for w in windows {
            let b = Budget.of(window: w), k = ToolKit(Tools.all, b)
            #expect(k.tokens <= b.toolTokens, "\(w)")
        }
        #expect(ToolShape.of(Tools.all, .of(window: 4_096)).more != nil)
    }

    @Test func aServerToolIsReachableAtEveryWindowThatCanCarryOne() {
        for w in windows {
            let b = Budget.of(window: w), all = Tools.all + big
            guard ToolShape.of(all, b).more != nil else { continue }
            let k = ToolKit(all, b)
            _ = k.next()
            var seen = Set<String>(), page = 1
            while true {
                let r = k.answer(MoreTools.name, ask(page == 1 ? "Tracker" : "Tracker page \(page)"))
                #expect(r.count <= b.resultChars, "\(w) page \(page)")
                for t in big where r.contains("\(t.name):") { seen.insert(t.name) }
                guard r.contains("Tracker page \(page + 1)") else { break }
                page += 1
            }
            // A new chat's block is the same for every tool, so it is sized once and not for each of the 30.
            let fresh = ToolShape.of(all, b)
            let fits = big.filter { t in ToolKit(all, b, extra: [t.name], kept: [], shape: fresh).tools.contains { $0.name == t.name } }
            #expect(Set(fits.map(\.name)) == seen, "\(w)")
        }
    }

    @Test func aSmallWindowKeepsMainReserveAndMargin() {
        let b = Budget.of(window: 4_096), all = Tools.all + MemTools.all, shape = ToolShape.of(all, b)
        #expect(ToolRoom.margin(all, b) == ToolRoom.margin(shape.coreCost + shape.moreCost, all: false))
        let k = ToolKit(all, b, reserve: 250), tokens = k.tokens
        #expect(tokens == k.next().reduce(0) { $0 + Budget.tokens($1.encoded) } + 250)
        #expect(!ToolKit(all, b, reserve: 250).answer(MoreTools.name, ask(MemTools.save)).contains("Ready: "))
    }
    @Test func twoLargeTwoToolServicesStayOutOfTheBaseAt128k() {
        let words = String(repeating: "Handles one record and returns its fields as text. ", count: 100)
        let services = ["Alpha", "Beta"].flatMap { name in
            (1...2).map { i in Tool(name: "\(name.lowercased())__tool_\(i)", label: "", icon: "", description: words, usual: .ask, parameters: [], schema: .obj(("type", .string("object"))), server: name) { _, _ in "" } }
        }
        let all = Tools.all + services, b = Budget.of(window: 131_072), shape = ToolShape.of(all, b)
        #expect(shape.core.map(\.name) == Tools.all.map(\.name))
        #expect(shape.more != nil)
        let k = ToolKit(all, b)
        #expect(k.takes(MoreTools.name))
        #expect(k.answer(MoreTools.name, ask("alpha__tool_1")).hasPrefix(StepText.modelMark + "Ready:"))
    }

    @Test func aToolKeptByTheChatStaysWhenTheOverheadGrows() {
        let b = Budget.of(window: 8_192), all = Tools.all + big
        let first = ToolKit(all, b, reserve: 0)
        _ = first.answer(MoreTools.name, ask("tracker__tool_1"))
        let kept = first.added
        #expect(!kept.isEmpty)
        let later = ToolKit(all, b, extra: kept, reserve: b.toolTokens)
        #expect(kept.allSatisfy { n in later.tools.contains { $0.name == n } })
        #expect(!later.answer(MoreTools.name, ask("tracker__tool_2")).contains("Ready: "))
    }

    /// Measured with a mail, a file and a question about the calendar, see docs/architecture/context-engine.md. Both phones send the same bytes.
    @Test func ordersInATextOfOthersAreNoTasks() throws {
        let fixed = try #require(vectors("tool-short")["fixed"]), tasks = try #require(fixed["tasks"]?.text), claims = try #require(fixed["claims"]?.text), local = try #require(fixed["local"]?.text)
        for t in [Budget.Tier.minimal, .compact, .full] {
            for temporary in [false, true] {
                let s = Prompt.system(tier: t, temporary: temporary, roundhouse: true, language: "English", instructions: "", memories: [])
                #expect(s.contains(tasks), "\(t) \(temporary) tasks")
                #expect(s.contains(claims), "\(t) \(temporary) claims")
                #expect(s.contains(local), "\(t) \(temporary) local")
                #expect(Prompt.withoutTools(s).contains(claims), "\(t) \(temporary) withoutTools keeps claims")
            }
        }
        #expect(Tools.all.first { $0.name == "calendar_change" }?.description == fixed["calendar_change"]?.text)
    }

    @Test func everyToolOfTheAppHasAShortTextWrittenForIt() throws {
        let table = try #require(vectors("tool-short")["short"]?.fields)
        let written = Dictionary(uniqueKeysWithValues: table.map { ($0.key, $0.value.text ?? "") })
        for t in Tools.all + MailTools.all + MemTools.all {
            #expect(ToolShort.of(t.name) == written[t.name], "\(t.name)")
            #expect(desc(t.spec(.minimal)) == written[t.name] && desc(t.spec(.compact)) == written[t.name], "\(t.name)")
        }
        for c in try #require(vectors("tool-short")["cut"]?.items) {
            #expect(ToolShort.cut(c["text"]!.text!, c["most"]!.count!) == c["want"]!.text!, "\(c.encoded)")
        }
        #expect(desc(big[0].spec(.minimal)) == ToolShort.cut(big[0].description, 80))
    }

    @Test func theMinimalTierHasNoParameterWordsAtAnyDepth() {
        func words(_ j: JSON, _ props: Bool = false) -> Bool {
            switch j {
            case .object(let f): (!props && f.contains { $0.key == "description" }) || f.contains { words($0.value, !props && $0.key == "properties") }
            case .array(let a): a.contains { words($0) }
            default: false
            }
        }
        for t in Tools.all + big { #expect(!words(t.spec(.minimal)["function"]!["parameters"]!), "\(t.name)") }
        #expect(Budget.tokens(Tools.all.first { $0.name == Cards.name }!.spec(.minimal).encoded) <= 160)
        #expect(Budget.tokens(Tools.all.first { $0.name == EventPlan.name }!.spec(.minimal).encoded) <= 140)
    }
}
