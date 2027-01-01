import XCTest

/// UI tests and acceptance screenshots for phase 1 of Your shopping.
final class ShopUITests: ScreenTest {
    private static let seeds = ["start", "empty", "find", "folder", "order", "order_more", "asked", "delivered", "chat", "deal", "turn", "late", "chat_card", "receipt", "listing"]

    private var shotsFolder: URL {
        let url = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
            .appending(path: "shop-shots", directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        return url
    }

    private func shot(_ name: String) {
        let data = XCUIScreen.main.screenshot().pngRepresentation
        try? data.write(to: shotsFolder.appending(path: "\(name).png"))
    }

    private func launchSeed(_ seed: String, large: Bool) {
        XCUIDevice.shared.appearance = .light
        app.launchEnvironment["CABOOSE_FRESH"] = "1"
        app.launchEnvironment["CABOOSE_SEED_SHOP"] = seed
        app.launchEnvironment["CABOOSE_SEED_THEME"] = "light"
        app.launchArguments = textSize(large ? "largest" : "normal")
        app.launch()
    }

    private func captureGroup(large: Bool, seeds: [String]? = nil) {
        let size = large ? "largest" : "normal"
        for seed in seeds ?? Self.seeds {
            launchSeed(seed, large: large)
            switch seed {
            case "start":
                seen("Your shopping")
            case "empty":
                seen("Find your orders")
            case "find":
                seen("4 orders found in your mail")
            case "folder":
                seen("Orders")
            case "order":
                seen("Track the parcel")
            case "order_more":
                seen("Kept as its own folder too")
                seen("Packed at Voltwerk")
            case "asked":
                seen("Marked as asked")
            case "delivered":
                seen("Return until")
            case "chat":
                seen("Keep this order in Your shopping?")
            case "deal":
                seen("Open the shop")
            case "turn":
                seen("Parcel from Voltwerk today")
            case "late":
                seen("Ask Voltwerk about your order")
            case "chat_card":
                seen("Track the parcel")
            case "receipt":
                seen("Your receipt")
            case "listing":
                seen("It asks for PayPal Friends")
            case "gift_offer":
                seen("Turn it on")
            case "gift_calendars":
                seen("Family")
            case "gift_turn":
                seen("A gift: Mia's birthday")
            case "gift_settings":
                seen("Birthday and end-of-year reminders")
            case "gift_ideas":
                seen("Blue enamel moka pot")
                if large {
                    for _ in 0..<4 { app.swipeDown() }
                    for _ in 0..<14 {
                        let all = app.descendants(matching: .any).matching(NSPredicate(format: "label == %@", "Gift ideas for Mia")).allElementsBoundByIndex
                        let top = all.max { $0.frame.minY < $1.frame.minY }
                        if let top, top.exists, top.frame.minY >= 110, top.frame.minY < 360 { break }
                        let from = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.60))
                        let to = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.48))
                        from.press(forDuration: 0.1, thenDragTo: to)
                    }
                }
            case "gift_lists":
                let heading = app.descendants(matching: .any).matching(NSPredicate(format: "label == %@", "Gift lists")).firstMatch
                for _ in 0..<8 {
                    if heading.exists, heading.isHittable, heading.frame.minY > 105, heading.frame.maxY < app.frame.height - 80 { break }
                    app.swipeUp()
                }
                seen("Blue enamel moka pot")
            default:
                break
            }
            lightAndDark { shot("\(seed)-\($0)-\(size)") }
            if large && ["listing", "gift_offer", "gift_turn", "gift_settings", "gift_ideas", "gift_lists"].contains(seed) {
                for _ in 0..<6 { app.swipeUp() }
                    lightAndDark { shot("\(seed)-end-\($0)-\(size)") }
            }
            if seed == "order_more" || seed == "receipt" {
                app.swipeUp()
                app.swipeUp()
                    lightAndDark { shot("\(seed)-details-\($0)-\(size)") }
            }
            app.terminate()
        }
    }

    func testSeededOrderPageAtLargestText() {
        launchSeed("order", large: true)
        let track = app.buttons["Track the parcel"].firstMatch
        for _ in 0..<8 {
            if track.exists, track.isHittable { break }
            app.swipeUp()
        }
        XCTAssert(track.waitForExistence(timeout: patience), "Track the parcel is not visible")
        let have = app.buttons["I have it"].firstMatch
        for _ in 0..<8 {
            if have.exists, have.isHittable { break }
            app.swipeUp()
        }
        XCTAssert(have.waitForExistence(timeout: patience), "I have it is not visible")
        app.terminate()
    }

    func testAParcelNumberAddedByHandTracksTheParcel() {
        launchSeed("order_paid", large: false)
        seen("Waiting for Marktfeld to send it.")
        tap("Add tracking")
        write("1Z999AA10123456784", into: app.textFields["Parcel number"])
        seen("UPS, from the number's format")
        XCTAssert(app.buttons["UPS"].isSelected, "UPS is not picked from the number")
        tap("Save")
        let track = app.buttons["Track the parcel"].firstMatch
        XCTAssert(track.waitForExistence(timeout: 10), "Track the parcel is not shown")
        seen("UPS, parcel number 1Z999AA10123456784")
        app.terminate()
    }

    /// Marked received by mistake: Not here yet, Add tracking, Track the parcel, I have it, Undo.
    func testAReceivedOrderCanBePutBackOnItsWay() {
        launchSeed("order_came", large: false)
        seen("You said you have it")
        for gone in ["I have it", "Not bought by me", "Order number"] { XCTAssertFalse(app.descendants(matching: .any)[gone].exists, "\(gone) is shown") }
        tap("Not here yet")
        seen("With the carrier")
        tap("Add tracking")
        write("1Z999AA10123456784", into: app.textFields["Parcel number"])
        tap("Save")
        XCTAssert(app.buttons["Track the parcel"].firstMatch.waitForExistence(timeout: 10), "Track the parcel is not shown")
        XCTAssertFalse(app.buttons["Not bought by me"].exists)
        tap("I have it")
        seen("You said you have it")
        XCTAssertFalse(app.buttons["Track the parcel"].exists)
        tap("Undo")
        XCTAssert(app.buttons["Track the parcel"].firstMatch.waitForExistence(timeout: 10), "Undo did not bring the order back")
        seen("With the carrier")
        app.terminate()
    }

    /// The page of an order marked received by mistake, and after Not here yet, light and dark at one text size.
    private func captureOrderCame(large: Bool) {
        let size = large ? "largest" : "normal"
        launchSeed("order_came", large: large)
        seen("You said you have it")
        lightAndDark { shot("order-came-\($0)-\(size)") }
        app.swipeUp()
        lightAndDark { shot("order-came-end-\($0)-\(size)") }
        app.swipeDown()
        tap("Not here yet")
        seen("With the carrier")
        lightAndDark { shot("order-back-\($0)-\(size)") }
        app.swipeUp()
        lightAndDark { shot("order-back-end-\($0)-\(size)") }
        app.terminate()
    }

    func testOrderCameAtNormalText() { captureOrderCame(large: false) }
    func testOrderCameAtLargestText() { captureOrderCame(large: true) }

    /// The order page of a payment receipt, its details and the Add tracking sheet, light and dark at one text size.
    private func captureOrderByHand(large: Bool) {
        let size = large ? "largest" : "normal"
        launchSeed("order_paid", large: large)
        seen("Waiting for Marktfeld to send it.")
        lightAndDark { shot("order-paid-\($0)-\(size)") }
        let steps = app.staticTexts.matching(NSPredicate(format: "label ==[c] %@", "Steps")).firstMatch
        for _ in 0..<10 {
            if steps.exists, steps.isHittable, steps.frame.minY < app.frame.height * 0.35 { break }
            app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.7)).press(forDuration: 0.1, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.45)))
        }
        lightAndDark { shot("order-paid-steps-\($0)-\(size)") }
        let paid = app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "Paywell,")).firstMatch
        for _ in 0..<10 {
            if paid.exists, paid.isHittable, paid.frame.minY > 100 { break }
            app.swipeUp()
        }
        lightAndDark { shot("order-paid-details-\($0)-\(size)") }
        app.terminate()
        launchSeed("order_track", large: large)
        seen("Parcel number")
        lightAndDark { shot("order-track-\($0)-\(size)") }
        if large {
            app.swipeUp()
            lightAndDark { shot("order-track-end-\($0)-\(size)") }
        }
        app.terminate()
    }

    func testOrderByHandAtNormalText() { captureOrderByHand(large: false) }
    func testOrderByHandAtLargestText() { captureOrderByHand(large: true) }

    func testSeededLateOrderAtLargestText() {
        launchSeed("late", large: true)
        seen("Ask Voltwerk about your order")
        let write = app.buttons["Write the mail"].firstMatch
        for _ in 0..<8 {
            if write.exists, write.isHittable { break }
            app.swipeUp()
        }
        XCTAssert(write.waitForExistence(timeout: patience), "Write the mail is not visible")
        app.terminate()
    }

    /// One tap on a shared link opens the page of its watch, and Undo takes the watch back. The page is on the phone itself, so nothing is read.
    func testASharedLinkIsWatchedWithOneTap() {
        launchSeed("share", large: false)
        seen("Watch its price")
        tap("Watch its price")
        XCTAssert(app.buttons["Undo"].waitForExistence(timeout: patience))
        app.buttons["Undo"].tap()
        XCTAssert(app.textViews.firstMatch.waitForExistence(timeout: patience) || app.textFields.firstMatch.exists, "the chat did not come back")
        XCTAssertFalse(app.buttons["Undo"].exists)
    }

    private func tapWatchRow(_ text: String, _ file: StaticString = #filePath, _ line: UInt = #line) {
        let row = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch
        for step in 0..<16 {
            if row.waitForExistence(timeout: 2), row.isHittable, row.frame.midY < app.frame.maxY - 34 { break }
            if step < 8 { app.swipeUp() } else { app.swipeDown() }
        }
        XCTAssert(row.exists || row.waitForExistence(timeout: patience), "\(text) is not on the screen", file: file, line: line)
        row.tap()
    }

    /// One field starts a watch. The search does not answer at first, then finds nothing, and the watch stays.
    func testAWatchStartsFromANameWithOneField() {
        launchSeed("watch_ends", large: false)
        let add = app.navigationBars.buttons["Add"].firstMatch
        XCTAssert(add.waitForExistence(timeout: patience), "no Add in the bar")
        add.tap()
        let addWatch = app.buttons["add-watch"].firstMatch
        XCTAssert(addWatch.waitForExistence(timeout: patience), "no add-watch row")
        addWatch.tap()
        write("DDR5 32GB für Café", into: app.textFields.firstMatch)
        app.buttons["Watch it"].tap()
        seen("1 price watch in Watching")
        XCTAssertFalse(app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "DDR5 32GB für Café")).firstMatch.exists, "watch row is duplicated in Your shopping")
        tap("Open in Watching")
        tapWatchRow("DDR5 32GB für Café")
        seen("The web search does not answer")
        tap("Try now")
        seen("No shop with a price yet")
        seen("Stop watching")
    }

    /// The page of a watch: take a shop out, set a price and stop, each with Undo.
    func testAWatchPageChangesAndEachChangeGoesBack() {
        launchSeed("shops", large: false)
        seen("Orrin T3 headphones, black")
        tap("Take out Pixelmarkt"); seen("Taken out: Pixelmarkt"); seen("Cheapest of 2 shops")
        app.buttons["Undo"].tap(); seen("Cheapest of 3 shops")
        tap("Set a price"); write("80", into: app.textFields.firstMatch)
        tap("Set the price"); seen("costs 80")
        app.buttons["Undo"].tap(); seen("clearly cheaper")
        tap("Stop watching"); seen("Stopped: Orrin T3")
        app.buttons["Undo"].tap(); XCTAssert(button("Undo").waitForNonExistence(timeout: patience))
        seen("1 price watch in Watching")
        XCTAssertFalse(app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Orrin T3 headphones, black")).firstMatch.exists, "watch row is duplicated in Your shopping")
        tap("Open in Watching")
        tapWatchRow("Orrin T3 headphones, black")
        seen("Cheapest of 3 shops")
    }

    private static let watchSeeds = [("shops", "Pixelmarkt"), ("items", "Teapot Alma"), ("watch_cheaper", "31.50"), ("watch_none", "No shop with a price yet"), ("watch_silent", "The web search does not answer"),
        ("watch_off", "Web search is off"), ("watch_doubt", "Do any of these fit?"), ("watch_broad", "Many things would fit"), ("watch_link", "No price from this page yet"), ("watch_apart", "Colour not checked"), ("watches", "3 price watches in Watching"),
        ("add_watch", "3 price watches in Watching"), ("watch_card", "Open the watch"), ("watch_card_looking", "4 of 9"), ("piece", "Pieces in one pack"), ("draft", "Watch it"), ("share", "Watch its price"), ("alert", "Is this price alert"), ("alert_row", "A price alert mail")]
    /// Each state of a watch. At the largest text also what is below, a screen at a time.
    private func captureWatches(large: Bool) {
        let size = large ? "largest" : "normal"
        for (seed, text) in Self.watchSeeds {
            launchSeed(seed == "add_watch" ? "watches" : seed, large: large)
            XCTAssert(app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS[c] %@", text)).firstMatch.waitForExistence(timeout: patience), "\(text) is not on \(seed)")
            if seed == "add_watch" { tap("Add a watch"); XCTAssert(app.buttons["Watch it"].waitForExistence(timeout: patience)) }
            lightAndDark { if seed.hasPrefix("watch_card") || seed == "share" { ground(isDark: $0 == "dark") }; shot("\(seed)-\($0)-\(size)") }
            if large, !["add_watch", "share"].contains(seed) { for i in 1...3 { app.swipeUp(velocity: .slow); shot("\(seed)-dark-\(size)-\(i)") } }
            app.terminate()
        }
    }
    func testWatchesNormal() { captureWatches(large: false) }
    func testWatchesLargest() { captureWatches(large: true) }

    func testShotsNormal() { captureGroup(large: false) }
    func testShotsLargest() { captureGroup(large: true) }

    private static let round2Seeds = ["gift_offer", "gift_turn", "gift_calendars", "gift_settings", "gift_ideas", "gift_lists"]
    func testRound2Normal() { captureGroup(large: false, seeds: Self.round2Seeds) }
    func testRound2Largest() { captureGroup(large: true, seeds: Self.round2Seeds) }

    private func captureGiftExtras(large: Bool) {
        let size = large ? "largest" : "normal"
        launchSeed("gift_ideas", large: large)
        seen("Blue enamel moka pot")
        let keeps = app.buttons.matching(identifier: "Keep")
        var keep: XCUIElement?
        for _ in 0..<8 {
            keep = keeps.allElementsBoundByIndex.first { $0.exists && $0.isHittable }
            if keep != nil { break }
            app.swipeDown()
        }
        XCTAssertNotNil(keep, "Keep is not on the ideas card")
        keep?.tap()
        seen("Kept")
        let kept = app.descendants(matching: .any).matching(NSPredicate(format: "label == %@", "Kept")).firstMatch
        for _ in 0..<6 where !(kept.exists && kept.isHittable) { app.swipeDown() }
        lightAndDark { shot("gift-ideas-kept-\($0)-\(size)") }
        app.terminate()

        launchSeed("gift_lists", large: large)
        let add = app.buttons["Add an idea"].firstMatch
        for _ in 0..<18 {
            if add.exists, add.isHittable, add.frame.maxY < app.frame.height - 20, add.frame.minY > 100 { break }
            app.swipeUp()
        }
        XCTAssert(add.exists && add.isHittable, "Add an idea is not on Your shopping")
        add.tap()
        seen("Who it is for")
        lightAndDark { shot("gift-add-idea-\($0)-\(size)") }
        app.terminate()

        launchSeed("empty", large: large)
        seen("Your shopping")
        XCTAssertFalse(app.staticTexts["No gift ideas yet."].exists, "empty Gift lists card should stay hidden")
        XCTAssertFalse(app.staticTexts["Nothing watched yet."].exists, "empty Watching card should stay hidden")
        lightAndDark { shot("gift-lists-empty-\($0)-\(size)") }
        app.terminate()

        launchSeed("gift_lists", large: large)
        seen("Blue enamel moka pot")
        let more = app.buttons["More for Blue enamel moka pot"].firstMatch
        for _ in 0..<8 {
            if more.exists, more.isHittable, more.frame.minY > 70, more.frame.maxY < app.frame.height - 80 { break }
            app.swipeUp()
        }
        XCTAssert(more.exists && more.isHittable, "the gift row menu is not on Your shopping")
        more.tap()
        seen("Take it out")
        lightAndDark { shot("gift-list-menu-\($0)-\(size)") }
        // The watch is on the idea's own page, with the shops.
        XCTAssertFalse(app.buttons["Watch its price"].exists)
        tap("Close")
        tap("Blue enamel moka pot")
        seen("The page you kept")
        lightAndDark { shot("gift-watch-\($0)-\(size)") }
        app.terminate()
    }
    func testGiftExtrasNormal() { captureGiftExtras(large: false) }
    func testGiftExtrasLargest() { captureGiftExtras(large: true) }

    private static let round1aSeeds = ["order_more", "asked", "late", "chat_card", "receipt"]
    func testRound1aNormal() { captureGroup(large: false, seeds: Self.round1aSeeds) }
    func testRound1aLargest() { captureGroup(large: true, seeds: Self.round1aSeeds) }

    /// The card of found orders before keeping, while keeping, after, and kept orders of one order merged in the list.
    private func captureReview(large: Bool) {
        let size = large ? "largest" : "normal"
        launchSeed("find", large: large)
        seen("4 orders found in your mail")
        seen("Not sure these are orders")
        lightAndDark { shot("review-before-\($0)-\(size)") }
        if large {
            for _ in 0..<4 { app.swipeUp() }
            lightAndDark { shot("review-before-end-\($0)-\(size)") }
        }
        tap("Keep 3 orders")
        seen("3 orders kept in Your shopping")
        XCTAssertTrue(app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", "3 orders kept in Your shopping")).firstMatch.isHittable)
        lightAndDark { shot("review-after-\($0)-\(size)") }
        tap("Done")
        seen("Merino socks, 3 pairs")
        XCTAssertTrue(app.staticTexts["Tern NV2 2 TB"].exists)
        XCTAssertFalse(app.staticTexts["Espresso beans 1 kg"].exists)
        lightAndDark { shot("review-list-\($0)-\(size)") }
        app.terminate()
        launchSeed("find_keeping", large: large)
        seen("Keeping 3 orders")
        XCTAssertTrue(app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", "Keeping 3 orders")).firstMatch.isHittable)
        XCTAssertFalse(button("Keep 3 orders").exists)
        lightAndDark { shot("review-keeping-\($0)-\(size)") }
        app.terminate()
        launchSeed("merged", large: large)
        seen("Espresso beans 1 kg")
        lightAndDark { shot("merge-old-\($0)-\(size)") }
        app.terminate()
    }

    private func capturePaypal(large: Bool) {
        let size = large ? "largest" : "normal"
        launchSeed("paypal", large: large)
        seen("Gamma SSD 2 TB")
        XCTAssertFalse(app.staticTexts["Nothing watched yet."].exists, "empty Watching card should stay hidden")
        XCTAssertFalse(app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "PayPal")).firstMatch.exists, "the row says how it was paid")
        XCTAssertFalse(app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "service@")).firstMatch.exists, "an address is shown")
        lightAndDark { shot("paypal-\($0)-\(size)") }
        app.swipeUp()
        lightAndDark { shot("paypal-\($0)-\(size)-more") }
        app.terminate()
    }

    func testPaypalNormal() { capturePaypal(large: false) }
    func testPaypalLargest() { capturePaypal(large: true) }

    func testReviewNormal() { captureReview(large: false) }
    func testReviewLargest() { captureReview(large: true) }

    private func captureExtras(large: Bool) {
        let size = large ? "largest" : "normal"
        launchSeed("order_more", large: large)
        let add = app.buttons["Add to calendar"].firstMatch
        for _ in 0..<8 {
            if add.exists, add.isHittable { break }
            app.swipeUp()
        }
        _ = add.waitForExistence(timeout: patience)
        add.tap()
        _ = app.staticTexts.containing(NSPredicate(format: "label CONTAINS %@", "all day")).firstMatch.waitForExistence(timeout: patience)
        lightAndDark { shot("calendar-\($0)-\(size)") }
        app.terminate()

        launchSeed("noreply", large: large)
        let write = app.buttons["Write the mail"].firstMatch
        for _ in 0..<8 {
            if write.exists, write.isHittable { break }
            app.swipeUp()
        }
        _ = write.waitForExistence(timeout: patience)
        write.tap()
        _ = app.staticTexts.containing(NSPredicate(format: "label CONTAINS %@", "Add the shop's address")).firstMatch.waitForExistence(timeout: patience)
        lightAndDark { shot("banner-\($0)-\(size)") }
        app.terminate()
    }
    func testExtrasNormal() { captureExtras(large: false) }
    func testExtrasLargest() { captureExtras(large: true) }

    func testGiftOfferTurnsOnPicksCalendarAndShowsGiftStep() {
        launchSeed("gift_offer", large: false)
        seen("Caboose can remind you of birthdays and end-of-year gifts ahead of time, with gift ideas.")
        tap("Turn it on")
        seen("Which calendars hold the birthdays?")
        let holidays = app.descendants(matching: .any).matching(NSPredicate(format: "label BEGINSWITH %@", "Holidays")).firstMatch
        XCTAssert(holidays.waitForExistence(timeout: patience), "Holidays is not on the calendar sheet")
        holidays.tap()
        XCTAssert(app.buttons["Cancel"].waitForExistence(timeout: patience), "Cancel is not on the calendar sheet")
        let done = app.buttons["Done"].firstMatch
        XCTAssert(done.waitForExistence(timeout: patience), "Done is not on the calendar sheet")
        done.tap()
        XCTAssert(app.staticTexts["Which calendars hold the birthdays?"].waitForNonExistence(timeout: patience), "the calendar sheet stays")
        app.navigationBars.buttons.firstMatch.tap()
        tap("Timetable")
        seen("A gift: Mia's birthday")
        app.terminate()
    }
}
