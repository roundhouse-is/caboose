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
        guard let mode = workSeed, ["work", "empty", "receipt", "reopen", "all", "failed", "working", "pasted"].contains(mode) else { return }
        let env = ProcessInfo.processInfo.environment
        if let look = env["CABOOSE_SEED_THEME"]?.lowercased(), let l = Settings.Look(rawValue: look) { app.settings.look = l }
        if mode == "pasted" {
            let url = env["CABOOSE_SERVER_URL"].flatMap { $0.isEmpty ? nil : $0 } ?? "http://127.0.0.1:1/"
            app.settings.servers = [ModelServer(id: ModelServer.first, url: url, name: "Roundhouse")]
            app.settings.out = false
            let models = [ServerModel(id: "small-9b", tools: true)]
            app.states.set(url, list: ModelList(models: models, url: url))
            app.states.set(url, link: .ok)
            app.settings.jobs["chat"] = JobPick(server: ModelServer.first, model: "small-9b")
            app.settings.autoMode = false
            app.settings.instructions = ""
        }
        if !app.ready, env["CABOOSE_SERVER_URL"] == nil {
            app.settings.servers = [ModelServer(url: "http://127.0.0.1:1", name: "Example AI")]
            app.settings.out = false
        }
        if mode == "pasted" { seedPasted(app, router: router, env: env); return }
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

    /// A plan pasted in the chat of the folder New job, noted by the folder tool and its reading, not a seeded card.
    @MainActor
    private static func seedPasted(_ app: AppModel, router: Router, env: [String: String]) {
        let ctx = app.store.context
        for old in app.store.everyFolder { ctx.delete(old) }
        for c in (try? ctx.fetch(FetchDescriptor<Chat>())) ?? [] { ctx.delete(c) }
        try? ctx.save()
        let now = When.date("2027-01-02T09:00:00+01:00") ?? .now
        let f = Folder(name: "New job", at: now.addingTimeInterval(-20 * 86_400))
        f.state = .kept; f.said = Folder.none; f.checked = now
        ctx.insert(f); app.store.number(f)
        f.entries = [
            FolderEntry(id: f.numbered(), kind: .appointment, words: "IT training", value: "2027-01-05T09:00", quote: "IT training", mail: 0, at: now.addingTimeInterval(-86_400)),
            FolderEntry(id: f.numbered(), kind: .appointment, words: "Onboarding", value: "2027-01-06T08:30", quote: "Onboarding", mail: 0, at: now.addingTimeInterval(-86_400)),
        ]
        let pasted = "Hallo, here is the plan for the new job:\nit would be the 5th: 9.00 to 12.00 IT with A and B, 13.30 to 14.30 software training, then 15.00 to 16.00 safety talk\non the 6th: 8.30 to 11.00 onboarding"
        let chat = Chat(title: "Pasted plan for the new job", system: "")
        chat.folder = f.id
        chat.created = now.addingTimeInterval(-120); chat.changed = now.addingTimeInterval(-120)
        ctx.insert(chat)
        let user = Entry(order: 0, role: .user, text: "Please note this plan in the folder.")
        user.created = now.addingTimeInterval(-120); user.chat = chat; ctx.insert(user)
        var t = FileText(lines: pasted); t.pasted = true
        let attached = Attached(order: 0, name: "paste.txt", text: t); attached.whole = true
        ctx.insert(attached); attached.entry = user
        try? ctx.save()
        router.path = [.folder(f.id)]
        Task { @MainActor in
            let lines = FolderTool.lines([user])
            var slips: [FolderSlip] = []
            let args = JSON.obj(("action", .string("note")), ("name", .string("New job")), ("words", .string("9.00 to 12.00 IT with A and B"))).encoded
            if let parsed = Arguments(args) {
                _ = try? await FolderTool.run(parsed, .init(lines: lines, keeps: true, room: 8_000, call: "seed-note", shown: { slips }, show: { slips.append($0) }), app.folders)
            }
            var order = chat.ordered.count
            for slip in slips {
                let card = Entry(order: order, role: .system, kind: .folder, text: slip.text)
                card.created = now; card.chat = chat; ctx.insert(card); order += 1
            }
            let said = Entry(order: order, role: .assistant, text: slips.isEmpty ? "Nothing noted." : "Noted the sessions on 5 and 6 January in the folder.")
            said.created = now; said.chat = chat; ctx.insert(said)
            chat.changed = now
            try? ctx.save()
        }
    }
}
#endif
