import Foundation
import Testing
@testable import Caboose

/// Plain-words browser approval cards checked against shared `browser-approvals.json` vectors and live local fixtures.
/// Serialized and shares one warmed page because this suite shares `Browser.shared.desk` and `BrowserJar.store`, and runs
/// first among WebKit suites on a freshly booted simulator where cold WebContent bootstrap can stall initial loads.
@MainActor @Suite(.serialized) struct ApprovalWordsTests {
    private static var sharedTask: BrowserTask?
    private static var warmed = false

    private static func makeStore() -> BrowserStore {
        let d = UserDefaults(suiteName: "approval-words-\(UUID().uuidString)")!
        let s = BrowserStore(defaults: d)
        s.add("127.0.0.1")
        return s
    }

    private func fixture(_ s: StandIn, _ path: String, _ body: String) {
        s.on(path) { _ in .init(type: "text/html; charset=utf-8", pieces: [Data(body.utf8)]) }
    }

    private func readyTask(_ s: StandIn) async throws -> BrowserTask {
        let t = Self.sharedTask ?? BrowserTask(store: Self.makeStore())
        Self.sharedTask = t
        if !Self.warmed {
            fixture(s, "/warm", "<title>Warm</title><body><p>Ready</p></body>")
            let warmURL = URL(string: "\(s.url)/warm")!
            t.begin()
            var ok = await t.page.load(warmURL)
            if !ok {
                ok = await t.page.load(warmURL)
            }
            if !ok {
                throw ToolFault("Warmup page did not open (\(t.page.loadDiagnostic)).")
            }
            Self.warmed = true
        }
        t.begin()
        return t
    }

    private func actOf(_ name: String) throws -> Act {
        switch name {
        case "send": return .send
        case "buy": return .buy
        case "post": return .post
        case "delete": return .delete
        case "submit": return .submit
        case "unsure": return .unsure
        default: Issue.record("Unknown act: \(name)"); throw ToolFault("Unknown act: \(name)")
        }
    }

    @Test func sharedVectorsMatchOnIphone() throws {
        let root = try vectors("browser-approvals")
        let cases = try #require(root["cases"]?.items)
        #expect(!cases.isEmpty)
        for c in cases {
            let name = c["name"]?.text ?? ""
            let fields = (c["fields"]?.items ?? []).map { f in
                FormField(
                    label: f["label"]?.text ?? "",
                    value: f["value"]?.text ?? "",
                    type: f["type"]?.text ?? "",
                    name: f["name"]?.text ?? "",
                    ac: f["ac"]?.text ?? "",
                    secret: f["secret"]?.flag == true
                )
            }
            let card = ApprovalWords.card(
                act: try actOf(c["act"]?.text ?? ""),
                host: c["host"]?.text ?? "",
                buttonLabel: c["button"]?.text ?? "",
                form: c["form"]?.flag == true,
                fields: fields,
                formText: c["formText"]?.text ?? ""
            )
            let exp = c["expect"]
            #expect(card.title == exp?["title"]?.text, "\(name) title")
            #expect(card.host == exp?["host"]?.text, "\(name) host")
            #expect(card.lines == (exp?["lines"]?.items ?? []).compactMap(\.text), "\(name) lines")
            #expect(card.consequence == exp?["consequence"]?.text, "\(name) consequence")
            #expect(card.head == exp?["head"]?.text, "\(name) head")
            let full = ([card.title, card.host] + card.lines + [card.consequence, card.summary()]).joined(separator: "\n")
            for bad in (c["forbid"]?.items ?? []).compactMap(\.text) {
                #expect(!full.contains(bad), "\(name) leaked forbidden text '\(bad)' in \(full)")
            }
        }
    }

    @Test func parsedElementBlanksPasswordCodeAndCardValuesBeforeCardFormatting() throws {
        let raw = #"""
        {
          "i": 3,
          "tag": "button",
          "type": "submit",
          "text": "Send message",
          "name": "",
          "href": "",
          "form": "/send",
          "formText": "Note\nPassword\nCode\nCard\nSend message",
          "fields": [
            {"label": "Note", "value": "Table for two at 19:00", "type": "text", "name": "note", "ac": "", "secret": false},
            {"label": "Password", "value": "invented-pass-99", "type": "password", "name": "password", "ac": "", "secret": false},
            {"label": "Code", "value": "482910", "type": "text", "name": "otp", "ac": "one-time-code", "secret": false},
            {"label": "Card", "value": "4111 1111 1111 4242", "type": "text", "name": "card_number", "ac": "cc-number", "secret": false}
          ]
        }
        """#
        let el = try #require(Snapshots.parseEl(raw))
        #expect(!el.fields[0].secret)
        #expect(el.fields[1].secret && el.fields[1].value.isEmpty)
        #expect(el.fields[2].secret && el.fields[2].value.isEmpty)
        #expect(el.fields[3].secret && el.fields[3].value.isEmpty)

        let card = ApprovalWords.card(act: .send, host: "rooms.example", buttonLabel: "Send message", form: el.form, fields: el.fields, formText: el.formText)
        #expect(card.lines == ["Send this on rooms.example?", "The note: \"Table for two at 19:00\""])
        let joined = (card.lines + [card.summary()]).joined(separator: "\n")
        #expect(!joined.contains("invented-pass-99"))
        #expect(!joined.contains("482910"))
        #expect(!joined.contains("4111"))
    }

    @Test func plainButtonOutsideFormAsksWithQuotedButtonAndSite() async throws {
        let s = try StandIn()
        fixture(s, "/book", "<title>Rooms</title><body><button type='submit'>Book now</button></body>")
        let t = try await readyTask(s)
        defer { t.finish(); withExtendedLifetime(s) {} }
        _ = try await t.open("\(s.url)/book")
        var clickError: Error?
        let pressing = Task { @MainActor in
            do { return try await t.click(0) }
            catch { clickError = error; changed(); throw error }
        }
        defer { pressing.cancel() }
        try await until(within: .seconds(15)) { clickError != nil || t.approval != nil }
        if let clickError { throw clickError }
        let card = try #require(t.approval)
        #expect(card.title == "SUBMIT A FORM - NEEDS YOUR OK")
        #expect(card.lines == ["Press \"Book now\" on 127.0.0.1?"])
        #expect(card.consequence == "This may make a change on the site.")
        t.answer(card, BrowserTask.no)
        _ = await #expect(throws: ToolFault.self) { _ = try await pressing.value }
    }

    @Test func buyCheckoutFormAsksWithBuyVerbAndOrderSummary() async throws {
        let s = try StandIn()
        fixture(s, "/buy", """
        <title>Checkout</title><body>
        <form action="/paid" method="post"><div>1 x Day pass, Line 4</div><div>Total 9.50 EUR</div>
        <button type="submit">Place order</button></form></body>
        """)
        let t = try await readyTask(s)
        defer { t.finish(); withExtendedLifetime(s) {} }
        _ = try await t.open("\(s.url)/buy")
        var clickError: Error?
        let buying = Task { @MainActor in
            do { return try await t.click(0) }
            catch { clickError = error; changed(); throw error }
        }
        defer { buying.cancel() }
        try await until(within: .seconds(15)) { clickError != nil || t.approval != nil }
        if let clickError { throw clickError }
        let card = try #require(t.approval)
        #expect(card.title == "BUY - NEEDS YOUR OK")
        #expect(card.lines == ["Buy this on 127.0.0.1?", "1 x Day pass, Line 4 · Total 9.50 EUR"])
        #expect(card.consequence == "This will place the order or take a payment.")
        t.answer(card, BrowserTask.no)
        _ = await #expect(throws: ToolFault.self) { _ = try await buying.value }
    }

    @Test func formWithPasswordNeverShowsPasswordValue() async throws {
        let s = try StandIn()
        fixture(s, "/secret-send", """
        <title>Message</title><body><form action="/done" method="post">
        <label for="em">Email</label><input id="em" name="email" value="alex@rooms.example">
        <label for="pw">Password</label><input id="pw" type="password" name="password" value="invented-pass-99">
        <button type="submit">Send message</button></form></body>
        """)
        let t = try await readyTask(s)
        defer { t.finish(); withExtendedLifetime(s) {} }
        var openError: Error?
        let opening = Task { @MainActor in
            do { return try await t.open("\(s.url)/secret-send") }
            catch { openError = error; changed(); throw error }
        }
        defer { opening.cancel() }
        try await until(within: .seconds(25)) { openError != nil || (t.mode == .yours && t.turn == .signIn) }
        if let openError { throw openError }
        try #require(
            t.mode == .yours && t.turn == .signIn,
            "mode=\(t.mode) turn=\(String(describing: t.turn)) wait=\(String(describing: t.wait)) load=\(t.page.loadDiagnostic)"
        )
        t.handBack()
        _ = try await opening.value

        let snap = try #require(await t.page.snapshot())
        let btn = try #require(snap.els.first { $0.tag == "button" })
        var clickError: Error?
        let clicking = Task { @MainActor in
            do { return try await t.click(btn.i) }
            catch { clickError = error; changed(); throw error }
        }
        defer { clicking.cancel() }
        try await until(within: .seconds(15)) { clickError != nil || t.approval != nil }
        if let clickError { throw clickError }
        let card = try #require(t.approval)
        #expect(card.title == "SEND - NEEDS YOUR OK")
        #expect(card.lines == ["Send this on 127.0.0.1?", "The email: \"alex@rooms.example\""])
        let joined = ([card.title, card.host] + card.lines + [card.consequence, card.summary()]).joined(separator: "\n")
        #expect(!joined.contains("invented-pass-99"))
        t.answer(card, BrowserTask.no)
        _ = await #expect(throws: ToolFault.self) { _ = try await clicking.value }
    }
}
