import Foundation
import Testing
@testable import Caboose

/// Plain-words browser approval cards checked against live local fixtures in WebKit.
/// Serialized and shares one warmed page because this suite shares `Browser.shared.desk` and `BrowserJar.store`.
/// Runs on a Mac and by hand rather than on each push; see docs/contribution/ci.md.
@MainActor @Suite(.serialized) struct ApprovalWordsWebKitTests {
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
