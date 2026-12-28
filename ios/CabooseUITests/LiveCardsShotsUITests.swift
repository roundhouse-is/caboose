import XCTest

/// A card in Live one at a time, from the question to the undo, all by voice: what the app says, what runs, and how it looks.
final class LiveCardsShotsUITests: ScreenTest {
    private static let ears = "/v1/audio/transcriptions"
    private var spoken: String { server.requests.filter { $0.path == "/v1/audio/speech" }.map(StandIn.input).joined(separator: " ") }
    private nonisolated static var tomorrow: String {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX"); f.dateFormat = "yyyy-MM-dd"
        return f.string(from: Calendar.current.date(byAdding: .day, value: 1, to: .now)!)
    }
    /// What the person says, one sentence for each `goOn`. Until then the server hears nothing in the sound, as when nobody speaks, so the
    /// screen rests for its pictures and no sentence waits behind another one.
    private final class Mouth: @unchecked Sendable {
        private let lock = NSLock()
        private var words: [String], ready = 0
        init(_ w: [String]) { words = w }
        func goOn() { lock.withLock { ready += 1 } }
        func next() -> String { lock.withLock { if ready == 0 || words.isEmpty { return "" }; ready -= 1; return words.removeFirst() } }
    }

    /// The chat model of the test: it knows each request of the app by its own words.
    private nonisolated static func chat(_ body: String) -> StandIn.Reply {
        let yes = body.contains(#"said\":\"Yes"#)
        if body.contains("Sort the words") { return .words(yes ? "yes" : body.contains("Make it four") ? "change" : "nothing") }
        if body.contains("Does the person themselves agree") { return .words(yes ? "yes" : "no") }
        if body.contains("You take words out of a text") { return .words("none") }
        if body.contains("A card shows a call") { return .words(#"{"due":"\#(tomorrow)T16:00"}"#, chunk: 200) }
        if body.contains("A card asks whether events") { return .words(#"{"start":"16:00"}"#, chunk: 200) }
        if body.contains("has just done") { return .words(body.contains(#"said\":\"Undo that"#) ? "yes" : "no") }
        if body.contains(#""role":"tool""#) { return .words(body.contains("The user said no") ? "OK, not done." : body.contains("Put the dentist") ? "The dentist is in your calendar." : "The reminder is set.") }
        if body.contains("Put the dentist"), body.contains("calendar_add") { return .call("calendar_add", #"{"title":"Dentist","start":"\#(tomorrow)T15:00","end":"\#(tomorrow)T16:00","location":"Hafenstrasse 3, Kornmark"}"#) }
        return body.contains("Remind me") && body.contains("reminder_add") ? .call("reminder_add", #"{"title":"Call the dentist","due":"\#(tomorrow)T15:00"}"#) : .words("no")
    }
    /// The app says why it needs the microphone, and then iOS asks, where the simulator has not been asked before.
    private func startLive() {
        tapFirst(app.buttons["Live"], until: app.buttons["End Live"])
        let our = app.buttons["Allow"].firstMatch
        if our.waitForExistence(timeout: 3) { our.tap() }
        if question("Allow").waitForExistence(timeout: 5) { allow("Allow") }
    }
    private func shot(_ name: String) { let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot()); a.name = name; a.lifetime = .keepAlways; add(a) }
    private func says(_ words: String) {
        let done = XCTNSPredicateExpectation(predicate: NSPredicate { [unowned self] _, _ in spoken.contains(words) }, object: nil)
        XCTAssertEqual(XCTWaiter.wait(for: [done], timeout: slowPatience), .completed, "it said: \(spoken)")
        seen("Listening")
    }

    private func talk(_ size: String) throws {
        let wav = URL.temporaryDirectory.appending(path: "live-cards.wav"), mouth = Mouth(["Remind me tomorrow at three to call the dentist.", "Make it four.", "Yes, please.", "Undo that."])
        try Data(count: 100).write(to: wav)
        server.on(Self.ears) { _ in .json(200, #"{"text":"\#(mouth.next())"}"#) }
        server.on("/v1/chat/completions") { Self.chat($0.body) }
        app.launchArguments += textSize(size)
        app.launchEnvironment["CABOOSE_MIC_WAV"] = Array(repeating: wav.path(), count: 60).joined(separator: ":")
        open()
        startLive(); mouth.goOn()
        says("Reminder: Call the dentist, tomorrow, three o'clock. Shall I set it?")
        lightAndDark { shot("ios-live-asks-\($0)-\(size)") }
        mouth.goOn(); says("Four o'clock. Shall I set it?")
        lightAndDark { shot("ios-live-changed-\($0)-\(size)") }
        mouth.goOn(); allowAccess { [unowned self] in spoken.contains("The reminder is set.") }; says("The reminder is set.")
        XCTAssert(app.buttons["Undo, take back this change"].waitForExistence(timeout: patience))
        lightAndDark { shot("ios-live-done-\($0)-\(size)") }
        mouth.goOn(); says("It is out again.")
        seen("Taken out again")
        lightAndDark { shot("ios-live-undone-\($0)-\(size)") }
        app.buttons["End Live"].tap()
    }
    func testNormal() throws { try talk("normal") }
    func testLargest() throws { try talk("largest") }

    /// With the camera on, the card and its buttons are still there and the yes is heard.
    private func camera(_ size: String) throws {
        let wav = URL.temporaryDirectory.appending(path: "live-cards.wav"), picture = URL.temporaryDirectory.appending(path: "live-cards.jpg"), mouth = Mouth(["Remind me tomorrow at three to call the dentist.", "Yes, please."])
        try Data(count: 100).write(to: wav)
        try UIGraphicsImageRenderer(size: CGSize(width: 600, height: 800)).jpegData(withCompressionQuality: 0.8) { c in
            UIColor.systemTeal.setFill(); c.fill(CGRect(x: 0, y: 0, width: 600, height: 800))
        }.write(to: picture)
        server.on(Self.ears) { _ in .json(200, #"{"text":"\#(mouth.next())"}"#) }
        server.on("/v1/chat/completions") { Self.chat($0.body) }
        app.launchArguments += textSize(size)
        app.launchEnvironment["CABOOSE_MIC_WAV"] = Array(repeating: wav.path(), count: 60).joined(separator: ":")
        app.launchEnvironment["CABOOSE_CAMERA"] = picture.path()
        open()
        startLive()
        app.switches["Camera"].tap(); tap("Turn on camera"); seen("Camera on")
        mouth.goOn(); says("Shall I set it?")
        XCTAssert(button("Allow once").waitForExistence(timeout: slowPatience)); shot("ios-live-camera-asks-dark-\(size)")
        mouth.goOn(); allowAccess { [unowned self] in spoken.contains("The reminder is set.") }; says("The reminder is set.")
        XCTAssert(app.buttons["Undo, take back this change"].waitForExistence(timeout: patience))
        shot("ios-live-camera-done-dark-\(size)")
        app.buttons["End Live"].tap()
    }
    func testBesideTheCamera() throws { try camera("normal") }
    func testBesideTheCameraLargest() throws { try camera("largest") }

    /// The card of events has its own words, and the change goes to the card that is on the screen.
    private func event(_ size: String, side: Bool = false) throws {
        let wav = URL.temporaryDirectory.appending(path: "live-cards.wav"), mouth = Mouth(["Put the dentist into my calendar, tomorrow at three.", "Make it four."])
        try Data(count: 100).write(to: wav)
        server.on(Self.ears) { _ in .json(200, #"{"text":"\#(mouth.next())"}"#) }
        server.on("/v1/chat/completions") { Self.chat($0.body) }
        app.launchArguments += textSize(size)
        app.launchEnvironment["CABOOSE_MIC_WAV"] = Array(repeating: wav.path(), count: 60).joined(separator: ":")
        if side { XCUIDevice.shared.orientation = .landscapeLeft }
        addTeardownBlock { @MainActor in XCUIDevice.shared.orientation = .portrait }
        open()
        startLive(); mouth.goOn()
        says("three o'clock, for 1 hour. Shall I add it?")
        lightAndDark { shot("ios-live-event-asks-\($0)-\(size)\(side ? "-side" : "")") }
        if size == "largest" { toldWhole("ios-live-event-more-\(size)\(side ? "-side" : "")") }
        if side { tap("Not now"); seen("Not added"); return app.buttons["End Live"].tap() }
        mouth.goOn(); says("Moved to four o'clock. Shall I add it?")
        lightAndDark { shot("ios-live-event-changed-\($0)-\(size)") }
        tap("Not now"); seen("Not added")
        app.buttons["End Live"].tap()
    }
    func testAnEventNormal() throws { try event("normal") }
    func testAnEventLargest() throws { try event("largest") }
    func testAnEventLandscapeLargest() throws { try event("largest", side: true) }
    /// The day and the time stand over the buttons, or one tap on the arrow shows them, and more taps go on to the end.
    private func toldWhole(_ name: String) {
        let more = app.buttons["More below"].firstMatch, back = app.buttons["Back to the top"].firstMatch, last = app.switches.matching(NSPredicate(format: "label BEGINSWITH 'Private'")).firstMatch
        // The question names the day and the start, as "Add Tue 2 Mar, 15:00?".
        let question = app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH 'Permission request. Add ' AND label CONTAINS ', 15:00?'")).firstMatch
        let day = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Day, '")).firstMatch
        XCTAssert(more.waitForExistence(timeout: patience), "nothing says that there is more")
        let page = app.scrollViews.containing(NSPredicate(format: "label BEGINSWITH 'Permission request.'")).allElementsBoundByIndex.map(\.frame).min { $0.height < $1.height } ?? .null
        func inSight(_ e: XCUIElement) -> Bool { e.exists && e.frame.minY >= page.minY - 1 && e.frame.maxY <= more.frame.minY + 1 }
        XCTAssert(question.exists, "the question does not name the day and the time"); let before = inSight(question)
        more.tap(); settled(day); shot("\(name)-1")
        XCTAssert(before || inSight(question), "not in sight after one tap: \(question.frame) in \(page)")
        for _ in 0..<20 where !back.exists { more.tap(); settled(day) }
        XCTAssert(back.exists && last.exists, "the end of the card cannot be reached"); shot("\(name)-end")
        XCTAssert(app.buttons["Add"].firstMatch.isHittable); back.tap(); XCTAssert(more.waitForExistence(timeout: patience))
    }

    /// Undo by a tap: from then on neither Live nor the chat says that the event was added, and the words of Live are whole.
    private func undo(_ size: String, films: Bool = false) throws {
        let wav = URL.temporaryDirectory.appending(path: "live-cards.wav"), picture = URL.temporaryDirectory.appending(path: "live-cards.jpg"), name = films ? "camera-event" : "event"
        let mouth = Mouth(["Put the dentist into my calendar, tomorrow at three.", "Yes, please."])
        try Data(count: 100).write(to: wav)
        try UIGraphicsImageRenderer(size: CGSize(width: 600, height: 800)).jpegData(withCompressionQuality: 0.8) { c in
            UIColor.systemTeal.setFill(); c.fill(CGRect(x: 0, y: 0, width: 600, height: 800))
        }.write(to: picture)
        server.on(Self.ears) { _ in .json(200, #"{"text":"\#(mouth.next())"}"#) }
        server.on("/v1/chat/completions") { Self.chat($0.body) }
        app.launchArguments += textSize(size)
        app.launchEnvironment["CABOOSE_MIC_WAV"] = Array(repeating: wav.path(), count: 60).joined(separator: ":")
        if films { app.launchEnvironment["CABOOSE_CAMERA"] = picture.path() }
        open()
        startLive()
        if films { app.switches["Camera"].tap(); tap("Turn on camera"); seen("Camera on") }
        mouth.goOn(); says("Shall I add it?")
        // At the largest text the buttons of the card come first.
        if size == "normal" { whole("Shall I add it?") }
        shot("ios-live-\(name)-asks-\(size)")
        mouth.goOn()
        allowAccess { [unowned self] in spoken.contains("The dentist is in your calendar.") }
        says("The dentist is in your calendar."); whole("The dentist is in your calendar."); shot("ios-live-\(name)-added-\(size)")
        tap("Undo, take back what was done to your calendar"); seen("Taken out again"); whole("It is out again.")
        lightAndDark { shot("ios-live-\(name)-undone-\($0)-\(size)") }
        // The chat lies under Live with the old answer, where nobody can tap or see it.
        for old in ["The dentist is in your calendar.", "In your calendar", "Add this to your calendar"] { XCTAssertFalse(app.staticTexts.matching(identifier: old).allElementsBoundByIndex.contains { $0.isHittable }, old) }
        app.buttons["End Live"].tap()
        seen("Taken out of your calendar again")
        XCTAssertFalse(app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "added to your calendar")).firstMatch.exists)
        lightAndDark { shot("ios-live-\(name)-chat-\($0)-\(size)") }
    }
    /// All of `text` stands under the first line and over the buttons.
    private func whole(_ text: String) {
        let t = app.staticTexts[text].firstMatch, look = app.buttons["Look"].firstMatch, clock = app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH[c] %@", "On air")).firstMatch
        XCTAssert(t.waitForExistence(timeout: patience), text)
        XCTAssert(t.isHittable && t.frame.minY >= clock.frame.maxY - 1 && t.frame.maxY <= (look.exists ? look : app.buttons["End Live"]).frame.minY, "\(text): \(t.frame), \(clock.frame)")
    }
    func testUndoNormal() throws { try undo("normal") }
    func testUndoLargest() throws { try undo("largest") }
    func testUndoBesideTheCamera() throws { try undo("normal", films: true) }
    func testUndoBesideTheCameraLargest() throws { try undo("largest", films: true) }

    /// In one session the app asks too: the words after the question go to the card, and the voice model never hears of them.
    func testACardIsAskedInOneSession() throws {
        let quiet = URL.temporaryDirectory.appending(path: "live-quiet.wav"), loud = URL.temporaryDirectory.appending(path: "live-loud.wav")
        try Data(count: 100).write(to: quiet); try Self.tone().write(to: loud)
        let talks = RealtimeStandIn(.init(heard: "Remind me tomorrow at three to call the dentist.", call: ("ask", #"{"question":"Remind me tomorrow at three to call the dentist."}"#), answer: "The reminder is set.", seconds: 2))
        server.models(RealtimeStandIn.models); server.realtime = talks
        server.on(Self.ears) { _ in .json(200, #"{"text":"Yes, please."}"#) }
        server.on("/v1/chat/completions") { Self.chat($0.body) }
        app.launchEnvironment["CABOOSE_MIC_WAV"] = ([quiet] + Array(repeating: loud, count: 8)).map { $0.path() }.joined(separator: ":")
        open()
        startLive()
        let added = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS[c] %@", "Reminder added")).firstMatch
        XCTAssert(added.waitForExistence(timeout: slowPatience), "it said: \(spoken), was asked: \(server.requests.map(\.path).suffix(20)), \(talks.events)")
        shot("ios-live-session-done-dark-normal")
        XCTAssert(spoken.contains("Shall I set it?"), spoken)
        XCTAssertFalse(talks.created.contains { $0.contains("Yes, please") }, "\(talks.created)")
        app.buttons["End Live"].tap()
    }
    /// The card stays when its session is lost: the iPhone asks again by itself, and only then a yes counts.
    func testACardOutlivesItsSession() throws {
        let quiet = URL.temporaryDirectory.appending(path: "live-quiet.wav"), loud = URL.temporaryDirectory.appending(path: "live-loud.wav")
        try Data(count: 100).write(to: quiet); try Self.tone().write(to: loud)
        let talks = RealtimeStandIn(.init(heard: "Remind me tomorrow at three to call the dentist.", call: ("ask", #"{"question":"Remind me tomorrow at three to call the dentist."}"#), answer: "The reminder is set.", seconds: 2))
        server.models(RealtimeStandIn.models); server.realtime = talks
        server.on(Self.ears) { _ in .json(200, #"{"text":""}"#) }
        server.on("/v1/chat/completions") { Self.chat($0.body) }
        app.launchEnvironment["CABOOSE_MIC_WAV"] = ([quiet] + Array(repeating: loud, count: 12)).map { $0.path() }.joined(separator: ":")
        open()
        startLive()
        func asked(_ n: Int) {
            let all = XCTNSPredicateExpectation(predicate: NSPredicate { [unowned self] _, _ in spoken.components(separatedBy: "Shall I set it?").count > n }, object: nil)
            XCTAssertEqual(XCTWaiter.wait(for: [all], timeout: slowPatience), .completed, "it said: \(spoken)")
        }
        asked(1); seen("Needs your OK"); shot("ios-live-session-asks-dark-normal")
        talks.drop()
        asked(2); seen("Needs your OK")
        server.on(Self.ears) { _ in .json(200, #"{"text":"Yes, please."}"#) }
        seen("Reminder added")
        XCTAssertFalse(spoken.contains("Reminder set for"), "it said: \(spoken)")
        app.buttons["End Live"].tap()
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

    /// What the television says is no answer, and the buttons work beside the voice.
    func testATapAnswersToo() throws {
        let wav = URL.temporaryDirectory.appending(path: "live-cards.wav"), mouth = Mouth(["Remind me tomorrow at three to call the dentist.", "Good evening, here is the news."])
        try Data(count: 100).write(to: wav)
        server.on(Self.ears) { _ in .json(200, #"{"text":"\#(mouth.next())"}"#) }
        server.on("/v1/chat/completions") { Self.chat($0.body) }
        app.launchEnvironment["CABOOSE_MIC_WAV"] = Array(repeating: wav.path(), count: 60).joined(separator: ":")
        open()
        startLive(); mouth.goOn()
        seen("Needs your OK"); mouth.goOn(); seen("Good evening, here is the news."); seen("Needs your OK"); tap("Not now")
        seen("Not done")
        app.buttons["End Live"].tap()
    }
}
