import Foundation
import SQLite3
import SwiftData
import Testing
import UIKit
@testable import Caboose

@MainActor @Suite struct WaitingFlowTests {
    private func makeApp() throws -> (AppModel, UserDefaults) {
        let store = try Store.temporary()
        let defaults = UserDefaults(suiteName: "waiting-flow-\(UUID().uuidString)")!
        let app = AppModel(store: store, defaults: defaults, secrets: Secrets(saved: false))
        return (app, defaults)
    }

    private func png() throws -> Data {
        try #require(Data(base64Encoded: "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII="))
    }

    private func jpeg() throws -> Data {
        let image = UIGraphicsImageRenderer(size: CGSize(width: 80, height: 80)).image { ctx in
            UIColor.systemBlue.setFill()
            ctx.fill(CGRect(x: 0, y: 0, width: 80, height: 80))
        }
        return try #require(image.jpegData(compressionQuality: 0.9))
    }

    private func receipt(_ app: AppModel, _ data: Data, text: String) async throws -> Folder {
        let wait = app.shop.waiting
        wait.reachable = { false }
        wait.read = nil
        let kept = try await app.shop.addReceipt([data], how: .shared, name: "receipt.jpg")
        await wait.resume()
        let folder = try #require(app.store.folder(kept.folder.id))
        if !text.isEmpty {
            folder.mails = folder.mails.map { m in
                var m = m
                if m.isPaper { m.text = text }
                return m
            }
            try? app.store.context.save()
        }
        return folder
    }

    @Test func theWaitingJobIdIsPermitted() {
        let ids = (Bundle.main.object(forInfoDictionaryKey: "BGTaskSchedulerPermittedIdentifiers") as? [String]) ?? []
        #expect(ids.contains(ShopWait.wakeId), "the waiting background task id is in the app's Info.plist")
        #expect(ShopWait.wakeId.hasSuffix(".waiting"))
    }

    @Test func addingAReceiptStartsAReading() async throws {
        let (app, _) = try makeApp()
        let wait = app.shop.waiting
        wait.reachable = { true }
        let entered = AsyncStream<Void>.makeStream()
        wait.read = { _ in
            entered.continuation.yield()
            return .noUse
        }
        _ = try await app.shop.addReceipt([try png()], how: .shared, name: "receipt.png")
        let got = await withTaskGroup(of: Bool.self) { group in
            group.addTask {
                var iterator = entered.stream.makeAsyncIterator()
                return await iterator.next() != nil
            }
            group.addTask {
                try? await Task.sleep(for: .seconds(2))
                return false
            }
            let first = await group.next() ?? false
            group.cancelAll()
            return first
        }
        #expect(got, "adding a receipt starts the waiting round without another event")
        entered.continuation.finish()
    }

    @Test func twoRoundsWriteAReceiptOnlyOnce() async throws {
        let (app, _) = try makeApp()
        let wait = app.shop.waiting
        wait.reachable = { false }
        wait.read = { _ in .noUse }
        let kept = try await app.shop.addReceipt([try png()], how: .shared, name: "receipt.png")
        let folder = try #require(app.store.folder(kept.folder.id))
        var active = 0, most = 0, writes = 0
        wait.reachable = { true }
        wait.read = { _ in
            active += 1
            most = max(most, active)
            for _ in 0..<5 { await Task.yield() }
            active -= 1
            return .done { writes += 1 }
        }
        async let first = wait.resume()
        async let second = wait.resume()
        _ = await (first, second)
        #expect(most == 1, "two rounds never read one item at the same time")
        #expect(writes == 1, "one receipt is written once")
        #expect(app.store.shopWaiting(for: folder.id) == nil)
    }

    @Test func takingOutDuringAReadWritesNothingAndUndoDoesNotDoubleIt() async throws {
        let (app, _) = try makeApp()
        let wait = app.shop.waiting
        let folder = try await receipt(app, try png(), text: "Voltwerk GmbH\nInvoice VW-418833\nDesk lamp, 1 x 24.90 EUR\nTotal 24.90 EUR\n")
        let entered = AsyncStream<Void>.makeStream()
        let release = AsyncStream<Void>.makeStream()
        app.folders.shortAsk = { _, _ in
            entered.continuation.yield()
            var it = release.stream.makeAsyncIterator()
            _ = await it.next()
            return #"{"shop":"Voltwerk","day":"","order":"VW-418833","received":false,"items":[{"name":"Desk lamp","qty":1,"amount":"24.90 EUR"}],"total":"24.90 EUR","method":""}"#
        }
        wait.reachable = { true }
        let run = Task { await wait.resume() }
        var ei = entered.stream.makeAsyncIterator()
        _ = await ei.next()
        let undo = app.shop.takeOutWaiting(folder)
        #expect(undo != nil)
        undo?()
        wait.reachable = { false }
        release.continuation.yield()
        release.continuation.finish()
        await run.value
        let target = app.store.folder(folder.id)
        #expect(target?.entries.isEmpty == true, "the old read does not write after Take it out and Undo")
        let restored = try #require(app.store.shopWaiting(for: folder.id))
        #expect(restored.failures == 0, "Undo does not carry the counted try")
        #expect((restored.nextAt ?? .distantFuture) <= .now, "and it can be tried at once")
    }

    @Test func openingAWaitingReceiptDoesNotReadItTwice() async throws {
        let (app, _) = try makeApp()
        let folder = try await receipt(app, try png(), text: "Voltwerk GmbH\nInvoice\nDesk lamp, 1 x 24.90 EUR\nTotal 24.90 EUR\n")
        let work = FolderWork(store: app.store, mail: app.mail.desk, model: { FolderModel(room: 4_000) { _, _ in
            #"{"shop":"Voltwerk","received":false,"items":[{"name":"Desk lamp","qty":1,"amount":"24.90 EUR"}],"total":"24.90 EUR"}"#
        } }, language: "English")
        try await work.read(folder.id)
        #expect(folder.entries.isEmpty, "the waiting list is the only reader of a receipt that waits")
        #expect(app.store.shopWaiting(for: folder.id) != nil)
    }

    @Test func aWaitingReceiptLookedAsALabelGivesNoFactsAndIsMarkedRead() async throws {
        let (app, _) = try makeApp()
        let folder = try await receipt(app, try png(), text: "Voltwerk GmbH\nTotal 24.90 EUR\n")
        folder.mails = folder.mails.map { m in
            guard m.isPaper else { return m }
            var o = m; o.photoKind = PhotoLook.label; o.shows = "A sticker."; o.lookedAt = .now; o.filed = .now; o.read = false; o.readAt = nil
            return o
        }
        try app.store.context.save()
        var asked = 0
        app.folders.shortAsk = { system, _ in
            if system == ReceiptRead.system { asked += 1 }
            return #"{"shop":"Voltwerk","day":"2026-12-18","order":"","received":false,"items":[],"total":"24.90 EUR","method":""}"#
        }
        let wait = app.shop.waiting
        wait.reachable = { true }
        await wait.resume()
        #expect(asked == 0)
        #expect(folder.entries.isEmpty)
        #expect(folder.mails.first { $0.isPaper }?.read == true)
        #expect(app.store.shopWaiting(for: folder.id) == nil)
    }

    @Test func aNewerStickerPaperInAWaitingReceiptDoesNotTakeItsPlace() async throws {
        let (app, _) = try makeApp()
        let folder = try await receipt(app, try png(), text: "Kornhaus GmbH\nReceipt\nDesk lamp, 1 x 24.90 EUR\nTotal 24.90 EUR\n")
        let at = Date.now.addingTimeInterval(60)
        var parent = FolderMail()
        parent.id = folder.numbered(); parent.place = .inside; parent.read = true; parent.readAt = at; parent.filed = at
        parent.sender = "office@example.test"; parent.name = "Office"; parent.subject = "Sticker"; parent.at = at
        parent.text = "Here is a sticker."
        var sticker = FolderPapers.of(parent, "sticker.jpg", nil, nil, now: at); sticker.id = folder.numbered()
        sticker.text = "SN-44017"; sticker.reader = .server; sticker.photoKind = PhotoLook.label; sticker.shows = "A sticker."
        sticker.lookedAt = at; sticker.filed = at; sticker.read = false; sticker.readAt = nil
        folder.mails = folder.mails + [parent, sticker]
        try app.store.context.save()
        var asked = 0
        app.folders.shortAsk = { system, _ in
            if system == ReceiptRead.system { asked += 1 }
            return #"{"shop":"Kornhaus","day":"2026-12-18","order":"","received":true,"items":[{"name":"Desk lamp","qty":1,"amount":"24.90 EUR"}],"total":"24.90 EUR","method":""}"#
        }
        let wait = app.shop.waiting
        wait.reachable = { true }
        await wait.resume()
        #expect(asked == 1)
        #expect(folder.entries.contains { $0.kind == .item && $0.words == "Desk lamp" })
        #expect(app.store.shopWaiting(for: folder.id) == nil)
    }

    @Test func aReceiptWithOnlyAShopStopsWaiting() async throws {
        let (app, _) = try makeApp()
        let wait = app.shop.waiting
        let folder = try await receipt(app, try png(), text: "Voltwerk GmbH\nInvoice\n")
        app.folders.shortAsk = { _, _ in #"{"shop":"Voltwerk","day":"","order":"","received":false,"items":[],"total":"","method":""}"# }
        wait.reachable = { true }
        await wait.resume()
        #expect(app.store.shopWaiting(for: folder.id) == nil, "a paper that gives only a shop stops waiting")
        #expect(folder.entries.isEmpty, "a paper with only a shop has no entries")
        let page = try #require(app.store.shopPage(for: folder.id))
        let summary = OrderSummary.build(folder: folder, page: page, state: FolderState(folder.mails, folder.entries), waiting: app.store.shopWaiting(for: folder.id) != nil)
        #expect(!summary.waiting && summary.rowStep != "Waits to be read")
        #expect(app.shop.takeOutWaiting(folder) == nil)
    }

    @Test func aReceiptWithoutAShopNameGetsTheReceiptFallback() async throws {
        let (app, _) = try makeApp()
        let wait = app.shop.waiting
        let folder = try await receipt(app, try png(), text: "Invoice\nDesk lamp, 1 x 24.90 EUR\nTotal 24.90 EUR\n")
        app.folders.shortAsk = { _, _ in #"{"shop":"","day":"","order":"","received":false,"items":[{"name":"Desk lamp","qty":1,"amount":"24.90 EUR"}],"total":"24.90 EUR","method":""}"# }
        wait.reachable = { true }
        await wait.resume()
        #expect(folder.shown == "Receipt: Desk lamp")
    }

    @Test func aReceiptJoinsAKnownOrderByItsNumber() async throws {
        let (app, _) = try makeApp()
        let wait = app.shop.waiting
        let shopping = app.shop.openOrCreateShopping()
        let order = app.shop.createOrderFolder(shoppingId: shopping.id, shopName: "Voltwerk", shopDomain: "voltwerk.example", orderNumber: "VW-418833", firstItem: "Desk lamp", mails: [], entries: [], foundAt: nil)
        let folder = try await receipt(app, try png(), text: "Voltwerk GmbH\nInvoice VW-418833\nDesk lamp, 1 x 24.90 EUR\nTotal 24.90 EUR\n")
        app.folders.shortAsk = { _, _ in #"{"shop":"Voltwerk","day":"","order":"VW-418833","received":false,"items":[{"name":"Desk lamp","qty":1,"amount":"24.90 EUR"}],"total":"24.90 EUR","method":""}"# }
        wait.reachable = { true }
        await wait.resume()
        #expect(folder.state == .removed)
        #expect(order.entries.contains { $0.kind == .item && $0.words == "Desk lamp" })
        #expect(app.store.shopWaiting(for: folder.id) == nil)
    }

    @Test func theSamePhotoTwiceAfterItWasReadIsOneReceipt() async throws {
        let (app, _) = try makeApp()
        let wait = app.shop.waiting
        let photo = try jpeg()
        let folder = try await receipt(app, photo, text: "Voltwerk GmbH\nInvoice\nDesk lamp, 1 x 24.90 EUR\nTotal 24.90 EUR\n")
        app.folders.shortAsk = { _, _ in #"{"shop":"Voltwerk","day":"","order":"","received":false,"items":[{"name":"Desk lamp","qty":1,"amount":"24.90 EUR"}],"total":"24.90 EUR","method":""}"# }
        wait.reachable = { true }
        await wait.resume()
        #expect(app.store.shopWaiting(for: folder.id) == nil)
        #expect(!folder.entries.isEmpty)
        let again = try await app.shop.addReceipt([photo], how: .shared, name: "receipt.jpg")
        #expect(again.existed && again.folder.id == folder.id, "the same photo after reading is one receipt")
        let shopping = app.shop.openOrCreateShopping()
        #expect(app.store.orderPages(parent: shopping.id).count == 1)
    }

    @Test func theAwayLadderIsNotResetByABackgroundRun() async throws {
        let (app, defaults) = try makeApp()
        let f = Folder(name: "Receipt", at: .now)
        f.state = .kept
        app.store.context.insert(f)
        app.store.context.insert(ShopWaitItem(kind: "receipt", folderId: f.id, key: "k", since: .now, failures: 0, nextAt: .now.addingTimeInterval(-1)))
        try app.store.context.save()
        let wait = ShopWait(app)
        wait.reachable = { false }
        wait.read = { _ in .noUse }
        await wait.serve()
        let first = defaults.integer(forKey: "shop.waiting.away")
        await wait.serve()
        let second = defaults.integer(forKey: "shop.waiting.away")
        #expect(first == 1)
        #expect(second == 2, "a background run does not reset the away ladder")
    }

    @Test func aFailureIsCountedBeforeTheReadStarts() async throws {
        let (app, _) = try makeApp()
        let f = Folder(name: "Receipt", at: .now)
        f.state = .kept
        app.store.context.insert(f)
        let item = ShopWaitItem(kind: "receipt", folderId: f.id, key: "k", since: .now, failures: 0, nextAt: .now)
        app.store.context.insert(item)
        try app.store.context.save()
        let wait = ShopWait(app)
        let now = Date.now.addingTimeInterval(1)
        var seenDuring = -1
        wait.reachable = { true }
        wait.read = { it in
            seenDuring = it.failures
            return .noUse
        }
        await wait.runDue(now: now)
        #expect(seenDuring == 1, "the try counts before the model is asked, so a killed read counts too")
        #expect(item.failures == 1)
    }

    @Test func aKillDuringAddingIsRepairedAtStart() async throws {
        let (app, _) = try makeApp()
        let shopping = app.shop.openOrCreateShopping()
        let empty = Folder(name: "Receipt", at: .now)
        empty.state = .kept
        app.store.context.insert(empty)
        app.store.number(empty)
        app.store.context.insert(ShopPage(folderId: empty.id, role: "order", parentId: shopping.id))
        let half = Folder(name: "Receipt", at: .now)
        half.state = .kept
        app.store.context.insert(half)
        app.store.number(half)
        app.store.context.insert(ShopPage(folderId: half.id, role: "order", parentId: shopping.id))
        let paper = FolderPapers.added(.shared, "receipt.png", PaperFile(name: "receipt.png", kind: "image/png", size: 68), now: .now)
        half.mails = [paper]
        app.store.context.insert(ShopWaitItem(kind: "mail", folderId: shopping.id, key: "not-a-mail", since: .now, failures: 0, nextAt: .now.addingTimeInterval(86_400)))
        try app.store.context.save()
        app.shop.waiting.reachable = { false }
        await app.shop.waiting.resume()
        #expect(empty.state == .removed, "an empty receipt row from a kill before the file is removed")
        #expect(app.store.shopWaiting(for: half.id) != nil, "a kept file without its waiting entry gets one")
    }

    @Test func aServerLostDuringThePictureStepIsNotAFailure() async throws {
        let (app, _) = try makeApp()
        let folder = try await receipt(app, try png(), text: "")
        let paper = try #require(folder.mails.first { $0.isPaper })
        folder.mails = folder.mails.map { m in
            guard m.id == paper.id else { return m }
            var copy = m
            copy.file = nil
            return copy
        }
        try app.store.context.save()
        let item = try #require(app.store.shopWaiting(for: folder.id))
        let oldNext = item.nextAt
        let wait = app.shop.waiting
        var checks = 0
        wait.reachable = {
            checks += 1
            return checks == 1
        }
        await wait.runDue(now: .now.addingTimeInterval(1))
        #expect(item.failures == 0, "a server that goes away while the picture is read is not a failure")
        #expect(item.nextAt == oldNext)
    }

    @Test func aBadMailGoesOnTheWaitingListAndTheLookIsMarkedDone() async throws {
        let (app, _) = try makeApp()
        _ = try app.mail.keep(Mailbox("me@example.test", Provider(name: "Other", imap: "i", smtp: "s")), "pw")
        let shopping = app.shop.openOrCreateShopping()
        shopping.checked = .now.addingTimeInterval(-3600)
        let box = try #require(app.mail.all.first)
        let mail = Mail(uid: 7, from: "orders@voltwerk.example", name: "Voltwerk", to: "me@example.test", subject: "Order VW-418833", date: .now.addingTimeInterval(-60), id: "<7@voltwerk.example>", unread: true, parsed: Mime.parse(Data("Subject: Order VW-418833\r\n\r\nYour order is on its way.".utf8)))
        app.shop.lookMail = { _, _ in (found: [(box, mail)], missed: []) }
        app.shop.lookAsk = { _, _ in "not json" }
        app.shop.waiting.reachable = { false }
        app.shop.waiting.read = { _ in .noUse }
        let before = shopping.checked
        await app.shop.lookForNewOrders()
        #expect(shopping.checked > before, "the look finishes and is marked done")
        let wait = app.store.allShopWaiting.first { $0.kind == ShopWaitKind.mail }
        #expect(wait != nil, "the mail that could not be read is on the small list")
        #expect(ShopMailKey.locator(wait?.key ?? "")?.messageId == "<7@voltwerk.example>")
    }

    @Test func aHandledMailIsNotReadTwice() async throws {
        let (app, _) = try makeApp()
        _ = try app.mail.keep(Mailbox("me@example.test", Provider(name: "Other", imap: "i", smtp: "s")), "pw")
        let shopping = app.shop.openOrCreateShopping()
        shopping.checked = .now.addingTimeInterval(-3600)
        let box = try #require(app.mail.all.first)
        let mail = Mail(uid: 9, from: "news@shop.example", name: "Shop", to: "me@example.test", subject: "Order update", date: .now.addingTimeInterval(-60), id: "<9@shop.example>", unread: true, parsed: Mime.parse(Data("Subject: Order update\r\n\r\nOur winter sale starts.".utf8)))
        app.shop.lookMail = { _, _ in (found: [(box, mail)], missed: []) }
        var asks = 0
        app.shop.lookAsk = { _, _ in
            asks += 1
            return #"{"kind":"none","order":"","shop":"","booking":"none"}"#
        }
        await app.shop.lookForNewOrders()
        #expect(asks == 1)
        shopping.checked = .now.addingTimeInterval(-3600)
        await app.shop.lookForNewOrders()
        #expect(asks == 1, "a handled mail stays handled in the next look")
    }

    @Test func theLookRunsWithoutNotificationPermission() async throws {
        let (app, _) = try makeApp()
        _ = try app.mail.keep(Mailbox("me@example.test", Provider(name: "Other", imap: "i", smtp: "s")), "pw")
        let shopping = app.shop.openOrCreateShopping()
        shopping.checked = .now.addingTimeInterval(-3600)
        let box = try #require(app.mail.all.first)
        let mail = Mail(uid: 11, from: "orders@shop.example", name: "Shop", to: "me@example.test", subject: "Order update", date: .now.addingTimeInterval(-60), id: "<11@shop.example>", unread: true, parsed: Mime.parse(Data("Subject: Order update\r\n\r\nOur winter sale starts.".utf8)))
        app.shop.lookMail = { _, _ in (found: [(box, mail)], missed: []) }
        var asks = 0
        app.shop.lookAsk = { _, _ in asks += 1; return #"{"kind":"none","order":"","shop":"","booking":"none"}"# }
        await app.folders.pass()
        #expect(asks == 1, "the order look does not wait for notification permission")
    }

    private func openDB(_ path: String) -> OpaquePointer {
        var db: OpaquePointer?
        #expect(sqlite3_open(path, &db) == SQLITE_OK)
        return db!
    }
    private func sql(_ db: OpaquePointer, _ text: String) -> Int32 {
        sqlite3_exec(db, text, nil, nil, nil)
    }
    private func columns(_ db: OpaquePointer, _ table: String, _ schema: String) -> [String] {
        var stmt: OpaquePointer?
        #expect(sqlite3_prepare_v2(db, "PRAGMA \(schema).table_info(`\(table)`)", -1, &stmt, nil) == SQLITE_OK)
        defer { sqlite3_finalize(stmt) }
        var out: [String] = []
        while sqlite3_step(stmt) == SQLITE_ROW {
            if let c = sqlite3_column_text(stmt, 1) { out.append(String(cString: c)) }
        }
        return out
    }
    private func entityNumber(_ db: OpaquePointer, _ name: String, _ schema: String) -> Int {
        var stmt: OpaquePointer?
        var out = 0
        if sqlite3_prepare_v2(db, "SELECT Z_ENT FROM \(schema).Z_PRIMARYKEY WHERE Z_NAME = ?", -1, &stmt, nil) == SQLITE_OK {
            sqlite3_bind_text(stmt, 1, name, -1, unsafeBitCast(-1, to: sqlite3_destructor_type.self))
            if sqlite3_step(stmt) == SQLITE_ROW { out = Int(sqlite3_column_int(stmt, 0)) }
        }
        sqlite3_finalize(stmt)
        return out
    }

    @Test func anOldStoreWithRowsMigratesAndKeepsThem() throws {
        let base = URL.temporaryDirectory.appending(path: "waiting-migrate-\(UUID().uuidString)")
        let sourceDir = base.appending(path: "source"), oldDir = base.appending(path: "old")
        defer { try? FileManager.default.removeItem(at: base) }
        try FileManager.default.createDirectory(at: sourceDir, withIntermediateDirectories: true)
        try FileManager.default.createDirectory(at: oldDir, withIntermediateDirectories: true)
        let fm = FileManager.default
        try withShippedSchema { schema in
            // The schema of the release before the waiting list and the receipt key existed.
            func strip(_ value: Any) -> Any? {
                if var dict = value as? [String: Any] {
                    let name = dict["name"] as? String
                    if name == "ShopWaitItem" || name == "receiptKey" { return nil }
                    for (key, sub) in dict {
                        if let next = strip(sub) { dict[key] = next } else { dict.removeValue(forKey: key) }
                    }
                    return dict
                }
                if let list = value as? [Any] { return list.compactMap(strip) }
                return value
            }
            let raw = try JSONEncoder().encode(schema)
            let oldJSON = try #require(strip(try JSONSerialization.jsonObject(with: raw)))
            let oldSchema = try JSONDecoder().decode(Schema.self, from: JSONSerialization.data(withJSONObject: oldJSON))
            #expect(!oldSchema.entities.contains { $0.name == "ShopWaitItem" })
            let folderId = UUID(), watchId = UUID(), fileId = UUID()
            let mailText = String(repeating: "m", count: 2_000_000)
            let entryWords = String(repeating: "e", count: 2_000_000)
            let words = Data(repeating: 7, count: 2_000_000)
            var mailData = Data(), entryData = Data(), priceData = Data()
            // A current store with real data in every column with external storage.
            do {
                let source = try shippedContainer(schema, at: sourceDir)
                let context = source.mainContext
                let folder = Folder(name: "Your shopping", at: Date(timeIntervalSince1970: 100))
                folder.id = folderId
                folder.state = .kept
                var mail = FolderMail()
                mail.id = 1
                mail.sender = "orders@voltwerk.example"
                mail.subject = "Your order"
                mail.at = Date(timeIntervalSince1970: 100)
                mail.text = mailText
                mail.place = .inside
                mail.read = true
                mail.readAt = Date(timeIntervalSince1970: 100)
                folder.mails = [mail]
                var entry = FolderEntry(kind: .event, label: "arrives", words: entryWords, quote: "Your order", mail: 1, at: Date(timeIntervalSince1970: 100))
                entry.id = 1
                folder.entries = [entry]
                mailData = folder.mailData
                entryData = folder.entryData
                context.insert(folder)
                let watch = ShopWatch(id: watchId, folderId: folderId, url: "https://shop.example/lamp", host: "shop.example", title: "Lamp")
                watch.prices = [ShopPrice(id: 1, at: Date(timeIntervalSince1970: 100), cents: 2490, deliveryCents: 490, listCents: -1, currency: "EUR", source: "page", ref: String(repeating: "r", count: 2_000_000))]
                priceData = watch.priceData
                context.insert(watch)
                let file = Attached(order: 0, name: "a.pdf", text: FileText(pages: ["words"]))
                file.id = fileId
                file.words = words
                context.insert(file)
                context.insert(ShopPage(folderId: folderId, role: "shopping"))
                try context.save()
            }
            // An empty store of the old schema, with the old model hashes.
            do {
                let config = ModelConfiguration(schema: oldSchema, url: oldDir.appending(path: "caboose.store"), cloudKitDatabase: .none)
                _ = try ModelContainer(for: oldSchema, configurations: config)
            }
            // The rows go into the old store, and so do the files its external columns point to.
            let sourceSupport = sourceDir.appending(path: ".caboose_SUPPORT/_EXTERNAL_DATA")
            let oldSupport = oldDir.appending(path: ".caboose_SUPPORT/_EXTERNAL_DATA")
            let stored = (try? fm.contentsOfDirectory(atPath: sourceSupport.path)) ?? []
            #expect(stored.count == 4, "source store wrote external storage as shipped")
            try fm.createDirectory(at: oldSupport, withIntermediateDirectories: true)
            for name in stored { try fm.copyItem(at: sourceSupport.appending(path: name), to: oldSupport.appending(path: name)) }
            let db = openDB(oldDir.appending(path: "caboose.store").path)
            #expect(sql(db, "ATTACH DATABASE '\(sourceDir.appending(path: "caboose.store").path)' AS src") == SQLITE_OK)
            for (table, entity) in [("ZFOLDER", "Folder"), ("ZSHOPWATCH", "ShopWatch"), ("ZATTACHED", "Attached"), ("ZSHOPPAGE", "ShopPage")] {
                let mainEnt = entityNumber(db, entity, "main"), srcEnt = entityNumber(db, entity, "src")
                #expect(mainEnt > 0 && srcEnt > 0)
                let oldCols = Set(columns(db, table, "main"))
                let cols = columns(db, table, "src").filter { oldCols.contains($0) }
                let picks = cols.map { $0 == "Z_ENT" ? "\(mainEnt) AS Z_ENT" : "`\($0)`" }
                #expect(sql(db, "INSERT INTO main.`\(table)` (\(cols.map { "`\($0)`" }.joined(separator: ", "))) SELECT \(picks.joined(separator: ", ")) FROM src.`\(table)`") == SQLITE_OK)
            }
            #expect(sql(db, "UPDATE main.Z_PRIMARYKEY SET Z_MAX = max(Z_MAX, COALESCE((SELECT Z_MAX FROM src.Z_PRIMARYKEY s WHERE s.Z_NAME = main.Z_PRIMARYKEY.Z_NAME), 0)) WHERE Z_NAME IN ('Folder', 'ShopWatch', 'Attached', 'ShopPage')") == SQLITE_OK)
            sqlite3_close(db)
            // Open the old store with the current schema: it migrates, keeps its rows and has the new table.
            let next = try shippedContainer(schema, at: oldDir)
            let context = next.mainContext
            let folders = (try? context.fetch(FetchDescriptor<Folder>())) ?? []
            let folder = try #require(folders.first { $0.id == folderId })
            #expect(folder.name == "Your shopping")
            #expect(folder.mailData == mailData)
            #expect(folder.entryData == entryData)
            #expect(folder.mails.first?.text == mailText)
            #expect(folder.entries.first?.words == entryWords)
            let watches = (try? context.fetch(FetchDescriptor<ShopWatch>())) ?? []
            let watch = try #require(watches.first { $0.id == watchId })
            #expect(watch.priceData == priceData)
            #expect(watch.prices.first?.ref == String(repeating: "r", count: 2_000_000))
            let files = (try? context.fetch(FetchDescriptor<Attached>())) ?? []
            let file = try #require(files.first { $0.id == fileId })
            #expect(file.words == words)
            let pages = (try? context.fetch(FetchDescriptor<ShopPage>())) ?? []
            let page = try #require(pages.first { $0.folderId == folderId })
            #expect(page.role == "shopping")
            #expect(page.receiptKey == "")
            #expect((try? context.fetch(FetchDescriptor<ShopWaitItem>()))?.isEmpty == true)
            context.insert(ShopWaitItem(kind: "receipt", folderId: folderId, key: "new", since: .now, failures: 0, nextAt: .now))
            try context.save()
            let waiting = (try? context.fetch(FetchDescriptor<ShopWaitItem>())) ?? []
            #expect(waiting.count == 1)
        }
    }

    @Test func aReceiptYesNeedsItsOwnWordsInThePaper() throws {
        let text = "Voltwerk GmbH\nInvoice\nDesk lamp, 1 x 24.90 EUR\nTotal 24.90 EUR\n"
        let bad = ReceiptRead.Answer(shop: "Voltwerk", day: "2026-12-18", received: true, receivedWords: "Goods handed over", items: [.init(name: "Desk lamp", qty: 1, amount: "24.90 EUR")], total: "24.90 EUR", method: "")
        #expect(!ReceiptRead.accept(text: text, answer: bad).entries.contains { $0.kind == .stage && $0.value == "received" })
        let goodText = text + "Goods handed over.\n"
        let good = ReceiptRead.Answer(shop: "Voltwerk", day: "2026-12-18", received: true, receivedWords: "Goods handed over", items: [.init(name: "Desk lamp", qty: 1, amount: "24.90 EUR")], total: "24.90 EUR", method: "")
        #expect(ReceiptRead.accept(text: goodText, answer: good).entries.contains { $0.kind == .stage && $0.value == "received" })
    }

    @Test func takeItOutNeverRemovesAnOrderFromMail() async throws {
        let (app, _) = try makeApp()
        let shopping = app.shop.openOrCreateShopping()
        var mail = FolderMail()
        mail.id = 1
        mail.sender = "orders@voltwerk.example"
        mail.subject = "Order VW-418833"
        mail.at = .now
        mail.text = "Your order VW-418833 is confirmed."
        mail.place = .inside
        mail.read = true
        mail.readAt = .now
        let folder = app.shop.createOrderFolder(shoppingId: shopping.id, shopName: "Voltwerk", shopDomain: "voltwerk.example", orderNumber: "VW-418833", firstItem: "Desk lamp", mails: [mail], entries: [], foundAt: .now)
        app.store.context.insert(ShopWaitItem(kind: "receipt", folderId: folder.id, key: "k", since: .now, failures: 0, nextAt: .now))
        try app.store.context.save()
        #expect(app.shop.takeOutWaiting(folder) == nil, "a row with a real mail is not removed as a waiting receipt")
        #expect(folder.state == .kept)
    }

    @Test func aRunEndedByIOSGivesTheTryBackAndAsksForTheNext() async throws {
        let (app, _) = try makeApp()
        let f = Folder(name: "Receipt", at: .now)
        f.state = .kept
        app.store.context.insert(f)
        let item = ShopWaitItem(kind: "receipt", folderId: f.id, key: "k", since: .now, failures: 0, nextAt: .now)
        app.store.context.insert(item)
        try app.store.context.save()
        let wait = ShopWait(app)
        let oldNext = item.nextAt
        var wakes: [Date?] = []
        wait.wake = { wakes.append($0) }
        wait.reachable = { true }
        let entered = AsyncStream<Void>.makeStream()
        wait.read = { _ in
            entered.continuation.yield()
            try? await Task.sleep(for: .seconds(10))
            return .noUse
        }
        wait.kick()
        var it = entered.stream.makeAsyncIterator()
        _ = await it.next()
        #expect(item.failures == 1, "the try counts before the read")
        wait.timeUp()
        await wait.serve()
        #expect(item.failures == 0, "a run ended by iOS gives the try back")
        #expect(item.nextAt == oldNext)
        #expect(wakes.contains { $0 != nil }, "a run ended by iOS always asks for the next run")
    }

    @Test func takingOutDuringAReadThatIsThenCancelledLeavesNothing() async throws {
        let (app, _) = try makeApp()
        let folder = try await receipt(app, try png(), text: "Voltwerk GmbH\nInvoice\nDesk lamp, 1 x 24.90 EUR\nTotal 24.90 EUR\n")
        let wait = app.shop.waiting
        wait.reachable = { true }
        let entered = AsyncStream<Void>.makeStream()
        wait.read = { _ in
            entered.continuation.yield()
            try? await Task.sleep(for: .seconds(10))
            return .noUse
        }
        wait.kick()
        var it = entered.stream.makeAsyncIterator()
        _ = await it.next()
        let undo = app.shop.takeOutWaiting(folder)
        #expect(undo != nil)
        wait.timeUp()
        await wait.serve()
        #expect(app.store.shopWaiting(for: folder.id) == nil, "a cancelled read does not bring back a taken-out entry")
        #expect(folder.state == .removed)
    }

    @Test func aRetryStartsWhileTheAppStaysOpen() async throws {
        let (app, _) = try makeApp()
        let f = Folder(name: "Receipt", at: .now)
        f.state = .kept
        app.store.context.insert(f)
        app.store.context.insert(ShopWaitItem(kind: "receipt", folderId: f.id, key: "k", since: .now, failures: 0, nextAt: .now.addingTimeInterval(0.1)))
        try app.store.context.save()
        let wait = ShopWait(app)
        wait.wake = { _ in }
        wait.reachable = { true }
        let readStream = AsyncStream<Void>.makeStream()
        wait.read = { _ in
            readStream.continuation.yield()
            return .done({})
        }
        wait.schedule(now: .now)
        let called = await withTaskGroup(of: Bool.self) { group in
            group.addTask {
                var iterator = readStream.stream.makeAsyncIterator()
                return await iterator.next() != nil
            }
            group.addTask {
                try? await Task.sleep(for: .seconds(2))
                return false
            }
            let first = await group.next() ?? false
            group.cancelAll()
            return first
        }
        #expect(called, "a retry starts while the app stays open")
        readStream.continuation.finish()
    }

    @Test func addingAReceiptIsNotRemovedByARepair() async throws {
        let (app, _) = try makeApp()
        let shopping = app.shop.openOrCreateShopping()
        let jpg = try jpeg()
        enum AddOutcome: Sendable { case kept(UUID), failed(String) }
        let outcomes = AsyncStream<AddOutcome>.makeStream()
        let keeping = Task { @MainActor in
            do {
                let kept = try await app.shop.addReceipt([jpg], how: .shared, name: "receipt.jpg")
                outcomes.continuation.yield(.kept(kept.folder.id))
            } catch {
                outcomes.continuation.yield(.failed("\(error)"))
            }
            outcomes.continuation.finish()
        }
        var seen = false
        for _ in 0..<500 {
            if app.store.orderPages(parent: shopping.id).contains(where: { !$0.1.receiptKey.isEmpty }) { seen = true; break }
            await Task.yield()
        }
        #expect(seen, "the receipt row is there while the file is kept")
        app.shop.repairWaitingReceipts()
        var iterator = outcomes.stream.makeAsyncIterator()
        let outcome = await iterator.next()
        _ = await keeping.value
        switch outcome {
        case .failed(let error):
            Issue.record("adding a receipt while repair runs keeps it: \(error)")
        case .kept(let id):
            #expect(app.store.folder(id)?.state == .kept)
            #expect(app.store.shopWaiting(for: id) != nil, "the waiting entry is there")
        case nil:
            Issue.record("adding a receipt did not finish")
        }
    }

    @Test func aFullPhoneSaysNothingWasKept() async throws {
        let (app, _) = try makeApp()
        let blocked = FolderFiles.folder(app.store)
        try FileManager.default.createDirectory(at: blocked.deletingLastPathComponent(), withIntermediateDirectories: true)
        try Data([1]).write(to: blocked)
        do {
            _ = try await app.shop.addReceipt([try png()], how: .shared, name: "receipt.png")
            Issue.record("the file was kept on a full phone")
        } catch {
            #expect((error as? ToolFault)?.errorDescription == "Nothing was kept. Make some room, then add it again.")
        }
    }

    @Test func anOrderLeftUntickedInFindThemIsNotAddedByALook() async throws {
        let (app, _) = try makeApp()
        _ = try app.mail.keep(Mailbox("me@example.test", Provider(name: "Other", imap: "i", smtp: "s")), "pw")
        let shopping = app.shop.openOrCreateShopping()
        shopping.checked = .now.addingTimeInterval(-3600)
        let box = try #require(app.mail.all.first)
        let mail = Mail(uid: 9, from: "orders@voltwerk.example", name: "Voltwerk", to: "me@example.test", subject: "Order VW-418833", date: .now.addingTimeInterval(-60), id: "<9@voltwerk.example>", unread: true, parsed: Mime.parse(Data("Subject: Order VW-418833\r\n\r\nThank you for your order VW-418833.\r\nDesk lamp, 1 x 24.90 EUR\r\nTotal 24.90 EUR".utf8)))
        let fm = ShopDesk.folderMail(box, mail)
        let order = ShopDesk.FoundOrder(id: "g", shopName: "Voltwerk", shopDomain: "voltwerk.example", number: "VW-418833", firstItem: "Desk lamp", orderedDay: Day(.now, .current), mails: [fm], entries: [], sure: true)
        app.shop.findResult = ShopDesk.FindResult(orders: [order], mailCount: 1)
        _ = app.shop.keepFoundOrders([])
        app.shop.lookMail = { _, _ in (found: [(box, mail)], missed: []) }
        app.shop.lookAsk = { _, _ in #"{"kind":"order","booking":"none","order":"VW-418833","shop":"Voltwerk","step":"ordered","words":"Thank you for your order VW-418833."}"# }
        await app.shop.lookForNewOrders()
        #expect(app.store.orderPages(parent: shopping.id).isEmpty, "an order left unticked in Find them is not added by a later look")
    }
}
