#if DEBUG
import Foundation
import SwiftData

/// Invented questions of a folder page for the Work UI tests and screenshots (`CABOOSE_SEED_WORK`). See docs/reference/debug-flags.md.
extension Debug {
    static var workSeed: String? { ProcessInfo.processInfo.environment["CABOOSE_SEED_WORK"]?.lowercased() }
    /// Show all opens with the page.
    static var workAll = false

    @MainActor
    static func seedWork(_ app: AppModel, router: Router) {
        guard let mode = workSeed, ["work", "empty", "receipt", "reopen", "all", "failed", "working"].contains(mode) else { return }
        let env = ProcessInfo.processInfo.environment
        if let look = env["CABOOSE_SEED_THEME"]?.lowercased(), let l = Settings.Look(rawValue: look) { app.settings.look = l }
        if !app.ready, env["CABOOSE_SERVER_URL"] == nil {
            app.settings.servers = [ModelServer(url: "http://127.0.0.1:1", name: "Example AI")]
            app.settings.out = false
        }
        let ctx = app.store.context
        for old in app.store.everyFolder { ctx.delete(old) }
        for c in (try? ctx.fetch(FetchDescriptor<Chat>())) ?? [] { ctx.delete(c) }
        try? ctx.save()
        let now = Date.now
        let trip = Folder(name: "Trip to Lyon", at: now.addingTimeInterval(-20 * 86_400)); trip.state = .kept; trip.said = Folder.none; trip.checked = now
        ctx.insert(trip); app.store.number(trip)
        let at = now.addingTimeInterval(-10 * 86_400)
        var hotel = FolderMail(id: 1, box: 1, uid: 1, messageId: "<hotel@rivage.example>", sender: "desk@hotel-rivage.example", name: "Hotel Rivage", subject: "Booking LY-20418", at: at,
                               text: "Hotel Rivage, Lyon. Check-in 12 March 2027, check-out 16 March 2027. Total paid: 410.00 EUR.", fits: .yes, number: "LY-20418", place: .inside, read: true, readAt: at, filed: at)
        hotel.place = .inside
        var stay = FolderEntry(id: trip.numbered(), kind: .plan, words: "Hotel Rivage", value: "2027-03-12T15:00", quote: "Check-in 12 March 2027, check-out 16 March 2027.", mail: hotel.id, at: at)
        stay.plan = Leg(type: Leg.stay, name: "Hotel Rivage", from: TripSpot(name: "Lyon", code: "LYS", zone: "Europe/Paris"), end: "2027-03-16T11:00").text
        trip.mails = [hotel]
        guard mode != "empty" else { trip.entries = [stay]; try? ctx.save(); router.path = [.folder(trip.id)]; return }

        let message = UUID()
        var arrive = FolderEntry(id: trip.numbered(), kind: .plan, words: "Arrive in Lyon", value: "2027-03-12T21:30", quote: "we arrive at 21:30 now", mail: 0, message: message, at: now.addingTimeInterval(-50 * 60), fix: .mine, fixed: now.addingTimeInterval(-50 * 60))
        arrive.was = "2027-03-12T18:00"
        let before = FolderEntry(id: arrive.id, kind: .plan, words: "Arrive in Lyon", value: "2027-03-12T18:00", quote: "we arrive at 18:00", mail: 0, message: message, at: now.addingTimeInterval(-3 * 86_400))
        let said = ["Train back Tue 16 Mar, 18:00", "Taxi booked to the hotel", "Keep the hotel receipt"].map {
            FolderEntry(id: trip.numbered(), kind: .act, words: $0, quote: $0.lowercased(), mail: 0, message: message, at: now.addingTimeInterval(-45 * 60), fix: .mine, fixed: now.addingTimeInterval(-45 * 60))
        }
        trip.entries = [stay, arrive] + said
        func chat(_ title: String, _ ago: TimeInterval, _ lines: [(Turn.Role, Entry.Kind, String)], closed: Bool = true, unseen: Bool = false) -> Chat {
            let c = Chat(title: title, system: "")
            c.folder = trip.id
            ctx.insert(c)
            for (i, l) in lines.enumerated() {
                let e = Entry(order: i, role: l.0, kind: l.1, text: l.2)
                e.created = now.addingTimeInterval(-ago + Double(i) * 20)
                e.chat = c; ctx.insert(e)
            }
            c.created = now.addingTimeInterval(-ago); c.changed = now.addingTimeInterval(-ago + Double(lines.count) * 20)
            c.closed = closed ? c.changed.addingTimeInterval(60) : nil
            c.unseen = unseen
            return c
        }
        let changed = FolderSlip(trip.id, receipt: FolderReceipt(folder: trip.id, action: "change", entries: [arrive.id], oldEntries: [before])).text
        let noted = FolderSlip(trip.id, receipt: FolderReceipt(folder: trip.id, action: "note", entries: said.map(\.id))).text
        let room = chat("Cheaper room for the second night", 40 * 60, [
            (.user, .text, "Is there a cheaper room for the second night?"),
            (.assistant, .text, "Hotel Rivage has a room for 96 EUR on the second night, on the same floor. Your booking is for 410 EUR in all."),
            (.user, .text, "We arrive at 21:30 now, and note the train back, the taxi and the receipt"),
            (.assistant, .folder, changed),
            (.assistant, .folder, noted),
            (.assistant, .text, "I changed your arrival to 21:30 and noted the three things in the folder."),
        ], unseen: true)
        // The answer came after the person had left: the New line stands above it.
        room.ordered.last?.created = now.addingTimeInterval(-10 * 60)
        _ = chat("When does the train leave", 26 * 3600, [
            (.user, .text, "When does our train leave on the way back?"),
            (.assistant, .text, "Your train home leaves Lyon on Tue 16 March at 18:00. It reaches Paris at 22:00."),
        ])
        let failed = chat("Taxi from the station", 12 * 60, [
            (.user, .text, "How much is a taxi from the station to the hotel?"),
            (.assistant, .fault, "Your server did not answer."),
        ], closed: false)
        for (t, d) in [("Breakfast at the hotel", 5.0), ("Museum tickets", 9.0), ("Rain in March", 20.0)] {
            _ = chat(t, d * 86_400, [(.user, .text, "\(t)?"), (.assistant, .text, "\(t) is in the folder now. Nothing else is needed.")])
        }
        try? ctx.save()
        switch mode {
        case "receipt": room.closed = nil; room.unseen = false; router.asking(trip.id).pending = room.id
        case "reopen": router.asking(trip.id).pending = room.id
        case "failed": router.asking(trip.id).pending = failed.id
        case "working":
            // An answer that stays on its way, as one that reads hotel pages after the sheet was closed.
            room.unseen = false; room.closed = now.addingTimeInterval(-5 * 60)
            let m = router.model(room)
            m.seedWorking("Reading 3 of 5 hotel pages", began: now.addingTimeInterval(-6 * 60))
            router.hold(m)
        case "all": workAll = true
        default: break
        }
        router.path = [.folder(trip.id)]
    }
}
#endif
