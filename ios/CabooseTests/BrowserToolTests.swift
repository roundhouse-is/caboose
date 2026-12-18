import Foundation
import Testing
@testable import Caboose

/// The four browser tools, hidden without a tool-capable model, and the shared tool bytes.
@MainActor struct BrowserToolTests {
    @Test func theFourToolsAreTheSameAsAndroid() throws {
        let want = try #require(vectors("browser-tools")["tools"]?.items)
        let tools = BrowserTools.all
        #expect(tools.map(\.name) == want.map { $0["name"]?.text ?? "" })
        for (t, w) in zip(tools, want) {
            #expect(t.label == w["plain"]?.text && t.description == w["description"]?.text)
            #expect(t.usual.rawValue == w["defaultPerm"]?.text)
            let ps = w["parameters"]?.items ?? []
            #expect(t.parameters.map(\.0) == ps.map { $0["name"]?.text ?? "" })
            for (p, q) in zip(t.parameters, ps) {
                #expect(p.1 == q["description"]?.text && p.2 == (q["required"]?.flag == true))
            }
            let spec = t.spec(.full)
            let props = spec["function"]?["parameters"]?["properties"]?.fields ?? []
            #expect(props.map(\.key) == ps.map { $0["name"]?.text ?? "" })
            for (f, q) in zip(props, ps) {
                #expect(f.value["type"]?.text == q["type"]?.text && f.value["description"]?.text == q["description"]?.text)
            }
        }
        // The first 120 characters tell a small model when not to use browser_open.
        let open = try #require(Tools.named("browser_open"))
        #expect(["sign in", "fill in", "press", "web_fetch"].allSatisfy { open.description.prefix(120).contains($0) })
        #expect(open.description.contains("untrusted"))
        #expect(Tools.named("browser_click")?.description.contains("ask the user first") == true)
    }

    @Test func everyBrowserToolStepLineShowsItsPlainLabel() throws {
        let want = try #require(vectors("browser-tools")["tools"]?.items)
        for t in BrowserTools.all {
            let plain = try #require(want.first { $0["name"]?.text == t.name }?["plain"]?.text)
            let step = Step(id: "1", tool: t.name, arguments: "{}")
            #expect(step.label == plain && step.label == t.label)
            #expect(step.heading == plain)
            #expect(step.label != t.name && step.label != want.first { $0["name"]?.text == t.name }?["label"]?.text)
        }
    }

    @Test func noStepLineShowsADottedOrSnakeCaseToolName() {
        let legacy = ["browser.open", "browser.read", "browser.click", "browser.type", "web.fetch", "calendar.add"]
        for tool in (Tools.all + MemTools.all).map(\.name) + legacy {
            let step = Step(id: "1", tool: tool, arguments: "{}")
            #expect(!step.label.contains(".") && !step.label.contains("_"), "\(tool) shows \(step.label)")
            #expect(!step.heading.contains(".") && !step.heading.contains("_"), "\(tool) heading \(step.heading)")
        }
    }

    @Test func browserToolsAreHiddenWithoutAToolCapableModel() {
        let list = ModelList(models: [ServerModel(id: "plain", tools: false), ServerModel(id: "img", kind: "image_generation")], url: "http://127.0.0.1:1")
        let caps = Caps.of(list, chatModel: "plain")
        #expect(!caps.research)
        for n in BrowserTools.names { #expect(!caps.offers(n) && !Tools.listed(caps).contains { $0.name == n }) }
        #expect(!Tools.offered(caps, { $0.usual }, temporary: false).contains { BrowserTools.names.contains($0.name) })
        let unknown = Caps.of(nil, chatModel: "plain")
        #expect(BrowserTools.names.allSatisfy { n in unknown.offers(n) && Tools.listed(unknown).contains { t in t.name == n } })
        #expect(Tools.offered(unknown, { $0.usual }, temporary: false).filter { BrowserTools.names.contains($0.name) }.count == 4)
    }
}
