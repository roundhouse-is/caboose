import XCTest

/// A ChatGPT plan, with a stand-in for OpenAI's sign-in and API. Nothing here goes to OpenAI.
final class ChatGptUITests: ScreenTest {
    private var plan: PlanStandIn!
    private func shot(_ name: String) { let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot()); a.name = name; a.lifetime = .keepAlways; add(a) }

    private func start(large: Bool = false) {
        plan = PlanStandIn(server)
        app.launchEnvironment["CABOOSE_SERVICES"] = server.url
        if large { app.launchArguments += ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"] }
        app.launch()
        getStarted()
    }
    private func planPage() {
        tap(ChatGptWords.go)
        seen("Your ChatGPT plan")
        seen("This needs ChatGPT Plus or Pro")
    }

    func testThePlanIsSignedInToAndAnswers() {
        start()
        planPage(); shot("plan-page")
        tap(ChatGptWords.go)
        allowTheBrowser()
        seen("You're using your ChatGPT plan"); shot("plan-welcome")
        let first = plan.forms.first { $0["grant_type"] == "authorization_code" }
        XCTAssertEqual(first?["client_id"], plan.client, "the id that the sign-in gave")
        tap("Got it")
        tap("Send a first message")
        seen("Using ChatGPT plan")
        say("Are you there?")
        seen("Hello."); shot("plan-chat")
        XCTAssertEqual(server.requests.last { $0.path == "/chatgpt/v1/responses" }?.headers["authorization"], "Bearer \(plan.access)")
        plan.chat = { _ in PlanStandIn.error(429, "subscription_sharing_usage_limit_exceeded") }
        say("And now?")
        seen("ChatGPT usage limit reached")
        XCTAssert(button("Manage usage").waitForExistence(timeout: patience)); shot("plan-used-up")
    }

    func testARefusedSignInShowsOpenAIsCode() {
        start()
        planPage()
        plan.token = { _ in PlanStandIn.error(403, "plan_not_allowed") }
        tap(ChatGptWords.go)
        allowTheBrowser()
        seen("OpenAI's code: plan_not_allowed (403)")
        seen("Plus or Pro"); shot("plan-failed")
        XCTAssert(button("Choose another way").exists)
    }

    func testTheLargestTextReads() {
        start(large: true)
        planPage(); shot("plan-page-large")
        tap(ChatGptWords.go)
        allowTheBrowser()
        seen("You're using your ChatGPT plan"); shot("plan-welcome-large")
        tap("Got it")
        tap("Send a first message")
        tapFirst(app.buttons["Live"], until: button("Add a voice service"))
        seen("OpenAI does not let other apps use its voice"); shot("voice-choice-large")
        XCTAssertFalse(button("Start talking").exists, "nothing starts by itself")
    }
}

/// The words the tests look for, as the app says them.
private enum ChatGptWords { static let go = "Continue with ChatGPT" }
