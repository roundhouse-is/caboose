import XCTest

/// The room of Live: the buttons and the first line of an answer stay where they are while words and cards come and go, and a card that asks
/// shows its buttons whole. The talk is spoken by the test, one sentence after the other. Invented data.
final class LiveRoomShotsUITests: ScreenTest {
    /// What the person says, one sentence for each `goOn`. Until then the server hears nothing in the sound.
    private final class Mouth: @unchecked Sendable {
        private let lock = NSLock()
        private var words: [String], ready = 0
        init(_ w: [String]) { words = w }
        func goOn() { lock.withLock { ready += 1 } }
        func next() -> String { lock.withLock { if ready == 0 || words.isEmpty { return "" }; ready -= 1; return words.removeFirst() } }
    }
    private nonisolated static let told = "It is four degrees in Ostrelde with light rain, and it feels like one, but after two it stays dry."
    private static let long = "The first train leaves at eight and takes two hours. You change once, in Ostrelde, and have twelve minutes for it. The later one is direct but takes longer, and it costs nine euros more. If you want a seat by the window, take the first one, because the later one is nearly full. Both have a place for your bicycle, and you can still change the booking for free until Thursday evening. On the way back the last train goes at half past six, and it is the only one in the evening that does not stop everywhere. I would take the one before it, at ten to five, because the change is easier then. It is often a few minutes late, but the other one waits for it. Both are in your chat, with the times and the prices. Shall I look at the way back in detail?"
    private nonisolated static func day(_ n: Int) -> String {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX"); f.dateFormat = "yyyy-MM-dd"
        return f.string(from: Calendar.current.date(byAdding: .day, value: n, to: .now)!)
    }
    private nonisolated static func chat(_ body: String) -> StandIn.Reply {
        let yes = body.contains(#"said\":\"Yes"#), last = body.components(separatedBy: #""role":"user""#).last ?? ""
        if body.contains("Sort the words") { return .words(yes ? "yes" : "nothing") }
        if body.contains("Does the person themselves agree") { return .words(yes ? "yes" : "no") }
        if body.contains("You take words out of a text") { return .words("none") }
        if body.contains("has just done") { return .words("no") }
        guard body.contains("reminder_add") else { return .words("no") }
        if last.contains(#""role":"tool""#) { return .words(last.contains("stay dry") ? told : last.contains("the bins") ? "Done, the bins are on your list too." : "It is set.") }
        if last.contains("stay dry") { return .call("weather", #"{"place":"Ostrelde"}"#) }
        if last.contains("the plants") { return .call("reminder_add", #"{"title":"Water the plants","due":"\#(day(1))T18:00"}"#, id: "plants") }
        if last.contains("the bins") { return .call("reminder_add", #"{"title":"Take out the bins","due":"\#(day(2))T07:00"}"#, id: "bins") }
        return .call("reminder_add", #"{"title":"Call the dentist about the crown and ask for the cheaper one","due":"\#(day(3))T15:00"}"#, id: "dentist")
    }

    private var spoken: String { server.requests.filter { $0.path == "/v1/audio/speech" }.map(StandIn.input).joined(separator: " ") }
    private func says(_ words: String) {
        let done = XCTNSPredicateExpectation(predicate: NSPredicate { [unowned self] _, _ in spoken.contains(words) }, object: nil)
        XCTAssertEqual(XCTWaiter.wait(for: [done], timeout: slowPatience), .completed, "it said: \(spoken)")
        seen("Listening")
    }
    private func shot(_ name: String) { let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot()); a.name = name; a.lifetime = .keepAlways; add(a) }
    private func startLive() {
        tapFirst(app.buttons["Live"], until: app.buttons["End Live"])
        let our = app.buttons["Allow"].firstMatch
        if our.waitForExistence(timeout: 3) { our.tap() }
        if question("Allow").waitForExistence(timeout: 5) { allow("Allow") }
    }
    private var controls: [CGRect] { [app.switches["Camera"], app.switches["Mute microphone"], app.buttons["End Live"]].map(\.frame) }
    private var buttons: [CGRect] = [], first: CGFloat?
    /// The buttons are where they were at the start, and the answer begins where the first one began.
    private func still(_ state: String, words: Bool = true) {
        XCTAssertEqual(controls, buttons, "the buttons: \(state)")
        guard words else { return }
        let top = app.staticTexts["live-answer"].firstMatch.frame.minY
        if let first { XCTAssertEqual(first, top, accuracy: 1, "the first line: \(state)") } else { first = top }
    }
    /// All of a button of the card is over the buttons of Live, or beside them in landscape, and can be tapped.
    private func whole(_ name: String) {
        let b = app.buttons[name].firstMatch
        XCTAssert(b.waitForExistence(timeout: patience) && b.isHittable && b.frame.height >= 44 && (b.frame.maxY <= controls[2].minY || controls[2].maxX < b.frame.minX), "\(name): \(b.frame)")
    }

    /// The order for VoiceOver: down the tree of what the app tells, each branch to its end. A query would give the elements by their depth.
    /// The chat under Live comes first in the tree, so it counts from the head of Live on.
    private func reads(_ want: [String]) throws {
        func flat(_ e: any XCUIElementSnapshot) -> [String] { (e.label.isEmpty ? [] : [e.label]) + e.children.flatMap(flat) }
        let all = flat(try app.snapshot()), live = all[(all.lastIndex(of: want[0]) ?? 0)...]
        var got: [String] = []
        for l in live { if let w = want.first(where: { l.contains($0) }), !got.contains(w) { got.append(w) } }
        XCTAssertEqual(got, want, "\(Array(live))")
    }

    /// In the largest text the words of the card scroll over its buttons: the day and the time stand there, or an arrow says that more is
    /// below, and one tap on it shows them. More taps go on page by page to the end, then the arrow leads back.
    private func toldWhole(_ tag: String) {
        let more = app.buttons["More below"].firstMatch, back = app.buttons["Back to the top"].firstMatch, always = app.buttons["Always for this tool"].firstMatch
        XCTAssert(more.waitForExistence(timeout: patience), "nothing says that there is more")
        XCTAssertLessThanOrEqual(more.frame.maxY, app.buttons["Allow once"].firstMatch.frame.minY + 9, "the arrow is over the buttons")
        // The day and the time are the first two lines of the words under the title, 48 each.
        let words = app.descendants(matching: .any).matching(NSPredicate(format: "label BEGINSWITH 'Permission request.'")).firstMatch
        let page = app.scrollViews.containing(NSPredicate(format: "label BEGINSWITH 'Permission request.'")).allElementsBoundByIndex.map(\.frame).min { $0.height < $1.height } ?? .null
        func told() -> Bool { let top = words.frame.minY; return top >= page.minY - 8 && top + 96 <= page.maxY }
        let before = told()
        more.tap(); settled(always); shot("\(tag)-more"); whole("Allow once")
        XCTAssert(before || told(), "the day and the time are not in sight: \(words.frame) in \(page)")
        for _ in 0..<20 where !back.exists { more.tap(); settled(always) }
        XCTAssert(back.exists && always.isHittable, "the end of the card cannot be reached"); whole("Allow once")
        back.tap(); XCTAssert(more.waitForExistence(timeout: patience))
    }

    /// What the camera sees.
    private func picture() throws -> URL {
        let file = URL.temporaryDirectory.appending(path: "live-room.jpg")
        try UIGraphicsImageRenderer(size: CGSize(width: 600, height: 800)).jpegData(withCompressionQuality: 0.8) { c in
            UIColor.systemBrown.setFill(); c.fill(CGRect(x: 0, y: 0, width: 600, height: 800))
            UIColor.systemGreen.setFill(); c.cgContext.fillEllipse(in: CGRect(x: 130, y: 180, width: 340, height: 340))
        }.write(to: file)
        return file
    }
    private func talk(_ size: String, side: Bool = false) throws {
        let wav = URL.temporaryDirectory.appending(path: "live-room.wav"), tag = side ? size == "largest" ? "ios-sidebig" : "ios-side" : "ios-\(size)"
        let mouth = Mouth(["Will it stay dry in Ostrelde today?", "Then remind me tomorrow at six to water the plants."] + (size == "largest" ? [] : ["Yes, please."]) + ["And the bins, the day after at seven.", "Yes, please.", "And the dentist, at three."])
        try Data(count: 100).write(to: wav)
        server.on("/v1/audio/transcriptions") { _ in .json(200, #"{"text":"\#(mouth.next())"}"#) }
        server.on("/v1/chat/completions") { Self.chat($0.body) }
        app.launchArguments += textSize(size)
        app.launchEnvironment["CABOOSE_WEATHER_SEED"] = "1"
        app.launchEnvironment["CABOOSE_MIC_WAV"] = Array(repeating: wav.path(), count: 600).joined(separator: ":")
        app.launchEnvironment["CABOOSE_CAMERA"] = try picture().path()
        open(); startLive()
        addTeardownBlock { @MainActor in XCUIDevice.shared.orientation = .portrait }
        if side { XCUIDevice.shared.orientation = .landscapeLeft; XCTAssert(app.buttons["End Live"].waitForExistence(timeout: patience)); settled(app.buttons["End Live"]) }
        seen("Goes on with the screen off."); buttons = controls; shot("\(tag)-1-start")
        mouth.goOn(); says(Self.told); XCTAssert(app.descendants(matching: .any)["weather-card"].waitForExistence(timeout: patience))
        if side { XCTAssert(app.staticTexts["“Will it stay dry in Ostrelde today?”"].exists, "what the person said stays in landscape") }
        shot("\(tag)-3-weather"); still("the weather")
        XCTAssertFalse(app.staticTexts["Goes on with the screen off."].exists, "the line about the screen stays"); let word = app.staticTexts["show"]
        // The chat under Live has the same card with its foot.
        XCTAssertFalse(word.exists && word.isHittable, word.debugDescription)
        mouth.goOn(); says("Water the plants, "); XCTAssert(button("Allow once").waitForExistence(timeout: slowPatience)); shot("\(tag)-6-asks"); still("it asks"); whole("Not now"); whole("Allow once")
        if !side { try reads(["New chat", "Listening", "Water the plants", size == "largest" ? "Allow once" : "Not now", size == "largest" ? "Not now" : "Allow once", "Camera", "Mute microphone", "End Live"]) }
        if size == "largest" { XCTAssertLessThan(app.buttons["Allow once"].firstMatch.frame.minY, app.buttons["Not now"].firstMatch.frame.minY, "the main button is on top"); toldWhole("\(tag)-6-asks") }
        // The pages take their time, and the app asks back when a yes comes late, so there the answer is a tap.
        if size == "largest" { app.buttons["Allow once"].firstMatch.tap() } else { mouth.goOn() }
        // The first reminder on a new simulator.
        allowAccess { [unowned self] in spoken.contains("It is set.") }
        says("It is set."); XCTAssert(app.buttons["Undo, take back this change"].waitForExistence(timeout: patience)); shot("\(tag)-7-done"); still("it is done")
        mouth.goOn(); says("Take out the bins, "); whole("Allow once"); still("the second asks")
        mouth.goOn(); says("on your list too."); XCTAssert(app.buttons["Undo, take back this change"].firstMatch.waitForExistence(timeout: patience)); shot("\(tag)-8-two"); still("two cards")
        app.switches["Camera"].tap(); tap("Turn on camera"); seen("Camera on"); still("the camera is on", words: size != "largest")
        mouth.goOn(); says("Call the dentist"); XCTAssert(button("Allow once").waitForExistence(timeout: slowPatience)); shot("\(tag)-9-camera"); whole("Not now"); whole("Allow once"); still("it asks beside the camera", words: false)
        app.buttons["End Live"].tap()
    }
    func testNormal() throws { try talk("normal") }
    func testLargest() throws { try talk("largest") }
    func testLandscape() throws { try talk("normal", side: true) }
    func testLandscapeLargest() throws { try talk("largest", side: true) }

    /// On its side Live has no turntable to tap, so the words are the way to speak over an answer, also beside the camera and for VoiceOver.
    func testSpeakOverInLandscape() throws { try speakOver("normal") }
    func testSpeakOverInLandscapeLargest() throws { try speakOver("largest") }
    private func speakOver(_ size: String) throws {
        app.launchArguments += textSize(size)
        app.launchEnvironment["CABOOSE_CAMERA"] = try picture().path()
        XCUIDevice.shared.orientation = .landscapeLeft
        addTeardownBlock { @MainActor in XCUIDevice.shared.orientation = .portrait }
        let talks = try hear(90, twice: false), over = app.buttons["Speak over the answer"].firstMatch, tag = size == "largest" ? "ios-sidebig" : "ios-side"
        XCTAssert(over.waitForExistence(timeout: slowPatience), "no way to speak over the answer"); settled(over); XCTAssert(over.isHittable, "a long answer hides it"); shot("\(tag)-over")
        try reads(["New chat", "Speaking", "Camera", "Mute microphone", "End Live", "The first train", "Speak over the answer"])
        app.switches["Camera"].tap(); tap("Turn on camera"); seen("Camera on"); shot("\(tag)-over-camera")
        XCTAssert(over.exists, "no way to speak over the answer beside the camera")
        settled(over); XCTAssert(over.isHittable, "a long answer hides it"); over.tap()
        XCTAssertEqual(XCTWaiter.wait(for: [XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in talks.events.contains("conversation.item.truncate") }, object: nil)], timeout: patience), .completed)
        app.buttons["End Live"].tap()
    }

    /// An answer that is longer than the screen is followed to its end, and who scrolls back is left alone. VoiceOver reads from the state over
    /// the words to the buttons.
    func testALongAnswer() throws {
        try hear(6)
        let words = app.staticTexts["live-answer"].firstMatch, whole = XCTNSPredicateExpectation(predicate: NSPredicate(format: "label CONTAINS 'in detail?'"), object: words)
        XCTAssert(words.waitForExistence(timeout: slowPatience)); XCTAssertEqual(XCTWaiter.wait(for: [whole], timeout: slowPatience), .completed)
        settled(words); shot("ios-normal-4-long")
        let end = app.buttons["End Live"].frame.minY
        XCTAssertLessThanOrEqual(words.frame.maxY, end, "the last line is under the buttons"); XCTAssertLessThan(words.frame.minY, app.staticTexts["Listening"].firstMatch.frame.minY, "it did not scroll")
        app.swipeDown(velocity: .slow); settled(words); shot("ios-normal-5-scrolled")
        XCTAssertGreaterThan(words.frame.maxY, end, "it does not stay where the person scrolled")
        try reads(["New chat", "Listening", "How do I get", "The first train", "Camera", "Mute microphone", "End Live"])
        app.buttons["End Live"].tap()
    }
    /// Who scrolls back while the answer still comes is left where they are.
    func testWhoScrollsBackIsLeftAlone() throws {
        try hear(20, pause: 0.15)
        let words = app.staticTexts["live-answer"].firstMatch
        func has(_ part: String) { XCTAssertEqual(XCTWaiter.wait(for: [XCTNSPredicateExpectation(predicate: NSPredicate(format: "label CONTAINS %@", part), object: words)], timeout: slowPatience), .completed, "\(part): \(words.label)") }
        XCTAssert(words.waitForExistence(timeout: slowPatience)); has("Thursday evening")
        app.swipeDown(velocity: .slow)
        XCTAssertFalse(words.label.contains("in detail?"), "the answer was over before the person scrolled")
        let top = words.frame.minY
        has("in detail?"); settled(words)
        XCTAssertEqual(words.frame.minY, top, accuracy: 40, "it was pulled back")
        app.buttons["End Live"].tap()
    }
    /// A talk with the long answer, which sounds so many seconds. `pause` is the time between two of its words. Without `twice` the person says nothing more over it.
    @discardableResult private func hear(_ seconds: Double, pause: Double = 0, twice: Bool = true) throws -> RealtimeStandIn {
        let quiet = URL.temporaryDirectory.appending(path: "live-quiet.wav"), loud = URL.temporaryDirectory.appending(path: "live-loud.wav")
        try Data(count: 100).write(to: quiet); try Self.tone().write(to: loud)
        let talks = RealtimeStandIn(.init(heard: "How do I get to Ostrelde on Friday?", answer: Self.long, seconds: seconds, pause: pause))
        // One that sees, or Live leaves the session for the camera.
        server.models(RealtimeStandIn.models.replacingOccurrences(of: #""context_length":32768"#, with: #""context_length":32768,"architecture":{"input_modalities":["text","audio","image"]}"#)); server.realtime = talks
        // A second sound would cut an answer that still comes.
        app.launchEnvironment["CABOOSE_MIC_WAV"] = (pause > 0 ? [loud] : twice ? [quiet, loud] : [quiet]).map { $0.path() }.joined(separator: ":")
        open(); startLive()
        return talks
    }
    /// A second of a tone, which is as loud as a voice, and three of silence, so that the words end.
    private static func tone() -> Data {
        let n = 64_000
        var d = Data("RIFF".utf8)
        func put<T: FixedWidthInteger>(_ v: T) { withUnsafeBytes(of: v.littleEndian) { d.append(contentsOf: $0) } }
        put(UInt32(36 + n * 2)); d.append(Data("WAVEfmt ".utf8)); put(UInt32(16)); put(UInt16(1)); put(UInt16(1)); put(UInt32(n)); put(UInt32(n * 2)); put(UInt16(2)); put(UInt16(16)); d.append(Data("data".utf8)); put(UInt32(n * 2))
        for i in 0..<n { put(i < 16_000 ? Int16(9_000 * sin(Double(i) * 2 * .pi * 300 / 16_000)) : Int16(0)) }
        return d
    }
}
