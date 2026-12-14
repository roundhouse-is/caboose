import XCTest

/// Scripts in a chat.
final class CodeUITests: ScreenTest {
    func testAScriptCalculatesAndAnEndlessOneIsStopped() {
        server.add(.call("code_run", #"{"code":"const rate = 0.039 / 12, n = 25 * 12;\nconst pay = 240000 * rate / (1 - (1 + rate) ** -n);\nprint('Each month', pay.toFixed(2));\npay * n - 240000"}"#), .words("You pay 1253.59 each month."))
        open()
        say("What is 3.9 percent on 240,000 over 25 years?"); seen("You pay 1253.59 each month.")
        tap("Run code"); seen("Each month 1253.59"); seen("const rate")
        shot("code-step")
        XCTAssert(server.chats.last!.body.contains("Each month 1253.59\\n=> 136078"), "the model has the result")
        server.add(.call("code_run", #"{"code":"for (;;) {}"}"#), .words("It took too long."))
        say("Count for ever"); seen("It took too long.")
        XCTAssert(server.chats.last!.body.contains("the script ran longer than 5 seconds"))
    }
    private func shot(_ name: String) { let a = XCTAttachment(screenshot: app.screenshot()); a.name = name; a.lifetime = .keepAlways; add(a) }
}
