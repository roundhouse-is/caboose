import SwiftData
import SwiftUI
import Testing
@testable import Caboose

/// The page of a folder, a shop page included, whose record is erased while it is still drawn. To read an erased record ends the app.
@MainActor @Suite(.serialized) struct ErasedFolderTests {
    private static var phones: [AppModel] = []
    private let at = When.date("2027-03-01T09:00:00Z")!

    /// The app with the store on disk, as a person has it: what a record holds is read only when it is asked for.
    private func phone(_ place: URL) async throws -> AppModel {
        let lock = AppLock(evaluate: { _ in true }, canEvaluate: { true })
        let app = AppModel(store: try .saved(at: place), defaults: UserDefaults(suiteName: "erased-\(UUID().uuidString)")!, secrets: Secrets(saved: false), lock: lock)
        await lock.unlock(); Self.phones.append(app); return app
    }
    /// The app after a new start, with a folder that was there before.
    private func start(_ kind: Kind) async throws -> (AppModel, Router, Folder) {
        let place = URL.temporaryDirectory.appending(path: "erased-\(UUID().uuidString)"), id = try folder(kind, try await phone(place)).id, app = try await phone(place)
        return (app, Router(app), try #require(app.store.folder(id)))
    }

    enum Kind: String, CaseIterable { case plain, trip, health, bills, people, shopping, order }
    enum Way: String, CaseIterable { case left, erased, pageFirst }

    private func folder(_ kind: Kind, _ app: AppModel) throws -> Folder {
        let work = app.folders.work, f: Folder
        switch kind {
        case .health: f = work.startHealth()
        case .bills: f = work.startBills()
        case .people: f = work.startPeople()
        case .plain, .trip, .shopping, .order:
            f = Folder(name: "Laptop repair", at: at); f.state = .kept; f.said = Folder.none
            if kind == .trip { f.kindName = Folder.tripKind }
            app.store.context.insert(f); app.store.number(f)
            if kind == .shopping || kind == .order { app.store.context.insert(ShopPage(folderId: f.id, role: kind.rawValue, parentId: nil, number: "2041", shop: "kornhaus.example")) }
        }
        if kind == .people { work.savePeople(f, add: [FolderEntry(kind: .person, words: "my neighbour", value: "Ada Lindner", quote: "", mail: 0, at: at)]) }
        else {
            var m = FolderMail(); m.id = f.numbered(); m.subject = "Your booking"; m.name = "Kestrel Cars"; m.sender = "service@kestrel-cars.example"; m.at = at
            m.text = "Your car is ready."; m.place = .inside; m.read = true; m.readAt = at
            var e = FolderEntry(kind: kind == .health ? .medicine : .event, words: "The car is ready", value: kind == .health ? "Ramipril 5 mg" : "", quote: "Your car is ready.", mail: m.id, at: at); e.id = f.numbered()
            f.mails = [m]; f.entries = [e]
        }
        try app.store.context.save()
        return f
    }
    private func window(_ view: some View, _ app: AppModel, _ router: Router) throws -> UIWindow {
        let scene = try #require(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first), w = UIWindow(windowScene: scene)
        w.rootViewController = UIHostingController(rootView: view.environment(app).environment(router).environment(\.scenePhase, .active).modelContainer(app.store.container))
        w.makeKeyAndVisible(); return w
    }
    private func picture(_ w: UIWindow) -> Data { w.layoutIfNeeded(); return UIGraphicsImageRenderer(bounds: w.bounds).pngData { _ in w.drawHierarchy(in: w.bounds, afterScreenUpdates: true) } }
    private func comes(_ it: () -> Bool) async throws -> Bool {
        let end = ContinuousClock.now + .seconds(20)
        while !it() { if ContinuousClock.now > end { return false }; try await Task.sleep(for: .milliseconds(20)) }
        return true
    }

    @Observable final class Turn { var n = 0 }
    /// SwiftUI draws the part again by itself, and the view around it has not heard that the record is gone.
    @Test(arguments: [true, false]) func aPartReadsNoErasedRecord(saved: Bool) async throws {
        let (app, router, f) = try await start(.plain), turn = Turn()
        var drawn: [Int] = []
        let w = try window(Rows(of: f) { let _ = drawn.append(turn.n); if turn.n < 2 { Text(f.name) } else { Text("\(f.mails.count)") } }, app, router); defer { w.isHidden = true; w.rootViewController = nil }
        #expect(try await comes { drawn.last == 0 })
        turn.n = 1
        #expect(try await comes { drawn.last == 1 })
        app.store.erase(f); if saved { try app.store.context.save() }
        turn.n = 2; _ = picture(w)
        #expect(drawn.last == 1 && !f.isThere)
    }

    /// Deleted and left, erased by something else, or its shop page first. The page then says that the folder is gone, as for one that never was.
    @Test(arguments: Kind.allCases, Way.allCases) func thePageSaysThatItIsGone(kind: Kind, way: Way) async throws {
        let (app, router, f) = try await start(kind), id = f.id
        let none = try window(NavigationStack { FolderPage(id: UUID()) }, app, router), gone = picture(none); none.isHidden = true; none.rootViewController = nil
        let w = try window(NavigationStack { FolderPage(id: id) }, app, router); defer { w.isHidden = true; w.rootViewController = nil }
        #expect(try await comes { picture(w) != gone })
        switch way {
        case .left: app.folders.remove(f); _ = picture(w); app.folders.left(id)
        case .erased: app.store.erase(f); try app.store.context.save()
        case .pageFirst:
            if let p = app.store.shopPage(for: id) { app.store.context.delete(p); try app.store.context.save(); _ = picture(w) }
            app.store.erase(f); try app.store.context.save()
        }
        #expect(try await comes { picture(w) == gone }, "\(kind) \(way): the page does not say that the folder is gone")
    }

    /// A medicine of Your health is open over the page and closes when the folder is erased.
    @Test func aSheetIsOpenOverIt() async throws {
        let (app, router, f) = try await start(.health), id = f.id, medicine = try #require(f.entries.first).id
        let w = try window(NavigationStack { FolderPage(id: id) }, app, router); defer { w.isHidden = true; w.rootViewController = nil }
        router.spot = FolderSpot(folder: id, about: "\(FolderSpot.medicine)\(medicine)")
        #expect(try await comes { w.rootViewController?.presentedViewController?.isBeingPresented == false })
        app.store.erase(f); try app.store.context.save()
        #expect(try await comes { _ = picture(w); return w.rootViewController?.presentedViewController == nil }, "a sheet stayed open over an erased folder")
        #expect(app.store.folder(id) == nil)
    }

    /// A medicine sheet closes as soon as its folder is deleted (even while Undo keeps the record).
    @Test func aSheetClosesWhenTheFolderIsRemoved() async throws {
        let (app, router, f) = try await start(.health), id = f.id, medicine = try #require(f.entries.first).id
        let w = try window(NavigationStack { FolderPage(id: id) }, app, router); defer { w.isHidden = true; w.rootViewController = nil }
        router.spot = FolderSpot(folder: id, about: "\(FolderSpot.medicine)\(medicine)")
        #expect(try await comes { w.rootViewController?.presentedViewController?.isBeingPresented == false })
        app.folders.remove(f)
        #expect(try await comes { _ = picture(w); return w.rootViewController?.presentedViewController == nil }, "a sheet stayed open over a deleted folder")
    }

    /// The order-search sheet closes as soon as its folder is deleted.
    @Test func aFindResultSheetClosesWhenTheFolderIsRemoved() async throws {
        let (app, router, f) = try await start(.shopping), id = f.id
        let w = try window(NavigationStack { FolderPage(id: id) }, app, router); defer { w.isHidden = true; w.rootViewController = nil }
        app.shop.findResult = ShopDesk.FindResult(orders: [], mailCount: 0)
        #expect(try await comes { w.rootViewController?.presentedViewController?.isBeingPresented == false })
        app.folders.remove(f)
        #expect(try await comes { _ = picture(w); return w.rootViewController?.presentedViewController == nil }, "the find-orders sheet stayed open over a deleted folder")
        #expect(app.shop.findResult == nil)
    }

    /// An exchange sheet closes as soon as its folder is deleted.
    @Test func anAskingSheetClosesWhenTheFolderIsRemoved() async throws {
        let (app, router, f) = try await start(.plain), id = f.id
        let w = try window(NavigationStack { FolderPage(id: id) }, app, router); defer { w.isHidden = true; w.rootViewController = nil }
        router.asking(id).ask(app, router)
        #expect(try await comes { w.rootViewController?.presentedViewController?.isBeingPresented == false })
        app.folders.remove(f)
        #expect(try await comes { _ = picture(w); return w.rootViewController?.presentedViewController == nil }, "an asking sheet stayed open over a deleted folder")
        #expect(!router.asking(id).open)
    }
}
