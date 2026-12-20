import Foundation
import Testing
@testable import Caboose

/// Tidy up proposals follow the shared cases in folder-tidy.json, the same ones Android reads.
@MainActor struct FolderTidyTests {
    let zone = TimeZone(identifier: "Europe/Berlin")!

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
}
