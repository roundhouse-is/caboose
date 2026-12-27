import Foundation
import Testing
@testable import Caboose

/// Tidy up proposals follow the shared cases in folder-tidy.json, the same ones Android reads.
@MainActor struct FolderTidyTests {
    let zone = TimeZone(identifier: "Europe/Berlin")!

    /// Red while an answer that cannot be read was a server that cannot be reached, or a folder that looks right.
    @Test func saysWhyThereIsNothingToShow() {
        let unread = FolderDesk.tidyFault(away: false, unread: true, [])
        #expect(unread?.contains("cannot read") == true && unread?.contains("reached") == false)
        #expect(FolderDesk.tidyFault(away: true, unread: true, [])?.contains("cannot be reached") == true && FolderDesk.tidyFault(away: false, unread: false, []) == nil)
    }

    @Test func followsTheSharedCases() async throws {
        let doc = try vectors("folder-tidy")
        let cases = try #require(doc["tidy"]?.items)
        for c in cases {
            let about = c["id"]?.text ?? ""
            var folders: [Folder] = []
            var byKey: [String: Folder] = [:]
            func addFolder(_ key: String, _ name: String) -> Folder {
                let f = Folder(name: name, at: Date(timeIntervalSince1970: 1000 + Double(folders.count)))
                f.state = .kept; f.said = Folder.none
                folders.append(f); byKey[key] = f; return f
            }
            if let fs = c["folders"]?.items { for f in fs { _ = addFolder(f["id"]?.text ?? "", f["name"]?.text ?? "") } }
            else if let t = c["trip"], t.fields != nil { _ = addFolder("trip", t["name"]?.text ?? "") }
            var entries: [UUID: [FolderEntry]] = [:]
            var mailLists: [UUID: [FolderMail]] = [:]
            var eid = 200
            if let t = c["trip"], let f = byKey["trip"] {
                let days = (t["days"]?.items ?? []).compactMap(\.text), place = t["places"]?.items?.first?.text ?? "Lyon"
                var o = FolderEntry(id: eid, kind: .plan, words: "Train to \(place)", value: "\(days.first ?? "2026-12-12")T09:00", quote: "Train to \(place)", mail: 0, at: Date(timeIntervalSince1970: 1))
                o.plan = Leg(type: Leg.train, number: "T1", from: TripSpot(name: "Paris", code: "PAR"), to: TripSpot(name: place, code: place), end: "\(days.first ?? "")T13:00").text
                eid += 1
                var b = FolderEntry(id: eid, kind: .plan, words: "Train home", value: "\(days.last ?? "2026-12-16")T18:00", quote: "Train home", mail: 0, at: Date(timeIntervalSince1970: 1))
                b.plan = Leg(type: Leg.train, number: "T2", from: TripSpot(name: place, code: place), to: TripSpot(name: "Paris", code: "PAR"), end: "\(days.last ?? "")T22:00").text
                entries[f.id] = [o, b]
            }
            let raw = c["mails"]?.items ?? (c["mail"].flatMap { $0.fields != nil ? [$0] : nil } ?? [])
            var mid = 100, extToId: [String: Int] = [:], idToExt: [Int: String] = [:]
            let dateFmt = ISO8601DateFormatter()
            for jm in raw {
                let key = jm["folder"]?.text ?? "trip"; guard let f = byKey[key.isEmpty ? "trip" : key] else { continue }
                let id = mid; mid += 1
                let ext = jm["id"]?.text ?? ""; extToId[ext] = id; idToExt[id] = ext
                let at = dateFmt.date(from: jm["date"]?.text ?? "") ?? Date(timeIntervalSince1970: 0)
                let placed = jm["placed"]?.text ?? c["placed"]?.text ?? "in"
                var m = FolderMail(id: id, box: 1, uid: id, messageId: jm["messageId"]?.text ?? "", refs: (jm["references"]?.text ?? "").split(separator: " ").map(String.init),
                                   sender: jm["from"]?.text ?? "", name: jm["name"]?.text ?? "", subject: jm["subject"]?.text ?? "", at: at, text: jm["text"]?.text ?? "")
                m.number = jm["number"]?.text ?? ""; m.fits = .yes; m.place = placed == "in" ? .inside : .waits; m.byPerson = false; m.read = true; m.readAt = at
                mailLists[f.id, default: []].append(m)
            }
            var belongs: [String: Bool] = [:]
            if let fs = c["belongs"]?.fields { for f in fs { belongs[f.key] = f.value.flag } }
            let receiptAns = c["receipt"]?.flag, sameAns = c["sameMatter"]?.flag
            var asks = TidyAsks()
            asks.belongs = { f, m in belongs["\(f.folder.shown)|\(idToExt[m.id] ?? "")"] }
            asks.receipt = { _, _ in receiptAns }
            asks.sameMatter = { _, _ in sameAns }
            asks.sameMatterGroups = { _, _, _ in sameAns }
            let today = Day(c["today"]?.text ?? "") ?? Day("2026-12-16")!
            let tfs = folders.map { TidyFolder(folder: $0, mails: mailLists[$0.id] ?? [], entries: entries[$0.id] ?? []) }
            let got = await FolderTidy.propose(folders: tfs, focus: nil, today: today, now: Date(timeIntervalSince1970: Double(today.year * 372 + today.month * 31 + today.day) * 43200), zone: zone, asks: asks)
            let want = c["expect"]?.items ?? []
            #expect(want.count == got.count, "\(about): \(got)")
            for e in want {
                let verb: TidyVerb = switch e["verb"]?.text ?? "" { case "move": .move; case "take_out": .takeOut; case "put_together": .putTogether; case "split": .split; case "close": .close; default: .move }
                let folderName = e["folder"]?.text ?? "", mailExt = e["mail"]?.text ?? "", toName = e["to"]?.text ?? "", otherName = e["other"]?.text ?? ""
                let hit = got.first { p in
                    p.verb == verb && (folderName.isEmpty || p.folderName == folderName) &&
                        (mailExt.isEmpty || idToExt[p.mailId] == mailExt) &&
                        (toName.isEmpty || p.toName == toName) &&
                        (otherName.isEmpty || p.otherName == otherName)
                }
                #expect(hit != nil, "\(about): no row for \(e.encoded) in \(got)")
                #expect(hit?.reason == e["reason"]?.text, "\(about) reason")
            }
        }
    }

    final class NothingBox: MailBackend, @unchecked Sendable {
        func list(all: Bool, _ c: String, _ limit: Int) async throws -> [Mail] { [] }
        func get(all: Bool, _ uid: Int) async throws -> Mail? { nil }
        func file(all: Bool, _ uid: Int, _ a: Parsed.Attachment) async throws -> Data? { nil }
        func saveDraft(_ raw: Data) async throws {}
        func send(_ to: [String], _ raw: Data) async throws {}
    }
    @Test func tidyMakeMakesAllAndUndoRestores() async throws {
        let store = try Store.temporary()
        let at = Date(timeIntervalSince1970: 1_797_000_000)
        let trip = Folder(name: "Trip to Lyon", at: at); trip.state = .kept; trip.said = Folder.none
        let car = Folder(name: "Car service", at: at.addingTimeInterval(1000)); car.state = .kept; car.said = Folder.none
        store.context.insert(trip); store.number(trip); store.context.insert(car); store.number(car)
        var garage = FolderMail(id: 1, box: 1, uid: 1, messageId: "<g@x>", sender: "service@garage.example", name: "Garage", subject: "Service for CA-8841", at: Date(timeIntervalSince1970: 1_798_000_000), text: "Your car CA-8841 is due.")
        garage.place = .inside; garage.fits = .yes; garage.read = true; garage.readAt = garage.at
        var taxi = FolderMail(id: 2, box: 1, uid: 2, messageId: "<t@x>", sender: "receipts@taxis.example", name: "Taxis", subject: "Your ride receipt", at: Date(timeIntervalSince1970: 1_790_000_000), text: "Taxis Lyon on 2 November 2026. Total paid: 18.40 EUR.")
        taxi.place = .inside; taxi.fits = .yes; taxi.read = true; taxi.readAt = taxi.at
        var carMail = FolderMail(id: 3, box: 1, uid: 3, messageId: "<c@x>", sender: "service@garage.example", name: "Garage", subject: "Booking CA-8841", at: Date(timeIntervalSince1970: 1_797_500_000), text: "Booked CA-8841.")
        carMail.number = "CA-8841"; carMail.place = .inside; carMail.fits = .yes; carMail.read = true; carMail.readAt = carMail.at
        var stay = FolderEntry(id: 1, kind: .plan, words: "Hotel", value: "2027-03-12T15:00", quote: "Hotel", mail: 0, at: at)
        stay.plan = Leg(type: Leg.stay, name: "Hotel", from: TripSpot(name: "Lyon", code: "LYS"), end: "2027-03-16T11:00").text
        var tr = FolderEntry(id: 2, kind: .plan, words: "Train home", value: "2027-03-16T18:00", quote: "Train home", mail: 0, at: at)
        tr.plan = Leg(type: Leg.train, number: "T1", from: TripSpot(name: "Lyon", code: "LYS"), to: TripSpot(name: "Paris", code: "PAR"), end: "2027-03-16T22:00").text
        trip.mails = [garage, taxi]; trip.entries = [stay, tr]; car.mails = [carMail]
        try store.context.save()
        var b = Mailbox("mara@example.test", Provider(name: "Other", imap: "i", smtp: "s")); b.id = 1
        let desk = MailDesk(boxes: { [b] }, works: { _ in true }, found: FoundAddresses(), open: { _ in NothingBox() })
        let w = FolderWork(store: store, mail: desk, model: { FolderModel(room: 8000) { _, _ in "{}" } }, now: { Date(timeIntervalSince1970: 1_796_000_000) }, zone: zone, language: "English")
        let today = Day("2026-12-16")!
        let list = await w.tidy(trip.id, today: today)
        #expect(list.count == 2, "\(list.map { $0.key })")
        let r = await w.tidyMake(list, ticked: Set(list.map(\.key)))
        #expect(r.made == 2 && r.skipped == 0, "made \(r.made) skipped \(r.skipped)")
        w.undoMake(r)
        #expect(trip.mails.filter { $0.place == .inside }.count == 2 && car.mails.count == 1)
    }

    @Test func receiptDateReasonUsesTenseYearAndSemicolon() {
        let past = FolderTidy.receiptDateReason(Day("2026-11-02")!, Day("2026-12-12")!, Day("2026-12-16")!, Day("2026-12-20")!)
        #expect(past == "Dated 2 November; the trip was 12 to 16 December")
        let futureCrossYear = FolderTidy.receiptDateReason(Day("2026-11-02")!, Day("2027-03-12")!, Day("2027-03-16")!, Day("2026-12-20")!)
        #expect(futureCrossYear == "Dated 2 November 2026; the trip is 12 to 16 March 2027")
    }

    @Test func doneLineAndSummaryMatchSingularAndPlural() {
        #expect(FolderTidy.doneLine(made: 1, skipped: 0) == "1 change made.")
        #expect(FolderTidy.doneLine(made: 2, skipped: 0) == "2 changes made.")
        #expect(FolderTidy.doneLine(made: 1, skipped: 1) == "1 change made. 1 was left: its folder changed.")
        #expect(FolderTidy.doneSummary([.move, .takeOut]) == "1 moved, 1 taken out.")
        #expect(FolderTidy.doneSummary([.move, .move, .close]) == "2 moved, 1 closed.")
    }

    // MARK: Keep, the other answer of a row, remembered per folder and mail

    private func workFolder(_ store: Store) throws -> Folder {
        let at = Date(timeIntervalSince1970: 1_797_000_000)
        let f = Folder(name: "Northwind contract", at: at); f.state = .kept; f.said = Folder.none
        store.context.insert(f); store.number(f)
        var hr = FolderMail(id: 20, box: 1, uid: 20, messageId: "<contract@northwind.example>", sender: "people@northwind-works.example", name: "People team", subject: "Your contract", at: at, text: "Your contract starts on 4 January.")
        hr.place = .inside; hr.fits = .yes; hr.read = true; hr.readAt = at
        var away = FolderMail(id: 21, box: 1, uid: 21, messageId: "<away@northwind.example>", sender: "lena.berg@northwind-works.example", name: "Lena Berg", subject: "Away until 4 January", at: at.addingTimeInterval(60), text: "I am out of the office until 4 January. For contract questions write to people@northwind-works.example.")
        away.place = .inside; away.fits = .yes; away.read = true; away.readAt = away.at
        f.mails = [hr, away]
        try store.context.save()
        return f
    }
    private func work(_ store: Store) -> FolderWork {
        var b = Mailbox("mara@example.test", Provider(name: "Other", imap: "i", smtp: "s")); b.id = 1
        let desk = MailDesk(boxes: { [b] }, works: { _ in true }, found: FoundAddresses(), open: { _ in NothingBox() })
        return FolderWork(store: store, mail: desk, model: { FolderModel(room: 8000) { _, _ in "{}" } }, now: { Date(timeIntervalSince1970: 1_797_100_000) }, zone: zone, language: "English")
    }
    private func propose(_ f: Folder) async -> [TidyProposal] {
        // A backup numbers mails anew, so the away mail is known by its Message-ID.
        var asks = TidyAsks(); asks.belongs = { _, m in m.messageId != "<away@northwind.example>" }
        return await FolderTidy.propose(folders: [TidyFolder(folder: f, mails: f.mails, entries: f.entries)], focus: f.id, today: Day("2026-12-14")!, zone: zone, asks: asks)
    }

    @Test func keepingEveryRowChangesNothingAndRecordsEachKeep() async throws {
        let store = try Store.temporary()
        let f = try workFolder(store)
        let list = await propose(f)
        #expect(list.map(\.verb) == [.takeOut] && list.first?.mailId == 21, "\(list.map(\.key))")
        let r = await work(store).tidyMake(list, ticked: [])
        #expect(r.made == 0 && r.skipped == 0 && r.kept == 1, "made \(r.made) skipped \(r.skipped) kept \(r.kept)")
        #expect(r.summary == "1 kept.")
        #expect(f.mails.allSatisfy { $0.place == .inside })
        #expect(f.mails.first { $0.id == 21 }?.byPerson == true)
    }

    @Test func aKeptTakeOutIsNeverProposedAgainAlsoAfterABackup() async throws {
        let store = try Store.temporary()
        let f = try workFolder(store)
        _ = await work(store).tidyMake(await propose(f), ticked: [])
        #expect(await propose(f).isEmpty, "kept: not proposed again")
        let (copy, _, _) = FolderCopy.of([f], [:])
        let back = try #require(try JSONDecoder().decode(FolderCopy.self, from: JSONEncoder().encode(copy)).all([:]).first)
        #expect(back.mails.first { $0.messageId == "<away@northwind.example>" }?.byPerson == true, "the keep came back with the backup")
        #expect(await propose(back).isEmpty, "not proposed again after a restore")
    }

    @Test func theCheckReadsTheFolderSendersAndThePersonsKeepsLast() async throws {
        let store = try Store.temporary()
        let f = try workFolder(store)
        var parcel = FolderMail(id: 22, box: 1, uid: 22, messageId: "<parcel@parcel.example>", sender: "noreply@parcel.example", name: "", subject: "Parcel on its way", at: Date(timeIntervalSince1970: 1_797_000_030), text: "Your parcel.")
        parcel.place = .out; parcel.byPerson = true
        f.mails.append(parcel)
        _ = await work(store).tidyMake(await propose(f), ticked: [])
        let asked = FolderMail(id: 23, box: 1, uid: 23, messageId: "<signed@northwind.example>", sender: "lena.berg@northwind-works.example", name: "Lena Berg", subject: "Signed copy", at: Date(timeIntervalSince1970: 1_797_000_200), text: "Signed.")
        let st = FolderTidy.belongsState(TidyFolder(folder: f, mails: f.mails, entries: f.entries), asked)
        #expect(st.fields?.map(\.key) == ["folder", "mail", "decided"], "the folder first, the person's word last")
        #expect(st["folder"]?["senders"]?.items?.compactMap(\.text) == ["northwind-works.example"])
        #expect(st["mail"]?["known_sender"]?.flag == true)
        let decided = (st["decided"]?.items ?? []).map { ($0["subject"]?.text ?? "", $0["belongs"]?.flag ?? false) }
        #expect(decided.map(\.0) == ["Away until 4 January", "Parcel on its way"] && decided.map(\.1) == [true, false], "\(decided)")
    }

    @Test func theMainButtonSaysWhatItMakesAndKeeps() {
        #expect(FolderTidy.makeLabel(changes: 2, keeps: 0) == "Make 2 changes")
        #expect(FolderTidy.makeLabel(changes: 1, keeps: 0) == "Make 1 change")
        #expect(FolderTidy.makeLabel(changes: 1, keeps: 1) == "Make 1, keep 1")
        #expect(FolderTidy.makeLabel(changes: 0, keeps: 2) == "Keep as it is")
        #expect(FolderTidy.makeSpoken(changes: 1, keeps: 2) == "Make 1 change, keep 2 as they are")
        #expect([TidyVerb.move, .takeOut, .putTogether, .split, .close].map(FolderTidy.keepWord) == ["Keep here", "Keep in this folder", "Keep apart", "Keep whole", "Keep open"])
        #expect(FolderTidy.doneSummary([.takeOut], kept: 1) == "1 taken out, 1 kept.")
    }

    /// The pages that a look opens inside the cover of the Tidy list go on the cover's own way back, and the router of the app keeps its hooks.
    @Test func aCoverRouterHasItsOwnPathAndLeavesTheHooksOfTheApp() throws {
        let a = AppModel(store: try Store.temporary(), defaults: UserDefaults(suiteName: "tidy-\(UUID().uuidString)")!, secrets: Secrets(saved: false))
        let root = Router(a), cover = Router(a, over: root), id = UUID()
        cover.path.append(.folder(id))
        #expect(cover.path == [.folder(id)] && root.path.isEmpty)
        let chat = Chat(title: "A chat", system: "")
        root.path.append(.chat(root.model(chat)))
        #expect(a.viewing?(chat.id) == true && a.viewing?(id) == false)
        // A chat that is open in the cover is being viewed too, and one that still answers is found again after the cover is gone.
        let other = Chat(title: "In the cover", system: ""), model = cover.model(other)
        cover.path.append(.chat(model))
        #expect(a.viewing?(other.id) == true && root.activeChats.contains(model))
        cover.hold(model)
        cover.path = []
        #expect(root.activeChats.contains(model))
    }
}
