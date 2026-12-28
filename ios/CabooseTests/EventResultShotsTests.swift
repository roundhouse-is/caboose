import SwiftUI
import Testing
@testable import Caboose

/// Pictures of the card of an event after it was written, in each state that it can be in: light and dark, normal and largest text. They
/// go to `event-result-shots` in the documents of the app. All data is invented, and no calendar is touched.
@MainActor struct EventResultShotsTests {
    /// The next Thursday that is at least a week away, so that no card is over when the test runs.
    private let day = (7..<14).map { Day(.now, .current).plus(days: $0) }.first { $0.weekday == Day("2027-01-07")!.weekday }!
    private func ms(_ d: Day, _ t: String) -> Date { When.date("\(d.iso)T\(t)")! }
    private func seen(_ title: String = "Cello lesson", _ d: Day? = nil, _ from: String = "16:15", _ to: String = "17:00") -> EventSeen {
        EventSeen(title: title, begin: ms(d ?? day, from), end: ms(d ?? day, to), place: "Kornmark Music School, Lindenweg 4", calendar: "Home", remind: 60)
    }
    private func written(_ id: Int, _ s: EventSeen) -> EventBack { EventBack(how: .added, id: "\(id)", title: s.title, begin: s.begin, seen: s) }
    private func there(_ s: EventSeen, guests: Int = 0, host: String = "", people: [String] = [], clash: String? = nil) -> EventLook {
        var o = s.event
        o.event.facts = EventFacts(repeats: false, changed: 0, guests: guests, host: host); o.event.people = people
        return .there(.init(event: o, remind: s.remind, clash: clash))
    }

    /// A later answer took the event out: the card before it, still on the screen, reads the calendar again and says so.
    @Test func anOlderCardSaysWhatALaterAnswerDid() async throws {
        let app = AppModel(store: try .temporary(), defaults: UserDefaults(suiteName: UUID().uuidString)!, secrets: Secrets(saved: false)), chat = ChatModel(app)
        let scene = try #require(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first), before = scene.windows.first(where: \.isKeyWindow), w = UIWindow(windowScene: scene)
        defer { w.isHidden = true; before?.makeKeyAndVisible() }
        let one = written(1, seen()), g = EventGroup([EventRow(id: "older", made: [one], words: "Added", at: .now)], at: "a")
        var gone = false, reads = 0
        let desk = EventCardDesk(chat, reach: { .init(desk: nil, phone: { _, _ in nil }) }) { _ in reads += 1; return gone ? .gone : self.there(self.seen()) }
        func card(_ last: EventBack) -> some View { EventResultView(group: g, desk: desk, auto: true, written: [one.key: last]).environment(app) }
        let host = UIHostingController(rootView: card(one))
        w.rootViewController = host; w.makeKeyAndVisible()
        for _ in 0..<100 where reads == 0 || desk.now[g.id]?.looked.isEmpty != false { try await Task.sleep(for: .milliseconds(50)) }
        try #require(EventResultWords.top(g, desk.now[g.id] ?? .init(), .now).0 == "In your calendar" && reads > 0)
        gone = true
        var out = one; out.how = .out
        host.rootView = card(out)
        for _ in 0..<100 where desk.now[g.id]?.looked[g.events[0].id] != .gone { try await Task.sleep(for: .milliseconds(50)) }
        #expect(EventResultWords.top(g, desk.now[g.id] ?? .init(), .now).0 == "Not in your calendar any more", "\(reads) reads")
    }

    @Test func eachState() async throws {
        let app = AppModel(store: try .temporary(), defaults: UserDefaults(suiteName: UUID().uuidString)!, secrets: Secrets(saved: false)), chat = ChatModel(app)
        let folder = URL.documentsDirectory.appending(path: "event-result-shots", directoryHint: .isDirectory)
        try? FileManager.default.removeItem(at: folder)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        let scene = try #require(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first), before = scene.windows.first(where: \.isKeyWindow)
        let w = UIWindow(windowScene: scene)
        defer { w.isHidden = true; before?.makeKeyAndVisible() }

        let one = written(1, seen()), later = there(seen("Cello lesson", nil, "17:00", "17:45")), past = seen("Cello lesson", Day(.now, .current).plus(days: -3))
        let three = [written(1, seen("Rehearsal", day.plus(days: 2), "10:00", "13:00")), written(2, seen("Rehearsal", day.plus(days: 3), "10:00", "13:00")), written(3, seen("Winter recital", day.plus(days: 8), "18:00", "19:30"))]
        let ten = (0..<10).map { written($0 + 1, seen("Cello lesson", day.plus(days: 7 * $0), "15:30", "16:15")) }
        var says = one; says.says = "The mail says 16:30."; says.better = [990]
        let clash = "Same time as Parents' evening (16:00 to 17:00)"
        /// `open`: the part that a tap opened, or the third event. `tapped`: a change that is not saved, or waits.
        func shot(_ name: String, _ made: [EventBack], old: Bool = false, open: String = "", tapped: EventChange? = nil, says want: String, _ read: @escaping (EventBack, Int) -> EventLook) async throws {
            var asked = 0
            let desk = EventCardDesk(chat, reach: { .init(desk: nil, phone: { _, _ in nil }) }) { asked += 1; return read($0, asked) }
            let g = EventGroup([EventRow(id: name, made: made, words: "Added", at: .now - (old ? 3 * 86_400 : 0))], at: "a")
            await desk.look(g)
            if let tapped { await desk.save(g, [g.events[0].id], tapped) }
            #expect(EventResultWords.top(g, desk.now[g.id] ?? .init(), .now).0 == want, "\(name)")
            let last = Dictionary(uniqueKeysWithValues: made.map { ($0.key, $0) })
            for (theme, style) in [("light", UIUserInterfaceStyle.light), ("dark", .dark)] {
                for (size, type) in [("normal", DynamicTypeSize.large), ("largest", .accessibility5)] {
                    let view = EventResultView(group: g, desk: desk, auto: true, written: last, part: open.isEmpty ? "" : open == "3" ? "\(g.events[2].id)|" : "\(g.events[0].id)|\(open)")
                    // As in the chat, which scrolls: the card has the height that it wants, also while the window is still small.
                    let host = UIHostingController(rootView: VStack { view.fixedSize(horizontal: false, vertical: true) }.padding(16).frame(maxWidth: .infinity, alignment: .top).background(Ink.ground).dynamicTypeSize(type).environment(app))
                    host.overrideUserInterfaceStyle = style; w.overrideUserInterfaceStyle = style
                    let width = scene.effectiveGeometry.coordinateSpace.bounds.width
                    host.safeAreaRegions = []
                    w.frame = CGRect(x: 0, y: 0, width: width, height: 100); w.rootViewController = host; w.makeKeyAndVisible(); w.layoutIfNeeded()
                    // The view reads the calendar once more when it appears.
                    await desk.look(g); w.layoutIfNeeded()
                    w.frame.size.height = host.sizeThatFits(in: CGSize(width: width, height: .greatestFiniteMagnitude)).height; w.layoutIfNeeded()
                    let data = UIGraphicsImageRenderer(bounds: w.bounds, format: { let f = UIGraphicsImageRendererFormat(); f.scale = size == "normal" ? 2 : 1; return f }()).pngData { _ in w.drawHierarchy(in: w.bounds, afterScreenUpdates: true) }
                    try data.write(to: folder.appending(path: "ios-event-result-\(name)-\(theme)-\(size).png"))
                }
            }
        }
        let good = "In your calendar"
        for (name, open) in [("one", ""), ("title", "title"), ("time", "time"), ("day", "day"), ("place", "place"), ("more", "more")] { try await shot(name, [one], open: open, says: good) { _, _ in self.there(self.seen()) } }
        try await shot("says", [says], says: good) { _, _ in self.there(self.seen(), clash: clash) }
        try await shot("not-saved", [one], tapped: EventChange(start: 990), says: good) { _, n in n == 2 ? .away : self.there(self.seen()) }
        try await shot("changed", [one], old: true, says: good) { _, _ in later }
        try await shot("deleted", [one], old: true, says: "Not in your calendar any more") { _, _ in .gone }
        try await shot("over", [written(1, past)], old: true, says: "Over") { _, _ in self.there(past) }
        try await shot("just-added-blind", [one], says: "Added to your calendar") { _, _ in .blind }
        try await shot("no-permission", [one], old: true, says: "Caboose cannot see your calendar") { _, _ in .blind }
        try await shot("away", [one], old: true, says: "Your calendar cannot be read now") { _, _ in .away }
        try await shot("with-others", [one], tapped: EventChange(start: 990), says: "Not saved yet") { _, _ in self.there(self.seen(), guests: 2, people: ["Mara Quist", "Jonas Feld"]) }
        try await shot("not-yours", [one], says: good) { _, _ in self.there(self.seen(), guests: 1, host: "Mara Quist", people: ["Mara Quist"]) }
        try await shot("three", three, says: "3 events in your calendar") { b, _ in self.there(b.seen!) }
        try await shot("three-open", three, open: "3", says: "3 events in your calendar") { b, _ in self.there(b.seen!) }
        try await shot("ten", ten, says: "10 events in your calendar") { b, _ in self.there(b.seen!, clash: b.id == "4" ? clash : nil) }
    }
}
