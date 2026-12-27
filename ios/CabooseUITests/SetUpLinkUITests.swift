import XCTest

/// Set up from a link: a page with a skill and a service, both stand-ins on this Mac, offered on one card, set up, and the skill read. Then
/// pictures of the card from a debug seed. Korbwerk is invented, and nothing goes to the web.
final class SetUpLinkUITests: ScreenTest {
    private func shot(_ name: String) {
        let image = XCUIScreen.main.screenshot()
        let a = XCTAttachment(screenshot: image)
        a.name = name
        a.lifetime = .keepAlways
        add(a)
        let env = ProcessInfo.processInfo.environment
        if let dir = env["SHOTS_DIR"] ?? env["SIMULATOR_HOST_HOME"].map({ "\($0)/caboose-skill-link-shots" }) {
            let url = URL(filePath: dir, directoryHint: .isDirectory)
            try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
            try? image.pngRepresentation.write(to: url.appending(path: "\(name).png"))
        }
    }

    func testTheCardSetsUpTheServiceAndTheSkill() throws {
        let shop = try ToolServer("search", "orders", "basket", on: server)
        shop.hello = #"{"protocolVersion":"2025-03-26","serverInfo":{"name":"com.korbwerk/shop","title":"Korbwerk","description":"Finds products in many shops and follows your orders."}}"#
        let page = server.url + "/skills/shopper/SKILL.md"
        let skill = "---\nname: korbwerk-shopper\ndescription: How to shop with Korbwerk. Use when asked to shop or follow an order.\n---\n# Shopping with Korbwerk\n\nRead [the HTTP reference](references/http.md).\nConnect [the service](\(shop.url)).\n"
        server.on("/skills/shopper/SKILL.md") { _ in StandIn.Reply(code: 200, type: "text/markdown", pieces: [Data(skill.utf8)]) }
        server.on("/skills/shopper/references/http.md") { _ in StandIn.Reply(code: 200, type: "text/markdown", pieces: [Data("# HTTP\n\nSearch first.\n".utf8)]) }
        server.add(.call("set_up_from_link", #"{"url":"\#(page)","services":"\#(shop.url)"}"#), .words("Korbwerk can help you shop."))
        app.launchArguments += ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryL"]
        open()
        say("Set me up as my personal shopper by reading \(page)")
        seen("Set up Korbwerk?")
        seen("korbwerk-shopper")
        app.buttons["Set up"].tap()
        seen("Korbwerk added")
        seen("korbwerk-shopper is off")
        app.buttons["Read it"].tap()
        XCTAssertTrue(app.buttons["I read it. Enable."].waitForExistence(timeout: patience))
    }

    private func launch(_ seed: String, theme: String, type: String) {
        app.terminate()
        app.launchArguments = ["-UIPreferredContentSizeCategoryName", type]
        app.launchEnvironment["CABOOSE_SEED_BROWSER"] = seed
        app.launchEnvironment["CABOOSE_SEED_THEME"] = theme
        app.launch()
    }
    /// The card at the bottom of the screen, so the whole of it is in the picture.
    private func show(_ id: String) {
        let card = app.descendants(matching: .any)[id].firstMatch
        XCTAssertTrue(card.waitForExistence(timeout: patience))
        for _ in 0..<4 where !card.isHittable || card.frame.maxY > app.frame.maxY - 120 { app.swipeUp() }
        settled(card)
    }
    /// At the largest text the card is taller than the screen, so its top gets a picture of its own: dragged to just under the bar.
    private func top(_ id: String, _ name: String) {
        let card = app.descendants(matching: .any)[id].firstMatch
        for _ in 0..<8 where abs(card.frame.minY - 140) > 20 {
            let from = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.35))
            from.press(forDuration: 0.01, thenDragTo: from.withOffset(CGVector(dx: 0, dy: max(-250, min(250, 140 - card.frame.minY)))), withVelocity: .slow, thenHoldForDuration: 0.3)
        }
        settled(card)
        shot(name)
    }

    func testTheAddressStaysAtTheLargestText() {
        launch("setuplink", theme: "light", type: "UICTContentSizeCategoryAccessibilityXXXL")
        show("setup-card")
        let service = app.staticTexts.matching(NSPredicate(format: "label CONTAINS 'mcp.korbwerk.example'")).firstMatch
        XCTAssertTrue(service.waitForExistence(timeout: patience), "who gets the connection is on the card at every text size")
    }

    func testShotsOfTheCard() {
        for (theme, size, type) in [("light", "normal", "UICTContentSizeCategoryL"), ("light", "largest", "UICTContentSizeCategoryAccessibilityXXXL"), ("dark", "largest", "UICTContentSizeCategoryAccessibilityXXXL")] {
            launch("setuplink", theme: theme, type: type)
            show("setup-card")
            shot("iphone-offer-\(theme)-\(size)")
            if size == "largest" {
                top("setup-card", "iphone-offer-\(theme)-\(size)-top")
                top("mcp.korbwerk.example", "iphone-offer-\(theme)-\(size)-address")
                show("setup-card")
            }
            app.buttons["Set up"].tap()
            show("setup-receipt")
            shot("iphone-receipt-\(theme)-\(size)")
            if size == "largest" { top("setup-receipt", "iphone-receipt-\(theme)-\(size)-top") }
        }
        for (theme, size, type) in [("light", "normal", "UICTContentSizeCategoryL"), ("dark", "largest", "UICTContentSizeCategoryAccessibilityXXXL")] {
            launch("setuplinkstays", theme: theme, type: type)
            show("setup-receipt")
            XCTAssertTrue(app.staticTexts["Korbwerk stays as it is. You can remove it under Tools."].exists)
            shot("iphone-stays-\(theme)-\(size)")
            if size == "largest" { top("setup-receipt", "iphone-stays-\(theme)-\(size)-top") }
            launch("setuplinknewer", theme: theme, type: type)
            show("setup-card")
            shot("iphone-skillonly-\(theme)-\(size)")
            if size == "largest" { top("setup-card", "iphone-skillonly-\(theme)-\(size)-top") }
        }
    }
}
