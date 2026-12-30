import XCTest

/// Dark-ground Live shots for generated images (#459), rich result rows, and the working row with Stop (#460). Invented data only.
/// Small-window portrait (< 700 pt) requires running on a compact simulator destination (e.g. iPhone SE/mini); unit tests cover window < 700.
final class LiveRichShotsUITests: ScreenTest {
    private final class Mouth: @unchecked Sendable {
        private let lock = NSLock()
        private var words: [String], ready = 0
        init(_ w: [String]) { words = w }
        func goOn() { lock.withLock { ready += 1 } }
        func next() -> String { lock.withLock { if ready == 0 || words.isEmpty { return "" }; ready -= 1; return words.removeFirst() } }
    }

    private final class Counter: @unchecked Sendable {
        private let lock = NSLock()
        private var value = 0
        func next() -> Int { lock.withLock { value += 1; return value } }
    }

    private static func pngBase64(width: Int, height: Int, color: UIColor) -> String {
        let size = CGSize(width: width, height: height)
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let data = UIGraphicsImageRenderer(size: size, format: format).pngData { ctx in
            color.setFill()
            ctx.fill(CGRect(origin: .zero, size: size))
            UIColor.white.withAlphaComponent(0.35).setFill()
            ctx.cgContext.fillEllipse(in: CGRect(x: size.width * 0.2, y: size.height * 0.2, width: size.width * 0.6, height: size.height * 0.6))
        }
        return data.base64EncodedString()
    }

    private nonisolated static var tomorrow: String {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.dateFormat = "yyyy-MM-dd"
        return f.string(from: Calendar.current.date(byAdding: .day, value: 1, to: .now)!)
    }

    private func startLive() {
        tapFirst(app.buttons["Live"], until: app.buttons["End Live"])
        let our = app.buttons["Allow"].firstMatch
        if our.waitForExistence(timeout: 3) { our.tap() }
        if question("Allow").waitForExistence(timeout: 5) { allow("Allow") }
    }

    private func shot(_ name: String) {
        let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        a.name = name
        a.lifetime = .keepAlways
        add(a)
    }

    private var spoken: String {
        server.requests.filter { $0.path == "/v1/audio/speech" }.map(StandIn.input).joined(separator: " ")
    }

    private func says(_ words: String) {
        let done = XCTNSPredicateExpectation(predicate: NSPredicate { [unowned self] _, _ in spoken.contains(words) }, object: nil)
        XCTAssertEqual(XCTWaiter.wait(for: [done], timeout: slowPatience), .completed, "it said: \(spoken)")
        seen("Listening")
    }

    /// Normal portrait: working row, picture card, multi-image badge, older compact + newer picture, chart row, ask card + compact row, viewer.
    func testWorkingPictureViewerAndChartNormal() throws {
        let wav = URL.temporaryDirectory.appending(path: "live-rich.wav")
        try Data(count: 100).write(to: wav)
        let mouth = Mouth([
            "Show me an image of a puppy.",
            "Draw four puppies.",
            "Show electricity as a chart.",
            "Remind me tomorrow at three to call the dentist."
        ])
        let gate = DispatchSemaphore(value: 0)
        let imageBatch = Counter()
        let imgWide = Self.pngBase64(width: 640, height: 360, color: .systemTeal)
        let imgTall = Self.pngBase64(width: 360, height: 640, color: .systemOrange)

        server.on("/v1/audio/transcriptions") { _ in .json(200, #"{"text":"\#(mouth.next())"}"#) }
        server.on("/v1/images/generations") { _ in
            let n = imageBatch.next()
            if n == 1 { _ = gate.wait(timeout: .now() + 20) }
            let b64 = n == 1 ? imgWide : imgTall
            return .json(200, #"{"data":[{"b64_json":"\#(b64)"}]}"#)
        }
        server.on("/v1/chat/completions") { r in
            let last = r.body.components(separatedBy: #""role":"user""#).last ?? ""
            if r.body.contains("You take words out of a text") { return .words("none") }
            if r.body.contains("has just done") { return .words("no") }
            if last.contains(#""role":"tool""#) {
                if last.contains("electricity") { return .words("Highest Mar, 340 kWh.") }
                if last.contains("img4") { return .words("Here are four puppies.") }
                if last.contains("puppy") || last.contains("puppies") { return .words("Here is the image of a puppy.") }
                return .words("Done.")
            }
            if last.contains("Show me an image") {
                return .call("image_generate", #"{"prompt":"A cute puppy"}"#, id: "img1")
            }
            if last.contains("Draw four puppies") {
                return .call("image_generate", #"{"prompt":"A cute puppy","count_n":4}"#, id: "img4")
            }
            if last.contains("electricity as a chart") {
                return .call("ui_show", #"{"type":"chart","title":"Electricity","kind":"bar","x":["Jan","Feb","Mar"],"series":[{"name":"kWh","y":[210,260,340]}],"unit":"kWh"}"#, id: "ch1")
            }
            if last.contains("call the dentist") {
                return .call("reminder_add", #"{"title":"Call the dentist","due":"\#(Self.tomorrow)T15:00"}"#, id: "rem1")
            }
            return .words("no")
        }

        app.launchArguments += textSize("normal")
        app.launchEnvironment["CABOOSE_MIC_WAV"] = Array(repeating: wav.path(), count: 120).joined(separator: ":")
        open()
        startLive()

        // Working row with no answer words yet.
        mouth.goOn()
        let workRow = app.descendants(matching: .any)["live-working-row"].firstMatch
        XCTAssert(workRow.waitForExistence(timeout: slowPatience))
        XCTAssert(app.buttons["live-working-stop"].firstMatch.exists)
        shot("ios-live-rich-1-working-dark-normal")

        // Release image and confirm picture card replaces working row.
        gate.signal()
        let card = app.buttons["live-picture-card"].firstMatch
        XCTAssert(card.waitForExistence(timeout: slowPatience))
        XCTAssertFalse(workRow.exists)
        says("Here is the image of a puppy.")
        shot("ios-live-rich-2-picture-dark-normal")

        // Open existing viewer and close back to identical Live.
        card.tap()
        XCTAssert(app.buttons["Close"].firstMatch.waitForExistence(timeout: patience))
        shot("ios-live-rich-3-viewer-dark-normal")
        app.buttons["Close"].firstMatch.tap()
        XCTAssert(card.waitForExistence(timeout: patience))

        // Second request folds previous picture into compact row and shows 1 of 4 badge.
        mouth.goOn()
        XCTAssert(app.buttons["live-picture-row"].firstMatch.waitForExistence(timeout: slowPatience))
        says("Here are four puppies.")
        let multi = app.buttons["live-picture-card"].firstMatch
        let badge = XCTNSPredicateExpectation(predicate: NSPredicate(format: "label CONTAINS '1 of 4'"), object: multi)
        XCTAssertEqual(XCTWaiter.wait(for: [badge], timeout: patience), .completed, "label: \(multi.label)")
        shot("ios-live-rich-4-multi-and-older-dark-normal")

        // Chart result row.
        mouth.goOn()
        let resultRow = app.buttons["live-result-row"].firstMatch
        XCTAssert(resultRow.waitForExistence(timeout: slowPatience))
        // LocalNumbers spells "340 kWh" out for speech.
        says("Highest Mar")
        shot("ios-live-rich-5-chart-row-dark-normal")

        // Ask card pinned on buttons with rich stack above it.
        mouth.goOn()
        XCTAssert(button("Allow once").waitForExistence(timeout: slowPatience))
        shot("ios-live-rich-6-ask-and-compact-dark-normal")
        tap("Not now")
        app.buttons["End Live"].tap()
    }

    /// Failed image generation row.
    func testFailedImageRow() throws {
        let wav = URL.temporaryDirectory.appending(path: "live-rich-fail.wav")
        try Data(count: 100).write(to: wav)
        let mouth = Mouth(["Show me an image of a fox."])
        server.on("/v1/audio/transcriptions") { _ in .json(200, #"{"text":"\#(mouth.next())"}"#) }
        server.on("/v1/images/generations") { _ in .json(500, #"{"error":{"message":"unavailable"}}"#) }
        server.on("/v1/chat/completions") { r in
            let last = r.body.components(separatedBy: #""role":"user""#).last ?? ""
            if r.body.contains("You take words out of a text") { return .words("none") }
            if r.body.contains("has just done") { return .words("no") }
            if last.contains(#""role":"tool""#) { return .words("I could not make an image.") }
            if last.contains("fox") { return .call("image_generate", #"{"prompt":"A fox"}"#, id: "f1") }
            return .words("no")
        }
        app.launchEnvironment["CABOOSE_MIC_WAV"] = Array(repeating: wav.path(), count: 60).joined(separator: ":")
        open()
        startLive()
        mouth.goOn()
        XCTAssert(app.descendants(matching: .any)["live-picture-failed"].firstMatch.waitForExistence(timeout: slowPatience))
        shot("ios-live-rich-failed-dark-normal")
        app.buttons["End Live"].tap()
    }

    /// Largest text placement under the answer inside the single scroll.
    func testLargest() throws {
        try capturePicture(size: "largest", side: false, tag: "ios-live-rich-dark-largest")
    }

    /// Landscape right-column picture cap (140 pt max). Note: simulator runs with Reduce Motion on.
    func testLandscape() throws {
        try capturePicture(size: "normal", side: true, tag: "ios-live-rich-dark-side")
    }

    /// Compact fallback row when remaining room under an ask card drops below 120 pt.
    func testCompactFallback() throws {
        let wav = URL.temporaryDirectory.appending(path: "live-rich-compact.wav")
        try Data(count: 100).write(to: wav)
        let mouth = Mouth([
            "Show me an image of a puppy.",
            "Remind me tomorrow at three to call the dentist."
        ])
        let img = Self.pngBase64(width: 480, height: 360, color: .systemTeal)
        server.on("/v1/audio/transcriptions") { _ in .json(200, #"{"text":"\#(mouth.next())"}"#) }
        server.on("/v1/images/generations") { _ in .json(200, #"{"data":[{"b64_json":"\#(img)"}]}"#) }
        server.on("/v1/chat/completions") { r in
            let last = r.body.components(separatedBy: #""role":"user""#).last ?? ""
            if r.body.contains("You take words out of a text") { return .words("none") }
            if r.body.contains("has just done") { return .words("no") }
            if last.contains(#""role":"tool""#) { return .words("Here is the image of a puppy.") }
            if last.contains("puppy") { return .call("image_generate", #"{"prompt":"A cute puppy"}"#, id: "c1") }
            if last.contains("call the dentist") { return .call("reminder_add", #"{"title":"Call the dentist","due":"\#(Self.tomorrow)T15:00"}"#, id: "remc") }
            return .words("no")
        }
        app.launchArguments += textSize("normal")
        app.launchEnvironment["CABOOSE_MIC_WAV"] = Array(repeating: wav.path(), count: 120).joined(separator: ":")
        open()
        startLive()
        mouth.goOn()
        XCTAssert(app.buttons["live-picture-card"].firstMatch.waitForExistence(timeout: slowPatience))
        says("Here is the image of a puppy.")
        mouth.goOn()
        XCTAssert(button("Allow once").waitForExistence(timeout: slowPatience))
        XCTAssert(app.buttons["live-picture-row"].firstMatch.waitForExistence(timeout: patience))
        shot("ios-live-rich-compact-dark-normal")
        tap("Not now")
        app.buttons["End Live"].tap()
    }

    /// Picture card alongside active camera preview.
    func testCameraWithPicture() throws {
        let wav = URL.temporaryDirectory.appending(path: "live-rich-camera.wav")
        try Data(count: 100).write(to: wav)
        let cam = URL.temporaryDirectory.appending(path: "live-rich-cam.jpg")
        try UIGraphicsImageRenderer(size: CGSize(width: 600, height: 800)).jpegData(withCompressionQuality: 0.8) { c in
            UIColor.systemBrown.setFill(); c.fill(CGRect(x: 0, y: 0, width: 600, height: 800))
            UIColor.systemGreen.setFill(); c.cgContext.fillEllipse(in: CGRect(x: 130, y: 180, width: 340, height: 340))
        }.write(to: cam)
        let mouth = Mouth(["Show me an image of a puppy."])
        let img = Self.pngBase64(width: 480, height: 360, color: .systemBlue)
        server.on("/v1/audio/transcriptions") { _ in .json(200, #"{"text":"\#(mouth.next())"}"#) }
        server.on("/v1/images/generations") { _ in .json(200, #"{"data":[{"b64_json":"\#(img)"}]}"#) }
        server.on("/v1/chat/completions") { r in
            let last = r.body.components(separatedBy: #""role":"user""#).last ?? ""
            if r.body.contains("You take words out of a text") { return .words("none") }
            if r.body.contains("has just done") { return .words("no") }
            if last.contains(#""role":"tool""#) { return .words("Here is the image of a puppy.") }
            if last.contains("puppy") { return .call("image_generate", #"{"prompt":"A cute puppy"}"#, id: "cam1") }
            return .words("no")
        }
        app.launchEnvironment["CABOOSE_MIC_WAV"] = Array(repeating: wav.path(), count: 60).joined(separator: ":")
        app.launchEnvironment["CABOOSE_CAMERA"] = cam.path()
        open()
        startLive()
        mouth.goOn()
        XCTAssert(app.buttons["live-picture-card"].firstMatch.waitForExistence(timeout: slowPatience))
        says("Here is the image of a puppy.")
        app.switches["Camera"].tap()
        tap("Turn on camera")
        seen("Camera on")
        XCTAssert(app.buttons["live-picture-card"].firstMatch.exists || app.buttons["live-picture-row"].firstMatch.exists)
        shot("ios-live-rich-camera-dark-normal")
        app.buttons["End Live"].tap()
    }

    private func capturePicture(size: String, side: Bool, tag: String) throws {
        let wav = URL.temporaryDirectory.appending(path: "live-rich-\(size)-\(side).wav")
        try Data(count: 100).write(to: wav)
        let mouth = Mouth(["Show me an image of a puppy."])
        let img = Self.pngBase64(width: 480, height: 360, color: .systemBlue)
        server.on("/v1/audio/transcriptions") { _ in .json(200, #"{"text":"\#(mouth.next())"}"#) }
        server.on("/v1/images/generations") { _ in .json(200, #"{"data":[{"b64_json":"\#(img)"}]}"#) }
        server.on("/v1/chat/completions") { r in
            let last = r.body.components(separatedBy: #""role":"user""#).last ?? ""
            if r.body.contains("You take words out of a text") { return .words("none") }
            if r.body.contains("has just done") { return .words("no") }
            if last.contains(#""role":"tool""#) { return .words("Here is the image of a puppy.") }
            if last.contains("puppy") { return .call("image_generate", #"{"prompt":"A cute puppy"}"#, id: "p1") }
            return .words("no")
        }
        app.launchArguments += textSize(size)
        app.launchEnvironment["CABOOSE_MIC_WAV"] = Array(repeating: wav.path(), count: 60).joined(separator: ":")
        if side { XCUIDevice.shared.orientation = .landscapeLeft }
        addTeardownBlock { @MainActor in XCUIDevice.shared.orientation = .portrait }
        open()
        startLive()
        mouth.goOn()
        XCTAssert(app.buttons["live-picture-card"].firstMatch.waitForExistence(timeout: slowPatience))
        says("Here is the image of a puppy.")
        shot(tag)
        app.buttons["End Live"].tap()
    }

    /// Stop cancels the turn, Live stays open, and a late image does not open in Live.
    func testStopKeepsLiveOpenAndLateImageStaysInChat() throws {
        let wav = URL.temporaryDirectory.appending(path: "live-rich-stop.wav")
        try Data(count: 100).write(to: wav)
        let mouth = Mouth(["Show me an image of a puppy."])
        let gate = DispatchSemaphore(value: 0)
        let img = Self.pngBase64(width: 400, height: 400, color: .systemGreen)
        server.on("/v1/audio/transcriptions") { _ in .json(200, #"{"text":"\#(mouth.next())"}"#) }
        server.on("/v1/images/generations") { _ in
            _ = gate.wait(timeout: .now() + 20)
            return .json(200, #"{"data":[{"b64_json":"\#(img)"}]}"#)
        }
        server.on("/v1/chat/completions") { r in
            let last = r.body.components(separatedBy: #""role":"user""#).last ?? ""
            if r.body.contains("You take words out of a text") { return .words("none") }
            if r.body.contains("has just done") { return .words("no") }
            if last.contains(#""role":"tool""#) { return .words("Here is the image of a puppy.") }
            if last.contains("puppy") { return .call("image_generate", #"{"prompt":"A cute puppy"}"#, id: "s1") }
            return .words("no")
        }
        app.launchEnvironment["CABOOSE_MIC_WAV"] = Array(repeating: wav.path(), count: 60).joined(separator: ":")
        open()
        startLive()
        mouth.goOn()

        let stop = app.buttons["live-working-stop"].firstMatch
        XCTAssert(stop.waitForExistence(timeout: slowPatience))
        stop.tap()
        seen("Stopped")
        shot("ios-live-rich-stopped-dark-normal")
        XCTAssert(app.buttons["End Live"].exists)

        gate.signal()
        XCTAssertFalse(app.buttons["live-picture-card"].firstMatch.waitForExistence(timeout: 3))
        app.buttons["End Live"].tap()
    }
}
