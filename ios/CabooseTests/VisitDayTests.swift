import Foundation
import SwiftData
import SwiftUI
import Testing
import UIKit
@testable import Caboose

/// The day of an event out of its calendar mail, with the cases that both apps share, and the folder of a visit whose mails are those of a calendar.
@MainActor struct VisitDayTests {
    private let doc: JSON, zone: TimeZone, sent: Date, store: Store, app: AppModel
    init() throws {
        doc = try vectors("invites")
        let name = try #require(doc["zone"]?.text), when = try #require(doc["sent"]?.text)
        zone = try #require(TimeZone(identifier: name))
        sent = try #require(ISO8601DateFormatter().date(from: when))
        store = try Store.temporary()
        app = AppModel(store: store, defaults: UserDefaults(suiteName: "visit-\(UUID().uuidString)")!, lock: AppLock(evaluate: { _ in true }, canEvaluate: { true }))
    }
    private func s(_ j: JSON, _ k: String) -> String { j[k]?.text ?? "" }
    private func mail(_ id: Int, _ subject: String, data: String = "", text: String = "You have been invited to an event.", after: Double = 0) -> FolderMail {
        var m = FolderMail()
        m.id = id; m.sender = "tom@post.example"; m.subject = subject; m.at = sent + after; m.text = text; m.data = data; m.place = .inside; m.read = true; m.readAt = sent
        return m
    }
    /// The mail as it comes, with its calendar file as a part or as an attachment.
    private func raw(_ c: JSON) -> Data {
        let ics = s(c, "ics"), attached = s(c, "part") == "attachment"
        let part = ics.isEmpty ? "" : attached ? "--b\r\nContent-Type: application/ics; name=invite.ics\r\nContent-Disposition: attachment; filename=invite.ics\r\n\r\n\(ics)\r\n" : "--b\r\nContent-Type: text/calendar; charset=UTF-8\r\n\r\n\(ics)\r\n"
        return Data("Subject: x\r\nMIME-Version: 1.0\r\nContent-Type: multipart/mixed; boundary=b\r\n\r\n--b\r\nContent-Type: text/plain\r\n\r\nYou have been invited.\r\n\(part)--b--\r\n".utf8)
    }

    @Test func theEventOfACalendarMail() throws {
        let cases = try #require(doc["cases"]?.items)
        #expect(cases.count > 20)
        for c in cases {
            let here = try c["zone"]?.text.map { try #require(TimeZone(identifier: $0)) } ?? zone
            let got = Invites.of(mail(1, s(c, "subject"), data: Mime.parse(raw(c)).data), here), want = c["event"]
            #expect(got.map { [$0.title, $0.start, $0.last, "\($0.off)"] } == want.flatMap { $0["title"] == nil ? nil : [s($0, "title"), s($0, "start"), s($0, "last"), "\($0["off"]?.flag == true)"] }, "\(s(c, "say"))")
        }
    }

    @Test func theFileIsKeptBesideTheBookingsAndIsNoneItself() throws {
        let ics = try #require(doc["cases"]?.items?.map { s($0, "ics") }.first { !$0.isEmpty }), data = MailData.with(#"[{"@type":"FlightReservation"}]"#, ics)
        #expect(JSON.parse(data)?.items?.count == 2 && MailData.calendar(data)?.contains("DTSTART") == true && !data.contains("board game"))
        #expect(Bookings.of(MailData.with("", ics), "").isEmpty && MailData.calendar("[]") == nil)
    }

    private var visit: FolderMail { mail(1, "Accepted: Tom visiting @ Tue 9 Feb 2027 - Fri 12 Feb 2027 (Mara Example)", text: "Tom Berg has accepted this invitation.") }
    private var pickUp: FolderMail { mail(2, "Invitation: Picking up Tom @ Tue 9 Feb 2027 9pm - 10pm (CET) (me@post.example)", after: 300) }
    private func state(_ mails: [FolderMail], _ more: [FolderEntry] = []) -> FolderState {
        let all = mails.flatMap { m in Invites.join(m, more.filter { $0.mail == m.id }, zone) }.enumerated().map { i, e in var e = e; e.id = i + 1; return e }
        return FolderState(mails, FolderState.settle(all, mails, zone: zone), zone: zone)
    }

    @Test func theVisitStandsOnItsOwnDay() {
        // What a home model made of them: an event for each, with no day of its own.
        let read = [FolderEntry(kind: .event, words: "Tom is visiting", quote: "Tom Berg has accepted this invitation.", mail: 1, at: sent), FolderEntry(kind: .event, words: "Picking up Tom", quote: "x", mail: 2, at: sent)]
        let st = state([visit, pickUp], read), top = st.own(sent)
        #expect(top.contains("9 February 2027") && !top.contains("11 January"), "\(top)")
        #expect(Set(st.timeline.map { "\($0.words): \(FolderState.shown($0))" }) == ["Tom visiting: Tuesday 9 February 2027 to Friday 12 February 2027", "Picking up Tom: Tuesday 9 February 2027 at 21:00"])
        let facts = st.facts("Visit of Tom", today: Day(sent, zone))
        #expect(!facts.split(separator: "\n").dropFirst().joined().contains("11 January"), "\(facts)")
    }

    @Test func aSentenceWithTheDayOfTheMailIsNotTaken() {
        let st = state([visit, pickUp])
        for wrong in ["Tom is visiting you on 11 January 2027.", "Tom's visit is on Monday 11 January."] { #expect(st.taken(wrong) == nil, "\(wrong)") }
        let right = "Tom is visiting you from 9 February to 12 February 2027."
        #expect(st.taken(right) == right)
    }

    @Test func aChangedEventTakesThePlaceOfTheOldOneAndACancelledOneLeavesNone() {
        let first = mail(1, "Invitation: Picking up Tom @ Tue 9 Feb 2027 9pm - 10pm (CET)")
        let moved = state([first, mail(2, "Updated invitation: Picking up Tom @ Wed 10 Feb 2027 8pm - 9pm (CET)", after: 1000)])
        #expect(moved.timeline.filter(\.current).map(\.value) == ["2027-02-10T20:00"])
        let off = state([first, mail(2, "Cancelled event: Picking up Tom @ Tue 9 Feb 2027 9pm - 10pm (CET)", after: 1000)])
        #expect(off.timeline.filter(\.current).map(\.words) == ["Cancelled: Picking up Tom"] && !off.own(sent).contains("9 February"))
        #expect(state([first, mail(2, "Invitation: Dinner @ Wed 10 Feb 2027 8pm - 9pm (CET)", after: 1000)]).timeline.count { $0.current } == 2)
    }

    @Test func aFolderThatWasReadBeforeGetsTheDayOnce() {
        let old = [FolderEntry(id: 7, kind: .event, words: "Tom is visiting", quote: "x", mail: 1, at: sent)], got = Invites.late([visit], old, zone)
        #expect(got.add.map(\.value) == ["2027-02-09"] && got.drop == [7])
        #expect(Invites.late([visit], got.add, zone).add.isEmpty)
        var mine = old[0]; mine.confirmed = true
        #expect(Invites.late([visit], [mine], zone).add.isEmpty, "what the person confirmed stays")
    }

    private func read(_ l: JSON?) throws -> [FolderEntry] {
        try #require(l?.items).enumerated().map { i, e in
            FolderEntry(id: i + 1, kind: try #require(.init(rawValue: s(e, "kind"))), label: s(e, "label"), words: s(e, "words"), value: s(e, "value"), quote: s(e, "quote").isEmpty ? "x" : s(e, "quote"), mail: 1, at: sent, doubt: FolderEntry.Doubt(rawValue: s(e, "doubt")))
        }
    }
    private func told(_ e: FolderEntry) -> String { "\(e.words) \(e.value)".trimmingCharacters(in: .whitespaces) }
    private func strings(_ j: JSON, _ k: String) -> [String] { (j[k]?.items ?? []).compactMap(\.text) }

    /// Red while one word in common with the title, or a day within the event, was enough to take an entry out.
    @Test func onlyWhatSaysTheEventOnceMoreGoes() throws {
        for c in try #require(doc["beside"]?.items) {
            let m = mail(1, s(c, "subject")), old = try read(c["read"]), now = strings(c, "now")
            #expect(Invites.join(m, old, zone).map(told) == now, "\(s(c, "say"))")
            let (add, drop) = Invites.late([m], old, zone)
            #expect((add + old.filter { !drop.contains($0.id) }).map(told).sorted() == now.sorted(), "\(s(c, "say")), stored before")
        }
    }

    /// Red while a mail about one date of a series spoke for all of them.
    @Test func oneDateOfASeriesSpeaksForItself() throws {
        let all = try #require(doc["series"]), a = mail(1, "Invitation: Choir", data: MailData.with("", s(all, "first")))
        for c in try #require(all["then"]?.items) {
            #expect(state([a, mail(2, "Choir", data: MailData.with("", s(c, "ics")), after: 1000)]).timeline.filter(\.current).map(told).sorted() == strings(c, "now"), "\(s(c, "say"))")
        }
    }

    /// Red while the day on which any mail came was taken for that of the visit.
    @Test func theDayOfTheMailIsNoneOfTheVisit() throws {
        let c = try #require(doc["sentences"]), m = mail(1, s(c, "subject"))
        let l = Invites.join(m, try read(c["read"]), zone).enumerated().map { i, e in var e = e; e.id = i + 1; return e }, st = FolderState([m], l, zone: zone)
        for x in strings(c, "wrong") { #expect(st.taken(x) == nil, "\(x)") }
        for x in strings(c, "right") { #expect(st.taken(x) == x) }
        #expect(!st.facts("Visit of Tom", today: Day(sent, zone).plus(days: 2)).contains("11 January"))
    }

    // MARK: A picture of the chat

    /// Red while a document of another chat with that word in its name went before the picture that was just sent.
    @Test(arguments: ["picture", "boarding pass"]) func thePictureGoesBeforeADocumentWithThatWord(_ word: String) async throws {
        let f = try kept(), old = Chat(title: "Old", system: ""), c = Chat(title: "Tom", system: ""), name = "\(UUID().uuidString).jpg"
        let d = Document(name: "Old \(word) list", about: "", kind: .markdown), v = DocVersion(number: 1, text: "Rent the frames.", whole: true, byUser: false)
        store.context.insert(old); store.context.insert(c); store.context.insert(d); d.chat = old; store.context.insert(v); v.document = d
        try FileManager.default.createDirectory(at: store.media, withIntermediateDirectories: true)
        try jpeg().write(to: store.media.appending(path: name))
        let e = said(0, "Tom's boarding pass", name)
        store.context.insert(e); e.chat = c
        try store.context.save()
        let m = ChatModel(app, store: store, chat: c)
        #expect(try await m.putPaper(word, in: f))
        #expect(f.mails.count == 1 && f.mails.first?.file != nil && f.mails.first?.subject.contains("Old") == false, "\(f.mails.map(\.subject))")
        await app.folders.settled(f.id)
    }

    private func jpeg() -> Data { UIGraphicsImageRenderer(size: .init(width: 40, height: 40)).jpegData(withCompressionQuality: 0.8) { c in UIColor.systemTeal.setFill(); c.fill(.init(x: 0, y: 0, width: 40, height: 40)) } }
    private func kept() throws -> Folder {
        let f = Folder(name: "Visit of Tom", at: sent)
        f.state = .kept; f.said = Folder.none
        store.context.insert(f); store.number(f)
        try store.context.save()
        return f
    }
    private func said(_ order: Int, _ text: String, _ file: String? = nil, _ kind: Entry.Kind = .text) -> Entry { let e = Entry(order: order, role: .user, kind: kind, text: text, file: file); e.created = sent + Double(order); return e }

    @Test func aBoardingPassIsThePictureThatWasJustSent() {
        let chat = [said(0, "", "old.jpg"), said(1, "", "a.jpg", .photo), said(2, "Tom flies to Bremen", "b.jpg")]
        for n in ["boarding pass", "picture", "photo.jpg"] { #expect(ChatPictures.meant(n, chat).map(\.file) == ["a.jpg", "b.jpg"], "\(n)") }
        #expect(ChatPictures.newest(chat).count == 2 && ChatPictures.meant("terms.pdf", chat).isEmpty)
        let later = chat + [said(3, "Put it in")]
        #expect(ChatPictures.newest(later).isEmpty && ChatPictures.meant("boarding pass", later).count == 2)
        #expect(ChatPictures.meant("boarding pass", later + [said(4, "x"), said(5, "y")]).isEmpty)
        #expect(ChatPictures.title("Picture").isEmpty && ChatPictures.title(" Boarding pass ") == "Boarding pass")
    }

    @Test func thePictureGoesIntoTheFolder() async throws {
        let f = try kept(), name = "\(UUID().uuidString).jpg"
        try FileManager.default.createDirectory(at: store.media, withIntermediateDirectories: true)
        try jpeg().write(to: store.media.appending(path: name))
        #expect(await app.folders.bring(f, pictures: [said(0, "Tom flies to Bremen", name)], title: "Boarding pass") == nil)
        #expect(f.mails.map(\.subject) == ["Boarding pass"] && f.mails.first?.file != nil)
        await app.folders.settled(f.id)
    }

    /// An unmatched paper name that falls back to an earlier chat picture uses a neutral label.
    @Test func anEarlierChatPictureDoesNotTakeAnUnknownPaperName() async throws {
        let f = try kept(), c = Chat(title: "Tom", system: ""), name = "\(UUID().uuidString).jpg"
        try FileManager.default.createDirectory(at: store.media, withIntermediateDirectories: true)
        try jpeg().write(to: store.media.appending(path: name))
        let pic = said(0, "Tom's pass", name), ask = said(1, "Put the contract in")
        store.context.insert(c); store.context.insert(pic); store.context.insert(ask)
        pic.chat = c; ask.chat = c
        try store.context.save()
        let m = ChatModel(app, store: store, chat: c)
        #expect(try await m.putPaper("the contract", in: f))
        #expect(f.mails.map(\.subject) == ["Picture from this chat"])
        await app.folders.settled(f.id)
    }

    /// The page of the visit and the card that starts one, drawn as a person sees them.
    @Test func thePageAndTheCardAreDrawn() async throws {
        let scene = try #require(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first), router = Router(app), day = Day(.now, .current).plus(days: 28)
        let f = try kept()
        f.mails = [visit, pickUp]
        f.entries = [FolderEntry(id: 11, kind: .appointment, label: Invites.label, words: "Tom visiting", value: day.iso, due: day.plus(days: 3).iso, quote: "", mail: 1, at: .now - 86_400), FolderEntry(id: 12, kind: .appointment, label: Invites.label, words: "Picking up Tom", value: day.iso + "T21:00", quote: "", mail: 2, at: .now - 86_400)]
        let o = Folder(name: "Visit of Ines", at: .now)
        o.state = .offer; store.context.insert(o); store.number(o)
        var m = visit
        m.subject = "The guest room"; m.at = .now; m.read = false; o.mails = [m]
        let name = "\(UUID().uuidString).jpg", c = Chat(title: "Ines", system: "")
        try FileManager.default.createDirectory(at: store.media, withIntermediateDirectories: true)
        try jpeg().write(to: store.media.appending(path: name))
        store.context.insert(c)
        let slip = FolderSlip(o.id), asked = said(0, "Her boarding pass", name), card = Entry(order: 1, role: .system, kind: .folder, text: slip.text)
        for e in [asked, card] { store.context.insert(e); e.chat = c }
        try store.context.save()
        #expect(ChatPictures.offered(store, o).map(\.file) == [name])
        for (style, size, tag) in [(UIUserInterfaceStyle.light, DynamicTypeSize.large, "light-normal"), (.dark, .accessibility5, "dark-largest")] {
            for (what, view) in [("folder", AnyView(NavigationStack { FolderPage(id: f.id) })), ("offer", AnyView(ScrollView { FolderCard(slip) {}.padding(16) }.defaultScrollAnchor(.bottom).background(Ink.ground)))] {
                let w = UIWindow(windowScene: scene)
                w.overrideUserInterfaceStyle = style
                w.rootViewController = UIHostingController(rootView: view.dynamicTypeSize(size).environment(app).environment(router).environment(\.scenePhase, .active).modelContainer(store.container))
                w.makeKeyAndVisible(); w.layoutIfNeeded()
                func draw() -> Data { UIGraphicsImageRenderer(bounds: w.bounds).pngData { _ in w.drawHierarchy(in: w.bounds, afterScreenUpdates: true) } }
                // What a view reads as it appears stands in the drawing after that.
                _ = draw(); await Task.yield()
                let png = draw()
                Attachment.record(png, named: "ios-\(what)-\(tag).png")
                w.isHidden = true; w.rootViewController = nil
            }
        }
        for id in [f.id, o.id] { await app.folders.settled(id) }
    }

    @Test func anAppointmentMovedPastItsOldLastDayIsNotOver() {
        let m = mail(1, "Accepted: Tom visiting @ Tue 9 Feb 2027 - Fri 12 Feb 2027 (Mara Example)")
        let moved = FolderEntry(id: 9, kind: .appointment, label: Invites.label, words: "Tom visiting", value: "2027-02-15", due: "2027-02-12", quote: "", mail: 1, at: sent)
        let mid = Day("2027-02-14")!, st = FolderState([m], [moved], zone: zone, today: mid)
        #expect(FolderState.lastDay(moved) == Day("2027-02-15"))
        #expect(!st.facts("Visit of Tom", today: mid).contains("(over)"))
        #expect(st.own(When.date("2027-02-14T09:00:00+01:00")!).contains("Tom visiting"))
        let m2 = mail(2, "Updated invitation: Tom visiting @ Tue 16 Feb 2027", text: "Tom Berg updated this invitation.", after: 34 * 86_400)
        let newer = FolderEntry(id: 10, kind: .appointment, label: Invites.label, words: "Tom visiting", value: "2027-02-16", quote: "", mail: 2, at: m2.at)
        let settled = FolderState.settle([moved, newer], [m, m2], zone: zone)
        #expect(settled.first { $0.id == 9 }?.replaced == 10)
    }

    /// Offered pictures whose files are gone are filtered out, and bringing a missing picture returns an error.
    @Test func missingOfferedPictureIsFilteredAndBringReportsMissingFile() async throws {
        let f = try kept(), o = Folder(name: "Visit of Ines", at: sent)
        o.state = .offer; store.context.insert(o); store.number(o)
        let name = "\(UUID().uuidString).jpg", c = Chat(title: "Ines", system: "")
        let url = store.media.appending(path: name)
        try FileManager.default.createDirectory(at: store.media, withIntermediateDirectories: true)
        try jpeg().write(to: url)
        store.context.insert(c)
        let slip = FolderSlip(o.id), asked = said(0, "Her boarding pass", name), card = Entry(order: 1, role: .system, kind: .folder, text: slip.text)
        for e in [asked, card] { store.context.insert(e); e.chat = c }
        try store.context.save()
        #expect(FolderCard.presentPictures(o, in: store).map(\.file) == [name])
        try FileManager.default.removeItem(at: url)
        #expect(FolderCard.presentPictures(o, in: store).isEmpty)
        #expect(await app.folders.bring(f, pictures: [asked]) == "This picture is not on this iPhone any more.")
    }
}
