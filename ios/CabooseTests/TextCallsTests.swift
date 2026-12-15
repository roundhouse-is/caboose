import Foundation
import Testing
@testable import Caboose

/// The cases of TextCallsTest on Android.
@MainActor struct TextCallsTests {
    private let tools = Tools.all + MailTools.all
    private func one(_ t: String) -> WrittenCall? { let l = TextCalls.parse(t); return l.count == 1 ? l[0] : nil }
    private func choice(_ p: [String: Double]) -> Scored { .of(.obj(("answer", .obj(("probabilities", .object(p.map { .init($0.key, .of($0.value)) })))))) }

    @Test func aBareCallWithKeywords() throws {
        let c = try #require(one(#"search_emails(query="HP ZBook repair OR issue", since="2026-09-15", limit=10)"#))
        #expect(c.name == "search_emails" && c.arguments["query"]?.text == "HP ZBook repair OR issue" && c.arguments["limit"]?.count == 10)
    }
    @Test func aBareCallWithJsonInACodeFence() { #expect(one("```\nweb_search({\"query\": \"rain\"})\n```")?.arguments["query"]?.text == "rain") }
    @Test func jsonWithNameAndArguments() {
        #expect(one(#"{"name": "email_search", "arguments": {"text": "ZBook"}}"#)?.name == "email_search")
        #expect(one(#"{"type":"function","function":{"name":"email_search","arguments":"{\"text\":\"ZBook\"}"}}"#)?.arguments["text"]?.text == "ZBook")
    }
    @Test func toolCallTags() {
        #expect(one("<tool_call>\n{\"name\": \"email_search\", \"arguments\": {\"text\": \"ZBook\"}}\n</tool_call>")?.name == "email_search")
        let q = one("<tool_call>\n<function=email_search>\n<parameter=text>\nZBook\n</parameter>\n</function>\n</tool_call>")
        #expect(q?.name == "email_search" && q?.arguments["text"]?.text == "ZBook")
    }
    @Test func deepSeekMarkup() {
        let t = "<｜DSML｜function_calls>\n<｜DSML｜invoke name=\"email_search\">\n<｜DSML｜parameter name=\"text\" string=\"true\">ZBook</｜DSML｜parameter>\n" +
            "<｜DSML｜parameter name=\"limit\" string=\"false\">10</｜DSML｜parameter>\n</｜DSML｜invoke>\n</｜DSML｜function_calls>"
        let c = one(t)
        #expect(c?.name == "email_search" && c?.arguments["text"]?.text == "ZBook" && c?.arguments["limit"]?.count == 10)
    }
    @Test func twoCallsOnTwoLines() { #expect(TextCalls.parse("web_search(query=\"a\")\nweb_fetch(url=\"https://example.org\")").map(\.name) == ["web_search", "web_fetch"]) }
    @Test func anAnswerWithWordsIsNoCall() {
        for t in ["Run print(\"hi\") to see it.", "I searched. search_emails(query=\"x\")", "{\"total\": 3}", "Here it is:\n<tool_call>{\"name\":\"a\",\"arguments\":{}}</tool_call>"] { #expect(TextCalls.parse(t).isEmpty, "\(t)") }
    }
    @Test func aNameThatIsATool() async {
        var asked = 0
        let t = await TextCalls.resolve(WrittenCall(name: "email.search", arguments: .object([])), tools) { _, _, _ in asked += 1; return .missing }
        #expect(t?.name == MailTools.search && asked == 0)
    }
    @Test func aNearMissIsDecidedByTheDecisionModel() async {
        var options: [String] = []
        let t = await TextCalls.resolve(WrittenCall(name: "search_emails", arguments: .object([])), tools) { q, _, _ in options = q[0].options.map(\.0); return choice([MailTools.search: 0.9, "none": 0.1]) }
        #expect(t?.name == MailTools.search && options.contains(MailTools.search) && options.contains("none"))
        #expect(await TextCalls.resolve(WrittenCall(name: "search_emails", arguments: .object([])), tools) { _, _, _ in choice([MailTools.search: 0.5, "none": 0.5]) } == nil)
        #expect(await TextCalls.resolve(WrittenCall(name: "search_emails", arguments: .object([])), tools) { _, _, _ in .missing } == nil)
        #expect(await TextCalls.resolve(WrittenCall(name: "email_search", arguments: .object([])), []) { _, _, _ in .missing } == nil)
    }
    @Test func aMailboxLateInTheListIsStillAskedAbout() {
        let server = (1...30).map { i in Tool(name: "x__\(i)", label: "x", icon: "", description: "Does x.", usual: .ask, parameters: [], schema: .obj(("type", .string("object"))), server: "X") { _, _ in "" } }
        let asked = ToolKit.asked(server + MailTools.all)
        #expect(asked.count == Sensor.most && asked.contains { $0.name == MailTools.search })
    }
}
