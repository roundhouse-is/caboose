import Foundation
import Testing
import UIKit
@testable import Caboose

private nonisolated final class Calls: @unchecked Sendable {
    private let lock = NSLock()
    private var n = 0
    func add() { lock.withLock { n += 1 } }
    var count: Int { lock.withLock { n } }
}

private nonisolated final class Looks: @unchecked Sendable {
    private let lock = NSLock()
    private var n = 0
    var count: Int { lock.withLock { n } }
    func next(_ make: (Int) -> PhotoLook.Outcome) -> PhotoLook.Outcome { lock.withLock { n += 1; return make(n) } }
}

/// The picture paths on iPhone with a faked server: kinds, could not look, plain text, long answers, named pictures, damaged files,
/// twins, labels, rest after a refusal and explicit reading again.
@MainActor struct PicturePathTests {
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
        func release(_ o: PhotoLook.Outcome) {
            answer = o; wait?.resume(returning: o); wait = nil
        }
    }

    private func picture() -> Data {
        let format = UIGraphicsImageRendererFormat(); format.scale = 1
        return UIGraphicsImageRenderer(size: CGSize(width: 640, height: 480), format: format).image { c in
            UIColor(red: 0.67, green: 0.49, blue: 0.31, alpha: 1).setFill(); c.fill(CGRect(x: 0, y: 0, width: 640, height: 480))
            UIColor(red: 0.31, green: 0.22, blue: 0.14, alpha: 1).setFill(); c.fill(CGRect(x: 240, y: 210, width: 160, height: 140))
        }.jpegData(compressionQuality: 0.9)!
    }

    private func work(_ store: Store, answer: @escaping (String, String) -> String = { _, _ in "{}" }) -> FolderWork {
        FolderWork(store: store, mail: MailDesk(boxes: { [] }, works: { _ in false }, found: FoundAddresses(), open: { _ in NoBox() }),
                   model: { FolderModel(room: 5_000) { system, user in answer(system, user) } }, now: { .now }, zone: TimeZone(identifier: "UTC")!, language: "English")
    }

    private func folder(_ store: Store, _ name: String = "Repair", kind: String = "") -> Folder {
        let f = Folder(name: name, at: .now)
        f.state = .kept; f.said = Folder.none; f.kindName = kind
        store.context.insert(f); store.number(f)
        return f
    }

    @discardableResult
    private func newPicture(_ store: Store, _ f: Folder, data: Data? = nil, added: Bool = false, at: Date = .now, sender: String = "office@example.test") throws -> FolderMail {
        let bytes = data ?? picture()
        let file = try FolderFiles.put(store, bytes, "image/jpeg", complete: f.isHealth)
        var parent = FolderMail()
        parent.id = f.numbered(); parent.place = .inside; parent.read = true; parent.readAt = at; parent.filed = at
        parent.sender = sender; parent.name = "Office"; parent.subject = "A photo"; parent.at = at
        var row = added ? FolderPapers.added(.camera, "IMG.jpg", file, now: at) : FolderPapers.of(parent, "IMG.jpg", file, nil, now: at)
        row.id = f.numbered()
        f.mails = f.mails + (added ? [row] : [parent, row])
        try store.context.save()
        return row
    }

    @discardableResult
    private func twin(_ store: Store, _ f: Folder, of first: FolderMail, at: Date, sender: String = "second@example.test") throws -> FolderMail {
        var parent = FolderMail()
        parent.id = f.numbered(); parent.place = .inside; parent.read = true; parent.readAt = at; parent.filed = at
        parent.sender = sender; parent.name = "Second"; parent.subject = "A photo"; parent.at = at
        var row = FolderPapers.twin(parent, "IMG.jpg", try #require(first.file), now: at)
        row.id = f.numbered()
        f.mails = f.mails + [parent, row]
        try store.context.save()
        return row
    }

    @discardableResult
    private func oldPicture(_ store: Store, _ f: Folder, text: String = "re. m. > Al", at: Date = .now, bytes: Data? = nil) throws -> FolderMail {
        let file = try FolderFiles.put(store, bytes ?? picture(), "image/jpeg", complete: f.isHealth)
        var parent = FolderMail()
        parent.id = f.numbered(); parent.place = .inside; parent.read = true; parent.readAt = at; parent.filed = at
        parent.sender = "office@example.test"; parent.name = "Office"; parent.subject = "A photo"; parent.at = at
        var row = FolderPapers.of(parent, "IMG.jpg", file, nil, now: at)
        row.id = f.numbered(); row.text = text; row.reader = text.isEmpty ? nil : .server; row.filed = at; row.read = true; row.readAt = at
        f.mails = f.mails + [parent, row]
        try store.context.save()
        return row
    }

    @Test func aThingPictureKeepsNoWordsAndIsNotReadyForEntries() async throws {
        let store = try Store.temporary(), f = folder(store)
        let row = try newPicture(store, f)
        var w = work(store)
        w.look = { { _ in .stated(PhotoLook.Look(kind: PhotoLook.thing, sentence: "A chair with a broken leg on a wooden table.", lines: [])) } }
        _ = try await w.keepPapers(f.id)
        let after = try #require(f.mails.first { $0.id == row.id })
        #expect(after.text.isEmpty)
        #expect(after.photoKind == PhotoLook.thing && after.shows == "A chair with a broken leg on a wooden table.")
        #expect(!FolderPapers.ready(after, f.mails))
        #expect(FolderPapers.title(after) == "A chair with a broken leg on a wooden table.")
    }

    @Test func serverAwayLeavesANewPictureWaitingAndLooksAgain() async throws {
        let store = try Store.temporary(), f = folder(store)
        let row = try newPicture(store, f)
        var away = work(store)
        away.look = { { _ in .couldNotLook } }
        _ = try await away.keepPapers(f.id)
        let before = try #require(f.mails.first { $0.id == row.id })
        #expect(before.filed == nil && before.text.isEmpty && before.photoKind.isEmpty && before.lookedAt == nil)
        var back = work(store)
        back.look = { { _ in .stated(PhotoLook.Look(kind: PhotoLook.thing, sentence: "A chair.", lines: [])) } }
        _ = try await back.keepPapers(f.id)
        let after = try #require(f.mails.first { $0.id == row.id })
        #expect(after.photoKind == PhotoLook.thing && after.filed != nil)
        #expect(after.text.isEmpty)
    }

    @Test func aServerWithoutAListEverLoadedIsCouldNotLookNotHasNoModel() async throws {
        let app = AppModel(store: try Store.temporary(), defaults: UserDefaults(suiteName: "picture-\(UUID().uuidString)")!, secrets: Secrets(saved: false))
        try app.connect(url: "http://home.example", key: "", list: nil, chatModel: "auto")
        let look = try #require(app.pageLook(), "a list that never loaded is not a server known to have no seeing model")
        #expect(await look(Data([1])) == .couldNotLook)
    }

    @Test func coveredCodesInALookedHealthPictureAreRecorded() async throws {
        let here = URL(filePath: #filePath).deletingLastPathComponent()
        let bytes = try Data(contentsOf: here.appending(path: "../../android/app/src/test/resources/health-printout.png").standardizedFileURL)
        let store = try Store.temporary(), f = folder(store, "Health", kind: Folder.healthKind)
        let row = try newPicture(store, f, data: bytes)
        var w = work(store)
        w.look = { { _ in .stated(PhotoLook.Look(kind: PhotoLook.thing, sentence: "A chair.", lines: [])) } }
        _ = try await w.keepPapers(f.id)
        #expect(f.told.covered.contains(row.id), "the look covered the code and recorded it")
    }

    @Test func plainTextOfAReaderModelOnAMailPictureTakesThePhonePathWithTheServerAsReader() async throws {
        let store = try Store.temporary(), f = folder(store)
        let row = try newPicture(store, f)
        var w = work(store)
        var asked = 0
        w.look = { { _ in .plain("Dear customer, your claim KL-4471902 is open.", reader: true) } }
        w.pictureDocument = { words in asked += 1; #expect(words.contains("Dear customer")); return true }
        _ = try await w.keepPapers(f.id)
        let after = try #require(f.mails.first { $0.id == row.id })
        #expect(after.text.contains("Dear customer") && after.reader == .server && after.photoKind == PhotoLook.paper)
        #expect(asked == 1)
    }

    @Test func plainTextWithoutAClearYesIsUnsureNotCouldNotLook() async throws {
        let store = try Store.temporary(), f = folder(store)
        let row = try newPicture(store, f)
        var w = work(store)
        w.look = { { _ in .plain("Dear customer, your claim KL-4471902 is open.", reader: false) } }
        w.pictureDocument = { _ in false }
        _ = try await w.keepPapers(f.id)
        let after = try #require(f.mails.first { $0.id == row.id })
        #expect(after.photoKind == PhotoLook.unsure && after.text.isEmpty && after.filed != nil)
    }

    @Test func plainTextFromAReaderWithoutAClearYesKeepsItsWordsAsALabel() async throws {
        let store = try Store.temporary(), f = folder(store)
        let row = try newPicture(store, f)
        var w = work(store)
        w.look = { { _ in .plain("Dear customer, your claim KL-4471902 is open.", reader: true) } }
        w.pictureDocument = { _ in false }
        _ = try await w.keepPapers(f.id)
        let after = try #require(f.mails.first { $0.id == row.id })
        #expect(after.photoKind == PhotoLook.label && after.text.contains("Dear customer") && after.text.contains("KL-4471902") && after.reader == .server && after.filed != nil)
    }

    @Test func plainTextWithASilentDecisionIsCouldNotLook() async throws {
        let store = try Store.temporary(), f = folder(store)
        let row = try newPicture(store, f)
        var w = work(store)
        w.look = { { _ in .plain("Dear customer, your claim KL-4471902 is open.", reader: true) } }
        w.pictureDocument = { _ in nil }
        _ = try await w.keepPapers(f.id)
        let after = try #require(f.mails.first { $0.id == row.id })
        #expect(after.filed == nil && after.text.isEmpty && after.photoKind.isEmpty)
    }

    @Test func aLongReceiptKeepsItsTotalAndACutAnswerKeepsItsLines() async throws {
        let store = try Store.temporary(), f = folder(store)
        let row = try newPicture(store, f)
        let lines = (1...150).map { "Item \($0)   1,00 EUR" } + ["Total 150,00 EUR"]
        var w = work(store)
        w.look = { { _ in .stated(PhotoLook.Look(kind: PhotoLook.paper, sentence: "", lines: lines)) } }
        _ = try await w.keepPapers(f.id)
        let after = try #require(f.mails.first { $0.id == row.id })
        #expect(after.text.contains("Item 150") && after.text.contains("Total 150,00 EUR"))
        guard case .stated(let cut) = PhotoLook.parse("paper\nLine 1\nLine 2\nLine 3") else { #expect(Bool(false)); return }
        #expect(cut.lines == ["Line 1", "Line 2", "Line 3"])
    }

    @Test func aNamedPictureUsesMainsTextRequestAndIsNotClassified() async throws {
        let store = try Store.temporary(), f = folder(store, "Lab", kind: Folder.healthKind)
        let row = try newPicture(store, f, added: true)
        var w = work(store)
        let looks = Calls(), eyes = Calls()
        w.look = { { _ in looks.add(); return .stated(PhotoLook.Look(kind: PhotoLook.thing, sentence: "A chair.", lines: [])) } }
        w.see = { { _ in eyes.add(); return "Summe 5,90 EUR\nDanke" } }
        _ = try await w.keepPapers(f.id)
        let after = try #require(f.mails.first { $0.id == row.id })
        #expect(after.text.contains("Summe 5,90 EUR"))
        #expect(eyes.count == 1 && looks.count == 0)
    }

    @Test func aDamagedNewPictureIsUnsureAndTheNextOneIsRead() async throws {
        let store = try Store.temporary(), f = folder(store)
        let bad = try newPicture(store, f, data: Data([0xFF, 0xD8, 0xFF, 1, 2, 3]))
        let good = try newPicture(store, f)
        var w = work(store)
        w.look = { { _ in .stated(PhotoLook.Look(kind: PhotoLook.paper, sentence: "", lines: ["Dear customer, your claim is open."])) } }
        _ = try await w.keepPapers(f.id)
        let badAfter = try #require(f.mails.first { $0.id == bad.id })
        let goodAfter = try #require(f.mails.first { $0.id == good.id })
        #expect(badAfter.photoKind == PhotoLook.unsure && badAfter.lookedAt != nil)
        #expect(goodAfter.text.contains("Dear customer"))
    }

    @Test func aDamagedPictureInATripFolderIsScannedForTravelCodes() async throws {
        let store = try Store.temporary(), f = folder(store, "Trip", kind: Folder.tripKind)
        let row = try newPicture(store, f, data: Data([0xFF, 0xD8, 0xFF, 1, 2, 3]))
        let name = try #require(row.file?.name)
        let manifest = TravelCodeStore.cacheDir.appending(path: "\(name).json")
        try? FileManager.default.removeItem(at: manifest)
        defer { try? FileManager.default.removeItem(at: manifest) }
        var w = work(store)
        w.look = { { _ in .stated(PhotoLook.Look(kind: PhotoLook.paper, sentence: "", lines: ["Dear customer"])) } }
        _ = try await w.keepPapers(f.id)
        #expect(FileManager.default.fileExists(atPath: manifest.path), "a damaged picture in a trip folder is still scanned for travel codes")
    }

    @Test func readItAgainWhileTheServerIsAwayChangesNothing() async throws {
        let store = try Store.temporary(), f = folder(store)
        let row = try oldPicture(store, f, text: "Old words")
        var w = work(store)
        w.look = { { _ in .couldNotLook } }
        let said = await w.again(f.id, row.id)
        #expect(said == "It could not be read again, so the words stay as they were.")
        #expect(f.mails.first { $0.id == row.id } == row)
    }

    @Test func aPictureReadByAnOlderBuildIsNotLookedAtByItself() async throws {
        let store = try Store.temporary(), f = folder(store)
        let row = try oldPicture(store, f, text: "Old words of the letter.")
        var w = work(store)
        let calls = Calls()
        w.look = { { _ in calls.add(); return .stated(PhotoLook.Look(kind: PhotoLook.thing, sentence: "A chair.", lines: [])) } }
        _ = try await w.keepPapers(f.id)
        #expect(calls.count == 0)
        #expect(f.mails.first { $0.id == row.id } == row)
    }

    @Test func aRefusedPictureRestsAndIsNotUploadedAgain() async throws {
        let store = try Store.temporary(), f = folder(store)
        let row = try newPicture(store, f)
        let name = try #require(row.file?.name)
        var w = work(store)
        let calls = Calls()
        w.look = { { _ in calls.add(); return .refused(400) } }
        _ = try await w.keepPapers(f.id)
        #expect(calls.count == 1)
        let before = try #require(f.mails.first { $0.id == row.id })
        #expect(before.filed == nil && before.text.isEmpty && before.photoKind.isEmpty && before.lookedAt == nil)
        let rest1 = try #require(f.told.pictureRests[name])
        #expect(rest1.tries == 1 && rest1.until > Int64(Date.now.timeIntervalSince1970 * 1000))
        _ = try await w.keepPapers(f.id)
        #expect(calls.count == 1, "the next folder read does not upload the refused picture again")
        var told = f.told; told.pictureRests[name] = PictureRest(tries: 1, until: 0); f.told = told
        try store.context.save()
        _ = try await w.keepPapers(f.id)
        #expect(calls.count == 2)
        let rest2 = try #require(f.told.pictureRests[name])
        #expect(rest2.tries == 2 && rest2.until - Int64(Date.now.timeIntervalSince1970 * 1000) > 60_000)
        #expect(f.mails.first { $0.id == row.id } == before)
    }

    @Test func aNewTwinHoldsNoWordsOrLookAndIsDoneForFacts() async throws {
        let store = try Store.temporary(), f = folder(store)
        let row = try oldPicture(store, f, text: "re. m. > Al")
        let file = try #require(row.file)
        f.mails = f.mails.map { m in
            var o = m
            if o.id == row.id { o.text = ""; o.photoKind = PhotoLook.thing; o.shows = "A chair."; o.lookedAt = .now }
            return o
        }
        try store.context.save()
        let parent = try #require(f.mails.first { $0.id == row.part })
        let twin = FolderPapers.twin(parent, "IMG.jpg", file, now: Date(timeIntervalSince1970: 1_000))
        #expect(twin.photoKind.isEmpty && twin.shows.isEmpty && twin.text.isEmpty && twin.lookedAt == nil)
        #expect(twin.read && twin.readAt == Date(timeIntervalSince1970: 1_000) && twin.filed == Date(timeIntervalSince1970: 1_000))
        #expect(twin.termsAt.timeIntervalSince1970 <= 0)
    }

    @Test func readItAsAPaperWritesOnlyTheSpeakerRow() async throws {
        let store = try Store.temporary(), f = folder(store)
        let row = try newPicture(store, f)
        let file = try #require(row.file)
        f.mails = f.mails.map { m in var o = m; if o.id == row.id { o.photoKind = PhotoLook.unsure; o.shows = "A blurry photo."; o.lookedAt = .now }; return o }
        let parent = try #require(f.mails.first { $0.id == row.part })
        var twin = FolderPapers.twin(parent, "IMG.jpg", file, now: .now); twin.id = f.numbered()
        f.mails = f.mails + [twin]
        try store.context.save()
        var w = work(store)
        w.see = { { _ in "Dear customer, your claim is open." } }
        // The newer copy works on the speaker row.
        #expect(await w.readAsPaper(f.id, twin.id) == nil)
        let a = try #require(f.mails.first { $0.id == row.id })
        let b = try #require(f.mails.first { $0.id == twin.id })
        #expect(a.photoKind == PhotoLook.paper && a.text.contains("Dear customer"))
        #expect(b.photoKind.isEmpty && b.shows.isEmpty && b.text.isEmpty && b.lookedAt == nil)
        #expect(!a.read && a.readAt == nil && a.termsAt.timeIntervalSince1970 <= 0)
        #expect(b.read && b.readAt != nil)
    }

    @Test func aLabelFromAReaderPlainAnswerIsReadAsAPaper() async throws {
        let store = try Store.temporary(), f = folder(store)
        let row = try newPicture(store, f)
        f.mails = f.mails.map { m in
            guard m.id == row.id else { return m }
            var o = m; o.text = "TYPE 123\nSN-44017"; o.reader = .server; o.photoKind = PhotoLook.label; o.shows = ""; o.lookedAt = .now
            return o
        }
        try store.context.save()
        let labeled = try #require(f.mails.first { $0.id == row.id })
        #expect(PhotoLook.menuAsPaper(labeled))
        var stated = labeled; stated.shows = "A medicine box."
        #expect(!PhotoLook.menuAsPaper(stated))
        var w = work(store)
        w.see = { { _ in "Dear customer, your claim is open." } }
        #expect(await w.readAsPaper(f.id, row.id) == nil)
        let after = try #require(f.mails.first { $0.id == row.id })
        #expect(after.photoKind == PhotoLook.paper && after.text.contains("Dear customer"))
    }

    @Test func orderReaderSkipsALabelAndMarksItRead() async throws {
        let store = try Store.temporary(), f = folder(store, "Order")
        let at = Date(timeIntervalSince1970: 1)
        var parent = FolderMail()
        parent.id = f.numbered(); parent.place = .inside; parent.read = true; parent.readAt = at; parent.filed = at
        parent.sender = "orders@voltwerk.example"; parent.name = "Voltwerk"; parent.subject = "Order VW-418833"; parent.at = at
        parent.text = "Thank you for your order VW-418833."
        let file = try FolderFiles.put(store, picture(), "image/jpeg")
        var row = FolderPapers.of(parent, "IMG.jpg", file, nil, now: at); row.id = f.numbered()
        row.text = "SN-44017"; row.reader = .server; row.photoKind = PhotoLook.label; row.shows = "A sticker with a serial number."
        row.lookedAt = at; row.filed = at; row.read = false; row.readAt = nil
        f.mails = [parent, row]
        store.context.insert(ShopPage(folderId: f.id, role: "order", parentId: UUID(), number: "", shop: "Voltwerk"))
        try store.context.save()
        var asked = 0
        let w = work(store) { system, _ in
            if system == OrderRead.system {
                asked += 1
                return #"{"kind":"order","booking":"none","order":"VW-418833","shop":"Voltwerk","step":"ordered","words":"Thank you for your order VW-418833.","items":[{"name":"Desk lamp","qty":1,"amount":"24.90 EUR"}],"paid":{"amount":"","method":""},"expected":{"from":"","to":""},"return":{"days":0,"from":"","none":false},"carrier":"","parcel":"","asks":""}"#
            }
            return "{}"
        }
        try await w.read(f.id)
        #expect(asked == 0)
        #expect(f.entries.isEmpty)
        #expect(f.state == .kept)
        #expect(f.mails.first { $0.id == row.id }?.read == true)
    }

    @Test func receiptOrderSkipsALabelRowAndMarksItRead() async throws {
        let store = try Store.temporary(), f = folder(store, "Receipt")
        let at = Date(timeIntervalSince1970: 2)
        let file = try FolderFiles.put(store, picture(), "image/jpeg")
        var added = FolderPapers.added(.camera, "receipt.jpg", file, now: at); added.id = f.numbered()
        added.text = "Voltwerk GmbH\nTotal 24.90 EUR"; added.reader = .server; added.filed = at; added.read = true; added.readAt = at
        var label = FolderPapers.of(added, "IMG.jpg", file, nil, now: at); label.id = f.numbered()
        label.text = "Voltwerk GmbH\nTotal 24.90 EUR"; label.reader = .server; label.photoKind = PhotoLook.label; label.shows = "A sticker."
        label.lookedAt = at; label.filed = at; label.read = false; label.readAt = nil
        f.mails = [added, label]
        store.context.insert(ShopPage(folderId: f.id, role: "order", parentId: UUID()))
        try store.context.save()
        var asked = 0
        let w = work(store) { system, _ in
            if system == ReceiptRead.system {
                asked += 1
                return #"{"shop":"Voltwerk","day":"2026-12-18","order":"","received":false,"items":[],"total":"24.90 EUR","method":""}"#
            }
            return "{}"
        }
        try await w.read(f.id)
        #expect(asked == 0)
        #expect(f.entries.isEmpty)
        #expect(f.state == .kept)
        #expect(f.mails.first { $0.id == label.id }?.read == true)
    }

    @Test func aHealthPaperWhoseValuesWereReadKeepsThemWhenReadAsAPaper() async throws {
        let store = try Store.temporary(), f = folder(store, "Your health", kind: Folder.healthKind)
        let row = try newPicture(store, f)
        let page = "Praxis Dr. Beispiel\nKöln, 03.11.2026\nDiagnosen:\nArterielle Hypertonie I10.90 G (Dauerdiagnose)"
        let at = Date(timeIntervalSince1970: 5)
        f.mails = f.mails.map { m in
            guard m.id == row.id else { return m }
            var o = m; o.text = page; o.reader = .server; o.filed = at; o.read = true; o.readAt = at; o.photoKind = ""; o.shows = ""; o.lookedAt = nil
            return o
        }
        try store.context.save()
        let answer = #"{"letter_date":"2026-11-03","date_quote":"Köln, 03.11.2026","diagnoses":[{"words":"Arterielle Hypertonie","translation":"High blood pressure","code":"I10.90","certainty":"G","chronic_quote":"Arterielle Hypertonie I10.90 G (Dauerdiagnose)","quote":"Arterielle Hypertonie I10.90 G (Dauerdiagnose)"}]}"#
        var asked = 0
        var w = work(store) { system, _ in
            if system.contains("health folder") { asked += 1; return answer }
            return "{}"
        }
        try await w.readHealth(f.id)
        #expect(asked == 1)
        #expect(f.entries.filter { $0.kind == .diagnosis }.count == 1)
        #expect(f.told.health.contains(row.id))
        w.look = { { _ in .stated(PhotoLook.Look(kind: PhotoLook.label, sentence: "", lines: ["SN-44017"])) } }
        _ = await w.again(f.id, row.id)
        let labeled = try #require(f.mails.first { $0.id == row.id })
        #expect(labeled.photoKind == PhotoLook.label && labeled.shows.isEmpty)
        #expect(PhotoLook.menuAsPaper(labeled))
        w.see = { { _ in page } }
        #expect(await w.readAsPaper(f.id, row.id) == nil)
        try await w.readHealth(f.id)
        #expect(f.told.health.contains(row.id))
        #expect(asked == 2, "the new words are read for values once more")
        #expect(f.entries.filter { $0.kind == .diagnosis }.count == 1)
    }

    /// The cases of health-again.json: Read it again brings better words, and what the person did with a value stays.
    @Test func aSecondReadingOfAHealthPaperNeitherDoublesNorBringsBack() async throws {
        let doc = try vectors("health-again")
        for c in try #require(doc["cases"]?.items) {
            let pages = ((c["pages"] ?? doc["pages"])?.items ?? []).map { ($0.items ?? []).compactMap(\.text).joined(separator: "\n") }
            let answers = ((c["answers"] ?? doc["answers"])?.items ?? []).map(\.encoded)
            let name = c["name"]?.text ?? "", store = try Store.temporary(), f = folder(store, "Your health", kind: Folder.healthKind)
            let row = try newPicture(store, f), at = Date(timeIntervalSince1970: 5)
            f.mails = f.mails.map { m in
                guard m.id == row.id else { return m }
                var o = m; o.text = pages[0]; o.reader = .phone; o.filed = at; o.read = true; o.readAt = at; o.photoKind = PhotoLook.paper; o.lookedAt = at
                return o
            }
            if let own = c["own"]?.text {
                var e = FolderEntry(kind: .medicine, words: "10 mg", value: own, quote: "", mail: 0, at: at, fix: .mine)
                e.id = f.numbered(); f.entries += [e]
            }
            var answer = answers[0]
            var w = work(store) { system, _ in system.contains("health folder") ? answer : "{}" }
            try await w.readHealth(f.id)
            let first = f.entries.filter { $0.mail == row.id }
            #expect(first.count == 3, "\(name): the first reading")
            switch c["person"]?.text {
            case "keep": for e in first { w.keepWaiting(f, entryId: e.id) }
            case "remove": for e in first { await w.takeOut(f, e.id) }
            case "rename": var e = try #require(first.first { $0.kind == .medicine }); e.value = "Ramipril Beispiel"; await w.correct(f, e)
            default: break
            }
            answer = answers[1]
            w.see = { { _ in pages[1] } }
            _ = await w.again(f.id, row.id)
            #expect(f.mails.first { $0.id == row.id }?.text == pages[1], "\(name): the better words are there")
            try await w.readHealth(f.id)
            let now = f.entries.map { "\($0.kind.rawValue)|\($0.value)|\($0.words)|\($0.gone ? "gone" : $0.sure ? "kept" : "waits")" }
            #expect(now.sorted() == (c["want"]?.items ?? []).compactMap(\.text).sorted(), "\(name)")
        }
    }

    @Test func aHealthLabelTurnedIntoAPaperIsReadForValuesOnce() async throws {
        let store = try Store.temporary(), f = folder(store, "Your health", kind: Folder.healthKind)
        let row = try newPicture(store, f)
        let page = "Praxis Dr. Beispiel\nKöln, 03.11.2026\nDiagnosen:\nArterielle Hypertonie I10.90 G (Dauerdiagnose)"
        let at = Date(timeIntervalSince1970: 5)
        f.mails = f.mails.map { m in
            guard m.id == row.id else { return m }
            var o = m; o.text = page; o.reader = .server; o.filed = at; o.read = true; o.readAt = at; o.photoKind = PhotoLook.label; o.shows = ""; o.lookedAt = at
            return o
        }
        try store.context.save()
        #expect(!f.told.health.contains(row.id))
        #expect(PhotoLook.menuAsPaper(try #require(f.mails.first { $0.id == row.id })))
        let answer = #"{"letter_date":"2026-11-03","date_quote":"Köln, 03.11.2026","diagnoses":[{"words":"Arterielle Hypertonie","translation":"High blood pressure","code":"I10.90","certainty":"G","chronic_quote":"Arterielle Hypertonie I10.90 G (Dauerdiagnose)","quote":"Arterielle Hypertonie I10.90 G (Dauerdiagnose)"}]}"#
        var asked = 0
        var w = work(store) { system, _ in
            if system.contains("health folder") { asked += 1; return answer }
            return "{}"
        }
        w.see = { { _ in page } }
        #expect(await w.readAsPaper(f.id, row.id) == nil)
        try await w.readHealth(f.id)
        #expect(asked == 1)
        #expect(f.entries.filter { $0.kind == .diagnosis }.count == 1)
    }

    @Test func healthReadSkipsLookedPictureKindsAndUnreadCountSkipsThemToo() async throws {
        let store = try Store.temporary(), f = folder(store, "Your health", kind: Folder.healthKind)
        let label = try newPicture(store, f)
        let thing = try newPicture(store, f)
        let unsure = try newPicture(store, f)
        let added = try newPicture(store, f, added: true)
        let page = "Praxis Dr. Beispiel\nKöln, 03.11.2026\nDiagnosen:\nArterielle Hypertonie I10.90 G (Dauerdiagnose)"
        let answer = #"{"letter_date":"2026-11-03","date_quote":"Köln, 03.11.2026","diagnoses":[{"words":"Arterielle Hypertonie","translation":"High blood pressure","code":"I10.90","certainty":"G","chronic_quote":"Arterielle Hypertonie I10.90 G (Dauerdiagnose)","quote":"Arterielle Hypertonie I10.90 G (Dauerdiagnose)"}]}"#
        f.mails = f.mails.map { m in
            var o = m
            if o.id == label.id { o.text = page; o.reader = .server; o.photoKind = PhotoLook.label; o.shows = "A medicine box."; o.lookedAt = .now; o.filed = .now; o.read = true; o.readAt = .now }
            if o.id == thing.id { o.text = page; o.reader = .server; o.photoKind = PhotoLook.thing; o.shows = "A chair."; o.lookedAt = .now; o.filed = .now; o.read = true; o.readAt = .now }
            if o.id == unsure.id { o.text = page; o.reader = .server; o.photoKind = PhotoLook.unsure; o.shows = "A blurry photo."; o.lookedAt = .now; o.filed = .now; o.read = true; o.readAt = .now }
            if o.id == added.id { o.text = page; o.reader = .server; o.lookedAt = nil; o.filed = .now; o.read = true; o.readAt = .now }
            return o
        }
        try store.context.save()
        var asked = 0
        let w = work(store) { system, _ in
            if system.contains("health") || system.contains("paper from a person") { asked += 1; return answer }
            return "{}"
        }
        try await w.readHealth(f.id)
        #expect(asked == 1)
        let entries = f.entries
        #expect(!entries.isEmpty && entries.allSatisfy { $0.mail == added.id })
        #expect(HealthBring.unreadPaperIds(f.mails.filter(\.isPaper), told: []) == [added.id])
    }

    @Test func readItAgainDoesNotOverwriteARowTakenOutDuringTheLook() async throws {
        let store = try Store.temporary(), f = folder(store)
        let row = try oldPicture(store, f, text: "Old words")
        let gate = Gate()
        var w = work(store)
        w.look = { { _ in await gate.look() } }
        let task = Task { await w.again(f.id, row.id) }
        await gate.waitStarted()
        f.mails = f.mails.map { m in var o = m; if o.id == row.id { o.place = .out; o.byPerson = true }; return o }
        try store.context.save()
        await gate.release(.stated(PhotoLook.Look(kind: PhotoLook.paper, sentence: "", lines: ["New words"])))
        _ = await task.value
        let after = try #require(f.mails.first { $0.id == row.id })
        #expect(after.place == .out && after.text == "Old words")
    }

    @Test func noDecisionModelAsksTheSmallChatModelWithTheWordQuestion() async throws {
        let s = try StandIn(models: StandIn.models)
        s.add(.words("yes"))
        let app = AppModel(store: try Store.temporary(), defaults: UserDefaults(suiteName: "picture-\(UUID().uuidString)")!, secrets: Secrets(saved: false))
        try app.connect(url: s.url, key: "", list: try #require(ModelList.parse(Data(StandIn.models.utf8), url: s.url)), chatModel: "auto")
        #expect(await app.pictureDocument("Dear customer, your claim is open.") == true)
        #expect(s.chats.last?.body.contains("Do these words come from a printed document") == true)
        s.add(.words("maybe"))
        #expect(await app.pictureDocument("Chair leg table wood broken") == false)
        s.add(.json(500, "{}"))
        #expect(await app.pictureDocument("Chair leg table wood broken") == nil)
    }

    @Test func twoMailsWithDifferentFilesOfOneNameEachRestByTheirUniqueFile() async throws {
        let store = try Store.temporary(), f = folder(store)
        let first = try newPicture(store, f, at: Date(timeIntervalSince1970: 2), sender: "first@example.test")
        let second = try newPicture(store, f, at: Date(timeIntervalSince1970: 1), sender: "second@example.test")
        let looks = Looks()
        var w = work(store)
        w.look = { { _ in looks.next { n in n == 1 ? .refused(400) : .stated(PhotoLook.Look(kind: PhotoLook.thing, sentence: "A chair.", lines: [])) } } }
        _ = try await w.keepPapers(f.id)
        #expect(looks.count == 2)
        let firstAfter = try #require(f.mails.first { $0.id == first.id })
        let secondAfter = try #require(f.mails.first { $0.id == second.id })
        #expect(firstAfter.filed == nil && firstAfter.photoKind.isEmpty)
        #expect(secondAfter.photoKind == PhotoLook.thing)
        let firstFile = try #require(first.file), secondFile = try #require(second.file)
        #expect(firstFile.name != secondFile.name && firstAfter.subject == secondAfter.subject)
        #expect(f.told.pictureRests[firstFile.name] != nil && f.told.pictureRests[secondFile.name] == nil)
    }

    @Test func openingAHealthFolderTwiceSkipsARefusedPictureAndLookNowEndsTheRest() async throws {
        let store = try Store.temporary(), f = folder(store, "Health", kind: Folder.healthKind)
        let row = try newPicture(store, f, at: Date(timeIntervalSince1970: 1))
        let looks = Looks()
        var w = work(store)
        w.look = { { _ in looks.next { _ in .refused(400) } } }
        #expect(await w.readOnePaper(f.id, paperId: row.id) == false)
        #expect(looks.count == 1)
        let name = try #require(row.file?.name)
        #expect(f.told.pictureRests[name] != nil)
        #expect(await w.readOnePaper(f.id, paperId: row.id) == false)
        #expect(looks.count == 1)
        let app = AppModel(store: store, defaults: UserDefaults(suiteName: "picture-\(UUID().uuidString)")!, secrets: Secrets(saved: false))
        let desk = FolderDesk(app)
        f.state = .closed
        try store.context.save()
        await desk.look(f.id, asked: true).value
        #expect(f.told.pictureRests[name] == nil)
        f.state = .kept
        try store.context.save()
        let more = Looks()
        var back = work(store)
        back.look = { { _ in more.next { _ in .stated(PhotoLook.Look(kind: PhotoLook.thing, sentence: "A chair.", lines: [])) } } }
        _ = await back.readOnePaper(f.id, paperId: row.id)
        #expect(more.count == 1)
        #expect(f.mails.first { $0.id == row.id }?.photoKind == PhotoLook.thing)
    }

    @Test func openingAHealthFolderDoesNotLookAtAnOldPaperWithoutWords() async throws {
        let store = try Store.temporary(), f = folder(store, "Health", kind: Folder.healthKind)
        let row = try newPicture(store, f, at: Date(timeIntervalSince1970: 1))
        var old = row
        old.text = ""; old.reader = .server; old.filed = Date(timeIntervalSince1970: 5); old.read = true; old.readAt = Date(timeIntervalSince1970: 5)
        old.photoKind = ""; old.shows = ""; old.lookedAt = nil
        f.mails = f.mails.map { $0.id == row.id ? old : $0 }
        try store.context.save()
        let looks = Looks()
        var w = work(store)
        w.look = { { _ in looks.next { _ in .stated(PhotoLook.Look(kind: PhotoLook.thing, sentence: "A chair.", lines: [])) } } }
        _ = await w.readOnePaper(f.id, paperId: row.id)
        #expect(looks.count == 0)
        #expect(f.mails.first { $0.id == row.id } == old)
    }

    @Test func aSamePassCopyStaysEmptyAndReadItAsAPaperReadsOnce() async throws {
        let store = try Store.temporary(), f = folder(store)
        let first = try newPicture(store, f, at: Date(timeIntervalSince1970: 2), sender: "first@example.test")
        let copy = try twin(store, f, of: first, at: Date(timeIntervalSince1970: 1))
        let calls = Calls()
        var w = work(store) { system, _ in
            if system.hasPrefix("You read mails for a folder") {
                return #"{"entries":[{"mail":"1","kind":"event","words":"The claim is open","quote":"your claim KL-4471902 is open."}]}"#
            }
            return "{}"
        }
        w.look = { { _ in .stated(PhotoLook.Look(kind: PhotoLook.unsure, sentence: "A blurry receipt.", lines: [])) } }
        w.see = { { _ in calls.add(); return "Dear customer, your claim KL-4471902 is open." } }
        _ = try await w.keepPapers(f.id)
        #expect(f.mails.first { $0.id == first.id }?.photoKind == PhotoLook.unsure)
        let copyAfterLook = try #require(f.mails.first { $0.id == copy.id })
        #expect(copyAfterLook.photoKind.isEmpty && copyAfterLook.shows.isEmpty && copyAfterLook.text.isEmpty)
        let t1 = Task { await w.readAsPaper(f.id, first.id) }
        let t2 = Task { await w.readAsPaper(f.id, first.id) }
        let r1 = await t1.value, r2 = await t2.value
        #expect(r1 == nil && r2 == nil)
        #expect(calls.count == 1)
        let tapped = try #require(f.mails.first { $0.id == first.id })
        let kept = try #require(f.mails.first { $0.id == copy.id })
        #expect(tapped.photoKind == PhotoLook.paper && tapped.text.contains("Dear customer"))
        #expect(kept.photoKind.isEmpty && kept.shows.isEmpty && kept.text.isEmpty)
        #expect(!tapped.read && tapped.readAt == nil)
        #expect(kept.read && kept.readAt != nil)
        #expect(tapped.termsAt.timeIntervalSince1970 <= 0 && kept.termsAt.timeIntervalSince1970 <= 0)
        let again = await w.readAsPaper(f.id, first.id)
        #expect(again == nil && calls.count == 1)
        try await w.read(f.id)
        #expect(f.entries.filter { $0.kind == .event && $0.words == "The claim is open" }.count == 1)
    }

    @Test func m1ReadItAgainOnACopyLeavesUnreadRowUnreadAndRechecksEveryEntryOfTheFile() async throws {
        let store = try Store.temporary(), f = folder(store)
        let first = try newPicture(store, f, at: Date(timeIntervalSince1970: 2), sender: "first@example.test")
        let copy = try twin(store, f, of: first, at: Date(timeIntervalSince1970: 1))
        let file = try #require(first.file)
        f.mails = f.mails.map { m in
            guard m.id == first.id else { return m }
            var o = m; o.text = "Old claim is open."; o.reader = .server; o.filed = Date(timeIntervalSince1970: 5)
            o.read = false; o.readAt = nil; o.photoKind = PhotoLook.paper; o.lookedAt = Date(timeIntervalSince1970: 5)
            return o
        }
        f.entries += [
            FolderEntry(id: 101, kind: .event, words: "Old event", quote: "Old claim is open.", mail: first.id, at: Date(timeIntervalSince1970: 5)),
            FolderEntry(id: 102, kind: .event, words: "Old copy event", quote: "Old claim is open.", mail: copy.id, at: Date(timeIntervalSince1970: 1000)),
        ]
        try store.context.save()
        var w = work(store)
        w.see = { { _ in "New paper words." } }
        // The menu gives the newer copy; the action still runs on the speaker row.
        _ = await w.again(f.id, copy.id)
        let speaker = try #require(f.mails.first { $0.id == first.id })
        let kept = try #require(f.mails.first { $0.id == copy.id })
        #expect(speaker.text == "New paper words.")
        #expect(!speaker.read && speaker.readAt == nil)
        #expect(speaker.termsAt.timeIntervalSince1970 <= 0)
        #expect(kept.text.isEmpty && kept.photoKind.isEmpty)
        #expect(kept.filed == Date(timeIntervalSince1970: 5) || kept.filed != nil)
        #expect(f.entries.first { $0.id == 101 }?.doubt == .compare)
        #expect(f.entries.first { $0.id == 102 }?.doubt == .compare)
        _ = file
    }

    @Test func aCopyKeptWhenTheFirstMailIsTakenOutStillShowsItsWords() async throws {
        let store = try Store.temporary(), f = folder(store)
        let first = try newPicture(store, f, at: Date(timeIntervalSince1970: 2), sender: "first@example.test")
        let copy = try twin(store, f, of: first, at: Date(timeIntervalSince1970: 1))
        var w = work(store)
        w.look = { { _ in .stated(PhotoLook.Look(kind: PhotoLook.paper, sentence: "", lines: ["Dear customer,", "your claim KL-4471902 is open."])) } }
        _ = try await w.keepPapers(f.id)
        #expect(f.mails.first { $0.id == first.id }?.text.contains("Dear customer") == true)
        #expect(f.mails.first { $0.id == copy.id }?.text.isEmpty == true)
        let parent = try #require(first.part)
        let old = w.decide(f, parent, belongs: false)
        let kept = try #require(f.mails.first { $0.id == copy.id })
        #expect(kept.place == .inside && kept.text.contains("Dear customer"))
        #expect(FolderState(f.mails, f.entries, zone: TimeZone(identifier: "UTC")!).papers.contains { $0.id == copy.id })
        await w.undo(f, mails: old)
        let back = try #require(f.mails.first { $0.id == first.id })
        let copyBack = try #require(f.mails.first { $0.id == copy.id })
        #expect(back.place == .inside && back.text.contains("Dear customer"))
        #expect(copyBack.text.isEmpty && copyBack.photoKind.isEmpty && copyBack.lookedAt == nil)
    }

    @Test func readItAgainWritesTheLookToTheSpeakerRowOnly() async throws {
        let store = try Store.temporary(), f = folder(store)
        let first = try newPicture(store, f, at: Date(timeIntervalSince1970: 2), sender: "first@example.test")
        let copy = try twin(store, f, of: first, at: Date(timeIntervalSince1970: 1))
        var old = try #require(f.mails.first { $0.id == first.id })
        old.text = "Old words"; old.reader = .server; old.filed = Date(timeIntervalSince1970: 5); old.read = true; old.readAt = Date(timeIntervalSince1970: 5)
        old.photoKind = PhotoLook.paper; old.lookedAt = Date(timeIntervalSince1970: 5)
        f.mails = f.mails.map { $0.id == first.id ? old : $0 }
        try store.context.save()
        var w = work(store)
        w.see = { { _ in "New words of the paper." } }
        _ = await w.again(f.id, first.id)
        #expect(f.mails.first { $0.id == first.id }?.text == "New words of the paper.")
        #expect(f.mails.first { $0.id == copy.id }?.text == "")
        #expect(f.mails.first { $0.id == copy.id }?.photoKind == "")
    }

    @Test func handOffMovesWordsLookReaderAndDoneMarksAndUndoPutsBothBack() async throws {
        let store = try Store.temporary(), f = folder(store)
        let first = try newPicture(store, f, at: Date(timeIntervalSince1970: 2), sender: "first@example.test")
        let copy = try twin(store, f, of: first, at: Date(timeIntervalSince1970: 1))
        let parent = try #require(first.part)
        f.mails = f.mails.map { m in
            guard m.id == first.id else { return m }
            var o = m; o.text = "The letter words."; o.reader = .server; o.title = "Claim letter"
            o.filed = Date(timeIntervalSince1970: 50); o.read = true; o.readAt = Date(timeIntervalSince1970: 60); o.termsAt = Date(timeIntervalSince1970: 70)
            o.photoKind = PhotoLook.paper; o.shows = "A claim letter."; o.lookedAt = Date(timeIntervalSince1970: 80)
            return o
        }
        try store.context.save()
        let before = f.mails
        var w = work(store)
        let old = w.decide(f, parent, belongs: false)
        let leaving = try #require(f.mails.first { $0.id == first.id })
        let kept = try #require(f.mails.first { $0.id == copy.id })
        #expect(leaving.text.isEmpty && leaving.photoKind.isEmpty && leaving.shows.isEmpty && leaving.lookedAt == nil)
        #expect(leaving.filed == Date(timeIntervalSince1970: 50) && leaving.readAt == Date(timeIntervalSince1970: 60) && leaving.termsAt == Date(timeIntervalSince1970: 70))
        #expect(kept.text == "The letter words." && kept.title == "Claim letter" && kept.photoKind == PhotoLook.paper && kept.shows == "A claim letter.")
        #expect(kept.reader == .server && kept.lookedAt == Date(timeIntervalSince1970: 80))
        #expect(kept.filed == Date(timeIntervalSince1970: 50) && kept.readAt == Date(timeIntervalSince1970: 60) && kept.termsAt == Date(timeIntervalSince1970: 70))
        let looks = Calls()
        w.look = { { _ in looks.add(); return .stated(PhotoLook.Look(kind: PhotoLook.thing, sentence: "A chair.", lines: [])) } }
        _ = try await w.keepPapers(f.id)
        #expect(looks.count == 0, "the taken-out row is not looked at again")
        #expect(FolderPapers.speaker(try #require(f.mails.first { $0.id == copy.id }), f.mails).id == copy.id, "the copy that stayed is the speaker")
        await w.undo(f, mails: old)
        #expect(f.mails.first { $0.id == first.id } == before.first { $0.id == first.id })
        #expect(f.mails.first { $0.id == copy.id } == before.first { $0.id == copy.id })
    }

    @Test func handOffOfAPaperWithUnreadFactsLeavesItsCopyUnreadSoFactsCome() async throws {
        let store = try Store.temporary(), f = folder(store)
        let first = try newPicture(store, f, at: Date(timeIntervalSince1970: 2), sender: "first@example.test")
        let copy = try twin(store, f, of: first, at: Date(timeIntervalSince1970: 1))
        let parent = try #require(first.part)
        f.mails = f.mails.map { m in
            guard m.id == first.id else { return m }
            var o = m
            o.text = "Dear customer, your claim KL-4471902 is open."; o.reader = .server; o.title = "Claim letter"
            o.filed = Date(timeIntervalSince1970: 50); o.read = false; o.readAt = nil; o.termsAt = .distantPast
            o.photoKind = PhotoLook.paper; o.shows = "A claim letter."; o.lookedAt = Date(timeIntervalSince1970: 80)
            return o
        }
        try store.context.save()
        var w = work(store) { system, _ in
            if system.hasPrefix("You read mails for a folder") {
                return #"{"entries":[{"mail":"1","kind":"event","words":"The claim is open","quote":"your claim KL-4471902 is open."}]}"#
            }
            return "{}"
        }
        _ = w.decide(f, parent, belongs: false)
        let kept = try #require(f.mails.first { $0.id == copy.id })
        #expect(kept.text == "Dear customer, your claim KL-4471902 is open.")
        #expect(kept.readAt == nil && !kept.read)
        try await w.read(f.id)
        #expect(f.entries.contains { $0.mail == copy.id && $0.words == "The claim is open" })
    }
}
