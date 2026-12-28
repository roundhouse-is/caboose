import CoreImage.CIFilterBuiltins
import Foundation
import PDFKit
import Testing
import UIKit
@testable import Caboose

/// The papers of the claim in folders.json, which `PapersTest` on Android reads too, and what the iPhone does with their files.
@MainActor struct FolderPaperTests {
    let t: FolderTests, cases: [JSON]
    init() throws { t = try FolderTests(); cases = try #require(t.doc["papers"]?.items) }

    /// What a model is shown of the paper `c`: the name, and the day of its mail or of the day it was put in.
    private func shown(_ c: JSON) throws -> JSON {
        let part = t.s(c, "part"), mail = part.isEmpty ? nil : try t.named(part)
        return .object((c.fields ?? []) + [.init("subject", .string(t.s(c, "name"))), .init("date", .string(mail.map { t.s($0, "date") } ?? t.s(c, "at")))])
    }
    /// A folder of the claim that was kept and read.
    private func folder() async throws -> (Folder, FolderWork, FolderTests.Model, Store) {
        let store = try Store.temporary(), m = t.model([FolderTests.well], t.ten + (try cases.map(shown))), w = t.work(m, store)
        let f = try #require(try await w.find("Laptop repair", ["laptop", "repair"]))
        w.keep(f, t.insiders(f)); try await w.read(f.id)
        return (f, w, m, store)
    }
    /// Puts the paper `c` into the folder with its words, as the phone does after it read them.
    @discardableResult private func put(_ c: JSON, _ f: Folder, _ w: FolderWork) async throws -> Int {
        let part = t.s(c, "part")
        var p: FolderMail
        if part.isEmpty { p = FolderPapers.added(.shared, t.s(c, "name"), nil, now: t.date(t.s(c, "at"))) } else {
            let id = t.s(try t.named(part), "messageId"), m = try #require(f.mails.first { $0.messageId == id })
            p = FolderPapers.of(m, t.s(c, "name"), PaperFile(name: "a.pdf", kind: PaperFile.pdf, size: 3), nil, now: .now)
        }
        p.id = f.numbered(); p.text = t.s(c, "text"); p.filed = .now
        f.mails += [p]
        try await w.read(f.id)
        return p.id
    }
    private func state(_ f: Folder) -> FolderState { FolderState(f.mails, f.entries, zone: t.zone) }

    @Test func aPaperIsCheckedLikeAMail() async throws {
        for c in cases {
            let (f, w, _, _) = try await folder(), n = try await put(c, f, w)
            let got = f.entries.filter { $0.mail == n && !$0.said }.sorted { $0.id < $1.id }.map { "\($0.kind.rawValue) \($0.value) \($0.doubt?.rawValue ?? "")" }
            let want = t.list(c, "expect").map { "\(t.s($0, "kind")) \(t.s($0, "value")) \(t.s($0, "check"))" }
            #expect(got == want, "\(t.s(c, "about"))")
            #expect(f.mails.first { $0.id == n }?.read == true)
        }
    }

    @Test func aPaperChangesNothingAboutWhoWroteLast() async throws {
        let (f, w, _, _) = try await folder(), before = state(f), fresh = f.fresh, inside = f.inside
        try await put(cases[1], f, w)
        let s = state(f)
        #expect(before.inside.map(\.id) == s.inside.map(\.id) && before.they == s.they && s.papers.count == 1 && before.next?.words == s.next?.words)
        #expect(f.fresh == fresh && f.inside == inside && FolderKey(before.mails).senders == FolderKey(s.mails).senders)
    }

    @Test func notThisTakesOutWhatItSaysAndUndoBringsItBack() async throws {
        let (f, w, _, _) = try await folder(), n = try await put(cases[0], f, w)
        #expect(state(f).numbers.contains { $0.value == "2027-118" })
        let old = w.decide(f, n, belongs: false)
        #expect(state(f).papers.isEmpty && !state(f).numbers.contains { $0.value == "2027-118" })
        let mail = try #require(f.mails.first { $0.id == n }?.part)
        #expect(state(f).inside.contains { $0.id == mail }, "the mail stays")
        await w.undo(f, mails: old)
        #expect(state(f).numbers.contains { $0.value == "2027-118" })
        w.decide(f, mail, belongs: false)
        #expect(state(f).papers.isEmpty && !state(f).numbers.contains { $0.value == "2027-118" }, "a paper goes with its mail")
    }

    @Test func aPaperWaitsUntilItsMailIsRead() {
        var m = FolderMail(id: 1, box: 1, uid: 1, sender: "a@b.example", text: "x")
        m.place = .inside
        var p = FolderPapers.of(m, "a.pdf", nil, nil, now: .now)
        p.id = 2; p.text = "words"; p.filed = .now
        var read = m
        read.read = true
        #expect(!FolderPapers.ready(p, [m, p]) && FolderPapers.ready(p, [read, p]))
        var bare = p
        bare.filed = nil; bare.text = ""
        #expect(!FolderPapers.ready(bare, [read, p]), "its words are not there")
        #expect(FolderPapers.of(m, "big.pdf", nil, .big, now: .now).read, "one that is too large has nothing to read")
        var a = FolderPapers.added(.shared, "a", nil, now: .now), b = FolderPapers.added(.shared, "b", nil, now: .now)
        a.id = 7; b.id = 8
        #expect(FolderPapers.writer(a) != FolderPapers.writer(b), "two papers of the person are of two writers")
    }

    @Test func aRestoredFolderFindsItsPapersAgain() async throws {
        let (f, w, _, _) = try await folder()
        try await put(cases[0], f, w)
        let own = try await put(cases[1], f, w)
        f.mails = f.mails.map { o in var o = o; if o.id == own { o.file = PaperFile(name: "r.jpg", kind: "image/jpeg", size: 3) }; return o }
        f.code = 4_711
        let (c, _, papers) = FolderCopy.of([f], [:])
        #expect(c.files?.map(\.name) == ["receipt.jpg"] && papers.map(\.saved) == ["folder-1.jpg"], "only what the person put in")
        let back = try #require(c.all([:]) { _ in PaperFile(name: "new.jpg", kind: "image/jpeg", size: 3) }.first)
        #expect(back.mails.first { $0.subject == "offer.pdf" }?.file == nil && back.mails.first { $0.subject == "receipt.jpg" }?.file?.name == "new.jpg")
        #expect(back.mails.filter { $0.isPaper }.allSatisfy { $0.read }, "read once")
        let offer = try #require(back.mails.first { $0.subject == "offer.pdf" })
        let late = t.s(try t.named("late"), "messageId")
        #expect(back.mails.first { $0.id == offer.part }?.messageId == late, "it still came with its mail")
        #expect(back.entries.count == f.entries.count)
    }

    @Test func aScanHasANameOfItsOwn() throws {
        let d = try #require(Day("2026-12-14"))
        #expect(FolderPapers.name(d, []) == "Scan of 14 December 2026" && FolderPapers.name(d, ["Scan of 14 December 2026", "Scan of 14 December 2026, 2"]) == "Scan of 14 December 2026, 3")
    }

    // MARK: The files

    /// The mailbox of the claim, in which the mail `late` has an offer and a logo attached.
    nonisolated final class PaperBox: MailBackend, @unchecked Sendable {
        let box: FolderTests.Box, files: [String: Data]
        init(_ box: FolderTests.Box, _ files: [String: Data]) { self.box = box; self.files = files }
        func list(all: Bool, _ c: String, _ limit: Int) async throws -> [Mail] { try await box.list(all: all, c, limit) }
        func get(all: Bool, _ uid: Int) async throws -> Mail? { try await box.get(all: all, uid) }
        func file(all: Bool, _ uid: Int, _ a: Parsed.Attachment) async throws -> Data? { files[a.name] }
        func saveDraft(_ raw: Data) async throws {}
        func send(_ to: [String], _ raw: Data) async throws {}
    }
    static func pdf(_ lines: String) -> Data {
        UIGraphicsPDFRenderer(bounds: CGRect(x: 0, y: 0, width: 595, height: 842)).pdfData { c in
            c.beginPage()
            (lines as NSString).draw(in: CGRect(x: 50, y: 50, width: 495, height: 700), withAttributes: [.font: UIFont.systemFont(ofSize: 14)])
        }
    }
    static func picture(_ side: CGFloat) -> Data { UIGraphicsImageRenderer(size: CGSize(width: side, height: side)).pngData { c in UIColor.gray.setFill(); c.fill(CGRect(x: 0, y: 0, width: side, height: side)) } }

    @Test func theFilesOfAMailAreKeptAndReadOnThePhone() async throws {
        let offer = t.s(cases[0], "text"), late = try t.named("late"), store = try Store.temporary()
        let mails = t.ten.enumerated().map { i, j in
            var m = t.mail(i + 1, j)
            if t.s(j, "id") == "late" { m.parsed.attachments = [.init(name: "offer.pdf", size: 900, type: "application/pdf", part: "2"), .init(name: "logo.png", size: 90, type: "image/png", part: "3")] }
            return m
        }
        let box = PaperBox(FolderTests.Box(mails, own: t.own), ["offer.pdf": Self.pdf(offer), "logo.png": Self.picture(20)])
        var b = Mailbox(t.own, Provider(name: "Other", imap: "i", smtp: "s"))
        b.id = 1
        let m = t.model([FolderTests.well, FolderTests.well], t.ten + (try cases.map(shown)))
        let w = FolderWork(store: store, mail: MailDesk(boxes: { [b] }, works: { _ in true }, found: FoundAddresses(), open: { _ in box }), model: { FolderModel(room: 5_000) { m.ask($0, $1) } }, now: { Date(timeIntervalSince1970: 1_000) }, zone: t.zone, language: "English")
        let f = try #require(try await w.find("Laptop repair", ["laptop", "repair"]))
        w.keep(f, t.insiders(f)); try await w.read(f.id)
        #expect(try await w.keepPapers(f.id))
        let p = try #require(f.mails.first { $0.isPaper }), id = t.s(late, "messageId")
        #expect(f.mails.count { $0.isPaper } == 1, "a logo is no paper")
        #expect(p.subject == "offer.pdf" && p.file?.kind == PaperFile.pdf && p.text.contains("Offer 2027-118") && p.part == f.mails.first { $0.messageId == id }?.id)
        #expect(f.mails.filter { $0.place == .inside && !$0.isPaper }.allSatisfy { $0.filed != nil })
        let file = try #require(p.file), url = FolderFiles.url(store, file)
        #expect(FileManager.default.fileExists(atPath: url.path))
        try await w.read(f.id)
        #expect(f.entries.contains { $0.mail == p.id && $0.value == "2027-118" })
        let again = try await w.keepPapers(f.id)
        #expect(!again, "nothing is fetched twice")
        f.mails = f.mails.map { m in var m = m; if m.id == p.id { m.codes = ["an invented code"] }; return m }
        w.decide(f, p.id, belongs: false); w.leftPapers(f)
        #expect(f.mails.first { $0.id == p.id }.map { $0.codes == nil } == true, "the codes go with the words")
        #expect(!FileManager.default.fileExists(atPath: url.path) && !f.entries.contains { $0.mail == p.id } && f.mails.first { $0.id == p.id }?.file == nil)
    }

    /// The code of a pass is looked for in a folder that is no trip, and not in Your bills or a health folder.
    @Test func aPassInAPlainFolderIsLookedAtForItsCode() async throws {
        let aztec = try #require(CIFilter(name: "CIAztecCodeGenerator", parameters: ["inputMessage": Data("M1LIND/MARA           EAB12CD BERVIENV 0210 362Y012A0001 100".utf8)])?.outputImage).transformed(by: CGAffineTransform(scaleX: 12, y: 12))
        let code = try #require(CIContext().createCGImage(aztec, from: aztec.extent)), size = CGSize(width: 900, height: 900)
        let picture = UIGraphicsImageRenderer(size: size).pngData { c in UIColor.white.setFill(); c.fill(CGRect(origin: .zero, size: size)); UIImage(cgImage: code).draw(at: CGPoint(x: 200, y: 200)) }
        for (kind, looks) in [("", true), (Folder.bills, false), (Folder.healthKind, false)] {
            let (f, w, _, store) = try await folder()
            f.kindName = kind
            var p = FolderPapers.added(.shared, "pass.png", try FolderFiles.put(store, picture, "image/png"), now: .now, text: "NV 210")
            p.id = f.numbered(); p.place = .inside; f.mails += [p]
            await w.passes(f.id)
            #expect(f.mails.first { $0.id == p.id }.map(BoardingCode.has) == false, "a paper without a flight is left")
            f.entries += [FolderEntry(id: f.numbered(), kind: .plan, words: "Flight", value: "2026-12-28", quote: "NV 210", mail: p.id, at: .now, plan: Leg(type: Leg.flight, number: "NV 210").text)]
            await w.passes(f.id)
            #expect(f.mails.first { $0.id == p.id }.map(BoardingCode.has) == looks, "\(kind)")
        }
    }

    @Test func aPaperOfThePersonIsKeptOnce() async throws {
        let (f, w, _, store) = try await folder(), d = Self.pdf("Receipt 5512")
        try await w.addPaper(f.id, .shared, [d], name: "receipt.pdf")
        await #expect(throws: ToolFault.self) { try await w.addPaper(f.id, .shared, [d], name: "again.pdf") }
        let jpeg = try #require(UIImage(data: Self.picture(400))?.jpegData(compressionQuality: 0.9))
        try await w.addPaper(f.id, .camera, [jpeg, jpeg])
        let l = f.mails.filter { $0.added }.sorted { $0.id < $1.id }
        #expect(l.map(\.subject) == ["receipt.pdf", "Scan of 1 January 1970"] && l.allSatisfy { $0.file?.kind == PaperFile.pdf && $0.byPerson })
        let scan = try #require(l.last?.file)
        #expect(PDFDocument(url: FolderFiles.url(store, scan))?.pageCount == 2, "all pages become one PDF")
        await #expect(throws: ToolFault.self) { try await w.addPaper(f.id, .shared, [Data("hello".utf8)]) }
    }

    @Test func aDocumentOfTheAppIsAPaperOfItsWordsOnce() async throws {
        let (f, w, _, _) = try await folder()
        let words = FolderPapers.words(.markdown, "# Repair notes\n\nThe **case** is KL-4471902.\n\n- Screen flickers")
        #expect(words.hasPrefix("Repair notes") && words.contains("The case is KL-4471902.") && !words.contains("#") && !words.contains("**"), "its marks are gone")
        #expect(FolderPapers.words(.web, "<html><body><p>Pick up on <b>Monday</b></p></body></html>") == "Pick up on Monday", "a web page gives its words")
        try w.addWords(f.id, .document, "Repair notes", words)
        #expect(throws: ToolFault.self) { try w.addWords(f.id, .document, "Repair notes 2", words + "\n") }
        let p = try #require(f.mails.first { $0.paper == .document })
        #expect(f.mails.count { $0.paper == .document } == 1 && p.file == nil && p.byPerson && p.subject == "Repair notes" && p.text == words)
        #expect(PaperWords.from(p) == "From your Library, added on \(FolderWords.day(p.at).replacingOccurrences(of: " ", with: "\u{00A0}"))" && PaperWords.missing(p) == nil)
        #expect(FolderPapers.ready(p, f.mails), "its words are read like those of a mail")
        let lostFile = FolderPapers.added(.shared, "letter.pdf", nil, now: .now, text: "Words kept.")
        #expect(PaperWords.missing(lostFile) == "The file is no longer on this iPhone. Caboose still has its words.")
        w.decide(f, p.id, belongs: false)
        try w.addWords(f.id, .document, "Repair notes", words)
        #expect(f.mails.count { $0.paper == .document && $0.place == .inside } == 1, "taken out, it can come in again")
    }

    @Test func theDocumentNamesTheSourceOfEachLine() async throws {
        let (f, w, _, _) = try await folder(), n = try await put(cases[0], f, w)
        var pass = FolderPapers.added(.shared, "ticket.pkpass", PaperFile(name: "t.pkpass", kind: PaperFile.pass, size: 3), now: .now)
        pass.id = f.numbered(); f.mails += [pass]
        let s = state(f), book = FolderBook(f.name, said: f.said, s, parts: Set(FolderBook.Part.allCases), papers: [n, pass.id], now: Date(timeIntervalSince1970: 1_000))
        let mail = try #require(book.sources.firstIndex { $0.id == f.mails.first { $0.id == n }?.part }) + 1
        #expect(book.text.contains("Paper: offer.pdf, came with mail \(mail)") && book.text.contains("## Sources") && book.text.contains("## The mails, word for word"))
        let paper = try #require(f.mails.first { $0.id == n })
        #expect(!FolderPdf.can(pass) && FolderPdf.can(paper))
        #expect(book.text.contains("left out because"), "what is not checked is left out, and the document says so")
        #expect(FolderBook.plain("1. a *b*\n# c") == "\u{200B}1. a \u{2217}b\u{2217}\n\u{200B}# c")
    }

    @Test func onlyTheFirstPagesAreRead() async throws {
        let store = try Store.temporary(), pages = UIGraphicsPDFRenderer(bounds: CGRect(x: 0, y: 0, width: 595, height: 842)).pdfData { c in
            for n in 1...25 { c.beginPage(); ("Page number \(n) of the offer" as NSString).draw(at: CGPoint(x: 50, y: 50), withAttributes: [.font: UIFont.systemFont(ofSize: 14)]) }
        }
        let f = try FolderFiles.put(store, pages, PaperFile.pdf), text = await FolderFiles.words(FolderFiles.url(store, f), f).text
        #expect(text.contains("Page number 20 of") && !text.contains("Page number 21 of"), "as on Android, 20 pages")
    }

    @Test func aPassGivesItsWordsAndItsCode() throws {
        let json = #"{"organizationName":"NordVia","description":"pass_title","barcode":{"format":"PKBarcodeFormatQR","message":"M1LINDQVIST","altText":"NV8K2P"},"boardingPass":{"headerFields":[{"label":"gate","value":"B12"}],"primaryFields":[{"label":"Berlin","value":"BER"}],"backFields":[{"label":"Terms","value":"Long"}]}}"#
        let p = try #require(Pass.parse(Data(json.utf8), words: ["gate": "Tor", "pass_title": "Bordkarte"]))
        #expect([p.from, p.title, p.alt] == ["NordVia", "Bordkarte", "NV8K2P"] && p.fields.map { "\($0.label) \($0.value)" } == ["Tor B12", "Berlin BER"] && p.code() != nil)
        #expect(Pass.parse(Data(#"{"organizationName":"X"}"#.utf8))?.code() == nil && Pass.parse(Data("not a pass".utf8)) == nil && Pass.of(Data("PK".utf8)) == nil)
        #expect(Pass.words(try #require(#""gate" = "Tor";"#.data(using: .utf16))) == ["gate": "Tor"])
    }

    @Test func aTicketStandsAtItsBooking() throws {
        let trips = try TripTests(), j = try #require(trips.doc["journeys"]?.items?.first { $0["none"] == nil }), ids = trips.all(j, "mails")
        let l = try ids.map(trips.mail), mails = l.map(trips.row)
        var n = 0
        let kept = FolderState.settle(try l.flatMap(trips.entries).map { e in n += 1; var e = e; e.id = n; return e }, mails, zone: trips.zone)
        let first = try #require(FolderState(mails, kept, zone: trips.zone).trip?.stops.first)
        var ticket = FolderMail(); ticket.id = 900; ticket.paper = .mail; ticket.part = first.entry.mail; ticket.subject = "ticket.pkpass"; ticket.place = .inside; ticket.read = true
        ticket.file = PaperFile(name: "a.pkpass", kind: PaperFile.pass, size: 3)
        var loose = ticket; loose.id = 901; loose.part = nil; loose.paper = .camera; loose.subject = "Scan"
        let state = FolderState(mails + [ticket, loose], kept, zone: trips.zone), t = try #require(state.trip)
        let at = try #require(t.stops.first { $0.entry.id == first.entry.id })
        #expect(t.papers(at).map(\.id) == [900], "the pass of its mail, not a paper of another")
        #expect(t.stops.filter { $0.entry.mail != first.entry.mail }.allSatisfy { t.papers($0).isEmpty })
    }
}

// MARK: Trip receipts by the decision model alone

extension FolderPaperTests {
    private final class ReceiptBox: MailBackend, @unchecked Sendable {
        let items: [Mail], own: String
        init(_ items: [Mail], own: String) { self.items = items; self.own = own }
        func list(all: Bool, _ c: String, _ limit: Int) async throws -> [Mail] {
            let w = c.split(separator: "\"").dropFirst().first.map(String.init) ?? ""
            return Array(items.filter { w.isEmpty || ($0.subject + "\n" + $0.parsed.text + "\n" + $0.from).localizedCaseInsensitiveContains(w) }.prefix(limit))
        }
        func get(all: Bool, _ uid: Int) async throws -> Mail? { items.first { $0.uid == uid } }
        func file(all: Bool, _ uid: Int, _ a: Parsed.Attachment) async throws -> Data? { nil }
        func saveDraft(_ raw: Data) async throws {}
        func send(_ to: [String], _ raw: Data) async throws { Issue.record("nothing is sent") }
    }
    private static let own = "mara@example.test"
    private func at(_ iso: String) -> Date { When.date(iso) ?? .distantPast }
    private func full(_ uid: Int, _ from: String, _ name: String, _ subject: String, _ iso: String, _ id: String, _ text: String) -> Mail {
        Mail(uid: uid, from: from, name: name, to: Self.own, subject: subject, date: at(iso), id: id, unread: false, parsed: Parsed(text: text, links: []))
    }
    private func tripFolder(_ store: Store) throws -> Folder {
        let f = Folder(name: "Trip to Lyon", at: at("2026-12-01T09:00:00+00:00"))
        f.state = .kept; f.checked = at("2026-12-17T08:00:00+00:00"); store.context.insert(f); store.number(f)
        f.entries = [
            FolderEntry(id: 1, kind: .plan, words: "Train to Lyon", value: "2026-12-12T09:00", quote: "Train to Lyon", mail: 0, at: at("2026-12-01T09:00:00+00:00"),
                        plan: Leg(type: Leg.train, number: "TGV 1", from: TripSpot(name: "Paris", code: "PAR"), to: TripSpot(name: "Lyon", code: "LYS"), end: "2026-12-12T13:00").text),
            FolderEntry(id: 2, kind: .plan, words: "Train home", value: "2026-12-16T18:00", quote: "Train home", mail: 0, at: at("2026-12-01T09:00:00+00:00"),
                        plan: Leg(type: Leg.train, number: "TGV 2", from: TripSpot(name: "Lyon", code: "LYS"), to: TripSpot(name: "Paris", code: "PAR"), end: "2026-12-16T22:00").text),
        ]
        try store.context.save()
        return f
    }
    private func receiptWork(_ store: Store, _ box: ReceiptBox) -> FolderWork {
        var b = Mailbox(Self.own, Provider(name: "Other", imap: "i", smtp: "s")); b.id = 1
        let desk = MailDesk(boxes: { [b] }, works: { _ in true }, found: FoundAddresses(), open: { _ in box })
        return FolderWork(store: store, mail: desk, model: { FolderModel(room: 8_000) { _, _ in "{}" } },
                          now: { When.date("2026-12-17T12:00:00+00:00") ?? .distantPast }, zone: TimeZone(identifier: "Europe/Lisbon")!, language: "English")
    }

    @Test func aHotelMailFromAnotherCityIsNotOffered() async throws {
        let hotel = full(1, "desk@seeblick.example", "Hotel Seeblick", "Your stay in Zurich", "2026-12-14T18:00:00+00:00", "<seeblick@hotel.example>", "Your stay in Zurich, 13 to 14 December. Total 240.00 EUR.")
        let store = try Store.temporary(), f = try tripFolder(store)
        var asked: [String] = []
        var w = receiptWork(store, ReceiptBox([hotel], own: Self.own))
        w.receipt = { _, state in asked.append(state["mail"]?["subject"]?.text ?? ""); return false }
        try await w.look(f.id)
        #expect(asked == ["Your stay in Zurich"], "the decision model is asked about every mail of the trip days")
        #expect(f.told.receipts.isEmpty)
    }

    @Test func noDecisionModelNoOffer() async throws {
        let taxi = full(1, "receipts@taxis.example", "Taxis Lyon", "Your ride receipt", "2026-12-14T21:15:00+00:00", "<taxi@rides.example>", "Thank you for riding with Taxis Lyon on 14 December 2026. Total paid: 14.20 EUR.")
        let store = try Store.temporary(), f = try tripFolder(store)
        var w = receiptWork(store, ReceiptBox([taxi], own: Self.own))
        w.receipt = { _, _ in nil }
        try await w.look(f.id)
        #expect(f.told.receipts.isEmpty)
    }

    @Test func movedOutReceiptNeverComesBack() async throws {
        let taxi = full(1, "receipts@taxis.example", "Taxis Lyon", "Your ride receipt", "2026-12-14T21:15:00+00:00", "<taxi@rides.example>", "Thank you for riding with Taxis Lyon on 14 December 2026. Total paid: 14.20 EUR.")
        let store = try Store.temporary(), trip = try tripFolder(store)
        let other = Folder(name: "Car service", at: at("2026-12-02T09:00:00+00:00")); other.state = .kept; store.context.insert(other); store.number(other)
        var m = FolderMail(id: trip.numbered(), box: 1, uid: 1, messageId: "<taxi@rides.example>", sender: taxi.from, name: taxi.name, subject: taxi.subject, at: taxi.date ?? at("2026-12-14T21:15:00+00:00"), text: taxi.parsed.text)
        m.place = .inside; m.fits = .yes; m.read = true; m.readAt = m.at; m.byPerson = true
        trip.mails = [m]
        var w = receiptWork(store, ReceiptBox([taxi], own: Self.own))
        w.receipt = { _, _ in true }
        _ = try #require(w.move(from: trip, mails: [m.id], entries: [], to: other))
        #expect(trip.told.notReceipts.contains("<taxi@rides.example>"))
        trip.mails.removeAll { $0.id == m.id }
        try await w.look(trip.id)
        #expect(trip.told.receipts.isEmpty)
    }
}
