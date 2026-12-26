import XCTest

/// A chat and a folder page that are longer than the screen, with the box at the foot. All of it is invented. The same as
/// `ClearBoxUiTest` of the Android app.
extension ScreenTest {
    static let coast = (1...14).map { "Day \($0): walk along the harbour wall, then lunch in the old town. Take a warm coat, the wind comes from the sea." }.joined(separator: "\n\n")

    /// Starts on a chat whose answer is longer than the screen.
    func openCoast(_ size: String = "normal") {
        XCUIDevice.shared.appearance = .light
        app.launchArguments += textSize(size)
        app.launchEnvironment["CABOOSE_SEED_THEME"] = "light"
        server.add(.words(Self.coast, chunk: 400))
        open()
        say("What do I take for a week at the coast?")
        XCTAssert(app.buttons["More"].firstMatch.waitForExistence(timeout: patience))
        settled(app.buttons["More"].firstMatch)
    }
    /// Starts on a folder page with a box that is longer than the screen, see `Debug.seedWork`.
    func openLongFolder(_ size: String = "normal") {
        XCUIDevice.shared.appearance = .light
        app.launchArguments += textSize(size)
        app.launchEnvironment.merge(["CABOOSE_SEED_WORK": "work", "CABOOSE_SEED_THEME": "light", "CABOOSE_SERVER_URL": server.url]) { $1 }
        app.launch()
        if question("Allow").waitForExistence(timeout: 3) { allow("Allow") }
        XCTAssert(app.buttons["folder-message"].firstMatch.waitForExistence(timeout: patience))
        settled(app.buttons["folder-message"].firstMatch)
    }
    /// The upper edge of the box in points. The plus and the field of a folder page stand 6 under it, or 12 in large text.
    func boxTop(large: Bool = false) -> CGFloat {
        let folder = app.buttons["folder-message"].firstMatch
        return (folder.exists ? folder : app.buttons["Add to your message"].firstMatch).frame.minY - (large ? 12 : 6)
    }
    /// Moves what scrolls by a finger, `by` points up, or down when it is negative.
    func pull(_ by: CGFloat, from y: CGFloat = 400) {
        let start = app.coordinate(withNormalizedOffset: .zero).withOffset(CGVector(dx: app.frame.midX, dy: y))
        start.press(forDuration: 0.05, thenDragTo: start.withOffset(CGVector(dx: 0, dy: -by)))
    }
}

/// Issue 263: the page goes on behind the box at its foot, and all of it can still be read and reached above the box.
final class ClearBoxUITests: ScreenTest {
    /// Dark words on the light ground in the 5 points above the box.
    private func words(above top: CGFloat) -> Bool {
        guard let all = XCUIScreen.main.screenshot().image.cgImage else { return false }
        let scale = CGFloat(all.width) / app.frame.width
        guard let band = all.cropping(to: CGRect(x: 16 * scale, y: (top - 6) * scale, width: (app.frame.width - 32) * scale, height: 5 * scale)) else { return false }
        var dots = [UInt8](repeating: 255, count: band.width * band.height * 4)
        CGContext(data: &dots, width: band.width, height: band.height, bitsPerComponent: 8, bytesPerRow: band.width * 4, space: CGColorSpaceCreateDeviceRGB(),
                  bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)?.draw(band, in: CGRect(x: 0, y: 0, width: band.width, height: band.height))
        return stride(from: 0, to: dots.count, by: 4).contains { dots[$0] < 90 && dots[$0 + 1] < 90 }
    }
    private func behind() -> Bool {
        let top = boxTop()
        return (0..<8).contains { _ in pull(23); return words(above: top) }
    }

    func testTheThreadShowsRightAboveTheBox() {
        openCoast()
        app.swipeDown(velocity: .slow)
        XCTAssert(behind(), "the ground hides the thread beside the box")
    }
    func testTheFolderPageShowsRightAboveTheBox() {
        openLongFolder()
        XCTAssert(behind(), "the ground hides the page beside the box")
    }

    private func lastButtonsAreFree(_ size: String) {
        openCoast(size)
        let large = size == "largest", more = app.buttons["More"].firstMatch
        func free(_ what: String) {
            for _ in 0..<3 { app.swipeUp(velocity: .fast) }
            settled(more)
            XCTAssertLessThanOrEqual(more.frame.maxY, boxEdge(large), "\(what): the buttons end under the box")
            XCTAssert(more.isHittable, what)
        }
        free("at rest")
        let field = app.textViews["Message"].exists ? app.textViews["Message"] : app.textFields["Message"]
        tapFirst(field, until: app.keyboards.firstMatch)
        write("One line and two and three and four and five and six and seven")
        settled(field)
        XCTAssertLessThanOrEqual(more.frame.maxY, boxEdge(large), "keyboard: the buttons end under the box")
        XCTAssert(more.isHittable, "keyboard")
    }
    /// The upper edge of the box however many lines it has.
    private func boxEdge(_ large: Bool) -> CGFloat {
        let field = app.textViews["Message"].exists ? app.textViews["Message"] : app.textFields["Message"]
        return min(field.frame.minY - 6, boxTop(large: large))
    }
    func testTheLastButtonsAreFree() { lastButtonsAreFree("normal") }
    func testTheLastButtonsAreFreeInTheLargestText() { lastButtonsAreFree("largest") }

    func testAFingerBesideTheBoxMovesTheThreadAndOneOnItsEdgeTypes() {
        openCoast()
        app.swipeDown(velocity: .slow)
        let row = app.staticTexts.matching(NSPredicate(format: "label CONTAINS 'Day 1'")).allElementsBoundByIndex.first { $0.isHittable }!
        settled(row); let before = row.frame.minY, top = boxTop()
        pull(120, from: top - 3); settled(row)
        XCTAssertNotEqual(row.frame.minY, before, "the strip over the box takes the finger")
        XCTAssertFalse(app.keyboards.firstMatch.exists)
        app.coordinate(withNormalizedOffset: .zero).withOffset(CGVector(dx: app.frame.midX, dy: top + 3)).tap()
        XCTAssert(app.keyboards.firstMatch.waitForExistence(timeout: patience), "the edge of the box does not type")
    }
}

/// Pictures of the box over a chat and a folder page, in light and dark.
final class ClearBoxShotsUITests: ScreenTest {
    private func shots(_ name: String, _ size: String) {
        lightAndDark { look in
            var now = XCUIScreen.main.screenshot()
            // The app can say that the look is there before the screen shows it.
            for _ in 0..<20 where isLight(now) != (look == "light") { now = XCUIScreen.main.screenshot() }
            XCTAssertEqual(isLight(now), look == "light", "\(name) in \(look)")
            let a = XCTAttachment(screenshot: now); a.name = "ios-box-\(name)-\(look)-\(size)"; a.lifetime = .keepAlways; add(a)
        }
    }
    /// By a dot of the ground at the left edge, beside the clock.
    private func isLight(_ shot: XCUIScreenshot) -> Bool {
        guard let dot = shot.image.cgImage?.cropping(to: CGRect(x: 12, y: 90, width: 1, height: 1)) else { return false }
        var rgba = [UInt8](repeating: 0, count: 4)
        CGContext(data: &rgba, width: 1, height: 1, bitsPerComponent: 8, bytesPerRow: 4, space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)?.draw(dot, in: CGRect(x: 0, y: 0, width: 1, height: 1))
        return rgba[0] > 127
    }
    private func chat(_ size: String) {
        openCoast(size)
        shots("1-end", size)
        app.swipeDown(velocity: .slow); shots("2-middle", size)
        tapFirst(app.textViews["Message"].exists ? app.textViews["Message"] : app.textFields["Message"], until: app.keyboards.firstMatch)
        write("Is the coat needed?"); shots("3-keyboard", size)
        write(" It weighs a lot, and it is June, and the bag is small"); shots("4-lines", size)
        // In the largest text the photos of the picker have no names to find them by.
        if size == "largest" { return }
        turnOn("Photo")
        // The picker is a program of its own, and none of its photos counts as one that can be touched, see `EverydayTests`.
        let photo = app.images.matching(NSPredicate(format: "label BEGINSWITH 'Photo, '")).element(boundBy: 0)
        XCTAssert(photo.waitForExistence(timeout: slowPatience))
        photo.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap(); app.buttons["Add"].tap()
        XCTAssert(app.images["Attached photo"].firstMatch.waitForExistence(timeout: patience))
        shots("5-attached", size)
    }
    private func folder(_ size: String) {
        openLongFolder(size)
        shots("7-folder", size)
        for _ in 0..<(size == "largest" ? 12 : 4) { app.swipeUp(velocity: .fast) }
        shots("8-folder-end", size)
    }
    func testChatNormal() { chat("normal") }
    func testChatLargest() { chat("largest") }
    func testFolderNormal() { folder("normal") }
    func testFolderLargest() { folder("largest") }
}
