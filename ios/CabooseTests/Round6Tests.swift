import Foundation
import Testing
import UIKit
@testable import Caboose

/// Round 6 on iPhone: speaker row surfaces, health once, bills, late look dropped and per-file rests.
@MainActor struct Round6Tests {
    private final class NoBox: MailBackend, @unchecked Sendable {
        func list(all: Bool, _ c: String, _ limit: Int) async throws -> [Mail] { [] }
        func get(all: Bool, _ uid: Int) async throws -> Mail? { nil }
        func file(all: Bool, _ uid: Int, _ a: Parsed.Attachment) async throws -> Data? { nil }
        func saveDraft(_ raw: Data) async throws {}
        func send(_ to: [String], _ raw: Data) async throws {}
    }

    private actor Gate {
        private var started = false
        private var startWait: CheckedContinuation<Void, Never>?
        private var answer: PhotoLook.Outcome?
        private var wait: CheckedContinuation<PhotoLook.Outcome, Never>?
        func waitStarted() async {
            if started { return }
            await withCheckedContinuation { startWait = $0 }
        }
        func look() async -> PhotoLook.Outcome {
            started = true; startWait?.resume(); startWait = nil
            if let answer { return answer }
            return await withCheckedContinuation { wait = $0 }
        }
        func release(_ o: PhotoLook.Outcome) { answer = o; wait?.resume(returning: o); wait = nil }
    }

    private func picture() -> Data {
        let format = UIGraphicsImageRendererFormat(); format.scale = 1
        return UIGraphicsImageRenderer(size: CGSize(width: 320, height: 240), format: format).image { c in
            UIColor(red: 0.67, green: 0.49, blue: 0.31, alpha: 1).setFill(); c.fill(CGRect(x: 0, y: 0, width: 320, height: 240))
        }.jpegData(compressionQuality: 0.9)!
    }

    private func folder(_ store: Store, _ name: String = "Repair", kind: String = "") -> Folder {
        let f = Folder(name: name, at: Date(timeIntervalSince1970: 1))
        f.state = .kept; f.said = Folder.none; f.kindName = kind
        store.context.insert(f); store.number(f)
        return f
    }

    private func work(_ store: Store, answer: @escaping (String, String) -> String = { _, _ in "{}" }) -> FolderWork {
        FolderWork(store: store, mail: MailDesk(boxes: { [] }, works: { _ in false }, found: FoundAddresses(), open: { _ in NoBox() }),
                   model: { FolderModel(room: 5_000) { system, user in answer(system, user) } }, now: { .now }, zone: TimeZone(identifier: "UTC")!, language: "English")
    }

    private func parent(_ store: Store, _ f: Folder, _ id: Int, at: Date, text: String = "") -> FolderMail {
        var m = FolderMail()
        m.id = f.numbered(); m.place = .inside; m.read = true; m.readAt = at; m.filed = at
        m.sender = "office@example.test"; m.name = "Office"; m.subject = "Mail \(id)"; m.at = at; m.text = text
        f.mails = f.mails + [m]
        return m
    }

    private func paper(_ store: Store, _ f: Folder, _ p: FolderMail, file: PaperFile, at: Date, id: Int) -> FolderMail {
        var row = FolderPapers.of(p, file.name, file, nil, now: at)
        row.id = id
        f.mails = f.mails + [row]
        return row
    }

    @Test func newerPhotoCopySpeaksWithTheOlderPhotoRowOnEverySurface() throws {
        let store = try Store.temporary(), f = folder(store)
        let p1 = parent(store, f, 1, at: Date(timeIntervalSince1970: 1)), p2 = parent(store, f, 2, at: Date(timeIntervalSince1970: 2))
        let file = PaperFile(name: "IMG.jpg", kind: "image/jpeg", size: 10)
        var first = paper(store, f, p1, file: file, at: Date(timeIntervalSince1970: 1), id: 10)
        first.photoKind = PhotoLook.screen; first.shows = "A booking on a screen."; first.text = "Booking KL-4471902"; first.lookedAt = Date(timeIntervalSince1970: 1)
        var copy = FolderPapers.twin(p2, "IMG.jpg", file, now: Date(timeIntervalSince1970: 2)); copy.id = 20
        f.mails = f.mails.filter { $0.id != 10 } + [first, copy]
        try store.context.save()
        let groups = FolderPapers.groups(f.mails.filter(\.isPaper))
        let g = try #require(groups.first)
        #expect(g.speaker.id == 10 && g.words?.id == 10)
        #expect(ManyWords.title(g) == "Picture of a screen")
        #expect(ManyWords.detail(g).isEmpty)
        let whole = FolderWhole(f)
        let page = FolderAsk.page(whole, room: 4_000)
        #expect(page.contains("Papers: ") && page.contains("A booking on a screen.") && page.contains("what the picture seems to show"))
        let found = FolderAsk.found(whole, ["KL-4471902"], room: 4_000)
        #expect(found.contains("Booking KL-4471902"))
        var unsure = first; unsure.photoKind = PhotoLook.unsure
        #expect(PhotoLook.menuAsPaper(FolderPapers.speaker(unsure, [copy, unsure]).photoKind))
        #expect(FolderPapers.speaker(copy, [unsure, copy]).id == unsure.id)
        #expect(!PhotoLook.menuAsPaper(copy.photoKind))
    }

    @Test func aPictureNobodyHasLookedAtSaysSoOnItsPage() {
        var row = FolderMail()
        row.place = .inside; row.paper = .mail; row.part = 1; row.subject = "IMG.jpg"; row.text = ""
        row.file = PaperFile(name: "IMG.jpg", kind: "image/jpeg", size: 10)
        #expect(FolderWords.pageText(row) == "Not looked at yet.")
        row.reader = .server; row.lookedAt = .now; row.photoKind = PhotoLook.paper; row.filed = .now
        #expect(FolderWords.pageText(row) == "This mail has no text.")
        row.text = "Dear customer"
        #expect(FolderWords.pageText(row) == "Dear customer")
    }

    @Test func aLockedOrBrokenPdfIsNotShownAsNotLookedAtYet() {
        var row = FolderMail()
        row.place = .inside; row.paper = .mail; row.part = 1; row.subject = "locked.pdf"; row.text = ""
        row.file = PaperFile(name: "locked.pdf", kind: PaperFile.pdf, size: 10)
        #expect(!FolderWords.notLookedAt(row))
        #expect(FolderWords.pageText(row) == "This mail has no text.")
    }

    @Test func aPaperPutBackAfterItsFactsWereReadIsSpokenForByItsWords() {
        var parent1 = FolderMail(); parent1.id = 1; parent1.place = .inside; parent1.sender = "office@example.test"; parent1.at = Date(timeIntervalSince1970: 1)
        var parent2 = FolderMail(); parent2.id = 2; parent2.place = .inside; parent2.sender = "office@example.test"; parent2.at = Date(timeIntervalSince1970: 2)
        let file = PaperFile(name: "letter.pdf", kind: PaperFile.pdf, size: 10)
        var putBack = FolderPapers.of(parent1, "letter.pdf", file, nil, now: Date(timeIntervalSince1970: 1)); putBack.id = 10
        putBack.text = ""; putBack.reader = nil; putBack.title = nil; putBack.photoKind = ""; putBack.shows = ""; putBack.lookedAt = nil
        putBack.filed = Date(timeIntervalSince1970: 50); putBack.read = true; putBack.readAt = Date(timeIntervalSince1970: 60)
        var speaker = FolderPapers.of(parent2, "letter.pdf", file, nil, now: Date(timeIntervalSince1970: 2)); speaker.id = 20
        speaker.text = "Alpha one\nother column line\nbeta two\ngamma three\n2026-12-21 09:00"; speaker.reader = .server
        speaker.photoKind = PhotoLook.paper; speaker.shows = ""; speaker.lookedAt = Date(timeIntervalSince1970: 80)
        speaker.filed = Date(timeIntervalSince1970: 70); speaker.read = true; speaker.readAt = Date(timeIntervalSince1970: 70)
        let mails = [parent1, parent2, putBack, speaker]
        let booking = FolderEntry(kind: .plan, words: "Train to Berlin", value: "2026-12-21 09:00", quote: "2026-12-21 09:00", mail: putBack.id, at: Date(timeIntervalSince1970: 1))
        let doubtful = FolderEntry(kind: .event, words: "Alpha beta gamma", quote: "Alpha one beta two gamma three", mail: putBack.id, at: Date(timeIntervalSince1970: 1), doubt: .compare)
        let state = FolderState(mails, [booking, doubtful], zone: TimeZone(identifier: "UTC")!)
        #expect(!state.dayless(booking))
        #expect(state.unchecked(doubtful))
    }

    @Test func m2AHealthLetterInTwoMailsIsReadForHealthOnce() async throws {
        let store = try Store.temporary(), f = folder(store, "Your health", kind: Folder.healthKind)
        let p1 = parent(store, f, 1, at: Date(timeIntervalSince1970: 1)), p2 = parent(store, f, 2, at: Date(timeIntervalSince1970: 2))
        let file = PaperFile(name: "letter.pdf", kind: PaperFile.pdf, size: 10)
        let page = "Praxis Dr. Beispiel\nKöln, 03.11.2026\nDiagnosen:\nArterielle Hypertonie I10.90 G (Dauerdiagnose)"
        var first = paper(store, f, p1, file: file, at: Date(timeIntervalSince1970: 1), id: 10)
        first.text = page; first.reader = .server; first.filed = Date(timeIntervalSince1970: 1); first.read = true; first.readAt = Date(timeIntervalSince1970: 1)
        var copy = FolderPapers.twin(p2, "letter.pdf", file, now: Date(timeIntervalSince1970: 2)); copy.id = 20
        f.mails = f.mails.filter { $0.id != 10 } + [first, copy]
        try store.context.save()
        var asked = 0
        let answer = #"{"letter_date":"2026-11-03","date_quote":"Köln, 03.11.2026","diagnoses":[{"words":"Arterielle Hypertonie","translation":"High blood pressure","code":"I10.90","certainty":"G","chronic_quote":"Arterielle Hypertonie I10.90 G (Dauerdiagnose)","quote":"Arterielle Hypertonie I10.90 G (Dauerdiagnose)"}]}"#
        let w = work(store) { system, _ in if system.contains("health") || system.contains("paper from a person") { asked += 1; return answer }; return "{}" }
        try await w.readHealth(f.id)
        #expect(asked == 1)
        #expect(f.entries.filter { $0.kind == .diagnosis }.count == 1)
    }

    @Test func m3ABillOnTheOlderRowIsFoundForThePaperWithANewerCopy() throws {
        let store = try Store.temporary(), f = folder(store)
        let p1 = parent(store, f, 1, at: Date(timeIntervalSince1970: 1)), p2 = parent(store, f, 2, at: Date(timeIntervalSince1970: 2))
        let file = PaperFile(name: "invoice.pdf", kind: PaperFile.pdf, size: 10)
        var first = paper(store, f, p1, file: file, at: Date(timeIntervalSince1970: 1), id: 10)
        first.text = "Invoice 4471\nTotal 84.00 EUR"; first.filed = Date(timeIntervalSince1970: 1); first.read = true; first.readAt = Date(timeIntervalSince1970: 1)
        var copy = FolderPapers.twin(p2, "invoice.pdf", file, now: Date(timeIntervalSince1970: 2)); copy.id = 20
        f.mails = f.mails.filter { $0.id != 10 } + [first, copy]
        let info = FolderBill.Info(payee: "Stromwerk Beispiel", amount: "84.00", currency: "EUR", due: "2026-12-30")
        let step = FolderEntry(id: 30, kind: .step, label: FolderBill.pay, words: FolderBill.words(info), quote: "Total 84.00 EUR", mail: first.id, at: Date(timeIntervalSince1970: 1), plan: FolderBill.write(info))
        try store.context.save()
        let g = try #require(FolderPapers.groups(f.mails.filter(\.isPaper)).first)
        let line = BillMail.mailLine(g.speaker, entries: [step], today: try #require(Day("2026-12-20")), papers: f.mails)
        #expect(line != BillMail.noBill && line.contains("84.00 EUR"))
        #expect(g.speaker.id == 10 && g.latest.id == 20)
    }

    @Test func point5ALateLookOverAReadAsAPaperIsDropped() async throws {
        let store = try Store.temporary(), f = folder(store)
        let file = try FolderFiles.put(store, picture(), "image/jpeg")
        let p = parent(store, f, 1, at: Date(timeIntervalSince1970: 1))
        var row = FolderPapers.of(p, "IMG.jpg", file, nil, now: Date(timeIntervalSince1970: 1)); row.id = 10
        f.mails = f.mails + [row]
        try store.context.save()
        let gate = Gate()
        var w = work(store)
        w.look = { { _ in await gate.look() } }
        let task = Task { _ = try? await w.keepPapers(f.id) }
        await gate.waitStarted()
        // Meanwhile somebody read it as a paper.
        f.mails = f.mails.map { m in
            guard m.id == 10 else { return m }
            var o = m; o.text = "Paper words"; o.photoKind = PhotoLook.paper; o.lookedAt = Date.now; o.filed = Date.now; o.read = true; o.readAt = Date.now
            return o
        }
        try store.context.save()
        await gate.release(.stated(PhotoLook.Look(kind: PhotoLook.unsure, sentence: "A blurry photo.", lines: [])))
        _ = await task.value
        let after = try #require(f.mails.first { $0.id == 10 })
        #expect(after.photoKind == PhotoLook.paper && after.text == "Paper words" && after.shows.isEmpty)
    }

    @Test func point5ReadAsAPaperEndsOnlyItsOwnRest() async throws {
        let store = try Store.temporary(), f = folder(store)
        let file = try FolderFiles.put(store, picture(), "image/jpeg")
        let p = parent(store, f, 1, at: Date(timeIntervalSince1970: 1))
        var row = FolderPapers.of(p, "IMG.jpg", file, nil, now: Date(timeIntervalSince1970: 1)); row.id = 10
        row.photoKind = PhotoLook.unsure; row.shows = "A blurry photo."; row.lookedAt = Date(timeIntervalSince1970: 5); row.filed = Date(timeIntervalSince1970: 5)
        f.mails = f.mails + [row]
        var told = f.told
        let until = Int64(Date.now.timeIntervalSince1970 * 1000) + 60_000
        told.pictureRests[file.name] = PictureRest(tries: 1, until: until)
        told.pictureRests["other.jpg"] = PictureRest(tries: 1, until: until)
        f.told = told
        try store.context.save()
        var w = work(store)
        w.see = { { _ in "Dear customer, your claim is open." } }
        #expect(await w.readAsPaper(f.id, row.id) == nil)
        #expect(f.told.pictureRests[file.name] == nil)
        #expect(f.told.pictureRests["other.jpg"]?.until == until)
    }
}
