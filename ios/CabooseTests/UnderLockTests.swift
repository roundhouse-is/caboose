import Foundation
import SwiftUI
import Testing
import UIKit
@testable import Caboose

/// Whatever shows something of a health folder over a page goes through `underLock` in `AppCover.swift`.
@MainActor @Suite(.serialized) struct UnderLockTests {
    // MARK: The guard

    private static let sources = URL(filePath: #filePath).deletingLastPathComponent().deletingLastPathComponent().appending(path: "Caboose")
    /// Files that open nothing of a health folder over a page, and why.
    private static let files = [
        "AppCover.swift": "the way itself",
        "CabooseApp.swift": "the first screen: backups, gifts, mail and Live",
        "BrowserPanel.swift": "web pages", "BrowserTasksView.swift": "web tasks", "MemView.swift": "memory",
        "DealCardSheet.swift": "shopping", "GiftUi.swift": "shopping", "ShopAllOrdersView.swift": "shopping", "ShopOrderPart.swift": "shopping", "SpendPart.swift": "shopping",
        "BoardingPassView.swift": "a trip", "FolderCard.swift": "the days of a trip, and tidying, which leaves health out", "FolderExpensesView.swift": "a trip", "TripSetupCard.swift": "a trip",
        "ChatGptView.swift": "settings", "ConnectionsView.swift": "settings", "MailView.swift": "settings", "ServersView.swift": "settings", "SettingsView.swift": "settings", "SkillsView.swift": "settings", "ToolsView.swift": "settings", "SearchSourceView.swift": "settings", "DriveView.swift": "settings",
        "FilesView.swift": "Library, which is not under the lock", "LiveView.swift": "the settings of a talk", "PageCamera.swift": "the camera", "TimetableView.swift": "tasks", "SetUpCardView.swift": "settings",
        "ResearchCard.swift": "the model of a report",
    ]
    /// What the other files may open beside it, and why.
    private static let views = [
        "SettingsView(": "settings", "SearchView(": "settings", "AddMailView(": "settings", "ReadySheet": "settings", "ModelPicker(": "settings", "BackupView(": "settings", "AnotherServer(": "settings", "$power": "settings",
        "AskAnotherSheet(": "models by name", "ExchangeSheet(": "a chat, which has the lock itself", "FolderTidyView(": "tidying leaves health out", "CancelSubSheet(": "a subscription",
        "AddWatchSheet(": "shopping", "choices(": "menus go through it in Pieces.swift",
    ]
    /// What a single file may open beside it, and why. The page of a bill shows its words without the lock.
    private static let only = ["FolderRecipe.swift": ["BillMonthSheet(": "the totals of a month", "FolderAddSheet(folder: f, initialChoice: .photo)": "putting a contract in", "BillPaidMailSheet(": "a mail that a bill was paid"]]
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
        #expect(Self.bad(text, in: "FolderPage.swift").count == 4)
    }
    @Test func theGuardSeesASheetBesideTheLock() {
        let text = "a\n  .sheetUnderLock(item: $x) { A() }\n  // .sheet(item: $y) { B() }\n  .sheet(isPresented: $z, onDismiss: { c() }) { FolderShare() }\n  .quickLookPreview($u)"
        #expect(Self.beside(text) == [".sheet(isPresented: $z, onDismiss: { c() }) { FolderShare() }", ".quickLookPreview($u)"])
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
        let end = Date.now + 10
        while !there() { guard Date.now < end else { Issue.record(what()); throw CancellationError() }; try await Task.sleep(for: .milliseconds(10)) }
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
}
