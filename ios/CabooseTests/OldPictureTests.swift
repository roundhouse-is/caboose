import Foundation
import Testing
import UIKit
import UserNotifications
@testable import Caboose

/// Outcomes fed to the look, and how many times it was asked, off the main actor's isolation.
private nonisolated final class OldPictureOutcomes: @unchecked Sendable {
    private let lock = NSLock()
    private var list: [PhotoLook.Outcome], calls = 0
    init(_ l: [PhotoLook.Outcome]) { list = l }
    var count: Int { lock.withLock { calls } }
    func next() -> PhotoLook.Outcome {
        lock.withLock {
            calls += 1
            return list.isEmpty ? .couldNotLook : list.removeFirst()
        }
    }
}

/// What iOS allows, in memory, keeping the content of what was posted.
private final class RecordingNotices: NoticeCenter {
    var allowed = NoticeSettings(status: .authorized, previews: .whenAuthenticated)
    private(set) var requests: [UNNotificationRequest] = [], showing: [String] = []
    func settings() async -> NoticeSettings? { allowed }
    func ask() async {}
    func add(_ r: UNNotificationRequest) async -> Bool {
        guard allowed.may else { return false }
        requests.removeAll { $0.identifier == r.identifier }
        requests.append(r)
        showing.removeAll { $0 == r.identifier }
        showing.append(r.identifier)
        return true
    }
    func pending() async -> [UNNotificationRequest]? { [] }
    func shown() async -> [String]? { showing }
    func drop(pending ids: [String]) {}
    func drop(shown ids: [String]) {}
    func dropAllPending() {}
    func dropAllShown() {}
    func set(_ kinds: Set<UNNotificationCategory>) {}
    func setBadge(_ count: Int) {}
}

/// Old pictures kept as papers on iPhone: looked at again, one rule for words and entries, protected cases, rests, copies and Undo.
@MainActor struct OldPictureTests {
    private final class EmptyBox: MailBackend, @unchecked Sendable {
        func list(all: Bool, _ c: String, _ limit: Int) async throws -> [Mail] { [] }
        func get(all: Bool, _ uid: Int) async throws -> Mail? { nil }
        func file(all: Bool, _ uid: Int, _ a: Parsed.Attachment) async throws -> Data? { nil }
        func saveDraft(_ raw: Data) async throws {}
        func send(_ to: [String], _ raw: Data) async throws {}
    }
    private let at = Date(timeIntervalSince1970: 100)
    private let zone = TimeZone(identifier: "Europe/Berlin")!

    private func picture(_ seed: Int = 0) -> Data {
        let format = UIGraphicsImageRendererFormat(); format.scale = 1
        return UIGraphicsImageRenderer(size: CGSize(width: 48, height: 36), format: format).image { c in
            UIColor(red: CGFloat((170 + seed * 17) % 250) / 255, green: CGFloat((125 + seed * 11) % 250) / 255, blue: 0.31, alpha: 1).setFill()
            c.fill(CGRect(x: 0, y: 0, width: 48, height: 36))
        }.jpegData(compressionQuality: 0.9)!
    }
    private func folder(_ store: Store, _ name: String = "Repair", kind: String = "") -> Folder {
        let f = Folder(name: name, at: at)
        f.state = .kept; f.said = Folder.none; f.checked = at; f.kindName = kind
        store.context.insert(f); store.number(f)
        return f
    }
    private func work(_ store: Store) -> FolderWork {
        FolderWork(store: store, mail: MailDesk(boxes: { [] }, works: { _ in false }, found: FoundAddresses(), open: { _ in EmptyBox() }),
                   model: { FolderModel(room: 5_000) { _, _ in "{}" } }, now: { self.at }, zone: zone, language: "English")
    }
    @discardableResult
    private func oldPicture(_ store: Store, _ f: Folder, name: String = "IMG.jpg", seed: Int = 0, text: String = "re. m. > Al") throws -> FolderMail {
        let file = try FolderFiles.put(store, picture(seed), "image/jpeg", complete: f.isHealth)
        var parent = FolderMail()
        parent.id = f.numbered(); parent.place = .inside; parent.read = true; parent.readAt = at; parent.filed = at
        parent.sender = "office@kestrel.example"; parent.name = "Kestrel Laptops"; parent.subject = "Mail"; parent.at = at
        var row = FolderPapers.of(parent, name, file, nil, now: at)
        row.id = f.numbered(); row.text = text; row.reader = .server; row.filed = at; row.read = true; row.readAt = at
        row.photoKind = ""; row.photoBy = ""; row.lookedAt = nil
        f.mails = f.mails + [parent, row]
        try store.context.save()
        return row
    }
    private func makeEntry(_ f: Folder, _ paper: Int, _ kind: FolderEntry.Kind = .event, words: String = "Chair broke", value: String = "", mine: Bool = false, confirmed: Bool = false, quote: String = "re. m. > Al") -> FolderEntry {
        var e = FolderEntry(id: f.numbered(), kind: kind, words: words, value: value, quote: quote, mail: paper, at: at)
        e.fix = mine ? .mine : nil; e.confirmed = confirmed
        return e
    }

    @Test func oldChairIsLookedAtOnceHidesWordsAndEntriesAndUndoBringsThemBack() async throws {
        let store = try Store.temporary(), f = folder(store)
        let row = try oldPicture(store, f, text: "re. m. > Al\nChair 404")
        f.entries = [makeEntry(f, row.id, .event, words: "Chair broke"), makeEntry(f, row.id, .number, words: "Chair number", value: "404")]
        try store.context.save()
        var w = work(store)
        let looks = OldPictureOutcomes([.stated(PhotoLook.Look(kind: PhotoLook.thing, sentence: "A chair.", lines: []))])
        w.look = { { _ in looks.next() } }
        #expect(await w.relookOld(f.id).tries == 1)
        let after = try #require(f.mails.first { $0.id == row.id })
        #expect(after.text == row.text && after.photoKind == PhotoLook.thing && after.photoBy == PhotoLook.byOld && after.lookedAt != nil)
        #expect(f.entries.count == 2)
        let state = FolderState(f.mails, f.entries, zone: zone)
        #expect(state.timeline.isEmpty && state.numbers.isEmpty)
        let whole = FolderWhole(f, zone: zone)
        let page = FolderAsk.page(whole, room: 4000)
        #expect(!page.contains("Chair broke") && !page.contains("404") && !page.contains("re. m."))
        #expect(!FolderAsk.found(whole, ["re"], room: 2000).contains("re. m."))
        #expect(await w.relookOld(f.id).tries == 0 && looks.count == 1)
        #expect(w.undoOldLook(f.id) == 1)
        let back = try #require(f.mails.first { $0.id == row.id })
        #expect(back.photoKind.isEmpty && back.photoBy == PhotoLook.byPerson)
        let restored = FolderState(f.mails, f.entries, zone: zone)
        #expect(restored.timeline.count == 1 && restored.numbers.count == 1)
        let looks2 = OldPictureOutcomes([.stated(PhotoLook.Look(kind: PhotoLook.thing, sentence: "A chair.", lines: []))])
        w.look = { { _ in looks2.next() } }
        #expect(await w.relookOld(f.id).tries == 0 && looks2.count == 0)
    }

    @Test func labelKeepsOnlyNumbersAndProtectedPictureIsNotLooked() async throws {
        let store = try Store.temporary(), f = folder(store)
        let label = try oldPicture(store, f, name: "type.jpg", seed: 1, text: "SN-44017\nTYPE 123")
        let letter = try oldPicture(store, f, name: "letter.jpg", seed: 2, text: "Your claim is open.")
        f.entries = [makeEntry(f, label.id, .number, words: "Serial number", value: "SN-44017"), makeEntry(f, label.id, .event, words: "Type plate"),
                     makeEntry(f, letter.id, .step, words: "Pay", value: "20.00 EUR", mine: true)]
        try store.context.save()
        var w = work(store)
        let looks = OldPictureOutcomes([.stated(PhotoLook.Look(kind: PhotoLook.label, sentence: "A sticker.", lines: ["SN-44017"]))])
        w.look = { { _ in looks.next() } }
        #expect(await w.relookOld(f.id).tries == 1 && looks.count == 1)
        let state = FolderState(f.mails, f.entries, zone: zone)
        #expect(state.numbers.filter { $0.mail == label.id }.map(\.value) == ["SN-44017"])
        #expect(!state.timeline.contains { $0.mail == label.id })
        let kept = try #require(f.mails.first { $0.id == letter.id })
        #expect(kept.photoKind.isEmpty && kept.photoBy.isEmpty)
    }

    @Test func refusedOrFailedRestsAndTheNextGetsItsTurnAndServerAwayChangesNothing() async throws {
        let store = try Store.temporary(), f = folder(store)
        let first = try oldPicture(store, f, name: "a.jpg", seed: 3, text: "First words")
        let second = try oldPicture(store, f, name: "b.jpg", seed: 4, text: "Second words")
        var w = work(store)
        let looks = OldPictureOutcomes([.refused(400), .stated(PhotoLook.Look(kind: PhotoLook.thing, sentence: "A chair.", lines: []))])
        w.look = { { _ in looks.next() } }
        let r = await w.relookOld(f.id)
        #expect(r.tries == 2 && !r.stopped && looks.count == 2)
        let a = try #require(f.mails.first { $0.id == first.id })
        let b = try #require(f.mails.first { $0.id == second.id })
        #expect(a.photoKind.isEmpty && a.photoBy.isEmpty && a.lookedAt == nil)
        #expect(b.photoKind == PhotoLook.thing && b.photoBy == PhotoLook.byOld)
        let firstName = try #require(first.file?.name)
        #expect(f.told.pictureRests[firstName]?.tries == 1)
        let looks2 = OldPictureOutcomes([.stated(PhotoLook.Look(kind: PhotoLook.thing, sentence: "A chair.", lines: []))])
        w.look = { { _ in looks2.next() } }
        #expect(await w.relookOld(f.id).tries == 0 && looks2.count == 0)
        let third = try oldPicture(store, f, name: "c.jpg", seed: 5, text: "Third words")
        try store.context.save()
        let looks3 = OldPictureOutcomes([.couldNotLook, .stated(PhotoLook.Look(kind: PhotoLook.thing, sentence: "A chair.", lines: [])), .stated(PhotoLook.Look(kind: PhotoLook.thing, sentence: "A chair.", lines: []))])
        w.look = { { _ in looks3.next() } }
        let r3 = await w.relookOld(f.id)
        #expect(r3.tries == 1 && r3.stopped && looks3.count == 1, "a look that could not happen rests the picture and ends the pass")
        let c = try #require(f.mails.first { $0.id == third.id })
        let thirdName = try #require(third.file?.name)
        #expect(c.photoKind.isEmpty && c.photoBy.isEmpty && c.lookedAt == nil)
        #expect(f.told.pictureRests[thirdName]?.tries == 1)
        let fourth = try oldPicture(store, f, name: "d.jpg", seed: 7, text: "Fourth words")
        try store.context.save()
        let r4 = await w.relookOld(f.id)
        #expect(r4.tries == 1 && !r4.stopped && looks3.count == 2, "the next pass skips the rested picture and looks at the next")
        #expect(f.mails.first { $0.id == fourth.id }?.photoKind == PhotoLook.thing)
        var told = f.told
        if var rest = told.pictureRests[thirdName] { rest.until = 0; told.pictureRests[thirdName] = rest }
        f.told = told
        try store.context.save()
        let r5 = await w.relookOld(f.id)
        #expect(r5.tries == 1 && !r5.stopped && looks3.count == 3, "once the rest is over the picture is tried again")
        #expect(f.mails.first { $0.id == third.id }?.photoKind == PhotoLook.thing)

        // A server simply away before the pass marks, rests and changes nothing.
        let awayStore = try Store.temporary(), awayFolder = folder(awayStore)
        let awayRow = try oldPicture(awayStore, awayFolder, name: "away.jpg", seed: 9, text: "Away words")
        var away = work(awayStore)
        let awayLooks = OldPictureOutcomes([.stated(PhotoLook.Look(kind: PhotoLook.thing, sentence: "A chair.", lines: []))])
        away.look = { { _ in awayLooks.next() } }
        away.lookReady = { false }
        #expect(await away.relookOld(awayFolder.id).tries == 0 && awayLooks.count == 0)
        #expect(awayFolder.told.pictureRests.isEmpty && awayFolder.mails.first { $0.id == awayRow.id }?.photoKind == "")
    }

    @Test func aMarkedLookFromAnEndedAppIsNotTriedAgainAndNoLookerChangesNothing() async throws {
        let store = try Store.temporary(), f = folder(store)
        let row = try oldPicture(store, f, name: "crash.jpg", seed: 6, text: "Old words")
        let noLooker = work(store)
        #expect(await noLooker.relookOld(f.id).tries == 0)
        #expect(f.mails.first { $0.id == row.id }?.photoKind == "")
        f.mails = f.mails.map { m in var x = m; if x.id == row.id { x.lookedAt = at }; return x }
        try store.context.save()
        var w = work(store)
        let looks = OldPictureOutcomes([.stated(PhotoLook.Look(kind: PhotoLook.thing, sentence: "A chair.", lines: []))])
        w.look = { { _ in looks.next() } }
        #expect(await w.relookOld(f.id).tries == 0 && looks.count == 0)
        let after = try #require(f.mails.first { $0.id == row.id })
        #expect(after.photoKind == "" && after.photoBy == "")
    }

    @Test func manyOldPicturesTakeAFewPerPass() async throws {
        let store = try Store.temporary(), f = folder(store)
        for i in 0..<5 { try oldPicture(store, f, name: "p\(i).jpg", seed: i + 10, text: "Old words \(i)") }
        let rows = f.mails.filter(\.isPaper)
        f.entries = rows.map { makeEntry(f, $0.id, .event, words: "Fact") }
        try store.context.save()
        var w = work(store)
        let looks = OldPictureOutcomes(Array(repeating: PhotoLook.Outcome.stated(PhotoLook.Look(kind: PhotoLook.thing, sentence: "A chair.", lines: [])), count: 8))
        w.look = { { _ in looks.next() } }
        #expect(await w.relookOld(f.id).tries == 3 && looks.count == 3)
        #expect(f.mails.count { $0.photoBy == PhotoLook.byOld } == 3)
        #expect(await w.relookOld(f.id).tries == 2 && looks.count == 5)
        #expect(f.mails.count { $0.photoBy == PhotoLook.byOld } == 5)
        #expect(FolderState(f.mails, f.entries, zone: zone).timeline.isEmpty)
        #expect(w.undoOldLook(f.id) == 5)
        #expect(FolderState(f.mails, f.entries, zone: zone).timeline.count == 5)
        #expect(f.mails.filter(\.isPaper).allSatisfy { $0.photoKind.isEmpty && $0.photoBy == PhotoLook.byPerson })
    }

    private func resource(_ name: String) throws -> Data {
        let here = URL(filePath: #filePath).deletingLastPathComponent()
        return try Data(contentsOf: here.appending(path: "../../android/app/src/test/resources/\(name)").standardizedFileURL)
    }

    private func app(_ server: StandIn) throws -> AppModel {
        let app = AppModel(store: try Store.temporary(), defaults: UserDefaults(suiteName: "old-picture-\(UUID().uuidString)")!, secrets: Secrets(saved: false))
        try app.connect(url: server.url, key: "", list: try #require(ModelList.parse(Data(StandIn.models.utf8), url: server.url)), chatModel: "auto")
        return app
    }

    @Test func aTextReadersUncertainAnswerLeavesAnOldLetterAPaper() async throws {
        let store = try Store.temporary(), f = folder(store)
        let row = try oldPicture(store, f, name: "letter.jpg", seed: 21, text: "Dear customer, your claim KL-4471902 is open.")
        f.entries = [makeEntry(f, row.id, .event, words: "Claim is open"), makeEntry(f, row.id, .number, words: "Claim number", value: "KL-4471902")]
        try store.context.save()
        var w = work(store)
        let looks = OldPictureOutcomes([.plain("Dear customer, your claim KL-4471902 is open.", reader: true)])
        w.look = { { _ in looks.next() } }
        w.pictureDocument = { _ in false }
        #expect(await w.relookOld(f.id).tries == 1 && looks.count == 1)
        let after = try #require(f.mails.first { $0.id == row.id })
        #expect(after.photoKind == PhotoLook.paper && after.photoBy.isEmpty)
        let state = FolderState(f.mails, f.entries, zone: zone)
        #expect(state.timeline.contains { $0.words == "Claim is open" } && state.numbers.map(\.value) == ["KL-4471902"])
    }

    @Test func readItAgainAfterUndoReadsAsAPaperAndNeverHidesItAgain() async throws {
        let store = try Store.temporary(), f = folder(store)
        let row = try oldPicture(store, f, name: "letter.jpg", seed: 22, text: "Dear customer, your claim KL-4471902 is open.")
        f.entries = [makeEntry(f, row.id, .event, words: "Claim is open", quote: "Dear customer, your claim KL-4471902 is open.")]
        try store.context.save()
        var w = work(store)
        let first = OldPictureOutcomes([.stated(PhotoLook.Look(kind: PhotoLook.thing, sentence: "A chair.", lines: []))])
        w.look = { { _ in first.next() } }
        #expect(await w.relookOld(f.id).tries == 1)
        #expect(w.undoOldLook(f.id) == 1)
        let looks = OldPictureOutcomes([.stated(PhotoLook.Look(kind: PhotoLook.label, sentence: "A sticker.", lines: ["SN-44017"]))])
        w.look = { { _ in looks.next() } }
        w.see = { { _ in "Dear customer, your claim KL-4471902 is open." } }
        let said = await w.again(f.id, row.id)
        #expect(said == nil)
        #expect(looks.count == 0, "Read it again after Undo reads as a paper and does not look afresh")
        let after = try #require(f.mails.first { $0.id == row.id })
        #expect(after.photoKind == PhotoLook.paper && after.photoBy == PhotoLook.byPerson)
        #expect(FolderState(f.mails, f.entries, zone: zone).timeline.contains { $0.words == "Claim is open" })
    }

    @Test func undoAfterARestoreFromTheOtherPhoneBringsTheWordsBack() async throws {
        let doc = try #require(JSON.parse(String(decoding: try resource("picture-backup.json"), as: UTF8.self)))
        let current = try #require(doc["current"] as JSON?)
        let copy = try JSONDecoder().decode(FolderCopy.self, from: Data(current.encoded.utf8))
        let store = try Store.temporary()
        let f = try #require(copy.all([:]).first)
        store.context.insert(f)
        try store.context.save()
        let before = FolderState(f.mails, f.entries, zone: zone)
        #expect(before.timeline.isEmpty && before.numbers.isEmpty)
        var w = work(store)
        #expect(w.undoOldLook(f.id) == 1)
        let after = try #require(f.mails.first { $0.id == 7 })
        #expect(after.photoKind.isEmpty && after.photoBy == PhotoLook.byPerson)
        let state = FolderState(f.mails, f.entries, zone: zone)
        #expect(state.timeline.contains { $0.words == "Chair broke" } && state.numbers.map(\.value) == ["404"])
        let looks = OldPictureOutcomes([.stated(PhotoLook.Look(kind: PhotoLook.thing, sentence: "A chair.", lines: []))])
        w.look = { { _ in looks.next() } }
        #expect(await w.relookOld(f.id).tries == 0 && looks.count == 0)
    }

    @Test func twoRealCopiesOfOnePictureShowAndUndoAsOne() async throws {
        let store = try Store.temporary(), f = folder(store)
        let row = try oldPicture(store, f, name: "shared.jpg", seed: 9, text: "Old words")
        let file = try #require(row.file)
        let parent = try #require(f.mails.first { $0.id == row.part })
        var copy = FolderPapers.twin(parent, "shared.jpg", file, now: at)
        copy.id = f.numbered(); copy.text = "Old words"; copy.reader = .server; copy.filed = at; copy.read = true; copy.readAt = at
        copy.photoKind = ""; copy.photoBy = ""; copy.lookedAt = nil
        f.mails = f.mails + [copy]
        f.entries = [makeEntry(f, copy.id, .event, words: "Copy fact")]
        try store.context.save()
        var w = work(store)
        let looks = OldPictureOutcomes([.stated(PhotoLook.Look(kind: PhotoLook.thing, sentence: "A chair.", lines: []))])
        w.look = { { _ in looks.next() } }
        #expect(await w.relookOld(f.id).tries == 1 && looks.count == 1)
        #expect(f.mails.first { $0.id == row.id }?.photoKind == PhotoLook.thing)
        #expect(f.mails.first { $0.id == copy.id }?.photoKind == "")
        #expect(FolderState(f.mails, f.entries, zone: zone).timeline.isEmpty)
        #expect(w.undoOldLook(f.id) == 1)
        #expect(FolderState(f.mails, f.entries, zone: zone).timeline.contains { $0.words == "Copy fact" })
    }

    @Test func severalFoldersInOneRunShareOneBoundOfTries() async throws {
        let s = try StandIn()
        s.on("/v1/chat/completions") { r in
            r.body.contains("Look at the picture") ? .json(400, #"{"error":{"message":"bad image"}}"#) : .json(500, "{}")
        }
        let app = try app(s)
        let prev = Notices.center; Notices.center = KeptNotices(); defer { Notices.center = prev }
        let one = folder(app.store, "One"), two = folder(app.store, "Two")
        for i in 0..<2 { try oldPicture(app.store, one, name: "a\(i).jpg", seed: 20 + i, text: "Words \(i)") }
        for i in 0..<2 { try oldPicture(app.store, two, name: "b\(i).jpg", seed: 30 + i, text: "Words \(i)") }
        try app.store.context.save()
        await app.folders.pass()
        let asks = s.chats.filter { $0.body.contains("Look at the picture") }
        #expect(asks.count == 3, "the whole run tries at most three old pictures")
        #expect(app.store.folders.flatMap(\.mails).filter(\.isPaper).allSatisfy { $0.photoBy != PhotoLook.byOld })
    }

    @Test func theWholePassEndsAtTheFirstCouldNotLook() async throws {
        let s = try StandIn(.json(400, #"{"error":{"message":"bad image"}}"#), .json(500, "{}"), .json(500, "{}"))
        let app = try app(s)
        let prev = Notices.center; Notices.center = KeptNotices(); defer { Notices.center = prev }
        let one = folder(app.store, "One"), two = folder(app.store, "Two")
        one.created = at.addingTimeInterval(10)
        for i in 0..<2 { try oldPicture(app.store, one, name: "a\(i).jpg", seed: 40 + i, text: "Words \(i)") }
        try oldPicture(app.store, two, name: "b.jpg", seed: 50, text: "Later words")
        try app.store.context.save()
        await app.folders.pass()
        let asks = s.chats.filter { $0.body.contains("Look at the picture") }
        #expect(asks.count == 2, "the pass stops after the first look that could not happen")
        #expect(app.store.folders.flatMap(\.mails).filter(\.isPaper).allSatisfy { $0.photoKind.isEmpty })
    }

    @Test func aScreenStaysAPaperWithoutTheRelookLine() async throws {
        let store = try Store.temporary(), f = folder(store)
        let row = try oldPicture(store, f, name: "screen.jpg", seed: 24, text: "Your booking is confirmed.")
        f.entries = [makeEntry(f, row.id, .event, words: "Booking on screen")]
        try store.context.save()
        var w = work(store)
        let looks = OldPictureOutcomes([.stated(PhotoLook.Look(kind: PhotoLook.screen, sentence: "A phone screen.", lines: []))])
        w.look = { { _ in looks.next() } }
        #expect(await w.relookOld(f.id).tries == 1)
        let after = try #require(f.mails.first { $0.id == row.id })
        #expect(after.photoKind == PhotoLook.screen && after.photoBy.isEmpty)
        #expect(FolderState(f.mails, f.entries, zone: zone).timeline.contains { $0.words == "Booking on screen" })
    }

    @Test func coveredAndHealthPaperIdsProtectTheirPictures() async throws {
        let store = try Store.temporary(), f = folder(store)
        let covered = try oldPicture(store, f, name: "covered.jpg", seed: 70, text: "Covered words")
        let health = try oldPicture(store, f, name: "health.jpg", seed: 71, text: "Health words")
        f.entries = [makeEntry(f, covered.id, .event, words: "Covered fact"), makeEntry(f, health.id, .event, words: "Health fact")]
        var told = f.told
        told.covered = [covered.id]; told.health = [health.id]
        f.told = told
        try store.context.save()
        var w = work(store)
        let looks = OldPictureOutcomes([.stated(PhotoLook.Look(kind: PhotoLook.thing, sentence: "A chair.", lines: [])), .stated(PhotoLook.Look(kind: PhotoLook.thing, sentence: "A chair.", lines: []))])
        w.look = { { _ in looks.next() } }
        #expect(await w.relookOld(f.id).tries == 0 && looks.count == 0)
        #expect(f.mails.first { $0.id == covered.id }?.photoKind == "")
        #expect(f.mails.first { $0.id == health.id }?.photoKind == "")
    }

    @Test func aMissingPictureFileIsSkippedAndTheNextIsLooked() async throws {
        let store = try Store.temporary(), f = folder(store)
        let missing = try oldPicture(store, f, name: "missing.jpg", seed: 72, text: "Missing words")
        let next = try oldPicture(store, f, name: "next.jpg", seed: 73, text: "Next words")
        try FileManager.default.removeItem(at: FolderFiles.url(store, try #require(missing.file)))
        var w = work(store)
        let looks = OldPictureOutcomes([.stated(PhotoLook.Look(kind: PhotoLook.thing, sentence: "A chair.", lines: []))])
        w.look = { { _ in looks.next() } }
        #expect(await w.relookOld(f.id).tries >= 1 && looks.count == 1)
        #expect(f.mails.first { $0.id == missing.id }?.photoKind == "")
        #expect(f.mails.first { $0.id == next.id }?.photoKind == PhotoLook.thing)
        #expect(f.told.pictureRests.isEmpty)
    }

    @Test func aDueReminderSpeaksBeforeASlowOldPictureLook() async throws {
        let s = try StandIn(.json(500, "{}"), .json(500, "{}"))
        s.hold("/v1/chat/completions")
        let app = try app(s)
        let prev = Notices.center; let rec = RecordingNotices(); Notices.center = rec; defer { Notices.center = prev }
        let noon = Moment(Day(.now, .current), 12 * 60).date()
        app.folders.now = { noon }
        let f = Folder(name: "Reminder", at: noon)
        f.state = .kept; f.said = Folder.none; f.checked = noon; f.saw(noon.addingTimeInterval(-60))
        app.store.context.insert(f); app.store.number(f)
        _ = try oldPicture(app.store, f, name: "old.jpg", seed: 60, text: "Old words")
        var e = FolderEntry(kind: .step, quote: "Please send the form.", mail: 0, at: noon)
        e.id = f.numbered(); e.words = "Send the form"; e.yours = true
        e.due = Day(noon, .current).iso; e.message = UUID(); e.fix = .mine; e.fixed = noon
        f.entries = [e]
        try app.store.context.save()
        let task = Task { await app.folders.pass() }
        try await until(within: .seconds(10)) { s.waiting("/v1/chat/completions") == 1 }
        let said = rec.requests.map { $0.content.title + "\n" + $0.content.body }.joined(separator: "\n")
        #expect(said.contains("Send the form"), "the due reminder is out while the old picture look still waits: \(said)")
        s.release("/v1/chat/completions")
        await task.value
    }

    @Test func readItAgainOnAnOldLabelClearsPhotoByAndTheLine() async throws {
        let store = try Store.temporary(), f = folder(store)
        let row = try oldPicture(store, f, name: "label.jpg", seed: 23, text: "SN-44017\nTYPE 123")
        var w = work(store)
        let label = OldPictureOutcomes([.stated(PhotoLook.Look(kind: PhotoLook.label, sentence: "A sticker.", lines: ["SN-44017"]))])
        w.look = { { _ in label.next() } }
        #expect(await w.relookOld(f.id).tries == 1)
        #expect(f.mails.first { $0.id == row.id }?.photoBy == PhotoLook.byOld)
        let paper = OldPictureOutcomes([.stated(PhotoLook.Look(kind: PhotoLook.paper, sentence: "", lines: ["Dear customer, your claim is open."]))])
        w.look = { { _ in paper.next() } }
        let said = await w.again(f.id, row.id)
        #expect(said == nil)
        let after = try #require(f.mails.first { $0.id == row.id })
        #expect(after.photoKind == PhotoLook.paper)
        #expect(after.photoBy == "", "Read it again clears the old mark so the line goes")
        #expect(f.mails.count { $0.isPaper && $0.photoBy == PhotoLook.byOld } == 0)
    }

    @Test func aHealthPaperWithoutValuesGetsThemFromItsNewWords() async throws {
        let page = "Praxis Dr. Beispiel\nKöln, 03.11.2026\nDiagnosen:\nArterielle Hypertonie I10.90 G (Dauerdiagnose)"
        let values = #"{"letter_date":"2026-11-03","date_quote":"Köln, 03.11.2026","diagnoses":[{"words":"Arterielle Hypertonie","translation":"High blood pressure","code":"I10.90","certainty":"G","chronic_quote":"Arterielle Hypertonie I10.90 G (Dauerdiagnose)","quote":"Arterielle Hypertonie I10.90 G"}]}"#
        let s = try StandIn()
        s.on("/v1/chat/completions") { r in
            r.body.contains("Look at the picture") ? .words("paper\n\n" + page) : r.body.contains("health folder") ? .words(values) : .words("{}")
        }
        let app = try app(s), f = folder(app.store, "Your health", kind: Folder.healthKind)
        let prev = Notices.center; Notices.center = KeptNotices(); defer { Notices.center = prev }
        let row = try oldPicture(app.store, f, text: "Prxs Dr")
        #expect(!f.told.health.contains(row.id))
        #expect(await app.folders.reread(f.id, row.id) == nil)
        await app.folders.settled(f.id)
        #expect(f.mails.first { $0.id == row.id }?.text == page)
        #expect(f.entries.count { $0.kind == .diagnosis } == 1, "the values of the new words")
    }

    @Test func anUnreadableOldPictureCostsNoTrySoTheNextIsLooked() async throws {
        let store = try Store.temporary(), f = folder(store)
        var missing: [FolderMail] = []
        for i in 0..<3 { missing.append(try oldPicture(store, f, name: "missing\(i).jpg", seed: 80 + i, text: "Missing words \(i)")) }
        for row in missing { try FileManager.default.removeItem(at: FolderFiles.url(store, try #require(row.file))) }
        let next = try oldPicture(store, f, name: "next.jpg", seed: 90, text: "Next words")
        var w = work(store)
        let looks = OldPictureOutcomes([.stated(PhotoLook.Look(kind: PhotoLook.thing, sentence: "A chair.", lines: []))])
        w.look = { { _ in looks.next() } }
        let r = await w.relookOld(f.id)
        #expect(r.tries == 1, "an unreadable file costs no try")
        #expect(looks.count == 1)
        #expect(f.mails.first { $0.id == next.id }?.photoKind == PhotoLook.thing)
        for row in missing {
            #expect(f.mails.first { $0.id == row.id }?.photoKind == "")
            #expect(f.mails.first { $0.id == row.id }?.lookedAt == nil)
        }
        #expect(f.told.pictureRests.isEmpty)
    }

    @Test func refreshWaitsBelowTheNotices() async throws {
        let s = try StandIn()
        s.hold("/v1/models")
        defer { s.release("/v1/models") }
        let app = AppModel(store: try Store.temporary(), defaults: UserDefaults(suiteName: "old-picture-\(UUID().uuidString)")!, secrets: Secrets(saved: false))
        try app.connect(url: s.url, key: "", list: nil, chatModel: "auto")
        let prev = Notices.center; let rec = RecordingNotices(); Notices.center = rec; defer { Notices.center = prev }
        let noon = Moment(Day(.now, .current), 12 * 60).date()
        app.folders.now = { noon }
        let f = Folder(name: "Reminder", at: noon)
        f.state = .kept; f.said = Folder.none; f.checked = noon; f.saw(noon.addingTimeInterval(-60))
        app.store.context.insert(f); app.store.number(f)
        var e = FolderEntry(kind: .step, quote: "Please send the form.", mail: 0, at: noon)
        e.id = f.numbered(); e.words = "Send the form"; e.yours = true
        e.due = Day(noon, .current).iso; e.message = UUID(); e.fix = .mine; e.fixed = noon
        f.entries = [e]
        try app.store.context.save()
        let task = Task { await app.folders.pass() }
        try await until(within: .seconds(10)) { s.waiting("/v1/models") == 1 }
        let said = rec.requests.map { $0.content.title + "\n" + $0.content.body }.joined(separator: "\n")
        #expect(said.contains("Send the form"), "the due reminder is out while the slow refresh still waits: \(said)")
        s.release("/v1/models")
        await task.value
    }
}
