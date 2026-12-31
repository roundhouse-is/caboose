import XCTest

/// Screenshot and flow checks for Fill a form (#461) across light/dark, normal/largest text,
/// two-page review, detail, edit, teach, locked/signature, blurry/missing, server away,
/// already written, Which child?, and landscape split layout.
@MainActor final class FormShotsUITests: ScreenTest {
    private var album: String { "form-shots" }
    private var folder: URL {
        let path = ProcessInfo.processInfo.environment["SHOTS_DIR"]
            ?? FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appending(path: album).path
        let url = URL(filePath: path, directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        return url
    }

    private func open(_ mode: String, size: String, waitFor: String) {
        app.terminate()
        XCUIDevice.shared.orientation = .portrait
        XCUIDevice.shared.appearance = .light
        app.launchArguments = textSize(size == "large" ? "largest" : "normal")
        app.launchEnvironment["CABOOSE_FRESH"] = "1"
        app.launchEnvironment["CABOOSE_SEED_THEME"] = "light"
        app.launchEnvironment["CABOOSE_SEED_FORM"] = mode
        app.launchEnvironment["CABOOSE_SERVER_URL"] = nil
        app.launch()
        let target = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS[c] %@", waitFor)).firstMatch
        XCTAssert(target.waitForExistence(timeout: patience), "\(waitFor) did not appear for \(mode) (\(size))")
    }

    private func shoot(_ name: String, size: String, check: (String) -> Void = { _ in }) {
        lightAndDark { look in
            check(look)
            let shot = XCUIScreen.main.screenshot()
            let a = XCTAttachment(screenshot: shot)
            a.name = "iphone-form-\(name)-\(size)-\(look)"
            a.lifetime = .keepAlways
            add(a)
            try? shot.pngRepresentation.write(to: folder.appending(path: "iphone-form-\(name)-\(size)-\(look).png"))
        }
        switchLook("light")
    }

    func testNormalFlowAndStates() {
        open("menu", size: "normal", waitFor: "Add to your message")
        app.buttons["Add to your message"].firstMatch.tap()
        let fillRow = app.buttons.matching(NSPredicate(format: "label CONTAINS[c] %@", "Fill a form")).firstMatch
        XCTAssert(fillRow.waitForExistence(timeout: patience))
        shoot("01-menu", size: "normal")

        open("review", size: "normal", waitFor: "Music school enrolment")
        shoot("02-review-1-4", size: "normal")
        app.swipeUp()
        shoot("03-review-5-9", size: "normal")

        open("review", size: "normal", waitFor: "Child's name")
        app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Child's name")).firstMatch.tap()
        XCTAssert(app.buttons["Show original"].waitForExistence(timeout: patience))
        shoot("04-detail", size: "normal")
        app.buttons["Edit"].firstMatch.tap()
        XCTAssert(app.staticTexts["Edit answer"].waitForExistence(timeout: patience))
        shoot("05-edit", size: "normal")

        open("review", size: "normal", waitFor: "Music school enrolment")
        let typeIt = app.buttons["Type it"].firstMatch
        for _ in 0..<12 {
            if typeIt.exists, typeIt.isHittable, typeIt.frame.midY > 120, typeIt.frame.midY < app.frame.height * 0.65 { break }
            if typeIt.exists, typeIt.frame.midY <= 120 { app.swipeDown(velocity: .slow) } else { app.swipeUp(velocity: .slow) }
        }
        XCTAssert(typeIt.exists && typeIt.isHittable && typeIt.frame.midY > 120 && typeIt.frame.midY < app.frame.height * 0.65, "Type it is not clear of the bars")
        typeIt.tap()
        XCTAssert(app.staticTexts["Remember this answer?"].waitForExistence(timeout: patience))
        shoot("06-teach", size: "normal")

        open("locked", size: "normal", waitFor: "ID document number")
        shoot("07-locked-signature", size: "normal")

        open("blurry-missing", size: "normal", waitFor: "Page 2 of 2 is not added yet")
        shoot("08-blurry-missing", size: "normal")

        open("server-away", size: "normal", waitFor: "Your server is not answering")
        shoot("09-server-away", size: "normal")

        open("no-model", size: "normal", waitFor: "Choose a model")
        shoot("09b-no-model", size: "normal")

        open("already-written", size: "normal", waitFor: "Gitarre")
        shoot("10-already-written", size: "normal")

        open("two-children", size: "normal", waitFor: "Which child?")
        shoot("11-which-child", size: "normal")

        open("translating", size: "normal", waitFor: "Translating labels")
        shoot("13-translating", size: "normal")

        open("missing-labels", size: "normal", waitFor: "Translate again")
        shoot("14-missing-labels", size: "normal")

        open("truncated", size: "normal", waitFor: "The server cut its reply short")
        shoot("15-truncated", size: "normal")

        open("offline-pack", size: "normal", waitFor: "Get German pack")
        shoot("16-offline-pack", size: "normal")

        open("review", size: "normal", waitFor: "Music school enrolment")
        XCUIDevice.shared.orientation = .landscapeLeft
        shoot("12-landscape", size: "normal")
        XCUIDevice.shared.orientation = .portrait
    }

    func testLargestTextCompactStates() {
        open("review", size: "large", waitFor: "Music school enrolment")
        shoot("02-review-1-4", size: "large")

        open("review", size: "large", waitFor: "Child's name")
        app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Child's name")).firstMatch.tap()
        let detail = app.scrollViews.containing(.button, identifier: "Show original").firstMatch
        XCTAssert(detail.waitForExistence(timeout: patience))
        let showOriginal = detail.buttons["Show original"].firstMatch
        let stateLabel = detail.staticTexts["Ready"].firstMatch
        let languageLabel = detail.staticTexts["German"].firstMatch
        XCTAssert(showOriginal.waitForExistence(timeout: patience))
        XCTAssert(stateLabel.waitForExistence(timeout: patience))
        XCTAssert(languageLabel.waitForExistence(timeout: patience))
        shoot("04-detail", size: "large") { look in
            for item in [stateLabel, languageLabel, showOriginal] {
                XCTAssertGreaterThanOrEqual(item.frame.minX, -1, "\(item.label) overflows leading edge (\(look))")
                XCTAssertLessThanOrEqual(item.frame.maxX, app.frame.width + 1, "\(item.label) overflows trailing edge (\(look))")
            }
            XCTAssertGreaterThanOrEqual(languageLabel.frame.minY, stateLabel.frame.maxY - 2, "Language must stack below state at largest text (\(look))")
            XCTAssertGreaterThanOrEqual(showOriginal.frame.minY, languageLabel.frame.maxY - 2, "Show original must stack below language at largest text (\(look))")
            XCTAssertGreaterThanOrEqual(showOriginal.frame.width, app.frame.width * 0.25, "Show original must not squeeze into mid-word wraps (\(look))")
        }

        open("locked", size: "large", waitFor: "Locked")
        shoot("07-locked-signature", size: "large")

        open("server-away", size: "large", waitFor: "Your server is not answering")
        shoot("09-server-away", size: "large")

        open("translating", size: "large", waitFor: "Translating labels")
        shoot("13-translating", size: "large")

        open("missing-labels", size: "large", waitFor: "Translate again")
        shoot("14-missing-labels", size: "large")

        open("truncated", size: "large", waitFor: "The server cut its reply short")
        shoot("15-truncated", size: "large")
    }
}
