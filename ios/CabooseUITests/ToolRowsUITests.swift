import Vision
import XCTest

/// Checks that rows in What Caboose may do keep their setting on the right at normal sizes
/// and right-aligned on its own line at the largest text size, and saves shots for review.
final class ToolRowsUITests: ScreenTest {
    private var folder: URL {
        let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        let f = docs.appending(path: "tool-rows-shots", directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: f, withIntermediateDirectories: true)
        return f
    }

    private func shot(_ name: String) {
        let image = XCUIScreen.main.screenshot()
        let a = XCTAttachment(screenshot: image); a.name = name; a.lifetime = .keepAlways; add(a)
        try? image.pngRepresentation.write(to: folder.appending(path: "\(name).png"))
    }

    private func launch(_ theme: String, _ category: String) {
        app.terminate()
        XCUIDevice.shared.appearance = theme == "dark" ? .dark : .light
        app.launchArguments = ["-UIPreferredContentSizeCategoryName", category]
        server.models(#"{"object":"list","data":[{"id":"small-9b","object":"model","modality":"text","supported_parameters":["tools"]},{"id":"speaks","object":"model","modality":"speech"}]}"#)
        app.launchEnvironment = ["CABOOSE_FRESH": "1", "CABOOSE_UNDO_SECONDS": "15", "CABOOSE_SEED_THEME": theme, "CABOOSE_SEED_SHELL": "settings17", "CABOOSE_SERVER_URL": server.url, "CABOOSE_LOCK": "none"]
        app.launch()
    }

    private func back() {
        let b = app.buttons["BackButton"].firstMatch
        if b.exists && b.isHittable { b.tap() } else { app.navigationBars.buttons.element(boundBy: 0).tap() }
    }

    private func drag(up: Bool) {
        let from = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: up ? 0.80 : 0.30))
        let to = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: up ? 0.30 : 0.80))
        from.press(forDuration: 0.05, thenDragTo: to)
    }

    private func reveal(_ labelPrefix: String, _ file: StaticString = #filePath, _ line: UInt = #line) -> XCUIElement {
        let row = button(labelPrefix)
        let navBar = app.navigationBars.firstMatch
        let rawTop: CGFloat = navBar.exists && navBar.frame.maxY > 0 ? navBar.frame.maxY + 4 : 100
        let topBound: CGFloat = min(rawTop, 180)
        let bottomBound: CGFloat = app.frame.height - 8
        var lastMinY: CGFloat?
        for step in 0..<24 {
            if row.exists {
                let f = row.frame
                if row.isHittable && f.minY >= topBound - 2 && f.maxY <= bottomBound {
                    return row
                }
                // Stop if scrolling hit the edge of the list for this row.
                if let lastMinY, abs(f.minY - lastMinY) < 2, row.isHittable {
                    return row
                }
                lastMinY = f.minY
                if f.minY < topBound - 2 {
                    drag(up: false)
                } else {
                    drag(up: true)
                }
            } else if step < 16 {
                drag(up: true)
            } else {
                drag(up: false)
            }
        }
        XCTAssert(row.waitForExistence(timeout: patience), "\(labelPrefix) is not on the screen", file: file, line: line)
        return row
    }

    private func rangeIgnoringSpaces(_ needle: String, in haystack: String) -> Range<String.Index>? {
        let target = needle.lowercased().filter { !$0.isWhitespace }
        guard !target.isEmpty else { return nil }
        var compact = ""
        var starts: [String.Index] = []
        var ends: [String.Index] = []
        var idx = haystack.startIndex
        while idx < haystack.endIndex {
            let next = haystack.index(after: idx)
            let c = haystack[idx]
            if !c.isWhitespace {
                for lc in String(c).lowercased() {
                    compact.append(lc)
                    starts.append(idx)
                    ends.append(next)
                }
            }
            idx = next
        }
        guard let found = compact.range(of: target) else { return nil }
        let startOffset = compact.distance(from: compact.startIndex, to: found.lowerBound)
        let endOffset = compact.distance(from: compact.startIndex, to: found.upperBound) - 1
        guard startOffset >= 0, endOffset < ends.count else { return nil }
        return starts[startOffset]..<ends[endOffset]
    }

    private func observations(in element: XCUIElement) async throws -> [RecognizedTextObservation] {
        let cgImage = try XCTUnwrap(element.screenshot().image.cgImage, "missing screenshot cgImage for \(element.label)")
        var request = RecognizeTextRequest()
        request.recognitionLevel = .accurate
        request.usesLanguageCorrection = true
        return try await request.perform(on: cgImage)
    }

    private func tokenBox(_ token: String, in obsList: [RecognizedTextObservation]) -> CGRect? {
        var union: CGRect?
        for obs in obsList {
            guard let top = obs.topCandidates(1).first else { continue }
            guard let range = rangeIgnoringSpaces(token, in: top.string) else { continue }
            let rect = top.boundingBox(for: range)?.boundingBox.cgRect ?? obs.boundingBox.cgRect
            union = union.map { $0.union(rect) } ?? rect
        }
        return union
    }

    private func summary(of obsList: [RecognizedTextObservation]) -> String {
        obsList.compactMap { obs in
            guard let s = obs.topCandidates(1).first?.string else { return nil }
            let b = obs.boundingBox.cgRect
            return "\(s)@\(String(format: "%.2f..%.2f,y=%.2f..%.2f", b.minX, b.maxX, b.minY, b.maxY))"
        }.joined(separator: " | ")
    }

    private func assertSettingRightOfName(
        rowPrefix: String,
        nameToken: String,
        settingToken: String,
        _ file: StaticString = #filePath,
        _ line: UInt = #line
    ) async throws {
        let row = reveal(rowPrefix, file, line)
        let obsList = try await observations(in: row)
        let info = summary(of: obsList)
        let nameBox = try XCTUnwrap(
            tokenBox(nameToken, in: obsList),
            "could not find name '\(nameToken)' in '\(info)'",
            file: file,
            line: line
        )
        let settingBox: CGRect
        if let whole = tokenBox(settingToken, in: obsList) {
            settingBox = whole
        } else {
            let parts = settingToken.split(separator: " ").compactMap { tokenBox(String($0), in: obsList) }
            guard var union = parts.first else {
                XCTFail("could not find setting '\(settingToken)' in '\(info)'", file: file, line: line)
                return
            }
            for b in parts.dropFirst() { union = union.union(b) }
            settingBox = union
        }
        XCTAssertGreaterThan(
            settingBox.minX,
            nameBox.maxX,
            "setting '\(settingToken)' did not stay right of '\(nameToken)' in row '\(rowPrefix)': \(info)",
            file: file,
            line: line
        )
        XCTAssertGreaterThan(
            settingBox.maxX,
            0.70,
            "setting '\(settingToken)' is not pinned right in row '\(rowPrefix)': \(info)",
            file: file,
            line: line
        )
    }

    private func assertSettingBelowAndRight(
        rowPrefix: String,
        nameToken: String,
        settingToken: String,
        _ file: StaticString = #filePath,
        _ line: UInt = #line
    ) async throws {
        let row = reveal(rowPrefix, file, line)
        let obsList = try await observations(in: row)
        let info = summary(of: obsList)
        let nameBox = try XCTUnwrap(
            tokenBox(nameToken, in: obsList),
            "could not find name '\(nameToken)' in '\(info)'",
            file: file,
            line: line
        )
        let settingBox: CGRect
        if let whole = tokenBox(settingToken, in: obsList) {
            settingBox = whole
        } else {
            let parts = settingToken.split(separator: " ").compactMap { tokenBox(String($0), in: obsList) }
            guard var union = parts.first else {
                XCTFail("could not find setting '\(settingToken)' in '\(info)'", file: file, line: line)
                return
            }
            for b in parts.dropFirst() { union = union.union(b) }
            settingBox = union
        }
        XCTAssertLessThanOrEqual(
            settingBox.maxY,
            nameBox.minY + 0.05,
            "setting '\(settingToken)' did not move below '\(nameToken)' at largest text: \(info)",
            file: file,
            line: line
        )
        XCTAssertGreaterThan(
            settingBox.maxX,
            0.70,
            "setting '\(settingToken)' is not right-aligned at largest text: \(info)",
            file: file,
            line: line
        )
    }

    func testDefaultSizeSettingStaysRightOfName() async throws {
        launch("light", "UICTContentSizeCategoryL")
        openSettings()
        tap("What Caboose may do")
        seen("Auto mode")

        try await assertSettingRightOfName(rowPrefix: "Memory and past chats", nameToken: "Memory", settingToken: "Acts without asking")
        try await assertSettingRightOfName(rowPrefix: "Cards, documents and parts", nameToken: "Cards", settingToken: "Acts without asking")
        try await assertSettingRightOfName(rowPrefix: "Research a question", nameToken: "Research", settingToken: "Asks first")
        try await assertSettingRightOfName(rowPrefix: "Make an audio clip", nameToken: "audio", settingToken: "Acts without asking")

        tap("Memory and past chats")
        seen("Search past chats")
        try await assertSettingRightOfName(rowPrefix: "Save to memory", nameToken: "Save", settingToken: "Acts without asking")
        try await assertSettingRightOfName(rowPrefix: "Search past chats", nameToken: "Search past", settingToken: "Acts without asking")
        back()

        tap("Cards, documents and parts")
        seen("Write a document")
        try await assertSettingRightOfName(rowPrefix: "Write a document", nameToken: "Write", settingToken: "Acts without asking")
        back()

        tap("Research a question")
        seen("All")
        try await assertSettingRightOfName(rowPrefix: "Research a question", nameToken: "Research", settingToken: "Asks first")
        back()

        tap("Make an audio clip")
        seen("All")
        try await assertSettingRightOfName(rowPrefix: "Make an audio clip", nameToken: "audio", settingToken: "Acts without asking")
    }

    func testLargestSizeSettingAlignsRight() async throws {
        launch("light", "UICTContentSizeCategoryAccessibilityXXXL")
        openSettings()
        tap("What Caboose may do")
        seen("Auto mode")
        try await assertSettingBelowAndRight(rowPrefix: "Memory and past chats", nameToken: "Memory", settingToken: "Acts without asking")

        tap("Memory and past chats")
        XCTAssert(app.navigationBars["Memory and past chats"].waitForExistence(timeout: patience))
        _ = reveal("Search past chats")
        try await assertSettingBelowAndRight(rowPrefix: "Search past chats", nameToken: "Search", settingToken: "Acts without asking")
    }

    private func capture(_ theme: String, _ tag: String, _ category: String) {
        launch(theme, category)
        openSettings()
        tap("What Caboose may do")
        seen("Auto mode")
        shot("ios-may-do-\(theme)-\(tag)")

        _ = reveal("Make an audio clip")
        shot("ios-may-do-end-\(theme)-\(tag)")

        tap("Memory and past chats")
        XCTAssert(app.navigationBars["Memory and past chats"].waitForExistence(timeout: patience))
        _ = reveal("Search past chats")
        shot("ios-memory-\(theme)-\(tag)")
        back()

        tap("Cards, documents and parts")
        XCTAssert(app.navigationBars["Cards, documents and parts"].waitForExistence(timeout: patience))
        _ = reveal("Write a document")
        shot("ios-cards-\(theme)-\(tag)")
        back()

        tap("Research a question")
        XCTAssert(app.navigationBars["Research a question"].waitForExistence(timeout: patience))
        _ = reveal("Research a question")
        shot("ios-research-\(theme)-\(tag)")
        back()

        tap("Make an audio clip")
        XCTAssert(app.navigationBars["Make an audio clip"].waitForExistence(timeout: patience))
        _ = reveal("Make an audio clip")
        shot("ios-clip-\(theme)-\(tag)")
    }

    func testShotsLightDefault() { capture("light", "default", "UICTContentSizeCategoryL") }
    func testShotsDarkDefault() { capture("dark", "default", "UICTContentSizeCategoryL") }
    func testShotsLightXXL() { capture("light", "xxl", "UICTContentSizeCategoryXXL") }
    func testShotsDarkXXL() { capture("dark", "xxl", "UICTContentSizeCategoryXXL") }
    func testShotsLightXXXL() { capture("light", "xxxl", "UICTContentSizeCategoryXXXL") }
    func testShotsDarkXXXL() { capture("dark", "xxxl", "UICTContentSizeCategoryXXXL") }
    func testShotsLightLargest() { capture("light", "largest", "UICTContentSizeCategoryAccessibilityXXXL") }
    func testShotsDarkLargest() { capture("dark", "largest", "UICTContentSizeCategoryAccessibilityXXXL") }
}
