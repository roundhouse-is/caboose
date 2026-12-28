import Foundation
import SwiftUI
import Testing
import UIKit
import Vision
@testable import Caboose

/// Whatever shows something of a health folder over a page goes through `underLock` in `AppCover.swift`.
@MainActor @Suite(.serialized) struct UnderLockTests {
    // MARK: The guard

    private static let sources = URL(filePath: #filePath).deletingLastPathComponent().deletingLastPathComponent().appending(path: "Caboose")
    /// Files that open nothing of a health folder over a page, and why.
    private static let files = [
        "AppCover.swift": "the way itself",
        "CabooseApp.swift": "the first screen: backups, gifts, mail and Live",
        "AboutMeView.swift": "what Caboose knows about the person, and the name of a health chat stays behind the lock",
        "BrowserPanel.swift": "web pages", "BrowserTasksView.swift": "web tasks", "MemView.swift": "memory",
        "WatchPageView.swift": "shopping", "GiftUi.swift": "shopping", "ShopAllOrdersView.swift": "shopping", "ShopOrderPart.swift": "shopping", "SpendPart.swift": "shopping",
        "BoardingPassView.swift": "a trip", "FolderCard.swift": "the days of a trip, and tidying, which leaves health out", "FolderExpensesView.swift": "a trip", "TripSetupCard.swift": "a trip",
        "ChatGptView.swift": "settings", "ConnectionsView.swift": "settings", "MailView.swift": "settings", "ServersView.swift": "settings", "SettingsView.swift": "settings", "SkillsView.swift": "settings", "ToolsView.swift": "settings", "SearchSourceView.swift": "settings", "DriveView.swift": "settings",
        "LiveView.swift": "the settings of a talk", "PageCamera.swift": "the camera", "TimetableView.swift": "tasks", "SetUpCardView.swift": "settings",
        "ResearchCard.swift": "the model of a report",
        "PeoplePage.swift": "what the person writes about people, which holds no papers and has no lock",
    ]
    /// What the other files may open beside it, and why.
    private static let views = [
        "SettingsView(": "settings", "LockSheet(": "settings", "SearchView(": "settings", "AddMailView(": "settings", "ReadySheet": "settings", "ModelPicker(": "settings", "BackupView(": "settings", "AnotherServer(": "settings", "$power": "settings",
        "AskAnotherSheet(": "models by name", "ExchangeSheet(": "a chat, which has the lock itself", "FolderTidyView(": "tidying leaves health out", "CancelSubSheet(": "a subscription",
        "choices(": "menus go through it in Pieces.swift",
    ]
    /// What a single file may open beside it, and why. The page of a bill shows its words without the lock.
    private static let only = ["FolderRecipe.swift": ["FolderAddSheet(folder: f, initialChoice: .photo)": "putting a contract in", "BillPaidMailSheet(": "a mail that a bill was paid"]]
    private static func bad(_ text: String, in file: String) -> [String] { beside(text).filter { c in !views.keys.contains(where: c.contains) && !(only[file] ?? [:]).keys.contains(where: c.contains) } }
    /// The calls that open something beside the lock, each with what stands in it.
    nonisolated static func beside(_ text: String) -> [String] {
        let code = text.split(separator: "\n", omittingEmptySubsequences: false).map { $0.drop { $0 == " " }.hasPrefix("//") ? "" : String($0) }.joined(separator: "\n")
        return code.matches(of: /\.(sheet|fullScreenCover|popover|quickLookPreview)\(/).map { m in
            // The call and what follows it, up to the end of its closures.
            var deep = 0, end = m.range.lowerBound
            for i in code[m.range.lowerBound...].indices {
                let c = code[i]; end = code.index(after: i)
                if c == "(" || c == "{" { deep += 1 }
                if c == ")" || c == "}" {
                    deep -= 1
                    if deep == 0, !code[end...].drop(while: { $0 == " " }).hasPrefix("{"), !code[end...].drop(while: { $0 == " " }).hasPrefix("content:") { break }
                }
            }
            return String(code[m.range.lowerBound..<end])
        }
    }
    @Test func everythingOverAPageGoesThroughTheLock() throws {
        var bad: [String] = [], read = 0
        for case let f as URL in try #require(FileManager.default.enumerator(at: Self.sources, includingPropertiesForKeys: nil)) where f.pathExtension == "swift" {
            read += 1
            guard Self.files[f.lastPathComponent] == nil else { continue }
            for call in Self.bad(try String(contentsOf: f, encoding: .utf8), in: f.lastPathComponent) { bad.append("\(f.lastPathComponent): \(call.prefix(90))") }
        }
        #expect(read > 100)
        #expect(bad.isEmpty, "open these with sheetUnderLock, viewerUnderLock or looksUnderLock, or say here why not")
    }
    /// A file is not left out as a whole when a page in it opens papers that can be under the lock.
    @Test func thePageOfABillIsReadCallByCall() throws {
        #expect(Self.files["FolderRecipe.swift"] == nil)
        let text = try String(contentsOf: Self.sources.appending(path: "UI/FolderRecipe.swift"), encoding: .utf8) + "\n  .quickLookPreview($paper)"
        #expect(Self.bad(text, in: "FolderRecipe.swift") == [".quickLookPreview($paper)"])
        #expect(Self.bad(text, in: "FolderPage.swift").count == 3)
    }
    @Test func theGuardSeesASheetBesideTheLock() {
        let text = "a\n  .sheetUnderLock(item: $x) { A() }\n  // .sheet(item: $y) { B() }\n  .sheet(isPresented: $z, onDismiss: { c() }) { FolderShare() }\n  .quickLookPreview($u)"
        #expect(Self.beside(text) == [".sheet(isPresented: $z, onDismiss: { c() }) { FolderShare() }", ".quickLookPreview($u)"])
    }

    /// A paper of a chat, of its cards and of Library asks where it opens, and not only where it is tapped: each opens through the way with what
    /// it covers.
    @Test(arguments: [("ChatScreen.swift", 1), ("FileView.swift", 1), ("FilesView.swift", 3), ("LetterCard.swift", 1), ("BillCard.swift", 2)])
    func theViewersOfAChatAndOfLibrarySayWhatIsPrivate(_ file: String, _ most: Int) throws {
        let text = try String(contentsOf: Self.sources.appending(path: "UI/\(file)"), encoding: .utf8)
        // What each says is asked of the words of the person. One that answers with a fixed word covers nothing.
        let covers = text.matches(of: /UnderLock\([^\n]*covered: ?(\{(?:[^{}\n]|\{[^{}\n]*\})*\}|[\w.]+)/).map(\.1)
        #expect(covers.count { $0.contains("asks") } == most)
        // A document that Caboose wrote is no paper. The picture in view says itself what it is, see `FilePicture`.
        let library = file == "FilesView.swift"
        #expect(covers.count { !$0.contains("asks") } == (library ? 1 : 0) && (!library || text.contains("app.asks(desk.shown ?? entry, in: app.store), .closes, paper: true)")))
        #expect(Self.files[file] == nil && !text.contains(".looksUnderLock("))
    }

    // MARK: The viewer of iOS, in a window

    @Observable @MainActor final class Stage {
        var phase = ScenePhase.active
        var card = true
        var looks: URL?
        var now = Date(timeIntervalSince1970: 1_000)
    }
    private struct Card: View {
        @Bindable var stage: Stage
        var body: some View { Text("The card of a letter").looksUnderLock($stage.looks, covered: true) }
    }
    private struct Page: View {
        let stage: Stage, app: AppModel
        var body: some View {
            VStack { if stage.card { Card(stage: stage) } else { Text("Another chat") } }
                .modifier(CoverOverLock(under: app.lock.showing, look: .light, lock: app.lock))
                .environment(app).environment(\.scenePhase, stage.phase)
        }
    }
    private func until(_ what: @autoclosure () -> Comment, _ there: () -> Bool) async throws {
        let end = ContinuousClock.now + failureBound
        while !there() { guard ContinuousClock.now < end else { Issue.record(what()); throw CancellationError() }; try await Task.sleep(for: .milliseconds(10)) }
    }
    /// A window with a letter open in the viewer of iOS, over the app that holds the tests.
    private func open(_ stage: Stage) async throws -> (AppModel, UIWindow, UIWindowScene) {
        let lock = AppLock(now: { stage.now }, evaluate: { _ in true }, canEvaluate: { true })
        let app = AppModel(store: try .temporary(), defaults: UserDefaults(suiteName: "under-lock-\(UUID().uuidString)")!, secrets: Secrets(saved: false), lock: lock)
        await lock.unlock()
        let scene = try #require(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first), w = UIWindow(windowScene: scene)
        w.rootViewController = UIHostingController(rootView: Page(stage: stage, app: app)); w.makeKeyAndVisible()
        let pdf = UIGraphicsPDFRenderer(bounds: CGRect(x: 0, y: 0, width: 300, height: 400)).pdfData { $0.beginPage() }, url = URL.temporaryDirectory.appending(path: "Letter.pdf")
        try pdf.write(to: url)
        try await until("the page did not come") { w.rootViewController?.view.window != nil && w.rootViewController?.view.bounds.isEmpty == false }
        stage.looks = url
        try await until("the letter did not open") { Self.viewer(w).map { !$0.isBeingPresented } == true }
        try await until("the lock does not count the letter: looks \(String(describing: stage.looks)), viewer \(String(describing: Self.viewer(w)))") { lock.showing }
        return (app, w, scene)
    }
    private static func viewer(_ w: UIWindow) -> UIViewController? { w.rootViewController?.presentedViewController }
    private static func covers(_ s: UIWindowScene) -> Bool { s.windows.contains { $0.windowLevel > .alert && !$0.isHidden } }

    @Test func nothingIsLeftOfALetterWhoseCardGoesAway() async throws {
        let stage = Stage(), (app, w, _) = try await open(stage)
        defer { w.isHidden = true }
        // A notice opens another chat over it.
        stage.card = false
        try await until("the letter stayed open") { Self.viewer(w) == nil }
        #expect(!app.lock.showing, "the lock still counts the letter as open")
        // So the five minutes began.
        stage.now += 301
        #expect(app.lock.isShut)
    }
    @Test func theCoverStaysUntilTheLetterIsGone() async throws {
        let stage = Stage(), (app, w, scene) = try await open(stage)
        defer { w.isHidden = true }
        stage.phase = .background; app.lock.noteBackground()
        try await until("no cover") { Self.covers(scene) }
        stage.now += 360
        // Straight to active, with nothing between.
        stage.phase = .active
        try await until("the letter or the cover stayed") {
            if Self.viewer(w) != nil, !Self.covers(scene) { Issue.record("the letter is seen without the cover"); return true }
            return Self.viewer(w) == nil && !Self.covers(scene)
        }
        #expect(stage.looks == nil && app.lock.isShut)
    }
    @Test func withinTheFiveMinutesTheLetterStaysAndTheCoverGoes() async throws {
        let stage = Stage(), (app, w, scene) = try await open(stage)
        defer { w.isHidden = true }
        stage.phase = .background; app.lock.noteBackground()
        try await until("no cover") { Self.covers(scene) }
        stage.now += 240; stage.phase = .active
        try await until("the cover stayed") { !Self.covers(scene) }
        #expect(Self.viewer(w) != nil && stage.looks != nil && !app.lock.isShut)
        stage.looks = nil
        try await until("the letter stayed") { Self.viewer(w) == nil }
    }

    // MARK: A chat on a health folder, in a window

    private struct Shown<V: View>: View {
        let stage: Stage, app: AppModel, router: Router, view: V
        var body: some View {
            view.environment(app).environment(router).modelContainer(app.store.container).environment(\.scenePhase, stage.phase)
        }
    }
    /// A chat with an answer, on a health folder, with the lock open.
    private func chat(_ stage: Stage) async throws -> (AppModel, ChatModel) {
        let lock = AppLock(now: { stage.now }, evaluate: { _ in true }, canEvaluate: { true })
        let app = AppModel(store: try tempStore(), defaults: UserDefaults(suiteName: "under-lock-\(UUID().uuidString)")!, secrets: Secrets(saved: false), lock: lock)
        await lock.unlock()
        let folder = FolderWork(store: app.store, mail: app.mail.desk, model: { FolderModel(room: 8_000) { _, _ in "{}" } }, language: "English").startHealth()
        let chat = Chat(title: "Befund Knie", system: ""), said = Entry(order: 0, role: .assistant, text: "Der Befund ist da.")
        app.store.context.insert(chat); app.store.context.insert(said); said.chat = chat
        FolderChats.mark(chat.id, folder.id, app.links)
        return (app, ChatModel(app, chat: chat))
    }
    private func window(_ view: some View) async throws -> UIWindow {
        let scene = try #require(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first), w = UIWindow(windowScene: scene)
        w.rootViewController = UIHostingController(rootView: view); w.makeKeyAndVisible()
        try await until("the page did not come") { w.rootViewController?.view.window != nil && w.rootViewController?.view.bounds.isEmpty == false }
        return w
    }
    /// The app is away for six minutes and comes back. Nobody unlocks it.
    private func sixMinutes(_ stage: Stage, _ lock: AppLock) async throws {
        stage.phase = .background; lock.noteBackground(); stage.now += 360; lock.look()
        await Task.yield()
        stage.phase = .active
    }
    private static func thread(_ v: UIView?) -> UIScrollView? {
        guard let v else { return nil }
        if let s = v as? UIScrollView, !(s is UITextView), s.bounds.height > 200 { return s }
        return v.subviews.lazy.compactMap { thread($0) }.first
    }
    private func words(_ w: UIWindow) async throws -> String {
        let i = UIGraphicsImageRenderer(bounds: w.bounds).image { _ in w.drawHierarchy(in: w.bounds, afterScreenUpdates: true) }
        return try await RecognizeTextRequest().perform(on: try #require(i.cgImage)).compactMap { $0.topCandidates(1).first?.string }.joined(separator: "\n")
    }
    private func reads(_ w: UIWindow, _ why: Comment, _ there: (String) -> Bool) async throws {
        let end = ContinuousClock.now + failureBound
        while true {
            let t = try await words(w)
            if there(t) { return }
            guard ContinuousClock.now < end else { Issue.record("\(why): \(t)"); throw CancellationError() }
        }
    }

    /// A chat on a health folder and another one, each with a paper, and the lock open.
    private func papers(_ stage: Stage) async throws -> (AppModel, Router, [Chat], [Caboose.Document]) {
        let (app, health) = try await chat(stage), other = Chat(title: "Boiler quote", system: ""), chats = [try #require(health.chat), other]
        app.store.context.insert(other)
        let all = zip(chats, ["Laborwerte", "Heizung"]).map { c, name in
            let d = Caboose.Document(name: name, about: "", kind: .markdown), v = DocVersion(number: 1, text: "Text", whole: true, byUser: false)
            app.store.context.insert(d); app.store.context.insert(v); d.chat = c; v.document = d
            return d
        }
        try app.store.context.save()
        return (app, Router(app), chats, all)
    }
    @Test func filesOfALockedChatAreNotListed() async throws {
        let stage = Stage(), (app, router, _, _) = try await papers(stage)
        let w = try await window(Shown(stage: stage, app: app, router: router, view: NavigationStack { FilesView() })); defer { w.isHidden = true }
        try await reads(w, "both are there") { $0.contains("Laborwerte") && $0.contains("Heizung") }
        try await sixMinutes(stage, app.lock)
        try await reads(w, "the other one stays") { !$0.contains("Laborwerte") && !$0.contains("Befund") && $0.contains("Heizung") }
    }
    /// Files, with a desk that opens what a tap would open.
    private func files(_ stage: Stage, _ app: AppModel, _ router: Router) async throws -> (UIWindow, FileDesk) {
        let desk = FileDesk(selects: true)
        return (try await window(Shown(stage: stage, app: app, router: router, view: NavigationStack { FilesView(desk: desk) })), desk)
    }
    private func opened(_ w: UIWindow) async throws { try await until("nothing opened") { Self.viewer(w).map { !$0.isBeingPresented } == true } }
    private static func field(_ v: UIView?) -> UIView? { v.flatMap { v in v is UITextView || v is UITextField ? v : v.subviews.lazy.compactMap { field($0) }.first } }

    /// Without the line the page looks as if the files were lost.
    @Test func filesSaysThatSomeAreLocked() async throws {
        let stage = Stage(), (app, router, _, all) = try await papers(stage), (w, _) = try await files(stage, app, router); defer { w.isHidden = true }
        app.store.context.delete(all[1]); try app.store.context.save()
        try await reads(w, "the paper is not there") { $0.contains("Laborwerte") && !$0.contains("Heizung") && !$0.contains("are locked") }
        try await sixMinutes(stage, app.lock)
        try await reads(w, "it does not say that some are locked") { $0.contains("Some files are locked with Your health") && $0.contains("Unlock") && !$0.contains("Nothing here") && !$0.contains("Laborwerte") }
        await app.lock.unlock()
        try await reads(w, "the paper did not come back") { $0.contains("Laborwerte") && !$0.contains("are locked") }
    }
    @Test func filesWithNothingLockedStaysAsItIs() async throws {
        let stage = Stage(), (app, router, _, all) = try await papers(stage), (w, _) = try await files(stage, app, router); defer { w.isHidden = true }
        app.store.context.delete(all[0]); try app.store.context.save()
        try await sixMinutes(stage, app.lock)
        try await reads(w, "the other paper is not there") { $0.contains("Heizung") && !$0.contains("are locked") }
        app.store.context.delete(all[1]); try app.store.context.save()
        try await reads(w, "the empty page") { $0.contains("Nothing here yet") && !$0.contains("are locked") }
    }
    @Test func anOpenDocumentOfFilesWaitsBehindTheLockWithWhatWasTyped() async throws {
        let stage = Stage(), (app, router, _, all) = try await papers(stage), (w, desk) = try await files(stage, app, router); defer { w.isHidden = true }
        try await reads(w, "the papers are not there") { $0.contains("Laborwerte") }
        desk.open(.document(all[0]), router, app); try await opened(w)
        try await reads(w, "the document is not open") { $0.contains("Laborwerte") && !$0.contains("Heizung") }
        #expect(app.lock.showing, "the app switcher shows it")
        let field = try #require(Self.field(Self.viewer(w)?.view)); #expect(field.becomeFirstResponder())
        (field as? any UIKeyInput)?.insertText("Kürzer bitte")
        try await reads(w, "nothing was typed") { $0.contains("zer bitte") }
        try await sixMinutes(stage, app.lock)
        try await reads(w, "the document is read without the lock") { !$0.contains("Laborwerte") && !$0.contains("bitte") && $0.contains("Your health is locked") && $0.contains("Unlock") }
        await app.lock.unlock()
        try await reads(w, "the document did not come back as it was") { $0.contains("Laborwerte") && $0.contains("zer bitte") }
    }
    /// Three pictures in Files, the middle one of the health chat.
    private func pictures(_ app: AppModel, _ stage: Stage, _ chats: [Chat]) throws -> [Entry] {
        let png = UIGraphicsImageRenderer(size: CGSize(width: 40, height: 40)).pngData { $0.fill(CGRect(x: 0, y: 0, width: 40, height: 40)) }
        let all = try [chats[1], chats[0], chats[1]].enumerated().map { i, c in
            let e = Entry(order: 9 + i, role: .assistant, kind: .picture, text: "Bild \(i + 1)"); e.file = "\(UUID().uuidString).png"; e.created = stage.now - Double(i)
            try png.write(to: app.store.media.appending(path: e.file!)); app.store.context.insert(e); e.chat = c; return e
        }
        try app.store.context.save()
        return all
    }
    private static func pager(_ v: UIView?) -> UIScrollView? {
        guard let v else { return nil }
        if let s = v as? UIScrollView, s.contentSize.width > s.bounds.width * 2 { return s }
        return v.subviews.lazy.compactMap { pager($0) }.first
    }
    /// A swipe can lead from a picture without the lock to one with it.
    @Test func anOpenPictureOfFilesWaitsBehindTheLock() async throws {
        let stage = Stage(), (app, router, chats, _) = try await papers(stage), all = try pictures(app, stage, chats), (w, desk) = try await files(stage, app, router); defer { w.isHidden = true }
        try await reads(w, "the page is not there") { $0.contains("Laborwerte") }
        desk.open(.picture(all[1]), router, app); try await opened(w)
        try await reads(w, "the picture is not open") { $0.contains("2 of 3") }
        try await sixMinutes(stage, app.lock)
        try await reads(w, "the picture is seen without the lock") { !$0.contains("of 3") && $0.contains("Your health is locked") }
        await app.lock.unlock()
        try await reads(w, "the picture did not come back") { $0.contains("2 of 3") }
    }
    /// Red while the lock went on counting the picture that a swipe had left, so that the five minutes never began.
    @Test func aSwipeAwayFromALockedPictureLetsTheFiveMinutesBegin() async throws {
        let stage = Stage(), (app, router, chats, _) = try await papers(stage), all = try pictures(app, stage, chats), (w, desk) = try await files(stage, app, router); defer { w.isHidden = true }
        try await reads(w, "the page is not there") { $0.contains("Laborwerte") }
        desk.open(.picture(all[1]), router, app); try await opened(w)
        try await until("the lock does not count the picture") { app.lock.showing }
        let pager = try #require(Self.pager(Self.viewer(w)?.view))
        pager.delegate?.scrollViewWillBeginDragging?(pager)
        pager.setContentOffset(CGPoint(x: pager.bounds.width * 2, y: pager.contentOffset.y), animated: false)
        pager.delegate?.scrollViewDidEndDragging?(pager, willDecelerate: false)
        try await reads(w, "the next picture did not come") { $0.contains("3 of 3") }
        try await until("the lock still counts the picture") { !app.lock.showing }
        Self.viewer(w)?.dismiss(animated: false)
        try await until("the picture stayed open") { Self.viewer(w) == nil }
        #expect(!app.lock.showing && !app.lock.isShut)
        stage.now += 301
        #expect(app.lock.isShut, "the five minutes did not begin")
    }
    @Test func theRowOfFilesSaysLockedWhenOnlyLockedOnesExist() async throws {
        let stage = Stage(), (app, router, _, all) = try await papers(stage)
        app.store.context.delete(all[1]); try app.store.context.save()
        let w = try await window(Shown(stage: stage, app: app, router: router, view: NavigationStack { ChatsView() })); defer { w.isHidden = true }
        try await reads(w, "one is kept") { $0.contains("kept") }
        try await sixMinutes(stage, app.lock)
        try await reads(w, "the row does not say Locked") { $0.contains("Locked") && !$0.contains("kept") }
    }
    @Test func theMenusAndTheShareSheetOfALockedFileCloseWithTheLock() async throws {
        let stage = Stage(), (app, router, _, all) = try await papers(stage), (w, desk) = try await files(stage, app, router); defer { w.isHidden = true }
        let ways: [(String, () -> Void)] = [("the menu", { desk.ask(.document(all[0])) }), ("Add to a folder", { desk.adding = .document(all[0]) }), ("Share", { desk.shared = .document(all[0]) })]
        for (name, open) in ways {
            open(); try await opened(w)
            try await until("the lock does not count \(name)") { app.lock.showing }
            try await sixMinutes(stage, app.lock)
            try await until("\(name) stayed open") { Self.viewer(w) == nil }
            await app.lock.unlock()
            try await until("\(name) still counts") { !app.lock.showing }
        }
        // One of any other chat stays.
        desk.adding = .document(all[1]); try await opened(w)
        try await sixMinutes(stage, app.lock)
        try await reads(w, "the menu of the other one") { $0.contains("New folder") }
    }
    @Test func whatIsSimilarLeavesWhenTheLockShuts() async throws {
        let stage = Stage(), (app, router, chats, all) = try await papers(stage)
        let near = Meanings.Near(chats: chats.map(\.id), files: all.map(\.id))
        let w = try await window(Shown(stage: stage, app: app, router: router, view: NavigationStack { ChatsView(words: "zebra") { _ in near } })); defer { w.isHidden = true }
        try await reads(w, "three of the four are there") { $0.contains("Laborwerte") && $0.contains("Befund Knie") }
        try await sixMinutes(stage, app.lock)
        try await reads(w, "the others stay") { !$0.contains("Laborwerte") && !$0.contains("Befund") && $0.contains("Heizung") && $0.contains("Boiler quote") }
    }
    @Test func neitherToolsNorTheLockScreenNameALockedChat() async throws {
        let stage = Stage(), (app, _, chats, _) = try await papers(stage)
        func past() async throws -> String { try await PastChats.run("Befund", "", "", in: app.store.container, not: nil, hidden: app.lockedChats(), room: 4_000) }
        #expect(try await past().contains("Befund Knie") && app.paper("laborwerte") != nil)
        #expect(app.playing("Der Befund", chats[0].id) == "Caboose" && app.audio.title("Der Befund", chats[0].id) == "Caboose" && app.playing("Heizung", chats[1].id) == "Heizung")
        try await sixMinutes(stage, app.lock)
        #expect(try await !past().contains("Befund Knie") && app.paper("laborwerte") == nil && app.paper("heiz") != nil)
        #expect(app.lockedChats() == [chats[0].id] && app.locked(chats[0]) && !app.locked(chats[1]))
    }

    /// The rows of the thread hold their sheets and what is typed in them, so the thread itself has to be the same one after the unlock.
    @Test func theThreadOfALockedChatIsUnseenAndTheSameAfterTheUnlock() async throws {
        let stage = Stage(), (app, c) = try await chat(stage)
        let w = try await window(Shown(stage: stage, app: app, router: Router(app), view: NavigationStack { ChatScreen(chat: c) }))
        defer { w.isHidden = true }
        // The picture of a window can lack what the graphics chip draws, as the words of an answer, so the box to write in says that the chat is open.
        try await reads(w, "the chat is not open") { $0.contains("Message") }
        let before = try #require(Self.thread(w))
        try await sixMinutes(stage, app.lock)
        try await reads(w, "the chat is read without the lock") { !$0.contains("Befund ist da") && !$0.contains("Message") && $0.contains("locked") }
        await app.lock.unlock()
        try await reads(w, "the chat did not come back") { $0.contains("Message") }
        #expect(Self.thread(w) === before, "the thread was made anew, so what was typed in it is lost")
    }
    @Test func aChatThatOpensLockedHasNoThread() async throws {
        let stage = Stage(), (app, c) = try await chat(stage)
        app.lock.noteBackground(); stage.now += 360
        let w = try await window(Shown(stage: stage, app: app, router: Router(app), view: NavigationStack { ChatScreen(chat: c) }))
        defer { w.isHidden = true }
        try await reads(w, "the chat does not ask for the lock") { $0.contains("locked") }
        #expect(Self.thread(w) == nil)
    }
    private static func bar(_ c: UIViewController?) -> UINavigationItem? {
        guard let c else { return nil }
        if let n = c as? UINavigationController { return n.topViewController?.navigationItem }
        return c.children.lazy.compactMap { bar($0) }.first
    }
    /// The title of the page is what VoiceOver says and what the Back button of the next page is called.
    @Test func theBarOfALockedChatHasNeitherItsNameNorItsButtons() async throws {
        let stage = Stage(), (app, c) = try await chat(stage)
        let w = try await window(Shown(stage: stage, app: app, router: Router(app), view: NavigationStack { ChatScreen(chat: c) }))
        defer { w.isHidden = true }
        func buttons() -> Int { Self.bar(w.rootViewController)?.trailingItemGroups.flatMap(\.barButtonItems).count ?? -1 }
        try await reads(w, "the open chat has no name") { $0.contains("Befund Knie") }
        #expect(Self.bar(w.rootViewController)?.title == "Befund Knie" && buttons() > 0)
        try await sixMinutes(stage, app.lock)
        try await reads(w, "the name of the chat is read without the lock") { !$0.contains("Befund") && $0.contains("Your health is locked") }
        #expect(Self.bar(w.rootViewController)?.title == "Your health is locked")
        #expect(buttons() == 0, "a button of the chat is there without the lock")
        await app.lock.unlock()
        try await reads(w, "the name did not come back") { $0.contains("Befund Knie") }
        #expect(Self.bar(w.rootViewController)?.title == "Befund Knie" && buttons() > 0)
    }
    @Test func liveStaysOpenOverALockedChatAndHidesItsName() async throws {
        let stage = Stage(), (app, c) = try await chat(stage), live = LiveModel(c)
        let w = try await window(Shown(stage: stage, app: app, router: Router(app), view: LiveView(live: live)))
        defer { live.end(); w.isHidden = true }
        try await reads(w, "Live does not name its chat") { $0.contains("Befund Knie") }
        #expect(app.lock.showing && !app.lock.closes, "the app switcher shows it, or the lock would close it")
        try await sixMinutes(stage, app.lock)
        try await reads(w, "the name of the chat is read without the lock") { !$0.contains("Befund") && $0.contains("In this chat") }
        #expect(!live.over, "the lock ended the talk")
        await app.lock.unlock()
        try await reads(w, "the name did not come back") { $0.contains("Befund Knie") }
    }

    /// The bar says that the page is locked, there is no button of the chat, and nothing to write in.
    private func staysShut(_ c: ChatModel, _ app: AppModel, _ stage: Stage, sheet: SheetWays? = nil, open: String) async throws {
        let w = try await window(Shown(stage: stage, app: app, router: Router(app), view: NavigationStack { ChatScreen(chat: c, sheet: sheet) }))
        defer { w.isHidden = true }
        try await reads(w, "the chat is not open") { $0.contains("Message") && $0.contains(open) }
        try await sixMinutes(stage, app.lock)
        try await reads(w, "the chat is seen without the lock") { !$0.contains("Message") && !$0.contains(open) && $0.contains("Your health is locked") }
        await app.lock.unlock()
        try await reads(w, "the chat did not come back") { $0.contains("Message") && $0.contains(open) }
    }
    /// It has no messages and is not saved, so only `about` ties it to the folder.
    @Test func aNewChatOnAHealthFolderAsksForTheLock() async throws {
        let stage = Stage(), (app, saved) = try await chat(stage), c = ChatModel(app)
        c.about = FolderChats.of(try #require(saved.chat?.id), app.links)
        try await staysShut(c, app, stage, open: "Temporary")
    }
    @Test func aTemporaryChatOnAHealthFolderAsksForTheLock() async throws {
        let stage = Stage(), (app, saved) = try await chat(stage), c = ChatModel(app, store: try .temporary())
        c.about = FolderChats.of(try #require(saved.chat?.id), app.links)
        try await staysShut(c, app, stage, open: "Temporary")
    }
    @Test func aChatInASheetOfAHealthFolderAsksForTheLock() async throws {
        let stage = Stage(), (app, c) = try await chat(stage)
        try await staysShut(c, app, stage, sheet: SheetWays(folder: "Your health", newAt: nil) {}, open: "Befund Knie")
    }
    private struct Menu: View {
        @Bindable var stage: Stage
        var body: some View { Text("A page").choices($stage.card, "Befund Knie") { [Choice(label: "Take out", icon: "trash") {}] }.environment(\.underLock, true) }
    }
    @Test func aMenuThatIsOpenWhenTheLockShutsCloses() async throws {
        let stage = Stage(), (app, _) = try await chat(stage)
        let w = try await window(Shown(stage: stage, app: app, router: Router(app), view: Menu(stage: stage)))
        defer { w.isHidden = true }
        try await until("the menu did not open") { Self.viewer(w).map { !$0.isBeingPresented } == true }
        try await until("the lock does not count the menu") { app.lock.showing }
        try await sixMinutes(stage, app.lock)
        try await until("the menu stayed open") { Self.viewer(w) == nil }
        #expect(!stage.card && app.lock.isShut)
    }

    // MARK: Other pages that name the chat

    @Test func yourTurnNamesNeitherTheLockedChatNorWhatItAsks() async throws {
        let stage = Stage(), (app, c) = try await chat(stage), router = Router(app)
        router.open(c)
        let asked = Task { await c.ask(Approval(step: Step(id: "s1", tool: "email_send", arguments: "{}"), summary: "Send the blood values")) }
        try await until("no question") { c.approval != nil }
        func row() throws -> ActionRow { try #require(router.actionsBoard().rows.first { $0.kind == .approval }) }
        let open = try row()
        #expect(open.title == "Send the blood values" && open.fromText.contains("Befund Knie") && !open.input.locked)
        app.lock.noteBackground(); stage.now += 360
        let shut = try row()
        #expect(shut.input.locked && shut.title == "Your health is locked", "the question is still in the list")
        for said in [shut.title, shut.fromText, shut.input.gateSummary, shut.input.gateTool] { #expect(!said.contains("Befund") && !said.contains("blood") && !said.contains("email")) }
        #expect(router.actions.resolveGate(open, answer: .stopped, chats: router.activeChats))
        _ = await asked.value
    }
    private struct Today: View {
        let app: AppModel, router: Router, now: Date
        var limit: Int? = 3
        var body: some View {
            let board = router.actionsBoard()
            List { YourTurnSection(list: router.dayList(board, now: now), board: board, now: now, limit: limit, onUndo: { _, _ in }) }
        }
    }
    /// The list by day on Chats, out of the store. Red while the steps of a health folder were shown as any others.
    @Test func chatsNamesNothingThatIsToDoInAHealthFolder() async throws {
        let stage = Stage(), (app, _) = try await chat(stage), router = Router(app), today = Day(.now, .current)
        let health = app.store.folders.first { $0.isHealth }, folder = try #require(health), work = app.folders.work
        var info = MedicineInfo(), medicine = FolderEntry(kind: .medicine, words: "5 mg", value: "Ramipril", quote: "Added by you", mail: 0, at: .now)
        info.perDay = 1; info.pack = 28; info.began = today.plus(days: -40).iso; info.needs = 5
        medicine.plan = HealthOrders.encode(info)
        _ = work.addTyped(folder, medicine)
        _ = work.addTyped(folder, FolderEntry(kind: .step, words: "Send the blood values", yours: true, due: today.iso, quote: "Added by you", mail: 0, at: .now))
        let w = try await window(Shown(stage: stage, app: app, router: router, view: Today(app: app, router: router, now: .now)))
        defer { w.isHidden = true }
        try await reads(w, "the steps are not there with the lock open") { $0.contains("Order Ramipril") && $0.contains("blood values") }
        try await sixMinutes(stage, app.lock)
        try await reads(w, "a step is read without the lock") { !$0.contains("Ramipril") && !$0.contains("blood") && !$0.contains("Done") && $0.contains("1 thing today") && $0.contains("Your health") && $0.contains("Unlock") }
        #expect(router.actionsBoard().rows.count == 2, "the count has changed")
        await app.lock.unlock()
        try await reads(w, "the steps did not come back") { $0.contains("Order Ramipril") && $0.contains("blood values") && !$0.contains("1 thing today") }
    }
    /// The Timetable has all of it, what is late, of today, of tomorrow and of later, and names nothing either. Red while it showed each row.
    @Test func theTimetableNamesNothingThatIsToDoInAHealthFolder() async throws {
        let stage = Stage(), (app, _) = try await chat(stage), router = Router(app), today = Day(.now, .current)
        let folder = try #require(app.store.folders.first { $0.isHealth }), names = ["blood", "clinic", "Ramipril", "Metformin"]
        for (n, words) in [(-1, "Send the blood values"), (0, "Call the heart clinic"), (1, "Order Ramipril"), (9, "Ask about Metformin")] {
            _ = app.folders.work.addTyped(folder, FolderEntry(kind: .step, words: words, yours: true, due: today.plus(days: n).iso, quote: "Added by you", mail: 0, at: .now))
        }
        let w = try await window(Shown(stage: stage, app: app, router: router, view: Today(app: app, router: router, now: .now, limit: nil)))
        defer { w.isHidden = true }
        try await reads(w, "the steps are not there with the lock open") { t in names.allSatisfy { t.contains($0) } }
        try await sixMinutes(stage, app.lock)
        try await reads(w, "a step is read without the lock") { t in
            !names.contains { t.contains($0) } && t.contains("1 thing today") && t.contains("1 thing tomorrow") && t.contains(", Your health") && t.contains("Unlock")
        }
        await app.lock.unlock()
        try await reads(w, "the steps did not come back") { t in names.allSatisfy { t.contains($0) } && !t.contains("1 thing") }
    }
    /// With the lock on a notice names no medicine, doctor or paper, and has no button that says it is done.
    @Test func aNoticeOfYourHealthNamesNothing() {
        let e = FolderEntry(id: 7, kind: .medicine, words: "5 mg", value: "Ramipril", quote: "", mail: 0, at: .now)
        for kind in [Nudge.Kind.medicine, .turn] {
            let l = [Nudge(kind: kind, about: "medicine:7", key: "medicine:7", at: Moment(Day(.now, .current), 540), end: nil, entry: e, told: false)]
            let c = FolderBell.content("Your health", l, ["Order Ramipril today"], named: true, moves: true, shut: true)
            #expect(c.title == "Your health" && c.body == "1 thing today. Unlock to see more.")
            let buttons = FolderBell.categories.first { $0.identifier == c.categoryIdentifier }?.actions.map(\.title)
            #expect(buttons == ["Later"])
            let open = FolderBell.content("Your health", l, ["Order Ramipril today"], named: true, moves: true)
            #expect(open.title == "Order Ramipril today" && open.body == "Your health")
        }
    }
    @Test func aBrowserTaskDoesNotNameItsLockedChat() async throws {
        let stage = Stage(), (app, c) = try await chat(stage)
        let task = BrowserTask(chatID: c.chat?.id, chatTitle: "Befund Knie"), other = BrowserTask(chatID: UUID(), chatTitle: "Ferry")
        #expect(task.shownName(app) == "Befund Knie")
        app.lock.noteBackground(); stage.now += 360
        #expect(task.shownName(app) == "Your health is locked")
        #expect(other.shownName(app) == "Ferry")
    }
    /// Red while only the name of the chat was hidden, and the name of the chat that is not saved was never looked at.
    @Test func theListOfBrowserTasksSaysNothingOfALockedChat() async throws {
        let stage = Stage(), (app, c) = try await chat(stage), folder = FolderChats.of(try #require(c.chat?.id), app.links)
        #expect(BrowserTask(chatTitle: "Temporary chat", temporary: true, about: folder).lockedName(app) == nil)
        let task = BrowserTask(chatID: c.chat?.id, chatTitle: "Befund Knie")
        task.mode = .waiting
        task.approval = BrowserApproval(title: "SEND", host: "praxis.example", lines: ["Send the blood values?"], consequence: "It cannot be taken back.", act: nil, always: false)
        let w = try await window(BrowserTaskRow(task: task) {}.environment(app))
        defer { w.isHidden = true }
        try await reads(w, "the question is not there") { $0.contains("blood values") && $0.contains("Befund Knie") }
        try await sixMinutes(stage, app.lock)
        try await reads(w, "the question is read without the lock") { !$0.contains("blood") && !$0.contains("praxis") && !$0.contains("Allow") && $0.contains("is locked") && $0.contains("Unlock") }
        #expect(BrowserTask(chatTitle: "Temporary chat", temporary: true, about: folder).lockedName(app) == "Your health is locked")
        await app.lock.unlock()
        try await reads(w, "the question did not come back") { $0.contains("blood values") }
    }
    /// The app is not left, so only the end of the five minutes can hide the names on an open page.
    @Test func theEndOfTheFiveMinutesIsSeenOnAnOpenPage() async throws {
        let stage = Stage(), (app, _) = try await chat(stage)
        app.lock.noteBackground(); stage.now += 299.8
        let was = app.lock.revision
        let w = try await window(Text("Chats").modifier(CoverOverLock(under: false, look: .light, lock: app.lock)))
        defer { w.isHidden = true }
        try await until("nobody looked at the lock") { app.lock.revision != was }
        stage.now += 1
        #expect(app.lock.isShut)
    }
}
