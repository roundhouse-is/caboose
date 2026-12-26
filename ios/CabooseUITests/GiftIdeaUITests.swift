import XCTest

/// The own page of a gift idea, from its row in Your shopping, and pictures of each of its states. Invented people, shops and products.
final class GiftIdeaUITests: ScreenTest {
    private func launchSeed(_ seed: String, large: Bool = false) {
        XCUIDevice.shared.appearance = .light
        app.launchEnvironment["CABOOSE_SEED_SHOP"] = seed
        app.launchEnvironment["CABOOSE_SEED_THEME"] = "light"
        app.launchArguments = textSize(large ? "largest" : "normal")
        app.launch()
    }
    private func words(_ text: String) -> XCUIElement { app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS[c] %@", text)).firstMatch }
    private func gone(_ text: String) { XCTAssert(words(text).waitForNonExistence(timeout: patience), "\(text) is still on the screen") }
    /// Opens the page of an idea from its row and waits for the page itself.
    private func openIdea(_ name: String) {
        tap(name)
        XCTAssert(app.navigationBars.buttons["More for \(name)"].waitForExistence(timeout: patience), "the page of \(name) did not open")
    }
    private func goBack() { app.navigationBars.buttons.element(boundBy: 0).tap(); XCTAssert(app.navigationBars["Your shopping"].waitForExistence(timeout: patience), "the list did not come back") }

    /// A tap on the row, a watch with Undo, and bought with the choice of the product.
    func testTheRowOpensThePageAndTheWatchAndBoughtGoBack() {
        launchSeed("gift_page")
        openIdea("Glass teapot with a warmer")
        XCTAssertFalse(app.buttons["This one"].exists)
        tap("Watch these prices"); seen("Watching 3 items"); seen("Stop watching")
        tap("Undo"); gone("Stop watching")
        tap("Watch these prices"); seen("Stop watching")
        tap("Bought it"); seen("Which one did you buy?")
        // The row of the watch under the sheet also says the delivery.
        app.buttons["Teapot Fjord with a warmer, 39.50\u{A0}€ at Kanneundkrug"].tap()
        seen("Its prices are no longer watched."); seen("Not bought")
        XCTAssertFalse(app.buttons["Open the shop"].exists, "a bought idea has no red button")
        tap("Undo"); seen("Stop watching")
    }

    /// The first tap looks by itself, and other words can be tried while the idea keeps its name.
    func testTheFirstTapLooksAndOtherWordsCanBeTried() {
        launchSeed("gift_page")
        openIdea("Linen apron")
        seen("No shop with a price found")
        write(" blue", into: app.textFields["Words for the search"])
        tap("Look again")
        XCTAssert(app.textFields.matching(NSPredicate(format: "value CONTAINS[c] %@", "linen")).firstMatch.waitForExistence(timeout: patience))
        XCTAssert(app.navigationBars.buttons["More for Linen apron"].exists)
    }

    /// An idea that was bought and never opened: Not bought makes an idea of it, and the page looks for the first time.
    func testNotBoughtLooksWhenNobodyLookedYet() {
        launchSeed("gift_page")
        openIdea("Cooking class for two")
        tap("Not bought"); seen("No shop with a price found"); seen("Bought it")
    }

    /// The name stands under the bar, and in the bar only while it is scrolled away.
    func testTheBarShowsTheNameOnceItIsScrolledAway() {
        launchSeed("gift_page", large: true)
        openIdea("Glass teapot with a warmer"); seen("Bought it")
        let inBar = app.navigationBars.staticTexts["Glass teapot with a warmer"]
        XCTAssertFalse(inBar.exists, "the name stands twice")
        app.swipeUp()
        XCTAssert(inBar.waitForExistence(timeout: patience), "the bar is empty")
        app.swipeDown(); app.swipeDown()
        XCTAssert(inBar.waitForNonExistence(timeout: patience), "the name stands twice again")
    }

    private var folder: URL {
        let url = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appending(path: "gift-idea-shots", directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        return url
    }
    private var number = 9
    /// The page as it stands. At the largest text also what is below, a screen at a time, until nothing moves.
    private func shot(_ name: String, _ tag: String, long: Bool = false) {
        number += 1
        func take(_ n: String) -> Data {
            let png = XCUIScreen.main.screenshot().pngRepresentation
            try? png.write(to: folder.appending(path: "\(n).png"))
            return png
        }
        _ = take("\(number)-\(name)-\(tag)")
        guard long else { return }
        var at = app.staticTexts.allElementsBoundByIndex.last { $0.exists }?.frame.minY
        for i in 0..<8 {
            app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.8)).press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.25)))
            let now = app.staticTexts.allElementsBoundByIndex.last { $0.exists }?.frame.minY
            if now == at { break }
            at = now
            _ = take("\(number)-\(name)-\(tag)-b\(i)")
        }
    }

    /// `part` 1: the list and the page with its menus and sheets. 2: the other states of the page.
    private func pictures(large: Bool, part: Int) {
        number = part == 1 ? 9 : 19
        let look = large ? "dark" : "light", tag = "\(look)-\(large ? "largest" : "normal")"
        func state(_ idea: String, _ name: String, _ text: String, then: () -> Void = {}) {
            openIdea(idea); XCTAssert(words(text).waitForExistence(timeout: patience), "\(text) is not on the page of \(idea)")
            shot(name, tag, long: large); then(); goBack()
        }
        launchSeed("gift_page", large: large); switchLook(look)
        seen("Your shopping")
        if part == 2 { return others(state) }
        for _ in 0..<10 where !(words("Gift lists").exists && words("Gift lists").frame.minY < app.frame.height * 0.4) { app.swipeUp() }
        shot("list", tag, long: large)
        for _ in 0..<6 { app.swipeDown() }
        tap("More for Glass teapot with a warmer"); seen("Take it out"); shot("menu-row", tag); tap("Close")
        state("Glass teapot with a warmer", "found", "Bought it") {
            tap("More for Teapot Fjord"); seen("Bought this one"); shot("menu-product", tag); tap("Close")
            app.navigationBars.buttons["More for Glass teapot with a warmer"].tap(); seen("Take it out"); shot("menu-page", tag); tap("Close")
            tap("Look again"); seen("Only these words go"); shot("again-sheet", tag); tap("Cancel")
            tap("Bought it"); seen("Something else"); shot("which-one", tag)
            // At the largest text its row stands at the end of the sheet.
            if large { app.swipeUp(); app.swipeUp(); shot("which-one-end", tag) }
            tap("Something else"); seen("Marked bought"); shot("bought-other", tag); tap("Undo")
        }
        app.terminate()
        launchSeed("gift_page_off", large: large); switchLook(look)
        state("Glass teapot with a warmer", "search-off", "Web search is off") { tap("Add a link"); seen("Link of the shop page"); shot("add-link", tag); tap("Cancel") }
        state("Glass teapot Lumi", "search-off-kept", "The page you kept")
    }
    private func others(_ picture: (String, String, String, () -> Void) -> Void) {
        func state(_ idea: String, _ name: String, _ text: String) { picture(idea, name, text, {}) }
        state("Bread knife with an olive wood handle", "watched", "Stop watching")
        state("Merino hiking socks", "bought", "You bought")
        state("Harbour Lanterns board game", "given", "Not given")
        state("Rain cape for the bike", "second-look-failed", "The web search did not answer")
        state("Wooden chess set", "looking", "5 of 9")
        state("Blue teapot", "looking-again", "5 of 9")
        state("Tea warmer of steel", "only-in-doubt", "Not sure these fit")
        state("Glass teapot Lumi", "kept", "The page you kept")
        state("Copper milk pan", "kept-unread", "cannot read a price")
        state("Stoneware teapot", "kept-older", "Price from")
        state("Something for the garden", "broad", "Many things would fit")
        state("Moss green wool socks", "nothing", "No shop with a price")
        state("Folding bird guide", "silent", "does not answer")
        state("Brass desk lamp", "cut-short", "cut short")
    }
    func testShotsNormal() { pictures(large: false, part: 1) }
    func testShotsLargest() { pictures(large: true, part: 1) }
    func testShotsOfTheOtherStatesNormal() { pictures(large: false, part: 2) }
    func testShotsOfTheOtherStatesLargest() { pictures(large: true, part: 2) }
}
